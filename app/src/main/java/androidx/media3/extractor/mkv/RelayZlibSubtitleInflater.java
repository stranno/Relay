/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package androidx.media3.extractor.mkv;

import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** Reusable, bounded zlib decoding for individual Matroska subtitle blocks. */
final class RelayZlibSubtitleInflater implements AutoCloseable {
    static final int MAX_COMPRESSED_SIZE = 2 * 1024 * 1024;
    static final int MAX_INFLATED_SIZE = 1024 * 1024;
    private final Inflater inflater = new Inflater();
    private final byte[] overflowProbe = new byte[1];
    private byte[] compressed = new byte[0];
    private byte[] inflated = new byte[0];
    private int outputSize;

    byte[] inputBuffer(int size) {
        if (size <= 0 || size > MAX_COMPRESSED_SIZE) {
            throw new IllegalArgumentException("Invalid compressed subtitle size");
        }
        if (compressed.length < size) {
            compressed = new byte[size];
        }
        return compressed;
    }

    boolean inflate(int size) {
        outputSize = 0;
        if (size <= 0 || size > compressed.length || size > MAX_COMPRESSED_SIZE) {
            return false;
        }
        inflater.reset();
        inflater.setInput(compressed, 0, size);
        try {
            if (inflated.length == 0) {
                inflated = new byte[4096];
            }
            int written = 0;
            while (!inflater.finished()) {
                if (written == inflated.length && written < MAX_INFLATED_SIZE) {
                    inflated = Arrays.copyOf(inflated,
                            Math.min(MAX_INFLATED_SIZE, inflated.length * 2));
                }
                boolean full = written == MAX_INFLATED_SIZE;
                int n = full ? inflater.inflate(overflowProbe)
                        : inflater.inflate(inflated, written, inflated.length - written);
                if (full && n != 0) {
                    return false;
                }
                written += n;
                if (n == 0 && !inflater.finished()) {
                    // Truncated input, preset dictionary or no progress.
                    return false;
                }
            }
            // Require one complete zlib stream, with no trailing garbage.
            if (inflater.getRemaining() != 0 || written == 0) {
                return false;
            }
            outputSize = written;
            return true;
        } catch (DataFormatException e) {
            return false;
        } finally {
            inflater.reset();
        }
    }

    byte[] outputBuffer() { return inflated; }
    int outputSize() { return outputSize; }

    @Override public void close() {
        inflater.end();
        compressed = new byte[0];
        inflated = new byte[0];
        outputSize = 0;
    }
}
