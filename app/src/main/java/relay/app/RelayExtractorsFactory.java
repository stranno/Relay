/* SPDX-License-Identifier: GPL-3.0-only */
package relay.app;

import android.net.Uri;
import androidx.media3.common.util.UnstableApi;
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

    public RelayExtractorsFactory() { this(null); }
    public RelayExtractorsFactory(java.util.function.Consumer<long[]> chapters) { this.chapters = chapters; }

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
        }
        return extractors;
    }
}
