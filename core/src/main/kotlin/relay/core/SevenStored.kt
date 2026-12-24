package relay.core

/** 7z single-input/single-output folders. Copy media is mapped; only encoded headers may be inflated. */
internal object SevenStored {
    private val signature = byteArrayOf(0x37,0x7a,0xbc.toByte(),0xaf.toByte(),0x27,0x1c)
    private data class Coder(val method: ByteArray,val props: ByteArray)
    private data class Folder(val coder: Coder,var unpacked: Long = 0,var crc: Long? = null,
        var subs: List<Long> = emptyList())
    private data class Packed(val at: Long,val size: Long,val crc: Long?)
    private data class Streams(val folders: List<Folder>,val packed: List<Packed>)
    private data class Substream(val folder: Folder,val offset: Long,val size: Long,val pack: Packed)
    private fun copy(coder: Coder) = coder.method.contentEquals(byteArrayOf(0)) && coder.props.isEmpty()
    private fun digests(c: ArchiveCursor,n: Int): List<Long?> {
        val all = c.byte()
        archiveCheck(all == 0 || all == 1,"Invalid 7z digest flags")
        val defined = if(all == 1) BooleanArray(n) { true } else c.bits(n)
        return List(n) { if(defined[it]) c.le32() else null }
    }

    private fun streams(c: ArchiveCursor,limit: Long): Streams {
        var packed = emptyList<Packed>()
        var folders = emptyList<Folder>()
        var tag = c.byte()
        if(tag == 6) {
            var at = archiveAdd(32,c.sevenUInt())
            val n = c.count()
            archiveCheck(c.byte() == 9,"7z pack sizes absent")
            val sizes = List(n) { c.sevenUInt() }
            tag = c.byte()
            val crc = if(tag == 10) digests(c,n).also { tag = c.byte() } else List(n) { null }
            archiveCheck(tag == 0,"Unknown 7z pack property")
            packed = sizes.mapIndexed { i,size ->
                val p = Packed(at,size,crc[i])
                at = archiveAdd(at,size); archiveCheck(at <= limit,"7z pack stream overlaps metadata or is truncated")
                p
            }
            tag = c.byte()
        }
        if(tag == 7) {
            archiveCheck(c.byte() == 0x0b,"7z folder list absent")
            val count = c.count()
            archiveCheck(c.byte() == 0,"External 7z folder data is unsupported")
            folders = List(count) {
                archiveCheck(c.count() == 1,"7z chained or complex coders are unsupported")
                val flags = c.byte(); val n = flags and 15
                archiveCheck(n in 1..8 && flags and 0xd0 == 0,"7z complex coder is unsupported")
                val method = c.take(n)
                val props = if(flags and 0x20 != 0) c.take(boundedInt(c.sevenUInt(),64)) else byteArrayOf()
                Folder(Coder(method,props))
            }
            archiveCheck(c.byte() == 0x0c,"7z unpack sizes absent")
            folders.forEach { f -> f.unpacked = c.sevenUInt() }
            tag = c.byte()
            if(tag == 10) {
                val crc = digests(c,folders.size)
                folders.forEachIndexed { i,f -> f.crc = crc[i] }
                tag = c.byte()
            }
            archiveCheck(tag == 0,"Unknown 7z folder property")
            tag = c.byte()
        }
        archiveCheck(packed.size == folders.size,"7z pack/folder count mismatch")
        if(tag == 8) {
            tag = c.byte()
            val counts = if(tag == 0x0d) List(folders.size) { c.count() }.also { tag = c.byte() } else List(folders.size) { 1 }
            archiveCheck(counts.sum() <= MAX_ARCHIVE_ITEMS,"Too many 7z substreams")
            val hasSizes = tag == 9
            folders.forEachIndexed { i,f ->
                val count = counts[i]
                var used = 0L
                val sizes = mutableListOf<Long>()
                for(j in 0 until count) {
                    val size = if(j == count-1) f.unpacked-used else {
                        archiveCheck(hasSizes,"Missing 7z substream sizes"); c.sevenUInt()
                    }
                    used = archiveAdd(used,size); archiveCheck(used <= f.unpacked,"7z substream size exceeds folder")
                    sizes.add(size)
                }
                archiveCheck(count == 0 || used == f.unpacked,"7z substream size mismatch")
                f.subs = sizes
            }
            if(hasSizes) tag = c.byte()
            if(tag == 10) {
                val digestCount = folders.indices.sumOf { i -> if(counts[i] == 1 && folders[i].crc != null) 0 else counts[i] }
                digests(c,digestCount); tag = c.byte()
            }
            archiveCheck(tag == 0,"Unknown 7z substream property")
            tag = c.byte()
        } else folders.forEach { it.subs = listOf(it.unpacked) }
        archiveCheck(tag == 0,"Invalid 7z streams info")
        return Streams(folders,packed)
    }

    fun resolve(src: ArchiveInput,decoder: ArchiveHeaderDecoder?): ArchiveMedia {
        val sig = src.read(0,32)
        archiveCheck(sig.sub(0,6).contentEquals(signature) && sig.u8(6) == 0,"Invalid 7z signature or version")
        archiveCheck(crc32(sig,12,20) == sig.u32(8),"7z start header CRC mismatch")
        val nextAt = archiveAdd(32,sig.u64(12))
        val nextSize = boundedInt(sig.u64(20))
        archiveCheck(nextSize > 0,"Empty 7z archive")
        var header = src.read(nextAt,nextSize)
        archiveCheck(crc32(header) == sig.u32(28),"7z next header CRC mismatch")
        var c = ArchiveCursor(header)
        var tag = c.byte()
        var mediaLimit = nextAt
        if(tag == 0x17) {
            val encoded = streams(c,nextAt)
            archiveCheck(c.remaining == 0 && encoded.folders.size == 1,"Unsupported 7z encoded header layout")
            val folder = encoded.folders.single(); val pack = encoded.packed.single()
            archiveCheck(folder.subs == listOf(folder.unpacked),"Unsupported 7z encoded header substreams")
            val size = boundedInt(folder.unpacked)
            val packed = src.read(pack.at,boundedInt(pack.size))
            pack.crc?.let { archiveCheck(crc32(packed) == it,"7z packed header CRC mismatch") }
            header = if(copy(folder.coder)) packed else {
                val d = decoder ?: throw ArchiveException("Compressed 7z metadata decoder unavailable")
                d.decode(folder.coder.method,folder.coder.props,packed,size)
            }
            archiveCheck(header.size == size,"7z decoded header size mismatch")
            folder.crc?.let { archiveCheck(crc32(header) == it,"7z decoded header CRC mismatch") }
            mediaLimit = pack.at
            c = ArchiveCursor(header); tag = c.byte()
        }
        archiveCheck(tag == 1,"Invalid 7z header marker")
        tag = c.byte()
        if(tag == 2) {
            var prop = c.byte()
            while(prop != 0) { c.skip(boundedInt(c.sevenUInt())); prop = c.byte() }
            tag = c.byte()
        }
        archiveCheck(tag != 3,"External 7z metadata streams are unsupported")
        archiveCheck(tag == 4,"7z main streams absent")
        val layout = streams(c,mediaLimit)
        archiveCheck(c.byte() == 5,"7z file list absent")
        val n = c.count()
        var empty = BooleanArray(n)
        var anti = BooleanArray(0)
        var names: List<String>? = null
        val attrs = LongArray(n)
        var property = c.byte()
        val seen = mutableSetOf<Int>()
        while(property != 0) {
            archiveCheck(property == 0x19 || seen.add(property),"Duplicate 7z file property")
            val p = ArchiveCursor(c.take(boundedInt(c.sevenUInt())))
            when(property) {
                0x0e -> empty = p.bits(n)
                0x0f -> p.bits(empty.count { it }) // directory vs empty file
                0x10 -> anti = p.bits(empty.count { it })
                0x11 -> {
                    archiveCheck(p.byte() == 0,"External 7z filenames are unsupported")
                    val raw = p.take(p.remaining)
                    archiveCheck(raw.size%2 == 0,"Invalid 7z UTF-16 filename")
                    val found = mutableListOf<String>()
                    var start = 0
                    for(i in raw.indices step 2) {
                        if(raw[i] == 0.toByte() && raw[i+1] == 0.toByte()) {
                            archiveCheck(i-start <= 65536,"7z filename too long")
                            found.add(raw.sub(start,i-start).toString(Charsets.UTF_16LE))
                            start = i+2
                        }
                    }
                    archiveCheck(start == raw.size && found.size == n,"7z filename count mismatch")
                    names = found
                }
                0x15 -> {
                    val all = p.byte()
                    archiveCheck(all in 0..1,"Invalid 7z attributes property")
                    val defined = if(all == 1) BooleanArray(n) { true } else p.bits(n)
                    archiveCheck(p.byte() == 0,"External 7z attributes unsupported")
                    for(i in 0 until n) if(defined[i]) attrs[i] = p.le32()
                }
                else -> p.skip(p.remaining) // timestamps, comments, padding
            }
            archiveCheck(p.remaining == 0,"7z file property size mismatch")
            property = c.byte()
        }
        archiveCheck(c.byte() == 0 && c.remaining == 0,"Invalid 7z header end")
        archiveCheck(anti.none { it },"7z anti-items are unsupported")
        val filename = names ?: throw ArchiveException("7z filenames absent")
        val substreams = mutableListOf<Substream>()
        layout.folders.forEachIndexed { i,f ->
            val pack = layout.packed[i]
            var offset = 0L
            f.subs.forEach { size -> substreams.add(Substream(f,offset,size,pack)); offset = archiveAdd(offset,size) }
        }
        archiveCheck(substreams.size == empty.count { !it },"7z file/stream count mismatch")
        val selection = ArchiveSelection()
        var index = 0
        for(i in 0 until n) {
            if(empty[i]) continue
            val sub = substreams[index++]
            if(!Catalog.media(filename[i])) continue
            val type = (attrs[i] ushr 16) and 0xf000L
            archiveCheck(attrs[i] and (0x10L or 0x400L) == 0L && (type == 0L || type == 0x8000L),"7z media is not a regular file")
            archiveCheck(copy(sub.folder.coder) && sub.folder.unpacked == sub.pack.size,"7z media is compressed or encrypted; only Copy is supported")
            archiveCheck(sub.size > 0 && sub.offset <= sub.pack.size && sub.size <= sub.pack.size-sub.offset,"Invalid 7z stored range")
            selection.add(filename[i],src.slices(archiveAdd(sub.pack.at,sub.offset),sub.size))
        }
        return selection.result()
    }
}
