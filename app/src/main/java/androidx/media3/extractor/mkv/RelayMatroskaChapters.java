package androidx.media3.extractor.mkv;

import java.util.ArrayList;
import relay.remote.PlaybackWire;

/** Parses only bounded, normally encountered Matroska Chapters payloads.
 * Top-level, non-ordered, visible and enabled markers in the default (or first) edition.
 * No segment following, chapter commands, nested parsing, seeking or metadata downloads. */
public final class RelayMatroskaChapters {
    public static final int MAX_BYTES = 128 * 1024;
    private static final int EDITION = 0x45B9, ATOM = 0xB6;
    private static final int DEFAULT = 0x45DB, ORDERED = 0x45DD, EDITION_HIDDEN = 0x45BD;
    private static final int START = 0x91, HIDDEN = 0x98, ENABLED = 0x4598;
    private static final int SEGMENT = 0x6E67, SEGMENT_EDITION = 0x6EBC;
    private RelayMatroskaChapters() {}

    public static long[] parse(byte[] value) {
        if (value == null || value.length > MAX_BYTES) return new long[0];
        try {
            Cursor root = new Cursor(value, 0, value.length);
            long[] first = null;
            while (root.next()) {
                if (root.id != EDITION) continue;
                Cursor edition = root.child();
                boolean ordered = false, hidden = false, preferred = false;
                ArrayList<Long> markers = new ArrayList<>();
                while (edition.next()) {
                    switch (edition.id) {
                        case DEFAULT: preferred = edition.uint() == 1; break;
                        case ORDERED: ordered = edition.uint() != 0; break;
                        case EDITION_HIDDEN: hidden = edition.uint() != 0; break;
                        case ATOM:
                            if (markers.size() < PlaybackWire.MAX_CHAPTERS) {
                                long time = atom(edition.child());
                                if (time >= 0) markers.add(time);
                            }
                            break;
                        default: break;
                    }
                }
                if (!ordered && !hidden) {
                    long[] raw = new long[markers.size()];
                    for (int i = 0; i < raw.length; i++) raw[i] = markers.get(i);
                    long[] result = PlaybackWire.normalizeChapters(raw, -1);
                    if (preferred) return result;
                    if (first == null) first = result;
                }
            }
            return first == null ? new long[0] : first;
        } catch (IllegalArgumentException ex) { return new long[0]; }
    }
    private static long atom(Cursor cursor) {
        long time = -1;
        boolean hidden = false, enabled = true, external = false;
        while (cursor.next()) {
            switch (cursor.id) {
                case START: time = cursor.uint() / 1_000_000; break; // absolute nanoseconds
                case HIDDEN: hidden = cursor.uint() != 0; break;
                case ENABLED: enabled = cursor.uint() == 1; break;
                case SEGMENT: case SEGMENT_EDITION: external = true; break;
                default: break;
            }
        }
        return !hidden && enabled && !external && time <= PlaybackWire.MAX_MEDIA_MS ? time : -1;
    }

    private static final class Cursor {
        final byte[] data;
        final int end;
        int pos, id, start, stop;
        Cursor(byte[] data, int start, int end) { this.data = data; this.pos = start; this.end = end; }
        boolean next() {
            if (pos == end) return false;
            long identifier = vint(false), length = vint(true);
            if (length > end - pos) throw new IllegalArgumentException();
            id = (int)identifier; start = pos; stop = pos + (int)length;
            pos = stop;
            return true;
        }
        Cursor child() { return new Cursor(data, start, stop); }
        long uint() {
            if (stop - start < 1 || stop - start > 8) throw new IllegalArgumentException();
            long value = 0;
            for (int i = start; i < stop; i++) {
                if (value > (Long.MAX_VALUE >>> 8)) throw new IllegalArgumentException();
                value = (value << 8) | (data[i] & 255);
            }
            if (value < 0) throw new IllegalArgumentException();
            return value;
        }
        private long vint(boolean size) {
            if (pos >= end) throw new IllegalArgumentException();
            int first = data[pos++] & 255, marker = 0x80, width = 1;
            while (width <= 8 && (first & marker) == 0) { marker >>>= 1; width++; }
            if (width > (size ? 8 : 4) || pos + width - 1 > end) throw new IllegalArgumentException();
            long result = size ? first & (marker - 1) : first;
            for (int i = 1; i < width; i++) result = (result << 8) | (data[pos++] & 255);
            if (size && result == ((1L << (7 * width)) - 1)) throw new IllegalArgumentException();
            return result;
        }
    }
}
