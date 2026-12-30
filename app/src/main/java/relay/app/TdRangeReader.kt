package relay.app

import org.drinkless.tdlib.TdApi
import android.content.Context
import android.os.SystemClock
import relay.core.StreamCachePolicy
import relay.core.StartupProbe
import java.io.File
import relay.core.Piece
import relay.core.RangeReader
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean

/** Single consumer; no duplicated RAM cache. TDLib owns its on-disk files. */
class TdRangeReader(context: Context, private val startup: StartupProbe, private val recycleCache: Boolean = true,
                    private val window: Long = 16L * 1024 * 1024, private val aggressive: Boolean = false) : RangeReader {
    private val cacheRoot = File(context.applicationContext.filesDir,"tdlib/files")
    private val client = Telegram.cacheClient()
    private var lastRecycle = -10_000L
    private fun clearRange() { requestedStart = -1; requestedEnd = -1; lastRequest = 0L; local = null }
    private fun releaseFile(id: Int) {
        if (id == -1) return
        if (recycleCache) MediaCache.release(client,id,cacheRoot)
        else if (Telegram.cacheClient() === client) runCatching { Telegram.send(TdApi.CancelDownloadFile(id,false)) }
    }
    val cacheMode get() = if (!recycleCache) "off" else if (aggressive) "legacy" else "balanced"
    @Volatile var cacheWaitMs = 0L; private set
    @Volatile var recycleCount = 0; private set
    @Volatile var rangeRequests = 0; private set
    private fun waitForCache(id: Int) {
        val started = SystemClock.elapsedRealtime()
        try { MediaCache.awaitIdle(client,id,recycleCache && aggressive) { closed.get() || Telegram.cacheClient() !== client } }
        finally {
            val elapsed = SystemClock.elapsedRealtime() - started
            cacheWaitMs += elapsed
            if(elapsed >= 10L) android.util.Log.i("RelayTiming", "cache_wait_delta_ms=$elapsed total_ms=$cacheWaitMs mode=$cacheMode")
        }
    }

    private val closed = AtomicBoolean(false)
    private var activeId = -1
    private var requestedStart = -1L
    private var requestedEnd = -1L
    private var lastRequest = 0L
    private var lastStatus = 0L
    private var local: TdApi.LocalFile? = null
    private var handle: RandomAccessFile? = null
    private var path: String? = null
    @Volatile var status = "Idle"; private set
    private fun checkOpen() { if (closed.get() || Thread.currentThread().isInterrupted) throw IOException("Stream cancelled") }
    private fun resetHandle() { handle?.close(); handle = null; path = null }
    private fun available(l: TdApi.LocalFile, pos: Long, size: Long): Long = when {
        l.path.isNullOrEmpty() -> 0
        l.isDownloadingCompleted -> size - pos
        pos >= l.downloadOffset && pos - l.downloadOffset < l.downloadedPrefixSize -> l.downloadedPrefixSize - (pos - l.downloadOffset)
        else -> 0
    }
    @Synchronized override fun read(piece: Piece, position: Long, target: ByteArray, offset: Int, length: Int): Int {
        checkOpen()
        val desired = minOf(length, 64 * 1024)
        if (activeId != piece.fileId) {
            resetHandle()
            releaseFile(activeId)
            activeId = -1; clearRange()
            waitForCache(piece.fileId)
            checkOpen(); activeId = piece.fileId; lastRecycle = -10_000L
        }
        val deadline = System.nanoTime() + 45_000_000_000L
        while (true) {
            checkOpen()
            var state = local
            var bytes = state?.let { available(it,position,piece.fileSize) } ?: 0L
            if (bytes <= 0) {
                val queryStarted = if (startup.collecting) SystemClock.elapsedRealtime() else null
                state = (Telegram.call(TdApi.GetFile(piece.fileId)) { closed.get() } as TdApi.File).local; local = state
                queryStarted?.let { startup.queried(SystemClock.elapsedRealtime() - it) }
                bytes = available(state,position,piece.fileSize)
            }
            if (bytes > 0 && state != null) {
                try {
                    if (path != state.path || handle == null) { resetHandle(); handle = RandomAccessFile(state.path,"r"); path = state.path }
                    val h = handle!!; h.seek(position)
                    val n = h.read(target,offset,minOf(desired.toLong(),bytes).toInt())
                    if (n > 0) {
                        if (startup.collecting) {
                            val rangeId = rangeRequests.takeIf { position >= requestedStart && position < requestedEnd }
                            startup.read(n, rangeId, SystemClock.elapsedRealtime())
                        }
                        val tick = System.nanoTime()
                        if (tick - lastStatus >= 500_000_000L) { status = "File ${piece.fileId} / byte ${position + n} · downloaded ${state.downloadedSize / 1048576} MiB"; lastStatus = tick }
                        return n
                    }
                } catch (_: IOException) { /* TDLib may rename a completed file. Refresh path. */ }
                resetHandle(); local = null
            }
            val now = System.nanoTime()
            if (now >= deadline) throw IOException("Timed out waiting for byte $position in file ${piece.fileId}")
            if (position < requestedStart || position >= requestedEnd || (now - lastRequest > 3_000_000_000L && state?.isDownloadingActive != true)) {
                // Recycle only on a cache miss, just before a new range request.
                // Existing Media3 samples remain untouched. Re-read state after
                // TDLib acknowledges deletion; never trust the former file handle.
                val candidate = state
                val tick = SystemClock.elapsedRealtime()
                val free = if (recycleCache) cacheRoot.usableSpace else Long.MAX_VALUE
                if (recycleCache && (aggressive || free < 512 * StreamCachePolicy.MIB) && candidate != null && StreamCachePolicy.shouldRecycle(
                        MediaCache.allocated(candidate.path),free,
                        candidate.isDownloadingCompleted,bytes,tick-lastRecycle,aggressive)) {
                    lastRecycle = tick; recycleCount++
                    status = "Recycling cached ranges for file ${piece.fileId}"
                    resetHandle(); clearRange()
                    MediaCache.release(client,piece.fileId,cacheRoot)
                    waitForCache(piece.fileId); checkOpen()
                }
                val limit = minOf(window, piece.fileSize-position)
                if (limit <= 0) throw IOException("Invalid file range")
                rangeRequests++
                if (startup.collecting) startup.requested(rangeRequests, position, SystemClock.elapsedRealtime())
                local = (Telegram.call(TdApi.DownloadFile(piece.fileId,32,position,limit,false)) { closed.get() } as TdApi.File).local
                if (startup.collecting) startup.acknowledged(rangeRequests, SystemClock.elapsedRealtime())
                requestedStart = position; requestedEnd = position+limit; lastRequest = now
                status = "Buffering file ${piece.fileId} @ $position"
            }
            try { Telegram.awaitFile(piece.fileId) } catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw IOException("Interrupted",e) }
        }
    }
    /** Cancel before waiting for synchronized read; do not delete data while a file is being read. */
    fun cancel() { closed.set(true) }
    override fun close() {
        cancel()
        synchronized(this) { resetHandle(); releaseFile(activeId); activeId = -1; clearRange() }
    }
}
