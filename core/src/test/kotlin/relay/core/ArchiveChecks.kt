package relay.core

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

private fun bytes(vararg n: Int) = ByteArray(n.size) { n[it].toByte() }
private fun le(n: Long,size: Int) = ByteArray(size) { (n ushr (8*it)).toByte() }
private fun vint(n: Long): ByteArray {
    var v = n; val result = ByteArrayOutputStream()
    do { val b = (v and 127).toInt(); v = v ushr 7; result.write(b or if(v != 0L) 128 else 0) } while(v != 0L)
    return result.toByteArray()
}
private fun rar5Frame(header: ByteArray,payload: ByteArray = byteArrayOf()): ByteArray {
    val h = vint(header.size.toLong())+header
    return le(crc32(h),4)+h+payload
}
private fun rar5Volume(payload: ByteArray,total: Int,index: Int,more: Boolean,method: Int = 0): ByteArray {
    val name = "Episode.mp4".toByteArray()
    val signature = bytes(0x52,0x61,0x72,0x21,0x1a,7,1,0)
    val main = rar5Frame(bytes(1,0,if(index == 0) 1 else 3)+if(index == 0) byteArrayOf() else vint(index.toLong()))
    val flags = 2 or (if(index != 0) 8 else 0) or (if(more) 16 else 0)
    val file = rar5Frame(bytes(2,flags)+vint(payload.size.toLong())+bytes(0)+vint(total.toLong())+
        bytes(0)+vint(method.toLong() shl 7)+bytes(1)+vint(name.size.toLong())+name,payload)
    return signature+main+file+rar5Frame(bytes(5,0,if(more) 1 else 0))
}
private fun rar4Frame(type:Int,flags:Int,body:ByteArray,payload:ByteArray=byteArrayOf()):ByteArray {
    val h=bytes(type)+le(flags.toLong(),2)+le((7+body.size).toLong(),2)+body
    return le(crc32(h) and 65535,2)+h+payload
}
private fun rar4Volume(payload:ByteArray,total:Int,index:Int,more:Boolean,method:Int=0x30):ByteArray {
    val name="Episode.mp4".toByteArray()
    val main=rar4Frame(0x73,1 or if(index==0) 0x100 else 0,ByteArray(6))
    val flags=0x8000 or (if(index != 0) 1 else 0) or (if(more) 2 else 0)
    val file=rar4Frame(0x74,flags,le(payload.size.toLong(),4)+le(total.toLong(),4)+bytes(3)+le(0,4)+le(0,4)+
        bytes(20,method)+le(name.size.toLong(),2)+le(0x81a4,4)+name,payload)
    return bytes(0x52,0x61,0x72,0x21,0x1a,7,0)+main+file+rar4Frame(0x7b,if(more) 1 else 0,byteArrayOf())
}
private fun zip(payload:ByteArray,stored:Boolean=true,second:Boolean=false):ByteArray {
    val out=ByteArrayOutputStream()
    ZipOutputStream(out).use { z ->
        for(name in if(second) listOf("Episode.mp4","Another.mkv") else listOf("Episode.mp4","info.txt")) {
            val p=if(name.endsWith(".txt")) bytes(1,2,3) else payload
            val e=ZipEntry(name)
            if(stored) {e.method=ZipEntry.STORED;e.size=p.size.toLong();e.compressedSize=e.size;e.crc=crc32(p)}
            z.putNextEntry(e);z.write(p);z.closeEntry()
        }
    }
    return out.toByteArray()
}
private fun tar(payload:ByteArray):ByteArray {
    val h=ByteArray(512)
    "Episode.mp4".toByteArray().copyInto(h)
    "%011o".format(payload.size).toByteArray().copyInto(h,124)
    h[156]='0'.code.toByte()
    "ustar".toByteArray().copyInto(h,257)
    repeat(8){h[148+it]=32}
    "%06o".format(h.sumOf { it.toInt() and 255 }).toByteArray().copyInto(h,148)
    h[154]=0
    return h+payload+ByteArray((512-payload.size%512)%512+1024)
}
private fun seven(payload:ByteArray,method:Int=0):ByteArray {
    // one Copy folder, one input and output stream, one file, plain header
    require(payload.size in 1..127)
    val name="Episode.mp4\u0000".toByteArray(Charsets.UTF_16LE)
    val h=bytes(1,4,6,0,1,9,payload.size,0,7,0x0b,1,0,1,1,method,0x0c,payload.size,0,0,
        5,1,0x11,name.size+1,0)+name+bytes(0,0)
    val start=le(payload.size.toLong(),8)+le(h.size.toLong(),8)+le(crc32(h),4)
    return bytes(0x37,0x7a,0xbc,0xaf,0x27,0x1c,0,4)+le(crc32(start),4)+start+payload+h
}
private fun splitAt(b:ByteArray,vararg offsets:Int):List<ByteArray> =
    (listOf(0)+offsets.toList()+listOf(b.size)).zipWithNext().map { (a,z)->b.copyOfRange(a,z) }
private fun verifyArchive(kind:ArchiveKind,parts:List<ByteArray>,expected:ByteArray) {
    var bytesRead=0
    val r=object:RangeReader {
        override fun read(piece:Piece,position:Long,target:ByteArray,offset:Int,length:Int):Int {
            val b=parts[piece.fileId];val n=minOf(length,37,b.size-position.toInt())
            if(n<=0)return -1
            b.copyInto(target,offset,position.toInt(),position.toInt()+n);bytesRead+=n;return n
        }
    }
    val physical=PieceMap(parts.mapIndexed { i,b->Piece(i,b.size.toLong()) })
    val resolved=StoredArchives.resolve(kind,physical,r)
    check(resolved.name.endsWith(".mp4") && resolved.map.size==expected.size.toLong())
    val v=VirtualMedia(resolved.map,r)
    val rng=Random(76)
    repeat(100) {
        val at=rng.nextInt(expected.size);val b=ByteArray(minOf(70,expected.size-at));val n=v.readAt(at.toLong(),b,0,b.size)
        check(b.copyOf(n).contentEquals(expected.copyOfRange(at,at+n)))
    }
    val full=ByteArray(expected.size);var p=0
    while(p<full.size) p+=v.readAt(p.toLong(),full,p,full.size-p)
    check(full.contentEquals(expected))
}
fun archiveChecks(test:(String,()->Unit)->Unit) {
    val payload=Random(42).nextBytes(107)
    val first=payload.copyOfRange(0,45);val second=payload.copyOfRange(45,payload.size)
    fun rejected(fn:()->Unit) { check(runCatching(fn).exceptionOrNull() is ArchiveException) }
    test("RAR5 Store: native two-volume continuation and random seeks") {
        verifyArchive(ArchiveKind.RAR,listOf(rar5Volume(first,payload.size,0,true),rar5Volume(second,payload.size,1,false)),payload)
    }
    test("RAR4 Store: native two-volume continuation and random seeks") {
        verifyArchive(ArchiveKind.RAR,listOf(rar4Volume(first,payload.size,0,true),rar4Volume(second,payload.size,1,false)),payload)
    }
    test("RAR5 binary archive splits and RAR4 single archive") {
        verifyArchive(ArchiveKind.RAR_BINARY,splitAt(rar5Volume(payload,payload.size,0,false),40,85),payload)
        verifyArchive(ArchiveKind.RAR,listOf(rar4Volume(payload,payload.size,0,false)),payload)
    }
    test("RAR missing volume, compressed method and corrupt header rejected") {
        rejected { verifyArchive(ArchiveKind.RAR,listOf(rar5Volume(first,payload.size,0,true)),payload) }
        rejected { verifyArchive(ArchiveKind.RAR,listOf(rar5Volume(payload,payload.size,0,false,3)),payload) }
        rejected { verifyArchive(ArchiveKind.RAR,listOf(rar4Volume(payload,payload.size,0,false,0x33)),payload) }
        rejected { verifyArchive(ArchiveKind.RAR,listOf(rar5Volume(payload,payload.size,0,false).apply { this[10]=0 }),payload) }
    }
    test("ZIP Store: local/central headers, sidecar and binary splits") {
        val z=zip(payload);verifyArchive(ArchiveKind.ZIP,splitAt(z,50,100),payload)
    }
    test("ZIP64 central directory and stored media offsets beyond 4 GiB") {
        val n=0x100000000L+123
        val name="Episode.mp4".toByteArray()
        val localExtra=le(1,2)+le(16,2)+le(n,8)+le(n,8)
        val local=le(0x04034b50,4)+le(45,2)+le(0,2)+le(0,2)+le(0,4)+le(0,4)+
            le(0xffffffffL,4)+le(0xffffffffL,4)+le(name.size.toLong(),2)+le(localExtra.size.toLong(),2)+name+localExtra
        val centralExtra=le(1,2)+le(16,2)+le(n,8)+le(n,8)
        val central=le(0x02014b50,4)+le(45,2)+le(45,2)+le(0,2)+le(0,2)+le(0,4)+le(0,4)+
            le(0xffffffffL,4)+le(0xffffffffL,4)+le(name.size.toLong(),2)+le(centralExtra.size.toLong(),2)+
            le(0,2)+le(0,2)+le(0,2)+le(0,4)+le(0,4)+name+centralExtra
        val cdOffset=local.size+n
        val zip64Offset=cdOffset+central.size
        val zip64=le(0x06064b50,4)+le(44,8)+le(45,2)+le(45,2)+le(0,4)+le(0,4)+
            le(1,8)+le(1,8)+le(central.size.toLong(),8)+le(cdOffset,8)
        val locator=le(0x07064b50,4)+le(0,4)+le(zip64Offset,8)+le(1,4)
        val end=le(0x06054b50,4)+le(0,2)+le(0,2)+le(1,2)+le(1,2)+le(central.size.toLong(),4)+le(0xffffffffL,4)+le(0,2)
        val tail=central+zip64+locator+end
        val total=cdOffset+tail.size
        val boundary=0x100000000L
        val r=object:RangeReader {
            override fun read(piece:Piece,position:Long,target:ByteArray,offset:Int,length:Int):Int {
                val at=position+if(piece.fileId==2) boundary else 0
                repeat(length) { i ->
                    val x=at+i
                    target[offset+i]=when {
                        x<local.size->local[x.toInt()]
                        x>=cdOffset->tail[(x-cdOffset).toInt()]
                        else->(x-local.size).toByte()
                    }
                }
                return length
            }
        }
        val mapped=StoredArchives.resolve(ArchiveKind.ZIP,PieceMap(listOf(Piece(1,boundary),Piece(2,total-boundary))),r)
        check(mapped.map.size==n && mapped.map.pieces.size==2)
        VirtualMedia(mapped.map,r).use { v ->
            val b=ByteArray(20);val at=n-20
            check(v.readAt(at,b,0,20)==20 && b.contentEquals(ByteArray(20) { (at+it).toByte() }))
        }
    }
    test("ZIP compressed, truncated and multiple media rejected") {
        rejected { verifyArchive(ArchiveKind.ZIP,listOf(zip(payload,false)),payload) }
        rejected { verifyArchive(ArchiveKind.ZIP,listOf(zip(payload).dropLast(2).toByteArray()),payload) }
        rejected { verifyArchive(ArchiveKind.ZIP,listOf(zip(payload,second=true)),payload) }
    }
    test("7z Copy: plain header, payload across three binary volumes") {
        verifyArchive(ArchiveKind.SEVEN_Z,splitAt(seven(payload),52,94),payload)
        rejected { verifyArchive(ArchiveKind.SEVEN_Z,listOf(seven(payload,0x21)),payload) }
    }
    test("TAR: stored payload across volumes and bad checksum rejected") {
        verifyArchive(ArchiveKind.TAR,splitAt(tar(payload),530,580),payload)
        rejected { verifyArchive(ArchiveKind.TAR,listOf(tar(payload).apply { this[0]=0 }),payload) }
    }
    test("archive grouping: native RAR4/RAR5, ZIP disks, raw 7z/TAR and scope/gaps") {
        fun f(id:Int,name:String,scope:String="-1:7")=RemoteFile(id,name,100,scope)
        val g=Catalog.group(listOf(f(2,"A.part02.rar"),f(1,"A.part01.rar"),f(4,"B.r00"),f(3,"B.rar"),
            f(6,"C.zip"),f(5,"C.z01"),f(8,"D.7z.002"),f(7,"D.7z.001"),f(9,"E.tar"),f(10,"A.part03.rar","-1:8")))
        check(g.size==6 && g.count { it.issue==null }==5)
        check(g.any { it.archive==ArchiveKind.ZIP_DISKS && it.files.map { f->f.id }==listOf(5,6) })
        check(Catalog.group(listOf(f(1,"A.z01"))).single().issue!=null)
        check(Catalog.group(listOf(f(1,"A.part01.rar"),f(3,"A.part03.rar"))).single().issue!=null)
    }
    test("episode recognition and bounded same-topic consecutive queue") {
        fun e(id:Int,name:String,scope:String="-1:7")=MediaEntry(name,listOf(RemoteFile(id,name,100,scope)))
        val a=e(1,"Show.S01E02.mp4");val b=e(2,"Show S01E03.mkv");val c=e(3,"Show 1x04.mp4")
        check(Episodes.queue(a,listOf(a,c,b,e(4,"Show S01E05.mp4","-1:8"),e(5,"Other S01E05.mp4")))==listOf(b,c))
        check(Episodes.queue(c,listOf(a,b,c),backwards=true) == listOf(b,a))
        check(Episodes.queue(c,listOf(a,c),backwards=true).isEmpty())
        check(Episodes.queue(a,listOf(c)).isEmpty())
        check(Episodes.queue(a,listOf(b,e(6,"Show S01E03.mp4"))).isEmpty())
        check(Episodes.queue(a,listOf(b,c),maxParts=1)==listOf(b))
        check(Episodes.identify("Show S01E02E03.mp4")==null)
        check(Episodes.identify("Show - Episodio 3.mp4")?.episode==3)
        check(Episodes.identify("Movie 2025.mp4")==null)
        check(nextEpisodeRemaining(100000,80000,2f,15)==10000L)
        check(nextEpisodeRemaining(100000,80000,1f,15)==null)
        check(nextEpisodeSeconds(77)==15 && NextEpisodeMode.from(null)==NextEpisodeMode.MANUAL)
    }
}
