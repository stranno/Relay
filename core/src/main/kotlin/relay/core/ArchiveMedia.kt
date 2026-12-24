package relay.core

import java.io.IOException
import java.util.zip.CRC32

/** A bounded metadata walk. No payload extraction, file creation or whole-archive read. */
class ArchiveException(message: String): IOException(message)
internal fun archiveCheck(ok: Boolean, message: String = "Invalid or unsupported archive metadata") {
    if(!ok) throw ArchiveException(message)
}
internal const val MAX_ARCHIVE_ITEMS = 512
internal const val MAX_ARCHIVE_HEADER = 2 * 1024 * 1024
internal fun archiveAdd(a: Long,b: Long): Long {
    archiveCheck(a >= 0 && b >= 0 && b <= Long.MAX_VALUE-a,"Archive offset overflow")
    return a+b
}
internal fun crc32(bytes: ByteArray,offset: Int = 0,length: Int = bytes.size-offset): Long =
    CRC32().apply { update(bytes,offset,length) }.value
internal fun ByteArray.u8(at: Int): Int {
    archiveCheck(at in indices,"Truncated archive header"); return this[at].toInt() and 255
}
internal fun ByteArray.u16(at: Int) = u8(at) or (u8(at+1) shl 8)
internal fun ByteArray.u32(at: Int) = u16(at).toLong() or (u16(at+2).toLong() shl 16)
internal fun ByteArray.u64(at: Int): Long {
    val hi = u32(at+4); archiveCheck(hi <= Int.MAX_VALUE.toLong(),"Archive size exceeds signed 64-bit range")
    return u32(at) or (hi shl 32)
}
internal fun ByteArray.sub(at: Int,n: Int): ByteArray {
    archiveCheck(at >= 0 && n >= 0 && at <= size && n <= size-at,"Truncated archive header")
    return copyOfRange(at,at+n)
}
internal fun boundedInt(value: Long,maximum: Int = MAX_ARCHIVE_HEADER): Int {
    archiveCheck(value in 0..maximum.toLong(),"Archive metadata limit exceeded")
    return value.toInt()
}

internal class ArchiveCursor(val bytes: ByteArray,var pos: Int = 0) {
    val remaining get() = bytes.size-pos
    fun byte(): Int = bytes.u8(pos++)
    fun take(n: Int): ByteArray = bytes.sub(pos,n).also { pos += n }
    fun skip(n: Int) { archiveCheck(n in 0..remaining,"Truncated archive metadata"); pos += n }
    fun le32(): Long = bytes.u32(pos).also { pos += 4 }
    fun rarVint(): Long {
        var value = 0L
        repeat(9) { i ->
            val b = byte(); value = value or ((b and 127).toLong() shl (7*i))
            if(b and 128 == 0) return value
        }
        throw ArchiveException("Invalid RAR variable integer")
    }
    fun sevenUInt(): Long {
        val first = byte()
        var mask = 128
        var value = 0L
        for(i in 0..7) {
            if(first and mask == 0) return value or ((first and (mask-1)).toLong() shl (8*i))
            val b = byte()
            archiveCheck(i != 7 || b < 128,"7z offset exceeds signed 64-bit range")
            value = value or (b.toLong() shl (8*i)); mask = mask ushr 1
        }
        return value
    }
    fun count() = boundedInt(sevenUInt(),MAX_ARCHIVE_ITEMS)
    fun bits(n: Int): BooleanArray {
        var b = 0
        return BooleanArray(n) { i -> if(i%8 == 0) b = byte(); b and (128 ushr (i%8)) != 0 }
    }
}

/** Input offsets concatenate physical volumes; native volume formats separately validate disk-relative offsets. */
internal class ArchiveInput(val map: PieceMap,private val reader: RangeReader) {
    val size get() = map.size
    private var bytesRead = 0L
    private var calls = 0
    private val starts = LongArray(map.pieces.size+1)
    init {
        archiveCheck(map.pieces.size in 1..64 && map.pieces.all { it.start == 0L && it.length == it.fileSize },"Invalid archive volume map")
        map.pieces.forEachIndexed { i,p -> starts[i+1] = archiveAdd(starts[i],p.length) }
    }
    val disks get() = map.pieces.size
    fun diskStart(disk: Int): Long {
        archiveCheck(disk in 0 until disks,"Missing archive volume")
        return starts[disk]
    }
    fun diskEnd(disk: Int) = archiveAdd(diskStart(disk),map.pieces[disk].length)
    fun atDisk(disk: Int,offset: Long): Long {
        val start = diskStart(disk)
        archiveCheck(offset >= 0 && offset < diskEnd(disk)-start,"Invalid disk-relative archive offset")
        return archiveAdd(start,offset)
    }
    fun read(at: Long,n: Int): ByteArray {
        archiveCheck(n in 0..MAX_ARCHIVE_HEADER && at >= 0 && at <= size && n.toLong() <= size-at,"Truncated archive")
        bytesRead += n; calls++
        archiveCheck(bytesRead <= 8L*1024*1024 && calls <= 4096,"Archive metadata budget exceeded")
        val out = ByteArray(n)
        var copied = 0
        while(copied < n) {
            val loc = map.locate(at+copied)
            val limit = minOf((n-copied).toLong(),loc.available,65536L).toInt()
            val got = reader.read(map.pieces[loc.index],loc.physicalOffset,out,copied,limit)
            archiveCheck(got in 1..limit,"Truncated archive metadata")
            copied += got
        }
        return out
    }
    fun slices(at: Long,length: Long): List<Piece> {
        archiveCheck(at >= 0 && length > 0 && at < size && length <= size-at,"Invalid stored payload range")
        val out = mutableListOf<Piece>()
        var pos = at
        var left = length
        while(left > 0) {
            val loc = map.locate(pos)
            val base = map.pieces[loc.index]
            val n = minOf(left,loc.available)
            out.add(Piece(base.fileId,base.fileSize,loc.physicalOffset,n))
            left -= n; pos += n
        }
        return out
    }
}

data class ArchiveMedia(val name: String,val map: PieceMap)

/** Optional header-only inflater (7z commonly compresses metadata even when media is stored). */
fun interface ArchiveHeaderDecoder {
    fun decode(method: ByteArray,properties: ByteArray,packed: ByteArray,unpackedSize: Int): ByteArray
}

internal class ArchiveSelection {
    private var selected: ArchiveMedia? = null
    fun add(name: String,pieces: List<Piece>) {
        archiveCheck(selected == null,"Archive contains multiple playable media entries; use one media file per archive")
        archiveCheck(pieces.isNotEmpty() && pieces.size <= 64,"Invalid or oversized media piece map")
        // No extracted paths are ever written. Show only the last component.
        val leaf = name.substringAfterLast('/').substringAfterLast('\\').take(512)
        archiveCheck(Catalog.media(leaf),"Archive media name is not supported")
        selected = ArchiveMedia(leaf,PieceMap(pieces))
    }
    fun result(): ArchiveMedia = selected ?: throw ArchiveException("No supported media file in archive")
}

object StoredArchives {
    fun resolve(kind: ArchiveKind,physical: PieceMap,reader: RangeReader,decoder: ArchiveHeaderDecoder? = null): ArchiveMedia {
        val input = ArchiveInput(physical,reader)
        return when(kind) {
            ArchiveKind.RAR,ArchiveKind.RAR_BINARY -> RarStored.resolve(input,kind == ArchiveKind.RAR_BINARY)
            ArchiveKind.SEVEN_Z -> SevenStored.resolve(input,decoder)
            ArchiveKind.ZIP,ArchiveKind.ZIP_DISKS -> ZipStored.resolve(input,kind == ArchiveKind.ZIP_DISKS)
            ArchiveKind.TAR -> TarStored.resolve(input)
        }
    }
}
