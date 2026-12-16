package relay.app

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import relay.core.RemoteFile
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CopyOnWriteArrayList
import java.io.File
import java.security.SecureRandom
import android.util.Base64

/** Own account, private app files, no proprietary credentials or third-party services. */
object Telegram {
    @Volatile private var native: Client? = null
    @Volatile var closedForExit = false; private set
    fun hasClient() = native != null
    internal fun cacheClient(): Client? = native?.takeIf { isReady() }
    fun isReady() = native != null && !closedForExit && auth is TdApi.AuthorizationStateReady
    @Synchronized fun closeForExit() {
        closedForExit = true
        networkHandler.removeCallbacks(networkChanged)
        networkCallback?.let { callback -> runCatching { connectivity?.unregisterNetworkCallback(callback) } }
        networkCallback = null; networkCallbackRegistered = false
        lastNetwork = null; lastNetworkClient = null; lastPausedAt = -1L
        runCatching {
            native?.send(TdApi.Close()) { result ->
                if (result is TdApi.Error) android.util.Log.w("RelayNetwork", "Close failed: ${result.code}")
            }
        }.onFailure { android.util.Log.w("RelayNetwork", "Close request failed", it) }
    }
    @Volatile var connectionState: TdApi.ConnectionState? = null; private set
    private val networkHandler by lazy { Handler(Looper.getMainLooper()) }
    private var connectivity: ConnectivityManager? = null
    private var networkCallbackRegistered = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private data class NetworkSnapshot(val network: Network?, val transport: String, val validated: Boolean)
    private var lastNetwork: NetworkSnapshot? = null
    private var lastNetworkClient: Client? = null
    private var lastPausedAt = -1L
    private val networkChanged = Runnable { refreshNetwork(false) }
    // Query the current default network outside the ConnectivityManager callback.
    // Debounce transitions so an old network's onLost cannot override its replacement.
    private fun scheduleNetworkRefresh() {
        networkHandler.removeCallbacks(networkChanged)
        networkHandler.postDelayed(networkChanged, 250)
    }
    @Synchronized private fun watchNetwork(context: Context) {
        if (networkCallbackRegistered) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        connectivity = cm
        try {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = scheduleNetworkRefresh()
                override fun onLost(network: Network) = scheduleNetworkRefresh()
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = scheduleNetworkRefresh()
            }
            cm.registerDefaultNetworkCallback(callback, networkHandler)
            networkCallback = callback
            networkCallbackRegistered = true
        } catch (_: Exception) { /* Foreground refresh remains available. */ }
    }
    @Synchronized private fun refreshNetwork(force: Boolean): Boolean {
        val client = native ?: return false
        if (!isReady()) return false
        val cm = connectivity ?: return false
        return try {
            val network = cm.activeNetwork
            val caps = network?.let { cm.getNetworkCapabilities(it) }
            val transport = when {
                network == null -> "none"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true -> "other"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "mobile"
                else -> "other"
            }
            val snapshot = NetworkSnapshot(network, transport, caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
            if (force || client !== lastNetworkClient || snapshot != lastNetwork) {
                val type: TdApi.NetworkType = when (transport) {
                    "none" -> TdApi.NetworkTypeNone()
                    "wifi" -> TdApi.NetworkTypeWiFi()
                    "mobile" -> TdApi.NetworkTypeMobile()
                    else -> TdApi.NetworkTypeOther()
                }
                client.send(TdApi.SetNetworkType(type)) { result ->
                    if (result is TdApi.Error) android.util.Log.w("RelayNetwork", "SetNetworkType failed: ${result.code}")
                }
                lastNetwork = snapshot; lastNetworkClient = client
                android.util.Log.d("RelayNetwork", "Network refresh: $transport; forced=$force")
            }
            network != null
        } catch (e: Exception) { android.util.Log.w("RelayNetwork", "Network refresh failed: ${e.javaClass.simpleName}"); false }
    }
    // Activities hand off quickly during normal browsing/playback. Do not reopen
    // connections for every such transition; refresh after a genuine pause instead.
    @Synchronized fun activityPaused() { lastPausedAt = SystemClock.elapsedRealtime() }
    @Synchronized fun activityResumed() {
        val now = SystemClock.elapsedRealtime()
        val slept = lastPausedAt >= 0 && now - lastPausedAt >= 1500
        lastPausedAt = -1L
        refreshNetwork(slept || connectionState !is TdApi.ConnectionStateReady)
    }
    fun reconnect(): Boolean = refreshNetwork(true)
    fun connectionLabel(): String = when (connectionState) {
        is TdApi.ConnectionStateReady -> "connected"
        is TdApi.ConnectionStateWaitingForNetwork -> "waiting for network"
        is TdApi.ConnectionStateConnecting -> "connecting"
        is TdApi.ConnectionStateConnectingToProxy -> "connecting to proxy"
        is TdApi.ConnectionStateUpdating -> "synchronizing"
        else -> "unknown"
    }
    @Volatile var accountId: Long = 0; private set
    @Volatile var auth: TdApi.AuthorizationState? = null; private set
    @Volatile var authError: String? = null; private set
    private val sentMessages = java.util.concurrent.ConcurrentHashMap<Pair<Long,Long>, Boolean>()
    fun awaitMessageSent(oldId: Long, chat: Long) {
        val key = chat to oldId
        val end = System.nanoTime() + 12_000_000_000L
        while (System.nanoTime() < end) {
            sentMessages.remove(key)?.let { check(it) { "History upload failed" }; return }
            Thread.sleep(100)
        }
        throw IOException("History upload not confirmed yet")
    }
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    fun observe(listener: () -> Unit) { listeners.add(listener) }
    fun remove(listener: () -> Unit) { listeners.remove(listener) }
    private fun notifyAuth() { listeners.forEach { it() } }
    @Synchronized fun start(context: Context, id: Int, hash: String) {
        if (native != null) return
        closedForExit = false
        require(id > 0 && hash.matches(Regex("[0-9a-fA-F]{32}")))
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("session", Context.MODE_PRIVATE)
        val key = prefs.getString("dbKey", null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: ByteArray(32).also {
            SecureRandom().nextBytes(it); check(prefs.edit().putString("dbKey", Base64.encodeToString(it, Base64.NO_WRAP)).commit())
        }
        val dir = File(app.filesDir, "tdlib").apply { mkdirs() }
        val files = File(dir, "files").apply { mkdirs() }
        Client.execute(TdApi.SetLogVerbosityLevel(0))
        auth = null; authError = null; connectionState = null
        watchNetwork(app)
        val client = Client.create({ obj ->
            if (obj is TdApi.UpdateMessageSendSucceeded || obj is TdApi.UpdateMessageSendFailed) {
                if(sentMessages.size > 64) sentMessages.clear()
                when(obj) {
                    is TdApi.UpdateMessageSendSucceeded -> sentMessages[obj.message.chatId to obj.oldMessageId] = true
                    is TdApi.UpdateMessageSendFailed -> sentMessages[obj.message.chatId to obj.oldMessageId] = false
                }
            }
            if (obj is TdApi.UpdateConnectionState) {
                val wasReady = connectionState is TdApi.ConnectionStateReady
                connectionState = obj.state
                if (!wasReady && obj.state is TdApi.ConnectionStateReady && accountId != 0L) HistorySync.request(app)
            }
            if (obj is TdApi.UpdateAuthorizationState) {
                auth = obj.authorizationState; authError = null
                if (auth !is TdApi.AuthorizationStateReady) accountId = 0
                else {
                    networkHandler.post { refreshNetwork(false) }
                    send(TdApi.GetMe()) { me -> if (me is TdApi.User && isReady()) { accountId = me.id; HistorySync.request(app) } }
                }
                if (auth is TdApi.AuthorizationStateClosed) { MediaCache.forget(native); native = null }
                notifyAuth()
            }
        }, null, null)
        native = client
        // Read initial state after client has been published; authorization updates may arrive immediately.
        send(TdApi.GetAuthorizationState()) { result ->
            if (result is TdApi.AuthorizationStateWaitTdlibParameters && (auth is TdApi.AuthorizationStateWaitTdlibParameters || auth == null)) {
                send(TdApi.SetTdlibParameters().apply {
                    databaseDirectory = dir.absolutePath; filesDirectory = files.absolutePath
                    databaseEncryptionKey = key; useFileDatabase = true; useChatInfoDatabase = true
                    useMessageDatabase = true; useSecretChats = false; apiId = id; apiHash = hash
                    systemLanguageCode = "en"; deviceModel = Build.MODEL; systemVersion = Build.VERSION.RELEASE; applicationVersion = BuildConfig.VERSION_NAME
                }) { r -> if (r is TdApi.Error) { authError = "${r.code}: ${r.message}"; notifyAuth() } }
            } else if (auth == null && result is TdApi.AuthorizationState) { auth = result; notifyAuth() }
        }
    }
    fun send(query: TdApi.Function<*>, callback: (TdApi.Object) -> Unit = {}) {
        val c = native ?: throw IllegalStateException("TDLib not started")
        // Generated TDLib Client uses a generic function type, with a non-generic ResultHandler.
        c.send(query) { callback(it) }
    }
    fun authorize(query: TdApi.Function<*>) {
        authError = null
        send(query) { if (it is TdApi.Error) { authError = "${it.code}: ${it.message}"; notifyAuth() } }
    }
    @Throws(IOException::class) fun call(query: TdApi.Function<*>, cancelled: () -> Boolean = { false }): TdApi.Object {
        val result = AtomicReference<TdApi.Object>(); val done = CountDownLatch(1)
        send(query) { result.set(it); done.countDown() }
        try {
            val deadline = System.nanoTime() + 12_000_000_000L
            while (!done.await(100, TimeUnit.MILLISECONDS)) {
                if (cancelled()) throw IOException("Request cancelled")
                if (System.nanoTime() >= deadline) throw TdRequestTimeout()
            }
        }
        catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw IOException("Request interrupted", e) }
        val obj = result.get()
        if (obj is TdApi.Error) throw TdException(obj.code, obj.message)
        return obj
    }
    fun chats(limit: Int): List<TdApi.Chat> {
        fun knownIds() = (call(TdApi.GetChats(TdApi.ChatListMain(), limit)) as TdApi.Chats).chatIds
        var ids = knownIds()
        // Avoid a potentially network-bound LoadChats if TDLib already has enough rows.
        if (ids.size < limit) {
            try { call(TdApi.LoadChats(TdApi.ChatListMain(), (limit - ids.size).coerceIn(1,100))) }
            catch (e: TdException) { if (e.code != 404) throw e }
            ids = knownIds()
        }
        return ids.map { call(TdApi.GetChat(it)) as TdApi.Chat }
    }
    /** Bounded metadata search across the chat, including forum topics. Never downloads media. */
    fun probableMedia(chatId: Long, cancelled: () -> Boolean): Boolean {
        val filters = arrayOf<TdApi.SearchMessagesFilter>(TdApi.SearchMessagesFilterVideo(), TdApi.SearchMessagesFilterDocument())
        for (kind in filters) {
            var from = 0L
            for (pageIndex in 0 until 2) {
                if (cancelled()) throw IOException("Catalog scan cancelled")
                val q = TdApi.SearchChatMessages().apply {
                    this.chatId = chatId; query = ""; fromMessageId = from; offset = 0; limit = 50; filter = kind
                }
                val page = call(q,cancelled) as TdApi.FoundChatMessages
                for (m in page.messages) {
                    val video = m.content as? TdApi.MessageVideo
                    if (video != null && relay.core.ChatCatalogPolicy.probable(video.video.fileName,video.video.video.size,true)) return true
                    val document = m.content as? TdApi.MessageDocument
                    if (document != null && relay.core.ChatCatalogPolicy.probable(document.document.fileName,document.document.document.size)) return true
                }
                val next = page.nextFromMessageId
                if (next == 0L || next == from) break
                from = next
            }
        }
        return false // no qualifying file in the bounded sample, not proof of absence
    }
    data class Topic(val id: Long, val name: String, val legacy: Boolean)
    // TDLib changed forum topic IDs from message-thread IDs to forum-topic IDs.
    // Reflection is confined to this compatibility adapter; no guessed conversions.
    fun topics(chatId: Long): List<Topic> {
        val q = TdApi.GetForumTopics().apply { this.chatId = chatId; query = ""; limit = 100 }
        val response = call(q)
        val topics = response.javaClass.getField("topics").get(response) as Array<*>
        return topics.mapNotNull { item ->
            val info = item?.javaClass?.getField("info")?.get(item) ?: return@mapNotNull null
            val name = info.javaClass.getField("name").get(info) as String
            val modern = runCatching { (info.javaClass.getField("forumTopicId").get(info) as Number).toLong() }.getOrNull()
            if (modern != null) Topic(modern,name,false) else Topic((info.javaClass.getField("messageThreadId").get(info) as Number).toLong(),name,true)
        }
    }
    private fun topicHistory(chat: Long, topic: Topic, from: Long): TdApi.Function<*> {
        val clazz = Class.forName("org.drinkless.tdlib.TdApi\$" + if (topic.legacy) "GetMessageThreadHistory" else "GetForumTopicHistory")
        val fn = clazz.getDeclaredConstructor().newInstance()
        clazz.getField("chatId").setLong(fn, chat)
        if (topic.legacy) clazz.getField("messageId").setLong(fn, topic.id) else clazz.getField("forumTopicId").setInt(fn, topic.id.toInt())
        clazz.getField("fromMessageId").setLong(fn, from); clazz.getField("offset").setInt(fn, 0); clazz.getField("limit").setInt(fn, 100)
        return fn as TdApi.Function<*>
    }
    fun history(chat: Long, topic: Topic?, from: Long): Array<TdApi.Message> {
        val query = if (topic == null) TdApi.GetChatHistory(chat, from, 0, 100, false) else topicHistory(chat, topic, from)
        return (call(query) as TdApi.Messages).messages
    }
    fun file(message: TdApi.Message, scope: String): RemoteFile? {
        val content = message.content
        val (file, name) = when (content) {
            is TdApi.MessageDocument -> content.document.document to content.document.fileName
            is TdApi.MessageVideo -> content.video.video to content.video.fileName.ifBlank { "video-${message.id}.mp4" }
            is TdApi.MessageAudio -> content.audio.audio to content.audio.fileName.ifBlank { "audio-${message.id}.mp3" }
            else -> return null
        }
        if (file.size <= 0 || name.isBlank()) return null
        return RemoteFile(file.id, name, file.size, scope, message.id)
    }
}
class TdException(val code: Int, message: String): IOException("TDLib $code: $message")

class TdRequestTimeout : IOException("TDLib request timed out")
