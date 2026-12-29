package relay.remote;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Optional RWP1 extension. No free-form titles, filenames or source IDs on the wire. */
public final class TrackWire {
    private TrackWire() {}
    public static final int PAGE = 24, LIMIT = 120;
    public static final int FORCED = 1, COMMENTARY = 2, DESCRIPTION = 4, CAPTIONS = 8;
    public enum Kind { AUDIO, TEXT }

    public record Row(String language, String codec, int channels, int flags, boolean selected) {
        public Row {
            if (!language.matches("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8}){0,2}") || language.length() > 20
                    || !codec.matches("[A-Za-z0-9.+_-]{1,14}") || channels < 0 || channels > 99
                    || flags < 0 || flags > 15) throw new IllegalArgumentException();
        }
        String encode() {
            return language + ":" + codec + ":" + channels + ":" + flags + ":" + (selected ? 1 : 0);
        }
    }

    public record Page(String revision, int total, List<Row> rows) {}
    public static final class Unsupported extends IOException {}
    public static final class Stale extends IOException {}

    public static String request(String token, String session, Kind kind, String revision, int offset, boolean select) {
        if (!PlaybackWire.isToken(token) || !PlaybackWire.isSession(session)
                || !valid(kind, revision, offset, select)) throw new IllegalArgumentException();
        return "RWP1 " + (select ? "SELECT" : "TRACKS") + " " + token + " " + session + " "
                + kind.name() + " " + revision + " " + offset;
    }

    // List offsets are zero-based. Selections are one-based, with zero reserved for subtitles off.
    public static boolean valid(Kind kind, String revision, int index, boolean select) {
        if (kind == null || index < 0 || index > LIMIT) return false;
        if (select) return PlaybackWire.isSession(revision) && (index > 0 || kind == Kind.TEXT);
        return index < LIMIT && index % PAGE == 0 &&
                (index == 0 ? "-".equals(revision) : PlaybackWire.isSession(revision));
    }

    public static String encode(String session, Kind kind, String revision, int offset, List<Row> all) {
        if (!PlaybackWire.isSession(session) || !PlaybackWire.isSession(revision) || all.size() > LIMIT
                || offset < 0 || offset % PAGE != 0 || (offset > 0 && offset >= all.size()))
            throw new IllegalArgumentException();
        StringBuilder out = new StringBuilder("RWP1 TRACKS ").append(session).append(' ').append(kind.name())
                .append(' ').append(revision).append(' ').append(offset).append(' ').append(all.size());
        for (int i = offset; i < Math.min(offset + PAGE, all.size()); i++) out.append(' ').append(all.get(i).encode());
        return out.toString();
    }

    public static void checkError(String[] f) throws IOException {
        if (f.length != 3 || !"ERR".equals(f[1])) return;
        if ("BUSY".equals(f[2]) || "UNSUPPORTED".equals(f[2])) throw new Unsupported();
        if ("STALE".equals(f[2])) throw new Stale();
        throw new IOException("Relay: " + PlaybackWire.safeError(f[2]));
    }

    public static Page parse(String line, String session, Kind kind, String revision, int offset) throws IOException {
        String[] f = PlaybackWire.fields(line);
        checkError(f);
        try {
            if (f.length < 7 || !"TRACKS".equals(f[1]) || !session.equals(f[2]) || !kind.name().equals(f[3])
                    || !PlaybackWire.isSession(f[4]) || !valid(kind, revision, offset, false)
                    || (offset != 0 && !revision.equals(f[4])) || !Integer.toString(offset).equals(f[5]))
                throw new IllegalArgumentException();
            int total = Integer.parseInt(f[6]);
            if (total < 0 || total > LIMIT || (offset > 0 && total <= offset)
                    || f.length != 7 + Math.min(PAGE, total - offset)) throw new IllegalArgumentException();
            List<Row> rows = new ArrayList<>();
            for (int i = 7; i < f.length; i++) {
                String[] r = f[i].split(":", -1);
                if (r.length != 5 || !r[4].matches("[01]")) throw new IllegalArgumentException();
                rows.add(new Row(r[0], r[1], Integer.parseInt(r[2]), Integer.parseInt(r[3]), "1".equals(r[4])));
            }
            return new Page(f[4], total, rows);
        } catch (IllegalArgumentException ex) { throw new IOException("Invalid track list"); }
    }
}
