package relay.core

import java.io.EOFException
import java.io.IOException
import java.io.Closeable

/** Physical byte range of a remote file. All offsets are 64-bit. */
data class Piece(val fileId: Int, val fileSize: Long, val start: Long = 0, val length: Long = fileSize) {
    init { require(fileSize > 0 && start >= 0 && length > 0 && start <= fileSize && length <= fileSize - start) }
}

data class Location(val index: Int, val physicalOffset: Long, val available: Long)

class PieceMap(pieces: List<Piece>) {
    val pieces = pieces.toList()
    private val starts = LongArray(pieces.size + 1)
    val size: Long get() = starts.last()
    init {
        require(pieces.isNotEmpty())
        this.pieces.forEachIndexed { i, p -> starts[i + 1] = Math.addExact(starts[i], p.length) }
    }
    fun locate(position: Long): Location {
        require(position >= 0 && position < size)
        var lo = 0; var hi = pieces.size
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= position) lo = mid else hi = mid
        }
        val within = position - starts[lo]
        return Location(lo, pieces[lo].start + within, pieces[lo].length - within)
    }
}

/** A short read is allowed; zero for a non-empty read is not. Cancellation is per session. */
interface RangeReader : Closeable {
    @Throws(IOException::class)
    fun read(piece: Piece, position: Long, target: ByteArray, offset: Int, length: Int): Int
    override fun close() {}
}

class VirtualMedia(val map: PieceMap, private val reader: RangeReader) : Closeable {
    @Volatile private var closed = false
    val size get() = map.size
    @Throws(IOException::class)
    fun readAt(position: Long, target: ByteArray, offset: Int, length: Int): Int {
        require(position >= 0 && offset >= 0 && length >= 0 && offset <= target.size && length <= target.size - offset)
        if (closed) throw IOException("Stream closed")
        if (length == 0) return 0
        if (position >= size) return -1
        val loc = map.locate(position)
        val count = minOf(length.toLong(), loc.available).toInt()
        val n = reader.read(map.pieces[loc.index], loc.physicalOffset, target, offset, count)
        if (n <= 0 || n > count) throw EOFException("Unexpected short/invalid physical read: $n")
        return n // A subsequent read crosses the boundary; no extra buffer needed.
    }
    override fun close() { closed = true; reader.close() }
}
