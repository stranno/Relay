package relay.app

import org.tukaani.xz.LZMAInputStream
import org.tukaani.xz.LZMA2InputStream
import relay.core.ArchiveException
import relay.core.ArchiveHeaderDecoder
import java.io.ByteArrayInputStream

/** 7z's metadata alone may be compressed when the media payload uses Copy.
 * No general-purpose extraction and no allocation based on an unbounded dictionary. */
internal object SevenHeaderDecoder: ArchiveHeaderDecoder {
    override fun decode(method: ByteArray,properties: ByteArray,packed: ByteArray,unpackedSize: Int): ByteArray {
        if(packed.size > 2*1024*1024 || unpackedSize !in 1..2*1024*1024) throw ArchiveException("7z header size limit exceeded")
        val input = ByteArrayInputStream(packed)
        val limit = 16L*1024*1024
        val stream = when {
            method.contentEquals(byteArrayOf(3,1,1)) && properties.size == 5 -> {
                var dict = 0L
                for(i in 0..3) dict = dict or ((properties[i+1].toInt() and 255).toLong() shl (8*i))
                if(dict !in 0..limit) throw ArchiveException("7z LZMA metadata dictionary exceeds 16 MiB")
                LZMAInputStream(input,unpackedSize.toLong(),properties[0],dict.toInt())
            }
            method.contentEquals(byteArrayOf(0x21)) && properties.size == 1 -> {
                val prop = properties[0].toInt() and 255
                if(prop > 40) throw ArchiveException("Invalid 7z LZMA2 dictionary")
                val dict = if(prop == 40) 0xffffffffL else (2L or (prop.toLong() and 1)) shl (prop/2+11)
                if(dict > limit) throw ArchiveException("7z LZMA2 metadata dictionary exceeds 16 MiB")
                LZMA2InputStream(input,dict.toInt())
            }
            else -> throw ArchiveException("Unsupported 7z encoded header method")
        }
        stream.use {
            val bytes = ByteArray(unpackedSize)
            var pos = 0
            while(pos < bytes.size) {
                val n = it.read(bytes,pos,bytes.size-pos)
                if(n <= 0) throw ArchiveException("Truncated compressed 7z metadata")
                pos += n
            }
            if(it.read() != -1) throw ArchiveException("7z metadata exceeds declared size")
            return bytes
        }
    }
}
