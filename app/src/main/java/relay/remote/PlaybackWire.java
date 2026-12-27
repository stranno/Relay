package relay.remote;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Locale;

/** Identical bounded wire format in Relay and REmote Watch. All frames travel inside pinned TLS. */
public final class PlaybackWire {
    public static final int PORT = 8794;
    public static final int MAX_CHAPTERS = 64;
    public static final int MAX_LINE = 2048;
    public static final long MAX_MEDIA_MS = 30L * 24 * 60 * 60 * 1000;
    public static final long MAX_ESTIMATE_MS = 30_000;
    private static final String VERSION = "RWP1";
    private static final SecureRandom RANDOM = new SecureRandom();

    private PlaybackWire() {}

    public static String randomHex(int bytes) {
        byte[] value = new byte[bytes]; RANDOM.nextBytes(value); return hex(value);
    }
    public static String pin() { return String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000)); }
    public static String hex(byte[] value) {
        char[] result = new char[value.length * 2];
        String digits = "0123456789ABCDEF";
        for (int i = 0; i < value.length; i++) {
            result[i * 2] = digits.charAt((value[i] & 255) >>> 4);
            result[i * 2 + 1] = digits.charAt(value[i] & 15);
        }
        return new String(result);
    }
    public static String fingerprint(X509Certificate certificate) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(certificate.getPublicKey().getEncoded()));
    }
    public static String fingerprintDisplay(String fingerprint) {
        if (!isToken(fingerprint)) throw new IllegalArgumentException("Invalid fingerprint");
        return fingerprint.substring(0, 4) + "-" + fingerprint.substring(4, 8) + "\n" +
                fingerprint.substring(8, 12) + "-" + fingerprint.substring(12, 16);
    }
    public static boolean isToken(String value) { return value != null && value.matches("[0-9A-F]{64}"); }
    public static boolean isSession(String value) { return value != null && value.matches("[0-9A-F]{16}"); }
    public static boolean isPin(String value) { return value != null && value.matches("[0-9]{6}"); }
    public static String tokenHash(String token) throws Exception {
        if (!isToken(token)) throw new IOException("Invalid token");
        return hex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
    }
    public static boolean equalSecret(String a, String b) {
        return a != null && b != null && MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII),
                b.getBytes(StandardCharsets.US_ASCII));
    }
    public static boolean privateIpv4(byte[] address) {
        if (address == null || address.length != 4) return false;
        int a = address[0] & 255, b = address[1] & 255;
        return a == 10 || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168);
    }
    public static String read(InputStream input) throws IOException {
        byte[] data = new byte[MAX_LINE];
        for (int i = 0; i <= MAX_LINE; i++) {
            int b = input.read();
            if (b == -1) throw new EOFException("Incomplete frame");
            if (b == '\n') return new String(data, 0, i, StandardCharsets.US_ASCII);
            if (b < 32 || b > 126 || i == MAX_LINE) throw new IOException("Invalid frame");
            data[i] = (byte)b;
        }
        throw new IOException("Frame too long");
    }
    public static void write(OutputStream output, String line) throws IOException {
        if (line == null || line.length() > MAX_LINE || !line.matches("[ -~]+"))
            throw new IOException("Invalid frame");
        output.write((line + "\n").getBytes(StandardCharsets.US_ASCII));
        output.flush();
    }
    public static String[] fields(String line) throws IOException {
        if (line == null || line.length() > MAX_LINE) throw new IOException("Invalid frame");
        String[] parts = line.split(" ", -1);
        if (parts.length < 2 || !VERSION.equals(parts[0])) throw new IOException("Unsupported protocol");
        for (String part : parts) if (part.isEmpty()) throw new IOException("Invalid field");
        return parts;
    }
    public static String error(String code) { return VERSION + " ERR " + code; }
    public static String pair(String pin) {
        if (!isPin(pin)) throw new IllegalArgumentException("Invalid PIN");
        return VERSION + " PAIR " + pin;
    }
    public static String command(String verb, String token, String session, long chapter) {
        if (!isToken(token)) throw new IllegalArgumentException("Invalid token");
        if ("STATE".equals(verb)) return VERSION + " STATE " + token;
        if (!isSession(session)) throw new IllegalArgumentException("Invalid session");
        if ("PLAY".equals(verb) || "PAUSE".equals(verb)) return VERSION + " " + verb + " " + token + " " + session;
        if ("CHAPTER".equals(verb) && chapter >= 0 && chapter <= MAX_MEDIA_MS)
            return VERSION + " CHAPTER " + token + " " + session + " " + chapter;
        throw new IllegalArgumentException("Invalid command");
    }
    public static String tokenResponse(String token) {
        if (!isToken(token)) throw new IllegalArgumentException("Invalid token");
        return VERSION + " TOKEN " + token;
    }

    public static long[] normalizeChapters(long[] starts, long duration) {
        if (starts == null || starts.length == 0) return new long[0];
        long[] values = Arrays.copyOf(starts, Math.min(starts.length, MAX_CHAPTERS));
        Arrays.sort(values);
        int n = 0;
        for (long value : values) {
            if (value < 0 || value > MAX_MEDIA_MS || (duration >= 0 && value >= duration)) continue;
            if (n == 0 || values[n - 1] != value) values[n++] = value;
        }
        return Arrays.copyOf(values, n);
    }

    public enum State { PLAYING, PAUSED, BUFFERING, ENDED, IDLE }

    public static final class Snapshot {
        public final String session;
        public final State state;
        public final long positionMs, durationMs;
        public final int speedMilli;
        public final boolean playWhenReady, seekable;
        private final long[] chapters;
        public Snapshot(String session, State state, long position, long duration, int speed,
                        boolean playWhenReady, boolean seekable, long[] chapters) {
            if (!isSession(session) || state == null || position < 0 || position > MAX_MEDIA_MS ||
                    duration < -1 || duration > MAX_MEDIA_MS || speed < 50 || speed > 16_000)
                throw new IllegalArgumentException("Invalid playback snapshot");
            this.session = session; this.state = state; durationMs = duration;
            positionMs = duration >= 0 ? Math.min(position, duration) : position;
            speedMilli = speed; this.playWhenReady = playWhenReady;
            this.seekable = seekable;
            this.chapters = normalizeChapters(chapters, duration);
        }
        public long[] chapters() { return chapters.clone(); }
        public boolean hasChapter(long position) { return Arrays.binarySearch(chapters, position) >= 0; }
        public long estimate(long ageMs) {
            long age = Math.max(0, Math.min(ageMs, MAX_ESTIMATE_MS));
            long position = positionMs + (state == State.PLAYING ? age * speedMilli / 1000 : 0);
            return durationMs >= 0 ? Math.min(durationMs, position) : Math.min(MAX_MEDIA_MS, position);
        }
        public long remaining(long ageMs) {
            return durationMs < 0 ? -1 : (Math.max(0, durationMs - estimate(ageMs)) * 1000 + speedMilli - 1) / speedMilli;
        }
        public String encode() {
            StringBuilder chaptersText = new StringBuilder();
            for (long chapter : chapters) {
                if (chaptersText.length() != 0) chaptersText.append(',');
                chaptersText.append(chapter);
            }
            return VERSION + " SNAP " + session + " " + state.name() + " " + positionMs + " " + durationMs
                    + " " + speedMilli + " " + (playWhenReady ? 1 : 0) + " " + (seekable ? 1 : 0)
                    + " " + (chaptersText.length() == 0 ? "-" : chaptersText.toString());
        }
    }

    public static Snapshot snapshot(String line) throws IOException {
        String[] f = fields(line);
        if (f.length == 3 && "ERR".equals(f[1])) throw new IOException("Relay: " + safeError(f[2]));
        if (f.length != 10 || !"SNAP".equals(f[1])) throw new IOException("Invalid playback snapshot");
        try {
            if ((!f[7].equals("0") && !f[7].equals("1")) || (!f[8].equals("0") && !f[8].equals("1")))
                throw new IllegalArgumentException();
            String[] tokens = "-".equals(f[9]) ? new String[0] : f[9].split(",", -1);
            if (tokens.length > MAX_CHAPTERS) throw new IllegalArgumentException();
            long[] chapters = new long[tokens.length];
            for (int i = 0; i < chapters.length; i++) {
                chapters[i] = Long.parseLong(tokens[i]);
                if (i > 0 && chapters[i] <= chapters[i - 1]) throw new IllegalArgumentException();
            }
            Snapshot parsed = new Snapshot(f[2], State.valueOf(f[3]), Long.parseLong(f[4]),
                    Long.parseLong(f[5]), Integer.parseInt(f[6]), f[7].equals("1"), f[8].equals("1"), chapters);
            if (parsed.chapters.length != chapters.length) throw new IllegalArgumentException();
            return parsed;
        } catch (IllegalArgumentException ex) { throw new IOException("Invalid playback snapshot"); }
    }
    public static String safeError(String code) {
        switch (code) {
            case "AUTH": return "pair required";
            case "PIN": return "invalid or expired PIN";
            case "BUSY": return "try again";
            case "NO_PLAYER": return "no active playback";
            case "STALE": return "playback changed";
            case "CHAPTER": return "chapter unavailable";
            default: return "request rejected";
        }
    }
}
