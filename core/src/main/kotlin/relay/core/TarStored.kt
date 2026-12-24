package relay.core

internal object TarStored {
    private fun octal(bytes: ByteArray,at: Int,len: Int): Long {
        val raw = bytes.sub(at,len)
        if(raw[0].toInt() and 128 != 0) {
            // GNU positive base-256 numbers, including sizes larger than 8 GiB.
            archiveCheck(raw[0].toInt() and 64 == 0,"Negative TAR size")
            var n = (raw[0].toInt() and 63).toLong()
            for(i in 1 until raw.size) {
                archiveCheck(n <= (Long.MAX_VALUE-255)/256,"TAR size overflow")
                n = (n shl 8) or (raw[i].toInt() and 255).toLong()
            }
            return n
        }
        val s = raw.toString(Charsets.US_ASCII).trim(' ','\u0000')
        return if(s.isEmpty()) 0L else s.toLongOrNull(8)?.takeIf { it >= 0 } ?: throw ArchiveException("Invalid TAR octal field")
    }
    private fun text(bytes: ByteArray,at: Int,n: Int) = bytes.sub(at,n).toString(Charsets.UTF_8).substringBefore('\u0000')
    fun resolve(source: ArchiveInput): ArchiveMedia {
        val selection = ArchiveSelection()
        var at = 0L
        var longName: String? = null
        var paxName: String? = null
        var paxSize: Long? = null
        repeat(MAX_ARCHIVE_ITEMS) {
            val h = source.read(at,512)
            if(h.all { it == 0.toByte() }) {
                archiveCheck(source.read(archiveAdd(at,512),512).all { it == 0.toByte() },"Invalid TAR end marker")
                return selection.result()
            }
            val checksum = (0 until 512).sumOf { i -> if(i in 148..155) 32 else h.u8(i) }.toLong()
            archiveCheck(checksum == octal(h,148,8),"Invalid TAR header checksum")
            val type = h.u8(156)
            val size = if(type == 'x'.code || type == 'g'.code || type == 'L'.code || type == 'K'.code) octal(h,124,12)
                else paxSize ?: octal(h,124,12)
            val payload = archiveAdd(at,512)
            val pad = (512-size%512)%512
            val end = archiveAdd(archiveAdd(payload,size),pad)
            archiveCheck(end <= source.size,"Truncated TAR entry")
            when(type) {
                'L'.code -> longName = source.read(payload,boundedInt(size,65536)).toString(Charsets.UTF_8).substringBefore('\u0000')
                'K'.code -> throw ArchiveException("TAR long links are unsupported")
                'S'.code -> throw ArchiveException("Sparse TAR files are unsupported")
                'g'.code -> throw ArchiveException("Global PAX TAR headers are unsupported")
                'x'.code -> {
                    val raw = source.read(payload,boundedInt(size,65536))
                    var p = 0
                    while(p < raw.size) {
                        var space = p
                        while(space < raw.size && raw[space] != 32.toByte()) space++
                        archiveCheck(space < raw.size,"Invalid PAX record")
                        val len = raw.sub(p,space-p).toString(Charsets.US_ASCII).toIntOrNull() ?: throw ArchiveException("Invalid PAX length")
                        archiveCheck(len > space-p+1 && len <= raw.size-p && raw[p+len-1] == 10.toByte(),"Invalid PAX record length")
                        val line = raw.sub(space+1,p+len-space-2).toString(Charsets.UTF_8)
                        val key = line.substringBefore('='); val value = line.substringAfter('=',"")
                        when {
                            key == "path" -> paxName = value
                            key == "size" -> paxSize = value.toLongOrNull()?.takeIf { it >= 0 } ?: throw ArchiveException("Invalid PAX size")
                            key.startsWith("GNU.sparse") -> throw ArchiveException("Sparse TAR files are unsupported")
                        }
                        p += len
                    }
                }
                else -> {
                    val prefix = if(text(h,257,5) == "ustar" && h.u8(262) == 0) text(h,345,155) else ""
                    val name = paxName ?: longName ?: (if(prefix.isEmpty()) "" else "$prefix/")+text(h,0,100)
                    if(type == 0 || type == '0'.code) {
                        if(Catalog.media(name)) {
                            archiveCheck(size > 0,"Empty TAR media entry")
                            selection.add(name,source.slices(payload,size))
                        }
                    } else if(Catalog.media(name)) throw ArchiveException("TAR media is not a regular file")
                    paxName = null; paxSize = null; longName = null
                }
            }
            at = end
        }
        throw ArchiveException("TAR entry limit exceeded")
    }
}
