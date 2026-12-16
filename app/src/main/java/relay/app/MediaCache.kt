package relay.app

import android.system.Os
import android.util.Log
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** TDLib owns its cache. Never unlink/truncate files behind its back. All deletion
 * requests retain a barrier until TDLib acknowledges them, including after a timeout.
 * Readers wait only for their own file or a bulk cleanup. */
internal object MediaCache {
    private data class Key(val client: Client, val id: Int)
    private val pending = mutableMapOf<Key, CountDownLatch>()
    private fun finish(key: Key) = synchronized(this) { pending.remove(key)?.countDown(); Unit }
    private fun begin(key: Key): Boolean = synchronized(this) {
        if (pending.containsKey(key)) false else { pending[key] = CountDownLatch(1); true }
    }
    private fun sameClient(c: Client) = Telegram.cacheClient() === c
    private fun report(result: TdApi.Object, label: String) {
        if (result is TdApi.Error) Log.w("RelayCache", "$label: ${result.code} ${result.message}")
        else Log.d("RelayCache", "$label acknowledged")
    }
    fun allocated(path: String?): Long = if (path.isNullOrEmpty()) 0L else runCatching { Os.stat(path).st_blocks * 512L }.getOrDefault(0L)
    fun release(client: Client?, id: Int, root: File) {
        if (client == null || id < 0 || !sameClient(client)) return
        val key = Key(client,id)
        if (!begin(key)) return
        // Cancel first, then inspect fresh state. Do not delete files being uploaded,
        // generated, or which cannot be retrieved again. Only owned cache paths.
        try {
            client.send(TdApi.CancelDownloadFile(id,false)) { cancel ->
                if (cancel is TdApi.Error || !sameClient(client)) { finish(key); return@send }
                try {
                    client.send(TdApi.GetFile(id)) get@{ result ->
                        val f = result as? TdApi.File
                        val eligible = f != null && sameClient(client) && runCatching {
                            val l = f.local
                            l.canBeDownloaded && l.canBeDeleted && !l.isDownloadingActive &&
                                !f.remote.isUploadingActive && f.remote.id.isNotBlank() && l.path.isNotBlank() &&
                                File(l.path).canonicalPath.startsWith(root.canonicalPath + File.separator)
                        }.getOrDefault(false)
                        if (!eligible) { finish(key); return@get }
                        try { client.send(TdApi.DeleteFile(id)) { deleted -> report(deleted,"Evict $id"); finish(key) } }
                        catch (e: Exception) { Log.w("RelayCache","Delete request failed",e); finish(key) }
                    }
                } catch (e: Exception) { Log.w("RelayCache","GetFile failed",e); finish(key) }
            }
        } catch (e: Exception) { Log.w("RelayCache","Cancel request failed",e); finish(key) }
    }
    /** Called only by the Media3 loader, never the main thread. A timeout does not
     * remove an outstanding deletion barrier: no read may race a late deletion. */
    @Throws(IOException::class)
    fun awaitIdle(client: Client?, fileId: Int, allFiles: Boolean, cancelled: () -> Boolean) {
        if (client == null) return
        val deadline = System.nanoTime() + 12_000_000_000L
        while (true) {
            if (cancelled() || Thread.currentThread().isInterrupted) throw IOException("Stream cancelled")
            val next = synchronized(this) { if(allFiles) pending.entries.firstOrNull { it.key.client === client }?.value else pending[Key(client,-1)] ?: pending[Key(client,fileId)] } ?: return
            if (System.nanoTime() >= deadline) throw IOException("Timed out waiting for TDLib cache cleanup")
            try { next.await(100,TimeUnit.MILLISECONDS) } catch (e: InterruptedException) {
                Thread.currentThread().interrupt(); throw IOException("Stream cancelled",e)
            }
        }
    }
    // Explicit user action only; the UI forbids it during playback. Exclude Saved
    // Messages and unassigned files to protect the history sync's documents.
    fun clean(done: (String) -> Unit) {
        val client = Telegram.cacheClient(); val account = Telegram.accountId
        if (client == null || account == 0L) { done("Telegram is not ready"); return }
        val key = Key(client,-1)
        if (!begin(key)) { done("Cache cleanup already running"); return }
        try {
            val query = TdApi.OptimizeStorage().apply {
                size = 0L; ttl = -1; count = -1; immunityDelay = 0
                fileTypes = arrayOf<TdApi.FileType>(TdApi.FileTypeDocument(),TdApi.FileTypeVideo(),TdApi.FileTypeAudio())
                chatIds = longArrayOf(); excludeChatIds = longArrayOf(account,0L)
                returnDeletedFileStatistics = true; chatLimit = 0
            }
            client.send(query) { result ->
                report(result,"Clean media cache"); finish(key)
                val message = if (result is TdApi.StorageStatistics) "Cache cleanup complete · ${result.size / 1048576} MiB reported removed"
                    else if (result is TdApi.Error) "Cache cleanup failed: ${result.code} ${result.message}"
                    else "Cache cleanup finished"
                done(message)
            }
        } catch (e: Exception) { finish(key); done("Cache cleanup failed: ${e.message}") }
    }
    // Drop references to closed sessions; their callbacks cannot target a new Client.
    fun forget(client: Client?) = synchronized(this) {
        val keys = pending.keys.filter { it.client === client }
        keys.forEach { pending.remove(it)?.countDown() }
    }
}
