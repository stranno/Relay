package relay.core

import java.nio.charset.Charset

internal object ZipStored {
    private const val U32MAX = 0xffffffffL
    private fun absolute(src: ArchiveInput,native: Boolean,disk: Long,offset: Long): Long {
        if(native) return src.atDisk(boundedInt(disk,63),offset)
        archiveCheck(disk == 0L && offset in 0 until src.size,"Missing ZIP disk or invalid offset")
        return offset
    }
    private fun name(raw: ByteArray,flags: Int): String =
        raw.toString(if(flags and 0x800 != 0) Charsets.UTF_8 else runCatching { Charset.forName("IBM437") }.getOrDefault(Charsets.UTF_8))
    private data class Z64(val unpacked: Long,val packed: Long,val offset: Long,val disk: Long)
    /** ZIP64 extra fields occur only for saturated corresponding legacy fields. */
    private fun extended(extra: ByteArray,unpacked: Long,packed: Long,offset: Long,disk: Long): Z64 {
        var at = 0
        while(at < extra.size) {
            archiveCheck(extra.size-at >= 4,"Invalid ZIP extra field")
            val tag = extra.u16(at); val len = extra.u16(at+2); at += 4
            archiveCheck(len <= extra.size-at,"Truncated ZIP extra field")
            if(tag == 1) {
                val b = extra.sub(at,len)
                var p = 0
                fun wide(): Long = b.u64(p).also { p += 8 }
                val a = if(unpacked == U32MAX) wide() else unpacked
                val c = if(packed == U32MAX) wide() else packed
                val o = if(offset == U32MAX) wide() else offset
                val d = if(disk == 65535L) b.u32(p) else disk
                return Z64(a,c,o,d)
            }
            at += len
        }
        archiveCheck(unpacked != U32MAX && packed != U32MAX && offset != U32MAX && disk != 65535L,"Missing ZIP64 extra field")
        return Z64(unpacked,packed,offset,disk)
    }

    fun resolve(src: ArchiveInput,native: Boolean): ArchiveMedia {
        val selection = ArchiveSelection()
        val tailSize = minOf(src.size,65557L).toInt()
        val tailStart = src.size-tailSize
        val tail = src.read(tailStart,tailSize)
        var e = tail.size-22
        while(e >= 0) {
            if(tail.u32(e) == 0x06054b50L && e+22+tail.u16(e+20) == tail.size) break
            e--
        }
        archiveCheck(e >= 0,"ZIP end of central directory not found")
        val endRecord = tailStart+e
        var disk = tail.u16(e+4).toLong()
        var centralDisk = tail.u16(e+6).toLong()
        var entries = tail.u16(e+10).toLong()
        var cdSize = tail.u32(e+12)
        var cdOffset = tail.u32(e+16)
        var centralLimit = endRecord
        if(disk == 65535L || centralDisk == 65535L || entries == 65535L || cdSize == U32MAX || cdOffset == U32MAX ||
            tail.u16(e+8) == 65535) {
            archiveCheck(endRecord >= 20,"Missing ZIP64 locator")
            val locator = src.read(endRecord-20,20)
            archiveCheck(locator.u32(0) == 0x07064b50L,"Missing ZIP64 locator")
            archiveCheck(locator.u32(16) == if(native) src.disks.toLong() else 1L,"ZIP64 disk count mismatch")
            val z64 = absolute(src,native,locator.u32(4),locator.u64(8))
            val z = src.read(z64,56)
            archiveCheck(z.u32(0) == 0x06064b50L && z.u64(4) >= 44 && archiveAdd(z64,archiveAdd(12,z.u64(4))) <= endRecord-20,
                "Invalid ZIP64 end record")
            disk = z.u32(16); centralDisk = z.u32(20); entries = z.u64(32); cdSize = z.u64(40); cdOffset = z.u64(48)
            centralLimit = z64
        }
        archiveCheck(disk == (if(native) src.disks-1 else 0).toLong() && centralDisk <= disk,"Missing or unexpected ZIP volume")
        if(native) archiveCheck(endRecord >= src.diskStart(src.disks-1),"ZIP end record is not on final disk")
        val count = boundedInt(entries,MAX_ARCHIVE_ITEMS)
        archiveCheck(count > 0,"Empty ZIP archive")
        var at = absolute(src,native,centralDisk,cdOffset)
        val cdStart = at
        val cdEnd = archiveAdd(at,cdSize)
        archiveCheck(cdEnd <= centralLimit,"Invalid ZIP central directory range")
        repeat(count) {
            archiveCheck(at <= cdEnd-46,"Truncated ZIP central entry")
            val c = src.read(at,46)
            archiveCheck(c.u32(0) == 0x02014b50L,"Invalid ZIP central header")
            val flags = c.u16(8); val method = c.u16(10)
            val nameLen = c.u16(28); val extraLen = c.u16(30); val commentLen = c.u16(32)
            val after = archiveAdd(at,46L+nameLen+extraLen+commentLen)
            archiveCheck(after <= cdEnd && nameLen > 0,"Invalid ZIP central entry length")
            val rawName = src.read(at+46,nameLen)
            val filename = name(rawName,flags)
            val x = extended(src.read(at+46+nameLen,extraLen),c.u32(24),c.u32(20),c.u32(42),c.u16(34).toLong())
            if(!filename.endsWith("/") && !filename.endsWith("\\") && Catalog.media(filename)) {
                val unix = c.u8(5) == 3
                val attributes = c.u32(38) ushr 16
                val type = attributes and 0xf000L
                archiveCheck(!unix || type == 0L || type == 0x8000L,"ZIP media is not a regular file")
                archiveCheck(method == 0 && flags and (1 or 0x40 or 0x2000) == 0,"ZIP media is compressed or encrypted; only Store is supported")
                archiveCheck(x.packed == x.unpacked && x.packed > 0,"Invalid stored ZIP size")
                val local = absolute(src,native,x.disk,x.offset)
                archiveCheck(local <= cdStart-30,"ZIP local header overlaps directory")
                val l = src.read(local,30)
                archiveCheck(l.u32(0) == 0x04034b50L && l.u16(6) == flags && l.u16(8) == method,"ZIP local/central header mismatch")
                val localNameLen = l.u16(26)
                val localExtraLen = l.u16(28)
                val payload = archiveAdd(local,30L+localNameLen+localExtraLen)
                archiveCheck(payload <= cdStart && x.packed <= cdStart-payload,"ZIP media overlaps directory or is truncated")
                archiveCheck(src.read(local+30,localNameLen).contentEquals(rawName),"ZIP local/central filename mismatch")
                if(flags and 8 == 0) {
                    val lx = extended(src.read(local+30+localNameLen,localExtraLen),l.u32(22),l.u32(18),0,0)
                    archiveCheck(lx.packed == x.packed && lx.unpacked == x.unpacked && l.u32(14) == c.u32(16),"ZIP local/central size or CRC mismatch")
                }
                selection.add(filename,src.slices(payload,x.packed))
            }
            at = after
        }
        archiveCheck(at == cdEnd,"Unsupported or mismatched ZIP central directory records")
        return selection.result()
    }
}
