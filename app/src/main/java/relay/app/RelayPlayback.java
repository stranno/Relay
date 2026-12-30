package relay.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.LinkProperties;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Principal;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.security.auth.x500.X500Principal;
import relay.remote.PlaybackWire;

/** Optional local playback channel. One blocking accept thread only while pairing or a player is active. */
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public final class RelayPlayback {
    private static final String TAG = "RelayPlayback";
    private static final String ALIAS = "relay_playback_tls_v1";
    private static final String PREFS = "relay_playback_remote";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long PAIR_MS = 120_000L;
    private static Session pairing;
    private static AlertDialog pairingDialog;
    private RelayPlayback() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
    private static final int LIMIT = 8;
    private static String slot(int i) { return i == 0 ? "token_hash" : "device_" + i; }
    private static int find(Context context, String hash) {
        SharedPreferences store = prefs(context);
        for (int i = 0; i < LIMIT; i++) {
            String saved = store.getString(slot(i), null);
            if (hash == null ? saved == null : PlaybackWire.equalSecret(saved, hash)) return i;
        }
        return -1;
    }
    private static boolean paired(Context context) {
        for (int i = 0; i < LIMIT; i++)
            if (PlaybackWire.isToken(prefs(context).getString(slot(i), null))) return true;
        return false;
    }
    public static void settings(Activity activity) {
        java.util.List<String> labels = new java.util.ArrayList<>();
        java.util.List<Integer> slots = new java.util.ArrayList<>();
        if (find(activity, null) >= 0) { labels.add("Pair a device"); slots.add(-1); }
        for (int i = 0; i < LIMIT; i++) {
            if (prefs(activity).contains(slot(i))) {
                labels.add("Revoke device " + (i + 1));
                slots.add(i);
            }
        }
        new AlertDialog.Builder(activity).setTitle("Remote devices")
                .setItems(labels.toArray(new String[0]), (dialog, index) -> {
                    int number = slots.get(index);
                    if (number < 0) pair(activity);
                    else new AlertDialog.Builder(activity).setTitle("Revoke device " + (number + 1) + "?")
                            .setMessage("Stop sharing playback with this device.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Revoke", (d, w) -> {
                                closePairing();
                                prefs(activity).edit().remove(slot(number)).apply();
                            }).show();
                }).setPositiveButton("Close", null).show();
    }

    private static void pair(Activity activity) {
        closePairing();
        String pin = PlaybackWire.pin();
        Session session = new Session(activity, pin, null, null);
        pairing = session;
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Pair a device")
                .setMessage("Preparing local secure connection…")
                .setPositiveButton("Close", null).create();
        pairingDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (pairing == session) closePairing();
        });
        dialog.show();
        session.ready = fingerprint -> {
            if (pairing == session && dialog.isShowing()) {
                dialog.setMessage("Device " + (find(activity,null) + 1) + " · " + session.address + "\nOpen Relay Remote or REmote Watch.\n\nCompare this fingerprint:\n"
                        + PlaybackWire.fingerprintDisplay(fingerprint)
                        + "\n\nPIN: " + pin + "\n\nExpires in 2 minutes.");
            }
        };
        session.finished = message -> {
            if (pairing == session && dialog.isShowing()) dialog.setMessage(message);
        };
        session.start();
        MAIN.postDelayed(session.expire, PAIR_MS);
    }

    public static void receive(Activity activity, java.util.function.Consumer<String> accept) {
        closePairing();
        if (!paired(activity)) { settings(activity); return; }
        Session session = new Session(activity, null, null, null);
        pairing = session;
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Receive from phone")
                .setMessage("Waiting for one paired device for two minutes…")
                .setNegativeButton("Cancel", null).create();
        pairingDialog = dialog;
        dialog.setOnDismissListener(d -> { if (pairing == session) closePairing(); });
        session.finished = message -> { if (pairing == session) dialog.setMessage(message); };
        session.receive = locator -> {
            if (pairing != session || !dialog.isShowing()) return;
            closePairing();
            accept.accept(locator);
        };
        dialog.show();
        session.start();
        MAIN.postDelayed(session.expire, PAIR_MS);
    }

    public static void closePairing() {
        Session previous = pairing; pairing = null;
        AlertDialog dialog = pairingDialog; pairingDialog = null;
        if (previous != null) {
            MAIN.removeCallbacks(previous.expire);
            previous.close();
        }
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
    }

    /** Called after player creation. Disabled unless paired; never launches an Android service. */
    public static Session start(Context context, Player player, AtomicReference<long[]> chapters, java.util.function.Consumer<String> confirm) {
        if (!paired(context)) return null;
        closePairing();
        Session session = new Session(context, null, player, chapters);
        session.confirm = confirm;
        session.start();
        return session;
    }

    private static InetAddress localAddress(Context context) throws IOException {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        Network network = manager == null ? null : manager.getActiveNetwork();
        NetworkCapabilities caps = network == null ? null : manager.getNetworkCapabilities(network);
        LinkProperties properties = network == null ? null : manager.getLinkProperties(network);
        if (caps != null && properties != null &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                 caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            for (LinkAddress link : properties.getLinkAddresses()) {
                if (PlaybackWire.privateIpv4(link.getAddress().getAddress())) return link.getAddress();
            }
        }
        throw new IOException("Private Wi-Fi or Ethernet required");
    }

    private static synchronized KeyStore identity() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                            KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                    .setCertificateSubject(new X500Principal("CN=Relay Playback"))
                    .build());
            generator.generateKeyPair(); store.load(null);
        }
        return store;
    }

    private static X509ExtendedKeyManager manager(PrivateKey key, X509Certificate cert) {
        return new X509ExtendedKeyManager() {
            @Override public String[] getClientAliases(String type, Principal[] issuers) { return null; }
            @Override public String chooseClientAlias(String[] types, Principal[] issuers, Socket socket) { return null; }
            @Override public String[] getServerAliases(String type, Principal[] issuers) {
                return type != null && type.startsWith("EC") ? new String[]{ALIAS} : null;
            }
            @Override public String chooseServerAlias(String type, Principal[] issuers, Socket socket) {
                return getServerAliases(type, issuers) == null ? null : ALIAS;
            }
            @Override public String chooseEngineServerAlias(String type, Principal[] issuers, SSLEngine engine) {
                return chooseServerAlias(type, issuers, null);
            }
            @Override public X509Certificate[] getCertificateChain(String alias) {
                return ALIAS.equals(alias) ? new X509Certificate[]{cert} : null;
            }
            @Override public PrivateKey getPrivateKey(String alias) { return ALIAS.equals(alias) ? key : null; }
        };
    }

    public static final class Session {
        private final Context context;
        private final Player player;
        private final AtomicReference<long[]> chapters;
        private final String pin;
        private final String playbackId = PlaybackWire.randomHex(8);
        private String address;
        private final java.util.Map<String,WatchTracks> menus = new java.util.HashMap<>();
        private final long expires = SystemClock.elapsedRealtime() + PAIR_MS;
        private volatile boolean closed;
        private volatile SSLServerSocket server;
        private volatile SSLSocket client;
        private int attempts = 5;
        private java.util.function.Consumer<String> ready, finished, receive, confirm;
        private final Runnable expire = () -> {
            close();
            if (finished != null) finished.accept("Window expired. Close and try again.");
        };
        Session(Context context, String pin, Player player, AtomicReference<long[]> chapters) {
            this.context = context.getApplicationContext(); this.pin = pin;
            this.player = player; this.chapters = chapters;
        }
        void start() {
            Thread thread = new Thread(this::listen, "Relay playback TLS");
            thread.setDaemon(true); thread.start();
        }
        private void notifyMain(String message) {
            if (finished != null) MAIN.post(() -> {
                MAIN.removeCallbacks(expire);
                finished.accept(message);
            });
        }
        private void listen() {
            try {
                InetAddress local = localAddress(context);
                address = local.getHostAddress();
                KeyStore store = identity();
                PrivateKey key = (PrivateKey) store.getKey(ALIAS, null);
                X509Certificate cert = (X509Certificate) store.getCertificate(ALIAS);
                String fingerprint = PlaybackWire.fingerprint(cert);
                SSLContext ssl = SSLContext.getInstance("TLS");
                ssl.init(new javax.net.ssl.KeyManager[]{manager(key, cert)}, null, null);
                try (SSLServerSocket listener = (SSLServerSocket) ssl.getServerSocketFactory().createServerSocket()) {
                    synchronized (this) {
                        if (closed) return;
                        server = listener;
                        listener.setReuseAddress(true);
                        listener.bind(new InetSocketAddress(local, PlaybackWire.PORT), 2);
                    }
                    listener.setEnabledProtocols(java.util.Arrays.stream(listener.getSupportedProtocols())
                            .filter(p -> p.equals("TLSv1.2") || p.equals("TLSv1.3")).toArray(String[]::new));
                    if (ready != null) MAIN.post(() -> { if (!closed) ready.accept(fingerprint); });
                    Log.i(TAG, pin == null ? "PLAYBACK_LISTEN" : "PAIR_LISTEN");
                    while (!closed) {
                        try (SSLSocket connection = (SSLSocket) listener.accept()) {
                            client = connection;
                            if (closed || !PlaybackWire.privateIpv4(connection.getInetAddress().getAddress())) continue;
                            connection.setSoTimeout(2500);
                            // Bound wall time too: a trickle of bytes cannot hold this listener indefinitely.
                            Runnable deadline = () -> { try { connection.close(); } catch (IOException ignored) {} };
                            MAIN.postDelayed(deadline, 4500);
                            try {
                                connection.startHandshake();
                                String response = handle(PlaybackWire.read(connection.getInputStream()));
                                PlaybackWire.write(connection.getOutputStream(), response);
                                if (receive != null && response.equals("RWP1 RECEIVED")) {
                                    String locator = pendingLocator;
                                    MAIN.post(() -> receive.accept(locator));
                                    break;
                                }
                                if (pin != null && (response.startsWith("RWP1 TOKEN ") || attempts <= 0)) {
                                    notifyMain(attempts <= 0 ? "Too many attempts. Close and pair again." : "Device paired. Start playback.");
                                    break;
                                }
                            } finally { MAIN.removeCallbacks(deadline); }
                        } catch (Exception error) {
                            if (!closed && !(error instanceof java.io.EOFException))
                                Log.i(TAG, "REQUEST_FAILED " + error.getClass().getSimpleName());
                        } finally { client = null; }
                    }
                }
            } catch (Exception error) {
                if (!closed) {
                    Log.i(TAG, "LISTEN_FAILED " + error.getClass().getSimpleName());
                    notifyMain("Could not start secure playback connection. Check the TV LAN.");
                }
            } finally { close(); }
        }

        private String pendingLocator;
        private String handle(String line) throws Exception {
            String[] f = PlaybackWire.fields(line);
            if (closed) return PlaybackWire.error("BUSY");
            if (pin != null) {
                if (f.length != 3 || !"PAIR".equals(f[1])) return PlaybackWire.error("PIN");
                if (attempts <= 0 || SystemClock.elapsedRealtime() >= expires) {
                    attempts = 0; return PlaybackWire.error("PIN");
                }
                if (!PlaybackWire.isPin(f[2]) || !PlaybackWire.equalSecret(pin, f[2])) {
                    attempts--; return PlaybackWire.error("PIN");
                }
                String token = PlaybackWire.randomHex(32);
                int free = find(context, null);
                if (free < 0 || closed) return PlaybackWire.error("BUSY");
                if (!prefs(context).edit().putString(slot(free), PlaybackWire.tokenHash(token)).commit())
                    return PlaybackWire.error("BUSY");
                return PlaybackWire.tokenResponse(token);
            }
            if (f.length < 3 || !PlaybackWire.isToken(f[2]) ||
                    find(context, PlaybackWire.tokenHash(f[2])) < 0) return PlaybackWire.error("AUTH");
            if (receive != null && f.length == 4 && "HANDOFF".equals(f[1])
                    && SystemClock.elapsedRealtime() < expires && f[3].matches("[-a-z0-9.,:]{5,1850}")) {
                pendingLocator = f[3];
                return "RWP1 RECEIVED";
            }
            if (player == null) return PlaybackWire.error("NO_PLAYER");
            FutureTask<String> task = new FutureTask<>(() -> onPlayer(f));
            MAIN.post(task);
            try { return task.get(1500, TimeUnit.MILLISECONDS); }
            catch (Exception error) { task.cancel(false); return PlaybackWire.error("BUSY"); }
        }

        private PlaybackWire.Snapshot snapshot() {
            int state = player.getPlaybackState();
            PlaybackWire.State mode = state == Player.STATE_ENDED ? PlaybackWire.State.ENDED
                    : player.isPlaying() ? PlaybackWire.State.PLAYING
                    : state == Player.STATE_BUFFERING ? PlaybackWire.State.BUFFERING
                    : state == Player.STATE_IDLE ? PlaybackWire.State.IDLE : PlaybackWire.State.PAUSED;
            long duration = player.getDuration();
            if (duration < 0 || duration > PlaybackWire.MAX_MEDIA_MS) duration = -1;
            long position = Math.max(0, Math.min(PlaybackWire.MAX_MEDIA_MS, player.getCurrentPosition()));
            if (mode == PlaybackWire.State.ENDED && duration >= 0) position = duration;
            int speed = Math.max(50, Math.min(16000, Math.round(player.getPlaybackParameters().speed * 1000)));
            return new PlaybackWire.Snapshot(playbackId, mode, position, duration, speed,
                    player.getPlayWhenReady(), player.isCurrentMediaItemSeekable() &&
                    player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM), chapters.get());
        }
        private String onPlayer(String[] request) {
            if (closed) return PlaybackWire.error("NO_PLAYER");
            // Recheck local authorization on the main thread immediately before acting.
            String hash;
            try {
                hash = PlaybackWire.tokenHash(request[2]);
                if (find(context, hash) < 0) return PlaybackWire.error("AUTH");
            } catch (Exception error) { return PlaybackWire.error("AUTH"); }
            String verb = request[1];
            if ("STATE".equals(verb) && request.length == 3) return snapshot().encode();
            if (request.length < 4 || !playbackId.equals(request[3])) return PlaybackWire.error("STALE");
            if ("TRACKS".equals(verb) || "SELECT".equals(verb)) {
                WatchTracks tracks = menus.computeIfAbsent(hash, ignored -> new WatchTracks());
                String response = tracks.handle(player, request);
                return response == null ? snapshot().encode() : response;
            }
            if ("CAPS".equals(verb) && request.length == 4)
                return "RWP1 CAPS " + playbackId + " SEEK SPEED NEXT PREVIOUS SAVE";
            if (request.length == 4 && ("NEXT".equals(verb) || "PREVIOUS".equals(verb) || "SAVE".equals(verb))) {
                confirm.accept(verb);
                return snapshot().encode();
            }
            if ("SEEK".equals(verb) && request.length == 5) {
                PlaybackWire.Snapshot current = snapshot();
                try {
                    long target = Long.parseLong(request[4]);
                    if (!current.seekable || target < 0 || target > current.durationMs) return PlaybackWire.error("BUSY");
                    player.seekTo(target);
                } catch (NumberFormatException e) { return PlaybackWire.error("BUSY"); }
            } else if ("SPEED".equals(verb) && request.length == 5 &&
                    player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) {
                try {
                    int rate = Integer.parseInt(request[4]);
                    if (rate < 500 || rate > 2000) return PlaybackWire.error("BUSY");
                    player.setPlaybackSpeed(rate / 1000f);
                } catch (NumberFormatException e) { return PlaybackWire.error("BUSY"); }
            } else if (("PLAY".equals(verb) || "PAUSE".equals(verb)) && request.length == 4 &&
                    player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) {
                if ("PLAY".equals(verb)) player.play(); else player.pause();
            } else if ("CHAPTER".equals(verb) && request.length == 5) {
                PlaybackWire.Snapshot current = snapshot();
                try {
                    long target = Long.parseLong(request[4]);
                    if (!current.seekable || !current.hasChapter(target)) return PlaybackWire.error("CHAPTER");
                    player.seekTo(target);
                } catch (NumberFormatException ignored) { return PlaybackWire.error("CHAPTER"); }
            } else return PlaybackWire.error("BUSY");
            return snapshot().encode();
        }

        public void close() {
            final SSLSocket active;
            synchronized (this) {
                if (closed) return;
                closed = true;
                active = client;
                // Close only the listening socket here. No TLS peer is involved.
                // Release the port before an immediately following episode starts.
                if (server != null) try { server.close(); } catch (IOException ignored) {}
            }
            // Do not let the connected TLS peer block Android's player/main thread.
            if (active != null) {
                Thread shutdown = new Thread(() -> {
                    try { active.close(); } catch (IOException ignored) {}
                }, "Relay playback close");
                shutdown.setDaemon(true); shutdown.start();
            }
        }
    }
}
