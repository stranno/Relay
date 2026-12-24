package relay.core

/** RAR4/RAR5 stored-file records. Each native volume has its own signature and headers. */
internal object RarStored {
    private val rar4 = byteArrayOf(0x52,0x61,0x72,0x21,0x1a,0x07,0)
    private val rar5 = byteArrayOf(0x52,0x61,0x72,0x21,0x1a,0x07,1,0)
    private data class FileBlock(val name: String,val position: Long,val packed: Long,val unpacked: Long,
        val before: Boolean,val after: Boolean,val stored: Boolean,val restricted: Boolean,val directory: Boolean)
    private class Files(private val source: ArchiveInput) {
        private val selection = ArchiveSelection()
        private var pending: FileBlock? = null
        private val pieces = mutableListOf<Piece>()
        private var total = 0L
        fun file(block: FileBlock) {
            val previous = pending
            archiveCheck(block.before == (previous != null),"Missing or unexpected continued RAR file")
            if(previous != null) archiveCheck(previous.name == block.name && previous.stored == block.stored &&
                previous.restricted == block.restricted && previous.directory == block.directory,"RAR continuation does not match previous volume")
            val media = !block.directory && Catalog.media(block.name)
            if(media) {
                archiveCheck(block.stored && !block.restricted,"RAR media is compressed, encrypted or redirected; only Store is supported")
                archiveCheck(block.packed > 0 && block.unpacked > 0,"Invalid stored RAR size")
                pieces.addAll(source.slices(block.position,block.packed))
                total = archiveAdd(total,block.packed)
            }
            if(block.after) pending = block else {
                if(media) {
                    archiveCheck(total == block.unpacked,"Stored RAR size does not match complete media")
                    selection.add(block.name,pieces.toList())
                    pieces.clear(); total = 0L
                }
                pending = null
            }
        }
        fun complete(): ArchiveMedia {
            archiveCheck(pending == null,"Missing final RAR volume")
            return selection.result()
        }
    }

    fun resolve(source: ArchiveInput,binary: Boolean): ArchiveMedia {
        val files = Files(source)
        val count = if(binary) 1 else source.disks
        var version = -1
        for(i in 0 until count) {
            val start = if(binary) 0L else source.diskStart(i)
            val end = if(binary) source.size else source.diskEnd(i)
            val sig = source.read(start,8)
            val v = when {
                sig.contentEquals(rar5) -> 5
                sig.sub(0,7).contentEquals(rar4) -> 4
                else -> throw ArchiveException("Invalid RAR signature (SFX archives are not supported)")
            }
            archiveCheck(version == -1 || version == v,"Mixed RAR versions")
            version = v
            if(v == 5) walk5(source,start+8,end,i,count,files)
            else walk4(source,start+7,end,i,count,files)
        }
        return files.complete()
    }

    private fun walk5(src: ArchiveInput,first: Long,end: Long,volume: Int,volumes: Int,files: Files) {
        var at = first
        var main = false
        repeat(MAX_ARCHIVE_ITEMS) {
            archiveCheck(at <= end-7,"Missing RAR5 end marker")
            val pre = src.read(at,7)
            val sizeCursor = ArchiveCursor(pre,4)
            val hSize = boundedInt(sizeCursor.rarVint())
            val sizeBytes = sizeCursor.pos-4
            archiveCheck(hSize >= 2 && sizeBytes <= 3,"Invalid RAR5 header size")
            val headerStart = archiveAdd(at,4L+sizeBytes)
            val payload = archiveAdd(headerStart,hSize.toLong())
            archiveCheck(payload <= end,"Truncated RAR5 header")
            val h = src.read(at+4,sizeBytes+hSize)
            archiveCheck(crc32(h) == pre.u32(0),"RAR5 header CRC mismatch")
            val c = ArchiveCursor(h,sizeBytes)
            val type = c.rarVint()
            val flags = c.rarVint()
            val extra = if(flags and 1L != 0L) boundedInt(c.rarVint(),h.size) else 0
            val data = if(flags and 2L != 0L) c.rarVint() else 0L
            val extraStart = h.size-extra
            archiveCheck(c.pos <= extraStart && data <= end-payload,"Truncated RAR5 block")
            when(type) {
                1L -> {
                    archiveCheck(!main,"Duplicate RAR5 main header")
                    val archiveFlags = c.rarVint()
                    val number = if(archiveFlags and 2L != 0L) c.rarVint() else 0L
                    archiveCheck(number == volume.toLong() && (volumes == 1 || archiveFlags and 1L != 0L),"Wrong RAR5 volume number")
                    main = true
                }
                2L -> {
                    archiveCheck(main,"Missing RAR5 main header")
                    val f = c.rarVint()
                    val unpacked = c.rarVint()
                    val attributes = c.rarVint()
                    if(f and 2L != 0L) c.skip(4)
                    if(f and 4L != 0L) c.skip(4)
                    val comp = c.rarVint()
                    val host = c.rarVint()
                    val nameLen = boundedInt(c.rarVint(),65536)
                    archiveCheck(c.pos <= extraStart && nameLen <= extraStart-c.pos,"Malformed RAR5 filename")
                    val name = c.take(nameLen).toString(Charsets.UTF_8)
                    var restricted = false
                    val extras = ArchiveCursor(h,extraStart)
                    while(extras.remaining > 0) {
                        val len = boundedInt(extras.rarVint(),extras.remaining)
                        val stop = extras.pos+len
                        archiveCheck(len > 0,"Invalid RAR5 extra record")
                        val recordType = extras.rarVint()
                        archiveCheck(extras.pos <= stop,"Invalid RAR5 extra record length")
                        if(recordType == 1L || recordType == 5L) restricted = true // encryption / redirection
                        extras.pos = stop
                    }
                    val method = (comp ushr 7) and 7L
                    // Unix symlinks are not regular media.
                    val dir = f and 1L != 0L
                    files.file(FileBlock(name,payload,data,unpacked,flags and 8L != 0L,flags and 16L != 0L,
                        method == 0L && f and 8L == 0L,restricted || host !in 0L..1L || (host == 1L && attributes and 0xf000L == 0xa000L),dir))
                }
                3L -> archiveCheck(main,"Missing RAR5 main header")
                4L -> throw ArchiveException("Encrypted RAR headers are not supported")
                5L -> {
                    archiveCheck(main && data == 0L,"Invalid RAR5 end header")
                    val more = c.rarVint() and 1L != 0L
                    archiveCheck(more == (volume+1 < volumes),"Missing or unexpected RAR5 volume")
                    archiveCheck(c.pos <= extraStart,"Invalid RAR5 end header")
                    return
                }
                else -> archiveCheck(flags and 4L != 0L,"Unknown required RAR5 block")
            }
            archiveCheck(c.pos <= extraStart,"Malformed RAR5 block fields")
            at = archiveAdd(payload,data)
        }
        throw ArchiveException("RAR5 block limit exceeded")
    }

    private fun walk4(src: ArchiveInput,first: Long,end: Long,volume: Int,volumes: Int,files: Files) {
        var at = first
        var main = false
        repeat(MAX_ARCHIVE_ITEMS) {
            archiveCheck(at <= end-7,"Missing RAR4 end marker")
            val base = src.read(at,7)
            val type = base.u8(2); val flags = base.u16(3); val headerSize = base.u16(5)
            archiveCheck(headerSize >= 7 && headerSize.toLong() <= end-at,"Invalid RAR4 header size")
            val h = src.read(at,headerSize)
            archiveCheck((crc32(h,2,h.size-2) and 0xffffL) == h.u16(0).toLong(),"RAR4 header CRC mismatch")
            val payload = at+headerSize
            var data = if(flags and 0x8000 != 0) h.u32(7) else 0L
            when(type) {
                0x73 -> {
                    archiveCheck(!main && flags and 0x80 == 0,"Encrypted or duplicate RAR4 main header")
                    archiveCheck(volumes == 1 || flags and 1 != 0,"RAR4 volume flag absent")
                    archiveCheck(volume == 0 || flags and 0x100 == 0,"Unexpected first RAR4 volume")
                    main = true
                }
                0x74,0x7a -> {
                    archiveCheck(main && h.size >= 32 && flags and 0x8000 != 0,"Invalid RAR4 file header")
                    var unpacked = h.u32(11)
                    var nameAt = 32
                    if(flags and 0x100 != 0) {
                        archiveCheck(h.u32(32) <= Int.MAX_VALUE && h.u32(36) <= Int.MAX_VALUE,"RAR4 size overflow")
                        data = data or (h.u32(32) shl 32); unpacked = unpacked or (h.u32(36) shl 32); nameAt = 40
                    }
                    archiveCheck(data <= end-payload,"Truncated RAR4 data")
                    if(type == 0x74) {
                        val raw = h.sub(nameAt,h.u16(26))
                        // RAR4 Unicode names carry an ANSI fallback before NUL.
                        val fallback = if(flags and 0x200 != 0) raw.takeWhile { it != 0.toByte() }.toByteArray() else raw
                        val name = fallback.toString(Charsets.UTF_8)
                        val host = h.u8(15); val attributes = h.u32(28)
                        val symlink = host == 3 && attributes and 0xf000L == 0xa000L
                        files.file(FileBlock(name,payload,data,unpacked,flags and 1 != 0,flags and 2 != 0,
                            h.u8(25) == 0x30,flags and 4 != 0 || symlink,flags and 0xe0 == 0xe0))
                    }
                }
                0x7b -> {
                    archiveCheck(main && data == 0L,"Invalid RAR4 end header")
                    val more = flags and 1 != 0
                    archiveCheck(more == (volume+1 < volumes),"Missing or unexpected RAR4 volume")
                    return
                }
                0x75,0x76,0x77,0x78,0x79 -> archiveCheck(main,"Missing RAR4 main header")
                else -> throw ArchiveException("Unsupported RAR4 block")
            }
            archiveCheck(data <= end-payload,"Truncated RAR4 block")
            at = archiveAdd(payload,data)
        }
        throw ArchiveException("RAR4 block limit exceeded")
    }
}
