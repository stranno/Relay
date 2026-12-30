/* SPDX-License-Identifier: GPL-3.0-only */
package androidx.media3.extractor.mkv;

import android.net.Uri;
import relay.app.RelayExtractorsFactory;
import androidx.media3.common.C;
import androidx.media3.common.DataReader;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.ParserException;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.extractor.*;
import androidx.media3.extractor.text.SubtitleParser;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.DeflaterOutputStream;

/** Host/instrumentation checks using synthetic EBML, without copyrighted media. */
public final class RelayMatroskaChecks {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.write(p, 0, p.length);
        return out.toByteArray();
    }
    private static byte[] integer(long x) {
        int n = 1;
        while ((x >>> (n * 8)) != 0 && n < 7) n++;
        byte[] b = new byte[n];
        for (int i = n - 1; i >= 0; i--) {
            b[i] = (byte)x;
            x >>>= 8;
        }
        return b;
    }
    private static byte[] elem(int id, byte[]... data) {
        byte[] payload = concat(data);
        int n = 1;
        while (payload.length >= (1L << (7*n)) - 1) n++;
        byte[] size = new byte[n];
        long value = payload.length | (1L << (7*n));
        for (int i = n-1; i >= 0; i--) { size[i] = (byte)value; value >>>= 8; }
        return concat(integer(id), size, payload);
    }
    private static byte[] u(int id, long value) { return elem(id, integer(value)); }
    private static byte[] str(int id, String value) {
        return elem(id, value.getBytes(StandardCharsets.UTF_8));
    }
    private static byte[] deflate(byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream z = new DeflaterOutputStream(out)) { z.write(data); }
        return out.toByteArray();
    }
    private static boolean inflate(RelayZlibSubtitleInflater z, byte[] encoded) {
        System.arraycopy(encoded, 0, z.inputBuffer(encoded.length), 0, encoded.length);
        return z.inflate(encoded.length);
    }

    private static void boundedInflater() throws Exception {
        byte[] exact = new byte[RelayZlibSubtitleInflater.MAX_INFLATED_SIZE];
        new Random(42).nextBytes(exact);
        try (RelayZlibSubtitleInflater z = new RelayZlibSubtitleInflater()) {
            check(inflate(z, deflate(exact)), "exact 1 MiB accepted");
            check(z.outputSize() == exact.length && Arrays.equals(exact, z.outputBuffer()),
                    "exact 1 MiB bytes");
            check(!inflate(z, deflate(new byte[exact.length+1])), "oversized expansion rejected");
            check(z.outputSize() == 0, "failed expansion exposes no bytes");
            byte[] tiny = {1, 2, 3};
            byte[] encoded = deflate(tiny);
            check(!inflate(z, Arrays.copyOf(encoded, encoded.length-1)), "truncated checksum rejected");
            check(!inflate(z, concat(encoded,new byte[]{0})), "trailing bytes rejected");
            check(!inflate(z, new byte[]{1,2,3,4}), "invalid stream rejected");
            check(inflate(z, encoded) && z.outputSize() == 3 &&
                    Arrays.equals(tiny, Arrays.copyOf(z.outputBuffer(),3)), "recovery after failure");
            try {
                z.inputBuffer(RelayZlibSubtitleInflater.MAX_COMPRESSED_SIZE+1);
                throw new AssertionError("compressed input limit");
            } catch (IllegalArgumentException expected) { }
        }
        System.out.println("PASS bounded inflater, exact limit, malformed data, recovery");
    }

    private static byte[] block(int id, int track, int time, byte[] bytes) {
        return elem(id, new byte[]{(byte)(0x80|track), (byte)(time>>8), (byte)time, (byte)0x80}, bytes);
    }
    private static byte[] mkv(String codec, int algorithm, byte[]... payloads) {
        ByteArrayOutputStream blocks = new ByteArrayOutputStream();
        byte[] p = u(0xE7,0); blocks.write(p,0,p.length);
        for (int i=0;i<payloads.length;i++) {
            // Alternate SimpleBlock and BlockGroup; duration is required for SRT.
            p = (i%2==0 && !codec.equals("S_TEXT/UTF8")) ? block(0xA3,2,i*10,payloads[i]) :
                    elem(0xA0,block(0xA1,2,i*10,payloads[i]),u(0x9B,1000));
            blocks.write(p,0,p.length);
            p=block(0xA3,1,i*10,new byte[]{4,5,6});
            blocks.write(p,0,p.length);
        }
        return mkvWithBlocks(codec, algorithm, blocks.toByteArray());
    }
    private static byte[] languages = new byte[0];
    private static byte[] mkvWithBlocks(String codec, int algorithm, byte[] blocks) {
        byte[] encoding;
        if (algorithm == -1) encoding = new byte[0];
        else encoding = elem(0x6D80,elem(0x6240,u(0x5031,0),u(0x5032,1),u(0x5033,0),
                elem(0x5034, algorithm == -2 ? new byte[0] :
                        algorithm == 3 ? concat(u(0x4254,3),elem(0x4255,new byte[]{9})) :
                        u(0x4254,algorithm))));
        byte[] video = elem(0xAE,u(0xD7,1),u(0x73C5,1),u(0x83,1),str(0x86,"V_VP8"),
                elem(0xE0,u(0xB0,16),u(0xBA,16)));
        byte[] sub = elem(0xAE,languages,u(0xD7,2),u(0x73C5,2),
                u(0x83,codec.equals("V_VP8") ? 1 : codec.startsWith("A_") ? 2 : 17),str(0x86,codec),encoding,
                codec.equals("V_VP8") ? elem(0xE0,u(0xB0,16),u(0xBA,16)) : new byte[0]);
        return concat(
                elem(0x1A45DFA3,u(0x4286,1),u(0x42F7,1),u(0x42F2,4),u(0x42F3,8),
                        str(0x4282,"matroska"),u(0x4287,4),u(0x4285,2)),
                elem(0x18538067, elem(0x1549A966,u(0x2AD7B1,1000000),
                                elem(0x4489, ByteBuffer.allocate(8).putDouble(10000).array())),
                        elem(0x1654AE6B,video,sub),elem(0x1F43B675,blocks)));
    }

    private static class Sink implements TrackOutput {
        Format format;
        long lastTime;
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        List<byte[]> samples = new ArrayList<>();
        @Override public void format(Format f) { format=f; }
        @Override public int sampleData(DataReader input,int length,boolean allowEnd,int part)
                throws IOException {
            byte[] bytes=new byte[length];
            int n=input.read(bytes,0,length);
            if (n>0) all.write(bytes,0,n);
            return n;
        }
        @Override public void sampleData(ParsableByteArray data,int length,int part) {
            byte[] bytes=new byte[length];
            data.readBytes(bytes,0,length);
            all.write(bytes,0,length);
        }
        @Override public void sampleMetadata(long time,int flags,int size,int offset,CryptoData crypto) {
            lastTime = time;
            byte[] b=all.toByteArray();
            check(size>=0 && offset>=0 && size+offset<=b.length,"sample metadata bounds");
            samples.add(Arrays.copyOfRange(b,b.length-offset-size,b.length-offset));
        }
    }

    private static Map<Integer,Sink> parse(Extractor e,byte[] media) throws Exception {
        Map<Integer,Sink> out=new HashMap<>();
        try {
            ByteArrayInputStream stream=new ByteArrayInputStream(media);
            DefaultExtractorInput input=new DefaultExtractorInput(stream::read,0,media.length);
            check(e.sniff(input), "EBML sniff");
            input.resetPeekPosition();
            e.init(new ExtractorOutput() {
                @Override public TrackOutput track(int id,int type) { return out.computeIfAbsent(id,k->new Sink()); }
                @Override public void endTracks() {}
                @Override public void seekMap(SeekMap map) {}
            });
            PositionHolder pos=new PositionHolder();
            for(int i=0;i<10000;i++) {
                int result=e.read(input,pos);
                if (result==Extractor.RESULT_END_OF_INPUT) return out;
                check(result==Extractor.RESULT_CONTINUE,"unexpected test seek");
            }
            throw new AssertionError("extractor did not terminate");
        } finally { e.release(); }
    }
    private static RelayMatroskaExtractor relay() {
        return new RelayMatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED,
                RelayMatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA);
    }

    public static void main(String[] args) throws Exception {
        boundedInflater();
        for (int delay : new int[]{-300,0,500}) {
            byte[] media = mkv("S_TEXT/UTF8",-1,new byte[]{65},new byte[]{66});
            Extractor raw = relay();
            Extractor timed = RelayExtractorsFactory.withTiming(raw,100,delay);
            var sinks = parse(timed,media);
            check(sinks.get(1).lastTime == 10000L,"unchanged video time");
            check(sinks.get(2).lastTime == 10000L + delay*1000L,"shifted text time");
        }
        byte[] mp3 = {1,2,3};
        for (int delay : new int[]{-100,0,200}) {
            var sinks = parse(RelayExtractorsFactory.withTiming(relay(),delay,500),
                    mkv("A_MPEG/L3",-1,mp3,mp3));
            check(sinks.get(2).lastTime == 10000L + delay*1000L,"shifted audio time");
            check(Arrays.equals(mp3,sinks.get(2).samples.get(0)),"encoded bytes unchanged");
            check(sinks.get(1).lastTime == 10000L,"unchanged video time");
        }
        System.out.println("PASS audio and subtitle offsets preserve video timestamps and audio bytes");
        for (String tag : new String[]{"es-ES", "es-419", "pt-BR", "bad_tag"}) {
            byte[] legacy = str(0x22B59C,"spa"), modern = str(0x22B59D,tag);
            for (byte[] fields : new byte[][]{concat(legacy,modern),concat(modern,legacy)}) {
                languages = fields;
                Format format = parse(relay(),mkv("S_TEXT/UTF8",-1,new byte[]{65})).get(2).format;
                check((tag.equals("bad_tag") ? "es" : tag).equalsIgnoreCase(format.language),
                        tag + " became " + format.language);
            }
        }
        languages = new byte[0];
        System.out.println("PASS regional track tags, element ordering and malformed fallback");
        for (String url : new String[]{"https://localhost/a.mp4", "https://localhost/a.mkv",
                "https://localhost/media"}) {
            Uri uri = Uri.parse(url);
            Extractor[] stock = new DefaultExtractorsFactory().createExtractors(uri, Map.of());
            Extractor[] patched = new RelayExtractorsFactory().createExtractors(uri, Map.of());
            check(stock.length == patched.length, "extractor count");
            for (int i = 0; i < stock.length; i++) {
                Class<?> expected = stock[i] instanceof MatroskaExtractor
                        ? RelayMatroskaExtractor.class : stock[i].getClass();
                check(patched[i].getClass() == expected, "extractor order");
                stock[i].release();
                patched[i].release();
            }
        }
        System.out.println("PASS factory order for MP4, MKV and unnamed input");
        byte[] a={0x16,0,3,1,2,3}, b={(byte)0x80,0,0};
        byte[] original=mkv("S_HDMV/PGS",0,deflate(a),deflate(b));
        try {
            parse(new MatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED,
                    MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA),original);
            throw new AssertionError("stock extractor unexpectedly supports zlib");
        } catch (ParserException expected) {
            check(expected.getMessage().contains("ContentCompAlgo"),"stock failure reason");
        }
        var result=parse(relay(),original);
        check(MimeTypes.APPLICATION_PGS.equals(result.get(2).format.sampleMimeType),"PGS format");
        check(Arrays.equals(a,result.get(2).samples.get(0)) &&
                Arrays.equals(b,result.get(2).samples.get(1)),"PGS SimpleBlock and BlockGroup");
        check(result.get(1).samples.size()==2,"video unaffected");
        System.out.println("PASS stock rejection reproduced; patched PGS bytes and video preserved");
        result=parse(relay(),mkv("S_HDMV/PGS",-2,deflate(a)));
        check(Arrays.equals(a,result.get(2).samples.get(0)),"default zlib algorithm");
        result=parse(relay(),mkv("S_HDMV/PGS",-1,a,b));
        check(Arrays.equals(a,result.get(2).samples.get(0)),"plain PGS");
        result=parse(relay(),mkv("S_HDMV/PGS",3,a));
        check(Arrays.equals(concat(new byte[]{9},a),result.get(2).samples.get(0)),"header stripping");
        System.out.println("PASS default zlib, uncompressed PGS, existing header stripping");
        result=parse(relay(),mkv("S_HDMV/PGS",0,new byte[]{1,2,3},deflate(a),
                deflate(new byte[RelayZlibSubtitleInflater.MAX_INFLATED_SIZE+1]),deflate(b)));
        check(result.get(2).samples.size()==2 &&
                Arrays.equals(a,result.get(2).samples.get(0)) &&
                Arrays.equals(b,result.get(2).samples.get(1)) &&
                result.get(1).samples.size()==4,"bad samples skipped, subsequent video/subtitles continue");
        System.out.println("PASS invalid/oversized subtitle samples do not stop following blocks");
        byte[] za = deflate(a), zb = deflate(b), bad = {1, 2, 3};
        // Xiph-laced BlockGroup with good/bad/good samples. Offsets must ignore the bad sample.
        byte[] laced = elem(0xA1, new byte[]{(byte)0x82,0,0,2,2,
                        (byte)za.length,(byte)bad.length}, za,bad,zb);
        result=parse(relay(),mkvWithBlocks("S_HDMV/PGS",0,concat(u(0xE7,0),
                elem(0xA0,laced,u(0x9B,1000)),block(0xA3,1,1,new byte[]{4,5,6}))));
        check(result.get(2).samples.size()==2 &&
                Arrays.equals(a,result.get(2).samples.get(0)) &&
                Arrays.equals(b,result.get(2).samples.get(1)),"laced BlockGroup offsets");
        System.out.println("PASS laced BlockGroup offsets after discarded sample");
        byte[] caption="Hello".getBytes(StandardCharsets.UTF_8);
        result=parse(relay(),mkv("S_TEXT/UTF8",0,deflate(caption)));
        String subtitle=new String(result.get(2).samples.get(0),StandardCharsets.UTF_8);
        check(subtitle.contains("00:00:01,000") && subtitle.endsWith("Hello"),"SRT timing prefix");
        System.out.println("PASS zlib SRT with duration");
        try {
            parse(relay(),mkv("V_VP8",0,deflate(a)));
            throw new AssertionError("zlib video unexpectedly accepted");
        } catch (ParserException expected) {
            check(expected.getMessage().contains("only supported for subtitle"),"video rejection");
        }
        System.out.println("PASS zlib video remains unsupported");
    }
}
