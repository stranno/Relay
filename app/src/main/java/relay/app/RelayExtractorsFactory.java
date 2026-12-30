/* SPDX-License-Identifier: GPL-3.0-only */
package relay.app;

import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.ForwardingExtractor;
import androidx.media3.extractor.ForwardingExtractorOutput;
import androidx.media3.extractor.ForwardingTrackOutput;
import androidx.media3.extractor.TrackOutput;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorsFactory;
import androidx.media3.extractor.mkv.MatroskaExtractor;
import androidx.media3.extractor.mkv.RelayMatroskaExtractor;
import androidx.media3.extractor.text.DefaultSubtitleParserFactory;
import androidx.media3.extractor.text.SubtitleParser;
import java.util.List;
import java.util.Map;

/** Keep Media3's extractor order/sniffing; replace only its pinned Matroska extractor. */
@UnstableApi
public final class RelayExtractorsFactory implements ExtractorsFactory {
    private final DefaultExtractorsFactory delegate = new DefaultExtractorsFactory();
    private SubtitleParser.Factory subtitleParserFactory = new DefaultSubtitleParserFactory();
    private boolean transcodeSubtitles = true;
    private final java.util.function.Consumer<long[]> chapters;

    private final int audioMs, textMs;

    public RelayExtractorsFactory() { this(null); }
    public RelayExtractorsFactory(java.util.function.Consumer<long[]> chapters) { this(chapters, 0, 0); }
    public RelayExtractorsFactory(java.util.function.Consumer<long[]> chapters, int audioMs, int textMs) {
        this.chapters = chapters;
        this.audioMs = audioMs;
        this.textMs = textMs;
    }

    /** Immutable for a playback session, including after seeks. Leave encoded samples intact. */
    public static Extractor withTiming(Extractor source, int audioMs, int textMs) {
        if (audioMs == 0 && textMs == 0) return source;
        if (audioMs < -2000 || audioMs > 2000 || textMs < -5000 || textMs > 5000)
            throw new IllegalArgumentException("Invalid playback offset");
        return new ForwardingExtractor(source) {
            @Override public void init(ExtractorOutput output) {
                super.init(new ForwardingExtractorOutput(output) {
                    @Override public TrackOutput track(int id, int type) {
                        TrackOutput sink = super.track(id, type);
                        long shift = 1000L * (type == C.TRACK_TYPE_AUDIO ? audioMs :
                                type == C.TRACK_TYPE_TEXT ? textMs : 0);
                        if (shift == 0) return sink;
                        return new ForwardingTrackOutput(sink) {
                            @Override public void sampleMetadata(long timeUs, int flags, int size,
                                    int offset, CryptoData crypto) {
                                if (timeUs != C.TIME_UNSET && timeUs != C.TIME_END_OF_SOURCE) {
                                    try { timeUs = Math.addExact(timeUs, shift); }
                                    catch (ArithmeticException ignored) { /* retain original timestamp */ }
                                }
                                super.sampleMetadata(timeUs, flags, size, offset, crypto);
                            }
                        };
                    }
                });
            }
        };
    }

    @Override public synchronized Extractor[] createExtractors() {
        return replaceMatroska(delegate.createExtractors());
    }

    @Override public synchronized Extractor[] createExtractors(
            Uri uri, Map<String, List<String>> headers) {
        return replaceMatroska(delegate.createExtractors(uri, headers));
    }

    @Override public synchronized RelayExtractorsFactory setSubtitleParserFactory(
            SubtitleParser.Factory factory) {
        subtitleParserFactory = factory;
        delegate.setSubtitleParserFactory(factory);
        return this;
    }

    @Override public synchronized RelayExtractorsFactory experimentalSetTextTrackTranscodingEnabled(
            boolean enabled) {
        transcodeSubtitles = enabled;
        delegate.experimentalSetTextTrackTranscodingEnabled(enabled);
        return this;
    }

    @Override public synchronized RelayExtractorsFactory
            experimentalSetCodecsToParseWithinGopSampleDependencies(int codecs) {
        delegate.experimentalSetCodecsToParseWithinGopSampleDependencies(codecs);
        return this;
    }

    private Extractor[] replaceMatroska(Extractor[] extractors) {
        for (int i = 0; i < extractors.length; i++) {
            if (extractors[i] instanceof MatroskaExtractor) {
                RelayMatroskaExtractor extractor = new RelayMatroskaExtractor(subtitleParserFactory,
                        transcodeSubtitles ? 0 : RelayMatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA);
                extractor.setChapterListener(chapters);
                extractors[i] = extractor;
            }
            extractors[i] = withTiming(extractors[i], audioMs, textMs);
        }
        return extractors;
    }
}
