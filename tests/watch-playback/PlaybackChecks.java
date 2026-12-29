package relay.remote;

import androidx.media3.extractor.mkv.RelayMatroskaChapters;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

public final class PlaybackChecks {
    private static int checks;
    private static void trackChecks() throws Exception {
        String session = "0123456789ABCDEF", revision = "FEDCBA9876543210";
        TrackWire.Row row = new TrackWire.Row("es-ES", "EAC3", 6, TrackWire.COMMENTARY, true);
        var rows = java.util.Collections.nCopies(TrackWire.PAGE + 1, row);
        String first = TrackWire.encode(session, TrackWire.Kind.AUDIO, revision, 0, rows);
        check(first.length() <= PlaybackWire.MAX_LINE);
        var page = TrackWire.parse(first, session, TrackWire.Kind.AUDIO, "-", 0);
        check(page.rows().size() == TrackWire.PAGE && page.rows().get(0).equals(row));
        String next = TrackWire.encode(session, TrackWire.Kind.AUDIO, revision, TrackWire.PAGE, rows);
        check(TrackWire.parse(next, session, TrackWire.Kind.AUDIO, revision, TrackWire.PAGE).rows().size() == 1);
        check(TrackWire.valid(TrackWire.Kind.TEXT, revision, 0, true));
        check(!TrackWire.valid(TrackWire.Kind.AUDIO, revision, 0, true));
        check(!TrackWire.valid(TrackWire.Kind.TEXT, "-", 1, true));
        check(!TrackWire.valid(TrackWire.Kind.AUDIO, revision, TrackWire.LIMIT + 1, true));
        for (String invalid : new String[]{first + " extra", first.replace(session, revision),
                first.replace("es-ES", "a/b"), first.replace("AUDIO", "TEXT")}) {
            try { TrackWire.parse(invalid, session, TrackWire.Kind.AUDIO, "-", 0); throw new AssertionError(); }
            catch (IOException expected) { checks++; }
        }
    }

    private static void check(boolean value) {
        checks++;
        if (!value) throw new AssertionError("Check " + checks + " failed");
    }
    private static void reject(String text) {
        try { PlaybackWire.snapshot(text); throw new AssertionError("Unexpected snapshot"); }
        catch (IOException expected) { checks++; }
    }
    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (byte[] part : parts) output.write(part, 0, part.length);
        return output.toByteArray();
    }
    private static byte[] el(int id, byte[] payload) {
        byte[] identifier = id > 255 ? new byte[]{(byte)(id >>> 8), (byte)id} : new byte[]{(byte)id};
        int size = payload.length;
        byte[] length = size < 127 ? new byte[]{(byte)(0x80 | size)}
                : new byte[]{(byte)(0x40 | (size >>> 8)), (byte)size};
        return concat(identifier, length, payload);
    }
    private static byte[] number(long value) {
        return java.nio.ByteBuffer.allocate(8).putLong(value).array();
    }
    private static byte[] atom(long ms, byte[]... flags) {
        return el(0xB6, concat(el(0x91, number(ms * 1_000_000)), concat(flags)));
    }
    private static byte[] edition(byte[]... content) { return el(0x45B9, concat(content)); }
    public static void main(String[] args) throws Exception {
        trackChecks();
        String session = "0123456789ABCDEF";
        String token = PlaybackWire.randomHex(32);
        check(PlaybackWire.isToken(token));
        check(PlaybackWire.isPin(PlaybackWire.pin()));
        check(PlaybackWire.isToken(PlaybackWire.tokenHash(token)));
        check(!PlaybackWire.equalSecret(token, PlaybackWire.tokenHash(token)));
        check(PlaybackWire.equalSecret(token, token));
        check(PlaybackWire.privateIpv4(new byte[]{(byte)192,(byte)168,1,1}));
        check(!PlaybackWire.privateIpv4(new byte[]{127,0,0,1}));
        check(!PlaybackWire.privateIpv4(new byte[]{8,8,8,8}));
        PlaybackWire.Snapshot snapshot = new PlaybackWire.Snapshot(session, PlaybackWire.State.PLAYING,
                10000, 100000, 1500, true, true, new long[]{40000,0,20000,20000,-1,100000});
        PlaybackWire.Snapshot decoded = PlaybackWire.snapshot(snapshot.encode());
        check(decoded.session.equals(session));
        check(Arrays.equals(decoded.chapters(), new long[]{0,20000,40000}));
        check(decoded.hasChapter(20000) && !decoded.hasChapter(20001));
        check(decoded.estimate(4000) == 16000);
        check(decoded.remaining(4000) == 56000);
        check(decoded.estimate(100000) == 55000); // stale estimates capped at 30 s
        PlaybackWire.Snapshot paused = new PlaybackWire.Snapshot(session, PlaybackWire.State.PAUSED,
                10000, 100000, 1000, false, false, null);
        check(paused.estimate(5000) == 10000 && paused.remaining(5000) == 90000);
        check(new PlaybackWire.Snapshot(session, PlaybackWire.State.BUFFERING, 1000, -1,
                1000, true, false, null).remaining(0) == -1);
        check(PlaybackWire.command("STATE", token, null, -1).equals("RWP1 STATE " + token));
        check(PlaybackWire.command("CHAPTER", token, session, 20000).endsWith(" " + session + " 20000"));
        check(PlaybackWire.pair("000012").equals("RWP1 PAIR 000012"));
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        PlaybackWire.write(encoded, snapshot.encode());
        check(PlaybackWire.read(new ByteArrayInputStream(encoded.toByteArray())).equals(snapshot.encode()));
        check(PlaybackWire.snapshot(PlaybackWire.read(new ByteArrayInputStream(encoded.toByteArray()))).durationMs == 100000);
        try { PlaybackWire.read(new ByteArrayInputStream(new byte[PlaybackWire.MAX_LINE + 1])); throw new AssertionError(); }
        catch(IOException expected) { checks++; }
        try { PlaybackWire.write(encoded, "bad\nframe"); throw new AssertionError(); }
        catch(IOException expected) { checks++; }
        reject("RWP1 SNAP " + session + " PLAYING 0 1000 0 1 1 -");
        reject("RWP1 SNAP " + session + " PLAYING 0 1000 1000 2 1 -");
        reject("RWP1 SNAP " + session + " PLAYING 0 1000 1000 1 1 500,200");
        reject("RWP1 SNAP " + session + " PLAYING 0 1000 1000 1 1 1000");
        reject("RWP1 ERR AUTH");
        reject("RWP2 SNAP " + session + " PLAYING 0 1000 1000 1 1 -");
        byte[] visible = edition(atom(0), atom(30000), atom(30000), atom(10000),
                atom(20000, el(0x98, new byte[]{1})),
                atom(40000, el(0x4598, new byte[]{0})),
                atom(50000, el(0x6E67, new byte[]{1})));
        check(Arrays.equals(RelayMatroskaChapters.parse(visible), new long[]{0,10000,30000}));
        byte[] preferred = edition(el(0x45DB, new byte[]{1}), atom(1234));
        check(Arrays.equals(RelayMatroskaChapters.parse(concat(visible, preferred)), new long[]{1234}));
        byte[] ordered = edition(el(0x45DD, new byte[]{1}), atom(60000));
        check(RelayMatroskaChapters.parse(ordered).length == 0);
        check(Arrays.equals(RelayMatroskaChapters.parse(concat(ordered, visible)), new long[]{0,10000,30000}));
        check(RelayMatroskaChapters.parse(edition(el(0x45BD, new byte[]{1}), atom(0))).length == 0);
        check(RelayMatroskaChapters.parse(new byte[]{0x45,(byte)0xB9,(byte)0xFF}).length == 0);
        check(RelayMatroskaChapters.parse(Arrays.copyOf(visible, visible.length - 1)).length == 0);
        check(RelayMatroskaChapters.parse(new byte[RelayMatroskaChapters.MAX_BYTES + 1]).length == 0);
        byte[][] many = new byte[100][];
        for (int i = 0; i < many.length; i++) many[i] = atom(i * 1000);
        check(RelayMatroskaChapters.parse(edition(many)).length == PlaybackWire.MAX_CHAPTERS);
        System.out.println("Playback wire and Matroska chapters: " + checks + " checks passed");
    }
}
