package relay.core

import java.io.IOException
import java.security.MessageDigest
import kotlin.random.Random

fun main() {
    var passed = 0
    fun test(name: String, fn: () -> Unit) { fn(); passed++; println("PASS $name") }
    fun fails(fn: () -> Unit) { check(runCatching(fn).isFailure) }
    val rng = Random(31)
    val original = rng.nextBytes(1_000_019)
    val chunks = original.asList().chunked(251_003).map { it.toByteArray() }
    val ranges = chunks.mapIndexed { i, bytes -> Piece(i, bytes.size.toLong() + 16, 8, bytes.size.toLong()) }
    val reader = object : RangeReader {
        override fun read(piece: Piece, position: Long, target: ByteArray, offset: Int, length: Int): Int {
            val start = (position - 8).toInt(); chunks[piece.fileId].copyInto(target, offset, start, start + length); return length
        }
    }
    val virtual = VirtualMedia(PieceMap(ranges), reader)
    test("sequential SHA-256, trimmed physical headers/trailers") {
        val sha = MessageDigest.getInstance("SHA-256"); val b = ByteArray(65536); var pos = 0L
        while (true) { val n = virtual.readAt(pos, b, 0, b.size); if (n == -1) break; sha.update(b, 0, n); pos += n }
        check(sha.digest().contentEquals(MessageDigest.getInstance("SHA-256").digest(original))); check(pos == original.size.toLong())
    }
    test("2000 random seeks, including partial reads and output offsets") {
        repeat(2000) {
            val pos = rng.nextInt(original.size); val count = rng.nextInt(1, 8192); val b = ByteArray(count + 7)
            val n = virtual.readAt(pos.toLong(), b, 7, count)
            check(n > 0 && b.copyOfRange(7, 7 + n).contentEquals(original.copyOfRange(pos, pos + n)))
        }
    }
    test("exact boundary, EOF, empty read") { val m = virtual.map; check(m.locate(251003).index == 1); check(virtual.readAt(virtual.size, ByteArray(1), 0, 1) == -1); check(virtual.readAt(virtual.size, ByteArray(0), 0, 0) == 0) }
    test("64-bit offsets beyond 4 GiB, no large allocations") {
        val n = 4_294_967_296L; val m = PieceMap(listOf(Piece(1,n),Piece(2,n),Piece(3,n)))
        check(m.locate(n+123).physicalOffset == 123L); check(m.locate(n*2).index == 2); check(m.size == 12_884_901_888L)
    }
    test("actual sparse file read above 4 GiB") {
        val tmp = java.io.File.createTempFile("relay-offset", ".bin")
        try {
            java.io.RandomAccessFile(tmp,"rw").use { file ->
                val physical = 4_294_967_296L + 17
                val marker = byteArrayOf(11,22,33,44)
                file.seek(physical); file.write(marker)
                val m = PieceMap(listOf(Piece(1,file.length(),physical,marker.size.toLong())))
                VirtualMedia(m,object: RangeReader {
                    override fun read(piece:Piece,position:Long,target:ByteArray,offset:Int,length:Int):Int {
                        file.seek(position); return file.read(target,offset,length)
                    }
                }).use { v -> val result = ByteArray(4); check(v.readAt(0,result,0,4)==4 && result.contentEquals(marker)) }
            }
        } finally { tmp.delete() }
    }
    test("invalid ranges and overflow rejected") { fails { Piece(1, 2, 1, 2) }; fails { PieceMap(listOf(Piece(1,Long.MAX_VALUE),Piece(2,1))) }; fails { virtual.readAt(-1, ByteArray(1), 0, 1) }; fails { virtual.readAt(0, ByteArray(1), 1, 1) } }
    test("raw grouping sorts parts; separate scopes") {
        fun f(id: Int, name: String, scope: String = "a") = RemoteFile(id,name,100,scope)
        val g = Catalog.group(listOf(f(2,"Film.mkv.002"),f(1,"Film.mkv.001"),f(3,"Film.mkv.001","b"),f(4,"Other.mp4"),f(5,"test.rar.001")))
        check(g.size == 4); check(g.any { it.archive == ArchiveKind.RAR_BINARY }); check(g.any { it.files.map { p -> p.id } == listOf(1,2) && it.issue == null }); check(g.any { it.issue != null }); check(g.any { it.name == "Other.mp4" })
    }
    test("missing and duplicate parts rejected") {
        fun f(id: Int,n: String) = RemoteFile(id,"Movie.mkv.$n",1,"a")
        check(Catalog.group(listOf(f(1,"001"),f(3,"003"))).single().issue != null)
        check(Catalog.group(listOf(f(1,"001"),f(2,"001"),f(3,"002"))).single().issue != null)
    }
    test("premature physical EOF is error, not virtual EOF") {
        val v = VirtualMedia(PieceMap(listOf(Piece(1,10))),object:RangeReader { override fun read(piece:Piece,position:Long,target:ByteArray,offset:Int,length:Int) = -1 })
        fails { v.readAt(0,ByteArray(1),0,1) }
    }
    test("closed stream rejects reads") { virtual.close(); fails { virtual.readAt(0,ByteArray(1),0,1) } }
    test("RX rate, session average, reset and unavailable counters") {
        val r = ReceiveRate(); check(r.sample(100, 1000).currentMbps == null)
        check(r.sample(1000100, 2000).currentMbps == 8.0)
        val s = r.sample(1000100, 3000); check(s.currentMbps == 0.0 && s.averageMbps == 4.0)
        check(r.sample(0, 4000).currentMbps == null); check(r.sample(-1, 5000).averageMbps == null)
    }
    test("rebuffer metrics exclude startup, seeks and paused buffering") {
        val r = RebufferStats()
        r.update(0, false, true, false, true); check(r.count == 0)
        r.update(1000, true, false, true, true)
        r.update(2000, false, true, false, true); check(r.count == 1 && r.totalMs(2500) == 500L)
        r.update(3000, true, false, true, true); check(r.totalMs(3500) == 1000L)
        r.seek(4000); r.update(4100, false, true, false, true); r.update(5000, true, false, true, true)
        r.update(6000, false, true, false, false); check(r.count == 1 && r.totalMs(7000) == 1000L)
        r.update(7000, false, true, false, true); r.update(8000, false, true, false, false)
        check(r.count == 2 && r.totalMs(9000) == 2000L)
    }
    test("portable history identity ignores TDLib file IDs and preserves part order") {
        val k = historyKey(-1001,listOf(100L,200L),listOf(4000L,2000L))
        check(k != null && k.length == 64)
        check(k == historyKey(-1001,listOf(100L,200L),listOf(4000L,2000L)))
        check(k != historyKey(-1001,listOf(200L,100L),listOf(2000L,4000L)))
        check(k != historyKey(-1002,listOf(100L,200L),listOf(4000L,2000L)))
        check(historyKey(-1001,listOf(0L),listOf(100L)) == null)
    }
    test("history merges independent files, rewinds and completion") {
        val a = HistoryRecord("a","A",90000,120000,1000,"device-a",false)
        val b = a.copy(position=20000,updated=2000,device="device-b")
        val c = a.copy(key="b",name="B")
        val ended = b.copy(position=0,updated=3000,completed=true)
        check(mergeHistory(listOf(a,c),listOf(b)).toSet() == setOf(b,c))
        check(mergeHistory(listOf(b),listOf(ended)).single() == ended)
        check(mergeHistory(listOf(ended),listOf(b)) == mergeHistory(listOf(b),listOf(ended)))
        check(mergeHistory(listOf(a,c),listOf(b),limit=1).single() == b)
    }
    test("history merge has deterministic conflict resolution") {
        val a = HistoryRecord("a","A",1,100,1000,"a",false)
        val b = a.copy(device="b",position=0)
        check(mergeHistory(listOf(a),listOf(b)) == mergeHistory(listOf(b),listOf(a)))
        check(mergeHistory(listOf(a,b)).single() == b)
        check(mergeHistory(listOf(a,a)).single() == a)
    }
    test("display progress handles unplayed, unknown duration, completion and rewinds") {
        val r = HistoryRecord("a","A",45,100,1000,"a",false)
        check(progressPercent(null) == 0)
        check(progressPercent(r) == 45)
        check(progressPercent(r.copy(position=5)) == 5)
        check(progressPercent(r.copy(duration=0)) == null)
        check(progressPercent(r.copy(position=0,duration=0,completed=true)) == 100)
        check(progressPercent(r.copy(position=110)) == 100)
        check(progressPercent(r.copy(position=-1)) == 0)
        check(progressPercent(r.copy(position=Long.MAX_VALUE-1,duration=Long.MAX_VALUE)) == 99)
    }
    test("clock projects remaining wall time at normal and variable speeds") {
        check(remainingPlaybackMs(7200000,2700000,1f) == 4500000L)
        check(remainingPlaybackMs(7200000,2700000,1.5f) == 3000000L)
        check(remainingPlaybackMs(1000,999,2f) == 1L)
        check(remainingPlaybackMs(1000,2000,1f) == 0L)
        check(remainingPlaybackMs(1000,-100,1f) == 1000L)
        check(remainingPlaybackMs(-9223372036854775807L,0,1f) == null)
        check(remainingPlaybackMs(1000,0,0f) == null)
        check(remainingPlaybackMs(1000,0,Float.NaN) == null)
    }
    test("clock end time crosses midnight and rejects overflow or unknown duration") {
        val now = java.time.Instant.parse("2026-12-16T23:45:00Z").toEpochMilli()
        check(projectedEndMs(now,1800000) == java.time.Instant.parse("2026-12-17T00:15:00Z").toEpochMilli())
        check(projectedEndMs(now,null) == null)
        check(projectedEndMs(Long.MAX_VALUE,1) == null)
    }
    test("buffer policy protects low-RAM and small-memory devices") {
        val gib = 1024L * 1024 * 1024
        val low = BufferPolicy.forDevice(false,gib)
        check(low.targetBytes == 24*1024*1024 && low.minMs == 6000 && low.maxMs == 30000)
        check(low.startMs == 1000 && low.rebufferMs == 3000)
        check(BufferPolicy.forDevice(false,2*gib) == low)
        check(BufferPolicy.forDevice(true,8*gib) == low)
        check(BufferPolicy.forDevice(false,0) == low)
        check(BufferPolicy.forDevice(false,4*gib).targetBytes == 48*1024*1024)
    }
    test("PiP ten-second seeks clamp to media boundaries and avoid overflow") {
        check(pipSeekPosition(25000,60000,false) == 15000L)
        check(pipSeekPosition(25000,60000,true) == 35000L)
        check(pipSeekPosition(3000,60000,false) == 0L)
        check(pipSeekPosition(58000,60000,true) == 60000L)
        check(pipSeekPosition(25000,-9223372036854775807L,true) == 35000L)
        check(pipSeekPosition(Long.MAX_VALUE-1,Long.MAX_VALUE,true) == Long.MAX_VALUE)
        check(pipSeekPosition(-1,60000,false) == 0L)
    }
    test("touch zones and direction protect taps, center and horizontal gestures") {
        check(TouchPolicy.side(100f,900f) == TouchSide.BRIGHTNESS)
        check(TouchPolicy.side(800f,900f) == TouchSide.VOLUME)
        check(TouchPolicy.side(450f,900f) == null)
        check(TouchPolicy.side(-1f,900f) == null && TouchPolicy.side(0f,0f) == null)
        check(TouchPolicy.direction(3f,4f,10f) == DragDirection.UNDECIDED)
        check(TouchPolicy.direction(22f,4f,10f) == DragDirection.REJECTED)
        check(TouchPolicy.direction(5f,-20f,10f) == DragDirection.VERTICAL)
        check(TouchPolicy.direction(5f,20f,10f) == DragDirection.VERTICAL)
    }
    test("touch brightness restores system and volume clamps to available steps") {
        check(TouchPolicy.brightness(-.2f) == -1f)
        check(TouchPolicy.brightness(0f) == -1f)
        check(TouchPolicy.brightness(.01f) == .03f)
        check(TouchPolicy.brightness(1.2f) == 1f)
        check(TouchPolicy.volume(.5f,0,15) == 8)
        check(TouchPolicy.volume(-.3f,1,15) == 1)
        check(TouchPolicy.volume(1.3f,1,15) == 15)
        check(TouchPolicy.volume(.3f,2,2) == 2)
        check(TouchPolicy.change(.5f,50f,100f) > 1f)
        check(TouchPolicy.change(.5f,-50f,100f) < 0f)
    }
    test("cache threshold adapts to free disk and avoids recycling available or completed files") {
        val m = StreamCachePolicy.MIB
        check(StreamCachePolicy.limit(511*m) == 64*m)
        check(StreamCachePolicy.limit(512*m) == 128*m)
        check(StreamCachePolicy.limit(2048*m) == 256*m)
        check(StreamCachePolicy.shouldRecycle(64*m,100*m,false,0,10000))
        check(!StreamCachePolicy.shouldRecycle(64*m-1,100*m,false,0,10000))
        check(!StreamCachePolicy.shouldRecycle(256*m,4096*m,true,0,10000))
        check(!StreamCachePolicy.shouldRecycle(256*m,4096*m,false,1,10000))
        check(!StreamCachePolicy.shouldRecycle(256*m,4096*m,false,0,9999))
    }
    test("balanced cache avoids active-file eviction unless free space is critical; legacy retains v0.1.14 thresholds") {
        val m = StreamCachePolicy.MIB
        check(!StreamCachePolicy.shouldRecycle(1024*m,4096*m,false,0,10000))
        check(!StreamCachePolicy.shouldRecycle(256*m,512*m,false,0,10000))
        check(StreamCachePolicy.shouldRecycle(64*m,511*m,false,0,10000))
        check(StreamCachePolicy.shouldRecycle(256*m,4096*m,false,0,10000,true))
        check(StreamCachePolicy.shouldRecycle(128*m,512*m,false,0,10000,true))
        check(!StreamCachePolicy.shouldRecycle(256*m,4096*m,true,0,10000,true))
        check(!StreamCachePolicy.shouldRecycle(256*m,4096*m,false,1,10000,true))
    }
    test("manual catalog defaults to all chats visible; hiding uses 64-bit IDs, not names") {
        data class Chat(val id: Long, val title: String)
        val a = Chat(-1001234567890L,"Same name")
        val b = Chat(-1001234567891L,"Same name")
        val initial = ChatCatalogPolicy.Selection()
        check(initial.visible(a.id) && initial.visible(b.id))
        val hidden = initial.withHidden(setOf(a.id))
        check(!hidden.visible(a.copy(title="Renamed").id) && hidden.visible(b.id))
        check(hidden.withHidden(emptySet()).visible(a.id))
    }
    test("manual pins preserve order and hiding unpins; restoring does not silently pin") {
        val initial = ChatCatalogPolicy.Selection(setOf(4L,2L))
        check(ChatCatalogPolicy.ordered(listOf(1L,2L,3L,4L),{it},initial.pins) == listOf(2L,4L,1L,3L))
        val hidden = initial.withHidden(setOf(2L,9L))
        check(hidden.pins == setOf(4L) && !hidden.visible(2L) && !hidden.visible(9L))
        val restored = hidden.withHidden(setOf(9L))
        check(restored.visible(2L) && 2L !in restored.pins && !restored.visible(9L))
        val pinned = hidden.withPins(setOf(2L,4L))
        check(pinned.visible(2L) && pinned.pins == setOf(2L,4L) && !pinned.visible(9L))
    }
    test("double tap only seeks on a second nearby same-side tap; rapid repeats keep seeking") {
        val taps = SeekTapSequence(300,100f,500)
        val back = TouchSide.BRIGHTNESS
        check(taps.tap(back,100,150,20f,50f) == SeekTapSequence.Result.WAIT)
        check(taps.tap(back,300,340,24f,49f) == SeekTapSequence.Result.SEEK)
        check(taps.tap(back,450,480,26f,50f) == SeekTapSequence.Result.SEEK)
        check(taps.tap(back,900,930,26f,50f) == SeekTapSequence.Result.WAIT)
        check(taps.tap(back,1230,1250,26f,50f) == SeekTapSequence.Result.SEEK)
    }
    test("seek tap sequence rejects cross-side, distant, long and cancelled taps") {
        val taps = SeekTapSequence(300,100f,500)
        val back = TouchSide.BRIGHTNESS; val forward = TouchSide.VOLUME
        check(taps.tap(back,100,120,0f,0f) == SeekTapSequence.Result.WAIT)
        check(taps.tap(forward,140,160,1f,1f) == SeekTapSequence.Result.WAIT)
        check(taps.tap(forward,180,200,101f,101f) == SeekTapSequence.Result.WAIT)
        check(taps.tap(forward,220,750,101f,101f) == SeekTapSequence.Result.IGNORE)
        check(taps.tap(forward,800,820,101f,101f) == SeekTapSequence.Result.WAIT)
        taps.reset() // cancelled pointer/vertical drag, controller shown, rotation or PiP
        check(taps.tap(forward,840,850,101f,101f) == SeekTapSequence.Result.WAIT)
        check(taps.tap(forward,870,860,101f,101f) == SeekTapSequence.Result.IGNORE)
        check(taps.tap(forward,900,920,Float.NaN,101f) == SeekTapSequence.Result.IGNORE)
    }
    test("session envelope authenticates the unchanged database key and generates fresh IVs") {
        val wrapping = javax.crypto.spec.SecretKeySpec(ByteArray(32) { (it+1).toByte() },"AES")
        val originalKey = ByteArray(32) { (it*3).toByte() }
        val first = SessionEnvelope.seal(wrapping,originalKey,"database")
        val second = SessionEnvelope.seal(wrapping,originalKey,"database")
        check(first.size == 60 && !first.contentEquals(second))
        check(SessionEnvelope.open(wrapping,first,"database").contentEquals(originalKey))
        check(SessionEnvelope.open(wrapping,second,"database").contentEquals(originalKey))
    }
    test("session envelope rejects tampering, wrong key, wrong purpose and malformed data") {
        val wrapping = javax.crypto.spec.SecretKeySpec(ByteArray(32) { 1 },"AES")
        val other = javax.crypto.spec.SecretKeySpec(ByteArray(32) { 2 },"AES")
        val envelope = SessionEnvelope.seal(wrapping,ByteArray(32) { 3 },"database")
        val corrupted = envelope.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        fails { SessionEnvelope.open(wrapping,corrupted,"database") }
        fails { SessionEnvelope.open(other,envelope,"database") }
        fails { SessionEnvelope.open(wrapping,envelope,"api") }
        fails { SessionEnvelope.open(wrapping,ByteArray(10),"database") }
    }
    test("session migration never rotates an existing database or lost wrapping key") {
        val p = SessionKeyPolicy
        val a = SessionKeyPolicy.Action.UNWRAP
        check(p.databaseAction(true,true,true) == a)
        check(p.databaseAction(true,false,true) == a)
        check(p.databaseAction(false,true,true) == SessionKeyPolicy.Action.MIGRATE)
        check(p.databaseAction(false,false,true) == SessionKeyPolicy.Action.RECOVERY_REQUIRED)
        check(p.databaseAction(false,false,false) == SessionKeyPolicy.Action.GENERATE)
        check(!p.mayCreateWrappingKey(true) && p.mayCreateWrappingKey(false))
    }
    test("startup probe records range ACK, first data and freezes I/O at first frame") {
        val p = StartupProbe(1000)
        p.opened(1010); p.queried(4); p.requested(1, 0, 1020); p.acknowledged(1, 1027)
        p.read(65536, 1, 1120); p.read(4096, 1, 1130)
        val before = p.finish()
        check(!p.collecting && before.firstOpenMs == 10L && before.firstByteMs == 120L)
        check(before.bytesRead == 69632L && before.getFileCount == 1 && before.getFileMs == 4L)
        check(before.ranges.single() == StartupProbe.Range(1, 0, 20, 27, 120))
        p.opened(1200); p.queried(99); p.requested(2, 8192, 1210)
        p.acknowledged(1, 1220); p.read(1024, 1, 1230)
        check(p.snapshot() == before && p.finish() == before)
    }
    test("startup probe distinguishes cached reads and captures new opens without fictitious ranges") {
        val p = StartupProbe(500)
        p.opened(515); p.read(2048, null, 525); p.opened(550); p.read(1024, null, 560)
        val s = p.snapshot()
        check(s.firstOpenMs == 15L && s.firstByteMs == 25L && s.opens == 2 && s.bytesRead == 3072L)
        check(s.rangeCount == 0 && s.ranges.isEmpty() && s.getFileCount == 0)
    }
    test("startup probe caps retained range details and leaves unavailable timings unset") {
        val p = StartupProbe(100)
        repeat(10) { i -> p.requested(i + 1, i.toLong() * 4096, 101L + i) }
        p.acknowledged(1, 120); p.read(0, 2, 125); p.read(123, 10, 130)
        val s = p.finish()
        check(s.rangeCount == 10 && s.ranges.size == 4 && s.ranges.last().id == 4)
        check(s.ranges.first().ackMs == 20L && s.ranges.first().firstDataMs == null)
        check(s.firstOpenMs == null && s.firstByteMs == 30L && s.bytesRead == 123L)
        check(s.ranges[1].ackMs == null && s.ranges[1].firstDataMs == null)
    }
    test("history locators validate chat, order, sizes and live multipart grouping") {
        val ids = listOf(10L,20L)
        val sizes = listOf(4_000L,2_000L)
        val source = HistorySource(-1001,ids,sizes)
        val k = historyKey(-1001,ids,sizes) ?: error("key")
        check(source.matches(k))
        check(!source.copy(chatId = -1002).matches(k))
        check(!source.copy(messageIds = ids.reversed()).matches(k))
        check(!source.copy(sizes = listOf(4_001L,2_000L)).matches(k))
        val files = listOf(RemoteFile(91,"Film.mkv.001",4000,"-1001:history",10L),
            RemoteFile(82,"Film.mkv.002",2000,"-1001:history",20L))
        check(source.resolve(k,files)?.files == files)
        check(source.resolve(k,files.map { it.copy(id = it.id + 100) }) != null)
        check(source.resolve(k,files.reversed()) == null)
        check(source.resolve(k,listOf(files[0],files[1].copy(name = "Film.mkv.003"))) == null)
        check(source.resolve(k,listOf(files[0],files[1].copy(size = 2001))) == null)
        check(source.resolve(k,listOf(files[0],files[1].copy(scope = "other"))) == null)
        check(source.resolve(k,files.dropLast(1)) == null)
        check(!source.copy(messageIds = listOf(10L,10L)).matches(historyKey(-1001,listOf(10L,10L),sizes)!!))
        val manyIds = (1L..65L).toList(); val manySizes = List(65) { 1L }
        check(!HistorySource(-1001,manyIds,manySizes).matches(historyKey(-1001,manyIds,manySizes)!!))
    }
    test("reset markers win against old snapshots, suppress legacy resume and allow later replay") {
        val source = HistorySource(-1001,listOf(1L),listOf(10L))
        val key = historyKey(source.chatId,source.messageIds,source.sizes)!!
        val old = HistoryRecord(key,"Movie",4000,8000,1000,"a",false,source)
        val reset = old.copy(position=0,duration=0,updated=2000,device="b",deleted=true,source=null)
        val merged = mergeHistory(listOf(old),listOf(reset))
        check(merged.single() == reset)
        check(mergeHistory(merged,listOf(old)).single() == reset)
        check(visibleHistory(merged).isEmpty() && historyPosition(merged.single()) == 0L)
        check(historyPosition(null) == null)
        val new = old.copy(updated=3000,position=100)
        check(visibleHistory(mergeHistory(merged,listOf(new))) == listOf(new))
        val tie = old.copy(updated=2000,device="z")
        check(mergeHistory(listOf(tie,reset)).single() == reset)
        check(nextHistoryTimestamp(900,2000) == 2001L)
        check(nextHistoryTimestamp(3000,2000) == 3000L)
    }
    test("legacy progress updates retain verified locators; invalid locators do not merge") {
        val source = HistorySource(-1001,listOf(1L),listOf(10L))
        val key = historyKey(source.chatId,source.messageIds,source.sizes)!!
        val a = HistoryRecord(key,"Movie",4000,8000,1000,"a",false,source)
        val b = a.copy(position=1000,updated=2000,source=null,device="b")
        check(mergeHistory(listOf(a),listOf(b)).single() == b.copy(source=source))
        check(mergeHistory(listOf(b),listOf(a)) == mergeHistory(listOf(a),listOf(b)))
        check(mergeHistory(listOf(b.copy(source=source.copy(chatId=-1002)))).single() == b)
    }
    test("fold geometry supports vertical, tabletop and seamless hinges without unsafe small panes") {
        check(FoldSplit.from(true,1200,900,590,0,610,900) == FoldSplit(true,590,20,590))
        check(FoldSplit.from(false,900,1300,0,640,900,660) == FoldSplit(false,640,20,640))
        val zero = FoldSplit.from(true,1000,800,500,0,500,800)!!
        check(zero.gap == 0 && zero.fits(240))
        check(FoldSplit.from(true,1000,800,100,0,110,800)?.fits(240) == false)
        check(FoldSplit.from(true,1000,800,0,0,10,800) == null)
        check(FoldSplit.from(true,1000,800,500,30,520,800) == null)
        check(FoldSplit.from(false,1000,800,0,0,1000,10) == null)
    }
    test("playback error report omits private exception messages and bounds cause chains") {
        val cause = java.io.IOException("private URL or name").apply {
            stackTrace = arrayOf(StackTraceElement("relay.app.Reader","read", "Reader.kt",17))
        }
        val error = IllegalStateException("private token",cause)
        val report = playbackErrorReport("ERROR_CODE_IO_UNSPECIFIED",error)
        check("ERROR_CODE_IO_UNSPECIFIED" in report && "IOException" in report && "Reader.read:17" in report)
        check("private" !in report && report.length <= 800)
    }
    archiveChecks { name,fn -> test(name,fn) }
    test("Spanish label hints respect regional metadata and ambiguity") {
        check(TrackPolicy.language("es","Español España") == "es-es")
        check(TrackPolicy.language("spa","Latino AC3") == "es-419")
        check(TrackPolicy.language("es-ES","Latino") == "es-es")
        check(TrackPolicy.language("es","Castellano Latino") == "es")
        check(TrackPolicy.language("es","Platinum") == "es")
    }
    test("Regional track policy handles reordering, missing tracks and roles") {
        val es = TrackPolicy.Track("es-es","full","aac",2,"")
        val mx = es.copy(tag="es-mx")
        val plain = es.copy(tag="es")
        check(TrackPolicy.choose(es,listOf(mx,plain,es),0) == 2)
        check(TrackPolicy.choose(es,listOf(mx,plain),0) == 1)
        check(TrackPolicy.choose(es,listOf(mx,es.copy(role="forced"))) == null)
        check(TrackPolicy.choose(es.copy(tag="es-419"),listOf(es,mx)) == 1)
        check(TrackPolicy.choose(es,listOf(es,es),1) == 1)
    }
    test("natural numbering and padding") {
        val expected = listOf("E1","e2","E02","E10","E999999999999999999999")
        check(expected.reversed().sortedWith(NaturalOrder) == expected)
    }
    test("bounded TV handoff validates all message IDs and sizes") {
        val full = HistorySource(-999L,(1L..64L).toList(),List(64) { 12345678901L })
        check(MediaHandoff.decode(MediaHandoff.encode(full)) == full)
        for(bad in listOf("0:1.2","1:0.2","1:1.2,1.3","1:1.-1","1:1.2/","1:1.2:1.3","x".repeat(2000)))
            check(MediaHandoff.decode(bad) == null)
    }
    println("$passed checks passed")
}
