package relay.app

import android.content.Context
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import relay.core.HistoryRecord
import relay.core.HistorySource
import relay.core.historyPosition
import relay.core.visibleHistory
import relay.core.nextHistoryTimestamp
import relay.core.mergeHistory
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Opt-in, local-first history. Only writes to the authenticated user's Saved Messages. */
object HistorySync {
    private const val MARKER = "RelayHistoryV1"
    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val MAX_DEVICES = 32
    private val compactor = Executors.newSingleThreadExecutor()
    private val worker = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)
    private val again = AtomicBoolean(false)
    @Volatile var status = "Not synchronized"; private set
    private fun prefs(c: Context, account: Long) = c.getSharedPreferences("relay-history-$account", Context.MODE_PRIVATE)
    // UI observes only the active account's local snapshots, not the network.
    internal fun currentHistoryPreferences(c: Context): android.content.SharedPreferences? =
        Telegram.accountId.takeIf { it != 0L }?.let { prefs(c,it) }
    @Synchronized private fun device(c: Context): String {
        val p = c.getSharedPreferences("relay-history-device", Context.MODE_PRIVATE)
        return p.getString("id",null) ?: UUID.randomUUID().toString().also { check(p.edit().putString("id",it).commit()) }
    }
    fun enabled(c: Context): Boolean = Telegram.accountId.let { it != 0L && prefs(c,it).getBoolean("enabled",false) }
    fun enable(c: Context, value: Boolean) {
        val account = Telegram.accountId; if (account == 0L) return
        prefs(c,account).edit().putBoolean("enabled",value).apply()
        if(value) request(c) else status = "Disabled"
    }
    /** Additional raw source identifiers require separate, per-account opt-in. */
    fun sharesSources(c: Context): Boolean = Telegram.accountId.let { it != 0L && prefs(c,it).getBoolean("shareSources",false) }
    fun shareSources(c: Context, value: Boolean) {
        val account = Telegram.accountId; if(account == 0L) return
        prefs(c,account).edit().putBoolean("shareSources",value).also { if(!value) it.remove("library") }.apply()
        request(c)
    }
    fun library(c: Context): Boolean = sharesSources(c) && prefs(c,Telegram.accountId).getBoolean("library",false)
    fun shareLibrary(c: Context, value: Boolean) {
        val account = Telegram.accountId
        if(account == 0L || value && !sharesSources(c)) return
        prefs(c,account).edit().putBoolean("library",value).apply()
        request(c)
    }
    private fun decodeSource(o: JSONObject, key: String): HistorySource? = runCatching {
        val source = o.optJSONObject("source") ?: return null
        val ids = source.getJSONArray("messages"); val sizes = source.getJSONArray("sizes")
        if(ids.length() !in 1..64 || ids.length() != sizes.length()) return null
        HistorySource(source.getLong("chat"),(0 until ids.length()).map { ids.getLong(it) },
            (0 until sizes.length()).map { sizes.getLong(it) }).takeIf { it.matches(key) }
    }.getOrNull()
    private fun decode(json: String, expectedDevice: String? = null): List<HistoryRecord> {
        require(json.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        val root = JSONObject(json); require(root.getInt("version") == 1)
        if(expectedDevice != null) require(root.getString("device") == expectedDevice)
        val a = root.getJSONArray("entries"); require(a.length() <= 2000)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val key = o.getString("key")
            val deleted = o.optBoolean("deleted",false)
            HistoryRecord(key,o.getString("name"),o.getLong("position"),o.getLong("duration"),o.getLong("updated"),o.getString("device"),o.getBoolean("completed"),
                if(deleted) null else decodeSource(o,key),deleted).also {
                require(it.key.matches(Regex("[a-f0-9]{64}")) && it.name.length <= 512 && it.position >= 0 && it.duration >= 0 && it.updated > 0 && it.device.matches(Regex("[a-f0-9-]{36}")))
                if(expectedDevice != null) require(it.device == expectedDevice)
            }
        }
    }
    private fun encode(records: Collection<HistoryRecord>, device: String, includeSources: Boolean = true): String {
        val prefix = "{\"version\":1,\"device\":" + JSONObject.quote(device) + ",\"entries\":["
        val body = StringBuilder(prefix)
        var used = prefix.toByteArray(Charsets.UTF_8).size + 2
        var count = 0
        for(r in records.take(2000)) {
            val o = JSONObject().put("key",r.key).put("name",r.name).put("position",r.position).put("duration",r.duration)
                .put("updated",r.updated).put("device",r.device).put("completed",r.completed)
            if(r.deleted) o.put("deleted",true)
            if(includeSources && !r.deleted) r.source?.takeIf { it.matches(r.key) }?.let { source ->
                o.put("source",JSONObject().put("chat",source.chatId).put("messages",JSONArray(source.messageIds)).put("sizes",JSONArray(source.sizes)))
            }
            var row = o.toString()
            var bytes = row.toByteArray(Charsets.UTF_8).size + if(count == 0) 0 else 1
            if (used + bytes > MAX_BYTES && o.has("source")) {
                o.remove("source"); row = o.toString()
                bytes = row.toByteArray(Charsets.UTF_8).size + if(count == 0) 0 else 1
            }
            if(used + bytes > MAX_BYTES) break
            if(count++ > 0) body.append(',')
            body.append(row); used += bytes
        }
        return body.append("]}").toString()
    }
    // SharedPreferences strings are immutable. Reuse decoded snapshots until a writer replaces one.
    private data class Snapshot(val json: String, val rows: List<HistoryRecord>)
    private var cachedAccount = 0L
    private val slots = mutableMapOf<String,Snapshot>()
    private var index: Map<String,HistoryRecord>? = null
    @Synchronized private fun read(c: Context, account: Long, slot: String): List<HistoryRecord> {
        if(cachedAccount != account) {
            cachedAccount = account
            slots.clear()
            index = null
        }
        val raw = prefs(c,account).getString(slot,null).orEmpty()
        slots[slot]?.takeIf { it.json == raw }?.let { return it.rows }
        val rows = if(raw.isEmpty()) emptyList() else runCatching { decode(raw) }.getOrDefault(emptyList())
        slots[slot] = Snapshot(raw,rows)
        index = null
        return rows
    }
    private fun all(c: Context, account: Long): Map<String,HistoryRecord> {
        val own = read(c,account,"own")
        val merged = read(c,account,"merged")
        val recent = read(c,account,"recent")
        return index ?: mergeHistory(own,merged,recent).associateBy { it.key }.also { index = it }
    }
    @Synchronized fun entries(c: Context): List<HistoryRecord> {
        val a = Telegram.accountId; if(a == 0L) return emptyList()
        return visibleHistory(all(c,a).values)
    }
    @Synchronized fun position(c: Context, key: String): Long? {
        val a = Telegram.accountId; if(a == 0L) return null
        return historyPosition(all(c,a)[key])
    }
    @Synchronized fun record(c: Context, key: String, name: String, position: Long, duration: Long, completed: Boolean,
        source: HistorySource? = null, account: Long = Telegram.accountId) {
        if(account == 0L || Telegram.accountId != account || !Telegram.isReady()) return
        val previous = all(c,account)[key]
        val id = device(c)
        val r = HistoryRecord(key,name.take(512),position.coerceAtLeast(0),duration.coerceAtLeast(0),
            nextHistoryTimestamp(System.currentTimeMillis(),previous?.updated),id,completed,source?.takeIf { it.matches(key) })
        save(c,account,id,r)
    }
    @Synchronized fun remove(c: Context, account: Long, key: String, name: String, legacyKey: String?) {
        if(account == 0L || Telegram.accountId != account || !Telegram.isReady()) return
        val previous = all(c,account)[key]
        val id = device(c)
        val reset = HistoryRecord(key,name.take(512),0,0,nextHistoryTimestamp(System.currentTimeMillis(),previous?.updated),id,false,deleted = true)
        save(c,account,id,reset)
        // The tombstone also masks remote/older legacy positions; remove the
        // locally known legacy key immediately when we have it.
        val old = c.getSharedPreferences("history",Context.MODE_PRIVATE)
        val mapped = old.getString("stable:$key",null)
        val edit = old.edit().remove("stable:$key")
        legacyKey?.let { edit.remove(it) }; mapped?.let { edit.remove(it) }
        edit.apply()
        request(c)
    }
    private fun save(c: Context, a: Long, id: String, r: HistoryRecord) {
        // A small journal makes the last checkpoint visible immediately and survives process exit.
        val recent = mergeHistory(read(c,a,"recent"),listOf(r))
        prefs(c,a).edit().putString("recent",encode(recent,id)).apply()
        val app = c.applicationContext
        compactor.execute { compact(app,a,id) }
    }

    private fun compact(c: Context,a: Long,id: String) {
        val p = prefs(c,a)
        val journal = p.getString("recent",null) ?: return
        val old = p.getString("own",null)
        val recent = runCatching { decode(journal,id) }.getOrNull() ?: return
        val previous = old?.let { runCatching { decode(it,id) }.getOrNull() ?: return } ?: emptyList()
        val next = encode(mergeHistory(previous,recent),id)
        synchronized(this) {
            // A concurrent checkpoint schedules another pass and includes this journal.
            if(p.getString("recent",null) == journal && p.getString("own",null) == old)
                p.edit().putString("own",next).remove("recent").apply()
        }
    }
    private fun own(c: Context,a: Long) = mergeHistory(read(c,a,"own"),read(c,a,"recent"))
    fun isRunning() = running.get()
    fun request(context: Context) {
        val c = context.applicationContext
        if (!enabled(c) || !Telegram.isReady()) return
        if (!running.compareAndSet(false,true)) { again.set(true); return }
        worker.execute {
            try {
                do {
                    again.set(false)
                    val a = Telegram.accountId
                    if(a == 0L || !enabled(c)) break
                    status = "Synchronizing…"
                    try { sync(c,a); status = "Synchronized" } catch(e: Exception) { status = "Pending: ${e.javaClass.simpleName}" }
                } while(again.get())
            } finally { running.set(false); if(again.getAndSet(false)) request(c) }
        }
    }
    /** Give cloud progress a short chance to arrive, without ever blocking playback on Telegram. */
    fun beforePlayback(context: Context, done: () -> Unit) {
        if(!enabled(context)) { done(); return }
        request(context)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val deadline = android.os.SystemClock.elapsedRealtime() + 2000
        handler.post(object: Runnable {
            override fun run() {
                if(!running.get() || android.os.SystemClock.elapsedRealtime() >= deadline) done()
                else handler.postDelayed(this,100)
            }
        })
    }
    private fun checkAccount(c: Context, a: Long) { check(Telegram.isReady() && Telegram.accountId == a && enabled(c)) { "Account changed or sync disabled" } }
    private fun sync(c: Context, a: Long) {
        checkAccount(c,a)
        val chat = (Telegram.call(TdApi.CreatePrivateChat(a,false)) as TdApi.Chat).id
        val id = device(c); val snapshots = linkedMapOf<String,TdApi.Message>(); var from = 0L
        // Search by exact protocol marker and then validate the entire caption. Never touch unrelated messages.
        for (pageIndex in 0 until 10) {
            checkAccount(c,a)
            val q = TdApi.SearchChatMessages().apply { chatId = chat; query = MARKER; fromMessageId = from; offset = 0; limit = 100; filter = TdApi.SearchMessagesFilterDocument() }
            val page = Telegram.call(q) as TdApi.FoundChatMessages
            for(m in page.messages) {
                val doc = m.content as? TdApi.MessageDocument ?: continue
                val caption = doc.caption.text
                val owner = caption.removePrefix("$MARKER ")
                if(caption != "$MARKER $owner" || !owner.matches(Regex("[a-f0-9-]{36}")) || doc.document.fileName != "relay-history-$owner.json" || doc.document.document.size !in 1L..MAX_BYTES.toLong()) continue
                if(m.sendingState != null) continue
                if (snapshots.size < MAX_DEVICES || owner == id) snapshots.putIfAbsent(owner,m)
            }
            val next = page.nextFromMessageId
            if(next == 0L || next == from) break
            from = next
        }
        if(library(c)) LibrarySync.migrate(c,a)
        var incoming = emptyList<HistoryRecord>()
        for((owner,m) in snapshots) {
            checkAccount(c,a)
            val doc = (m.content as TdApi.MessageDocument).document.document
            val file = Telegram.call(TdApi.DownloadFile(doc.id,8,0,0,true)) as TdApi.File
            if(!file.local.isDownloadingCompleted) throw IllegalStateException("History download incomplete")
            val f = File(file.local.path); if(f.length() !in 1L..MAX_BYTES.toLong()) continue
            val raw = f.readText(Charsets.UTF_8)
            val rows = runCatching { decode(raw,owner) }.getOrNull() ?: continue
            incoming = mergeHistory(incoming,rows)
            if(library(c)) JSONObject(raw).optJSONArray("library")?.let { LibrarySync.merge(c,a,it) }
        }
        var includedSources = false
        val progress = synchronized(this) {
            checkAccount(c,a)
            val local = own(c,a)
            prefs(c,a).edit().putString("merged",encode(mergeHistory(read(c,a,"merged"),local,incoming),id)).apply()
            includedSources = prefs(c,a).getBoolean("shareSources",false)
            encode(local,id,includedSources)
        }
        val includeRequested = includedSources && library(c)
        val hasHistory = synchronized(this) { own(c,a).isNotEmpty() }
        val includedLibrary = includeRequested && hasHistory
        val own = if(includedLibrary) {
            val extra = LibrarySync.export(c,a)
            val combined = progress.dropLast(1) + ",\"library\":" + extra + "}"
            require(combined.toByteArray().size <= MAX_BYTES)
            combined
        } else progress
        val localPrefs = prefs(c,a)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(own.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
        if(!hasHistory || localPrefs.getString("uploaded",null) == digest && snapshots.containsKey(id)) return
        // If a first upload was accepted but not confirmed before timeout, avoid creating another message while it is pending.
        val pending = localPrefs.getLong("pending",0L)
        if(pending != 0L && snapshots[id] == null) {
            val pendingState = runCatching { (Telegram.call(TdApi.GetMessage(chat,pending)) as TdApi.Message).sendingState }.getOrNull()
            if(pendingState is TdApi.MessageSendingStatePending) throw IllegalStateException("Previous upload pending")
            // Successful sends replace the temporary message ID. Give search indexing time before retrying.
            if(System.currentTimeMillis() - localPrefs.getLong("pendingAt",0L) < 120000 && pendingState !is TdApi.MessageSendingStateFailed) throw IllegalStateException("Waiting for previous upload")
        }
        checkAccount(c,a)
        if(includedSources && !prefs(c,a).getBoolean("shareSources",false)) return
        if(includedLibrary && !library(c)) return
        val outDir = File(c.cacheDir,"relay-history-out/$digest").apply { mkdirs() }
        val file = File(outDir,"relay-history-$id.json"); file.writeText(own,Charsets.UTF_8)
        val inputDocument = TdApi.InputDocument().apply {
            document = TdApi.InputFileLocal(file.absolutePath)
            thumbnail = null
            disableContentTypeDetection = true
        }
        val content = TdApi.InputMessageDocument().apply {
            document = inputDocument
            caption = TdApi.FormattedText("$MARKER $id", emptyArray())
        }
        val previous = snapshots[id]
        if(previous != null) {
            val edited = Telegram.call(TdApi.EditMessageMedia(chat,previous.id,null,content)) as TdApi.Message
            check(edited.sendingState == null)
        } else {
            // A successful sendMessage response can still be pending; do not mark it uploaded until TDLib confirms it.
            val result = Telegram.call(TdApi.SendMessage().apply { chatId = chat; inputMessageContent = content }) as TdApi.Message
            if(result.sendingState != null) {
                localPrefs.edit().putLong("pending",result.id).putLong("pendingAt",System.currentTimeMillis()).commit()
                Telegram.awaitMessageSent(result.id,chat)
            }
        }
        checkAccount(c,a)
        localPrefs.edit().putString("uploaded",digest).remove("pending").remove("pendingAt").apply()
        // TDLib has confirmed the server-side update, so the staging copy is no longer needed.
        outDir.deleteRecursively()
    }
}
