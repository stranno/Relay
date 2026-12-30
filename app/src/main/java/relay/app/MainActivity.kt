package relay.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.drinkless.tdlib.TdApi
import relay.core.Catalog
import relay.core.ChatCatalogPolicy
import relay.core.MediaEntry
import relay.core.RemoteFile
import relay.core.historyKey
import relay.core.HistoryRecord
import relay.core.HistorySource
import relay.core.Episodes
import relay.core.NextEpisodeMode
import relay.core.nextEpisodeSeconds
import relay.core.FoldSplit
import relay.core.progressPercent
import java.util.concurrent.Executors
import java.util.Locale

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val updater by lazy { Updater(this) }
    private var updateChecked = false
    private val green = Color.rgb(131,217,155)
    private val muted = Color.rgb(151,171,187)
    private val bg = Color.rgb(16,20,24)
    private lateinit var root: LinearLayout
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var body: LinearLayout
    private lateinit var menu: LinearLayout
    private lateinit var menuScroll: HorizontalScrollView
    private var fold: RelayFold? = null
    private var browserSplit: FoldSplit? = null
    private var playLaunchSerial = 0L
    private val foldObserver = FoldObserver(this) { next -> fold = next; refreshFold() }
    private var screen = "auth"
    private var chat: TdApi.Chat? = null
    private var topic: Telegram.Topic? = null
    private var chats = listOf<TdApi.Chat>()
    // Only explicitly pinned chats outside the loaded page need extra GetChat calls.
    private val pinWorker = Executors.newSingleThreadExecutor()
    private var pinJob: java.util.concurrent.Future<*>? = null
    @Volatile private var pinEpoch = 0
    private var catalogAccount = 0L
    private val attemptedPinned = mutableSetOf<Long>()
    private var displayedChats = emptyList<TdApi.Chat>()
    private fun catalogPrefs(account: Long) = getSharedPreferences("catalog-$account",Context.MODE_PRIVATE)
    private fun chatPreferences(account: Long = Telegram.accountId): ChatCatalogPolicy.Selection {
        if(account == 0L) return ChatCatalogPolicy.Selection()
        val prefs = catalogPrefs(account)
        fun ids(key: String) = prefs.getStringSet(key,emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()
        return ChatCatalogPolicy.Selection(ids("pins"),ids("hidden"))
    }
    private fun migrateCatalog(account: Long) {
        if(account == 0L) return
        val prefs = catalogPrefs(account)
        if(prefs.getBoolean("manualCatalogV1",false)) return
        val edit = prefs.edit().remove("showAll")
        prefs.all.keys.filter { it.startsWith("hint:") }.forEach { edit.remove(it) }
        edit.putBoolean("manualCatalogV1",true).apply()
    }
    private fun visibleChats(): List<TdApi.Chat> {
        val selection = chatPreferences()
        return ChatCatalogPolicy.ordered(chats.filter { c ->
            (screen != "chats" && c.id == chat?.id) || selection.visible(c.id)
        }, { it.id },selection.pins)
    }
    private fun chatRow(c: TdApi.Chat, current: Boolean = false, pinned: Set<Long> = chatPreferences().pins): Row = Row(
        c.title, if(c.id in pinned) "Pinned" else "", current = current) { openChat(c) }
    private fun stopPinLookup() {
        pinEpoch++; pinJob?.cancel(true); pinJob = null
    }
    private fun refreshChatRows() {
        if (screen != "chats" || exiting || isDestroyed || isFinishing) return
        val lv = listView ?: return
        val selected = displayedChats.getOrNull(lv.selectedItemPosition)?.id
        val first = displayedChats.getOrNull(lv.firstVisiblePosition)?.id
        val top = lv.getChildAt(0)?.top ?: 0
        val next = visibleChats()
        displayedChats = next
        val pinned = chatPreferences().pins
        lv.adapter = rowAdapter(next.map { chatRow(it,pinned = pinned) })
        bindChatClicks(lv)
        if (lv.isInTouchMode) {
            val idx = next.indexOfFirst { it.id == first }.coerceAtLeast(0)
            if(next.isNotEmpty()) lv.setSelectionFromTop(idx,top)
        } else if(next.isNotEmpty()) lv.setSelection(next.indexOfFirst { it.id == selected }.coerceAtLeast(0))
        status.text = catalogStatus(next.size)
    }
    private fun catalogStatus(visible: Int) = "$visible/${chats.size} chats · ${chatPreferences().hidden.size} hidden"
    private fun bindChatClicks(lv: ListView) {
        lv.setOnItemClickListener { _,_,index,_ -> displayedChats.getOrNull(index)?.let { openChat(it) } }
        lv.setOnItemLongClickListener { _,_,index,_ -> displayedChats.getOrNull(index)?.let { chatActions(it) }; true }
    }
    private fun startPinLookup() {
        if (!active || exiting || screen != "chats" || busy || PlayerActivity.hasActivePlayback() || !Telegram.isReady()) return
        val account = Telegram.accountId
        if(account == 0L) return
        if(catalogAccount != account) {
            stopPinLookup(); attemptedPinned.clear(); catalogAccount = account
            migrateCatalog(account); refreshChatRows()
        }
        if(pinJob?.isDone == false) return
        val selection = chatPreferences(account)
        val missing = selection.pins.filter { id -> selection.visible(id) && id !in attemptedPinned && chats.none { it.id == id } }
        if(missing.isEmpty()) return
        val epoch = ++pinEpoch
        pinJob = pinWorker.submit {
            fun cancelled() = Thread.currentThread().isInterrupted || pinEpoch != epoch || Telegram.accountId != account || !Telegram.isReady()
            for(id in missing) {
                if(cancelled()) break
                val result = runCatching { Telegram.call(TdApi.GetChat(id), ::cancelled) as TdApi.Chat }.getOrNull()
                if(cancelled()) break
                runOnUiThread {
                    if(pinEpoch == epoch && Telegram.accountId == account && active && screen == "chats" && !exiting) {
                        attemptedPinned.add(id)
                        if(result != null && id in chatPreferences(account).pins && chats.none { it.id == id }) {
                            chats = chats + result; refreshChatRows()
                        }
                    }
                }
            }
        }
    }
    private fun saveChatPreferences(account: Long, selection: ChatCatalogPolicy.Selection) {
        if(account == 0L || Telegram.accountId != account || exiting) return
        val prefs = catalogPrefs(account)
        val edit = prefs.edit()
            .putStringSet("pins",selection.pins.map { it.toString() }.toSet())
            .putStringSet("hidden",selection.hidden.map { it.toString() }.toSet())
        // Titles are optional display labels only; identity and decisions use Long IDs.
        val saved = selection.pins + selection.hidden
        prefs.all.keys.filter { it.startsWith("label:") && it.substringAfter(':').toLongOrNull() !in saved }.forEach { edit.remove(it) }
        chats.filter { it.id in saved }.forEach { edit.putString("label:${it.id}",it.title) }
        edit.apply()
        stopPinLookup(); attemptedPinned.clear(); refreshChatRows(); startPinLookup()
    }
    private fun generalSettings() {
        if(Telegram.accountId == 0L) { status.text = "Waiting for account information"; return }
        AlertDialog.Builder(this).setTitle(getString(R.string.general))
            .setItems(arrayOf(getString(R.string.manage_pinned), getString(R.string.manage_hidden), getString(R.string.account_security), getString(R.string.remote_apps), getString(R.string.devices), getString(R.string.session_stats),getString(R.string.interface_language))) { _,index ->
                when(index) { 0 -> manageChats(true); 1 -> manageChats(false); 2 -> privacyDialog(); 3 -> RemoteLaunch.showSettings(this); 4 -> RelayPlayback.settings(this)
                    6 -> InterfaceLanguage.choose(this)
                    5 -> AlertDialog.Builder(this).setTitle(getString(R.string.session_stats))
                        .setMessage(PlaybackDiagnostics.lastSummary ?: getString(R.string.no_stats))
                        .setPositiveButton(getString(R.string.close),null).show()
                }
            }.setPositiveButton(getString(R.string.close),null).show()
    }
    private fun manageChatsMenu() {
        if(Telegram.accountId == 0L) { status.text = "Waiting for account information"; return }
        AlertDialog.Builder(this).setTitle(getString(R.string.manage_chats))
            .setItems(arrayOf("Pin / unpin chats", "Hide / restore chats")) { _,index -> manageChats(index == 0) }
            .setPositiveButton(getString(R.string.close),null).show()
    }
    private fun manageChats(pin: Boolean) {
        val account = Telegram.accountId
        if(account == 0L) { status.text = "Waiting for account information"; return }
        val before = chatPreferences(account)
        val selected = (if(pin) before.pins else before.hidden).toMutableSet()
        val byId = chats.associateBy { it.id }
        val ids = (selected.sorted() + (if(pin) chats.filter { before.visible(it.id) } else chats).map { it.id }).distinct()
        val prefs = catalogPrefs(account)
        val names = ids.map { id -> byId[id]?.title ?: prefs.getString("label:$id",null) ?: "Chat $id" }
        val duplicates = names.groupingBy { it }.eachCount()
        val labels = ids.mapIndexed { i,id -> if((duplicates[names[i]] ?: 0) > 1) "${names[i]} ($id)" else names[i] }
        AlertDialog.Builder(this).setTitle(if(pin) "Pin chats to top" else "Hide chats (uncheck to restore)")
            .setMultiChoiceItems(labels.toTypedArray(), BooleanArray(ids.size) { ids[it] in selected }) { _, index, checked ->
                if(checked) selected.add(ids[index]) else selected.remove(ids[index])
            }.setNegativeButton(getString(R.string.cancel),null).setPositiveButton("Save") { _,_ ->
                if(Telegram.accountId == account) {
                    val latest = chatPreferences(account)
                    val updated = if(pin) latest.withPins(selected) else latest.withHidden(selected)
                    saveChatPreferences(account,updated)
                }
            }.show()
    }
    private fun chatActions(c: TdApi.Chat) {
        val account = Telegram.accountId
        if(account == 0L) return
        val pinned = c.id in chatPreferences(account).pins
        AlertDialog.Builder(this).setTitle(c.title).setItems(arrayOf(if(pinned) "Unpin chat" else "Pin chat", "Hide chat")) { _,index ->
            if(Telegram.accountId == account) {
                val current = chatPreferences(account)
                val next = if(index == 0) current.withPins(if(pinned) current.pins - c.id else current.pins + c.id)
                    else current.withHidden(current.hidden + c.id)
                saveChatPreferences(account,next)
            }
        }.show()
    }
    private var topics = listOf<Telegram.Topic>()
    private val files = linkedMapOf<Pair<String,Int>,RemoteFile>()
    private var from = 0L
    private var exhausted = false
    private var busy = false
    private var token = 0
    private var chatLimit = 100
    private var query = ""
    private var entryKeys = java.util.IdentityHashMap<MediaEntry,String?>()
    private var byKey = emptyMap<String,MediaEntry>()
    private var entries = listOf<MediaEntry>()
        set(value) {
            field = value
            entryKeys.clear()
            byKey = buildMap {
                for(entry in value) {
                    val key = calculateKey(entry)
                    entryKeys[entry] = key
                    if(key != null && entry.issue == null) put(key,entry)
                }
            }
        }
    private var listView: ListView? = null
    private var sideListView: ListView? = null
    private var focusContentOnNextRender = false
    private var savedPosition = 0
    private var active = false
    private var exiting = false
    private var historyPrefs: SharedPreferences? = null
    private var progressByKey = emptyMap<String,HistoryRecord>()
    private val historyListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == "own" || key == "merged" || key == "recent") refreshFileProgress()
    }
    private fun stopWatchingHistory() {
        historyPrefs?.unregisterOnSharedPreferenceChangeListener(historyListener)
        historyPrefs = null
    }
    private fun watchHistory() {
        if (!active || screen != "files") return
        val next = HistorySync.currentHistoryPreferences(this)
        if (historyPrefs !== next) {
            stopWatchingHistory()
            historyPrefs = next
            next?.registerOnSharedPreferenceChangeListener(historyListener)
        }
    }
    private fun refreshFileProgress() {
        if (!active || screen != "files" || isFinishing || isDestroyed) return
        val next = HistorySync.entries(this).associateBy { it.key }
        if (next != progressByKey) {
            progressByKey = next
            (listView?.adapter as? BaseAdapter)?.notifyDataSetChanged()
        }
    }
    private var readySeen = false
    private var qrRequested = false
    private var switchToPhone = false
    private var phonePreferred = false
    private val authListener: () -> Unit = { runOnUiThread { if (!exiting && !isFinishing && !isDestroyed) renderAuth() } }
    private val prefs by lazy { getSharedPreferences("session", Context.MODE_PRIVATE) }
    private fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
    private fun text(s: String, size: Float = 16f, color: Int = Color.WHITE) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER_VERTICAL
    }
    private fun focusBg() = StateListDrawable().apply {
        fun shape(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(4).toFloat() }
        addState(intArrayOf(android.R.attr.state_focused),shape(Color.rgb(38,65,75)))
        addState(intArrayOf(android.R.attr.state_pressed),shape(Color.rgb(47,76,85)))
        addState(intArrayOf(),shape(bg))
    }
    private fun button(label: String, run: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; typeface = Typeface.MONOSPACE; setTextColor(green); minHeight = dp(48); setPadding(dp(10),0,dp(10),0); background = focusBg(); setOnClickListener { run() }
    }
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(InterfaceLanguage.wrap(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); makeShell()
        phonePreferred = prefs.getBoolean("phonePreferred", false)
        Telegram.observe(authListener)
        connectSavedOrBuiltIn()
    }
    private val privacyNotice = "Relay is an independent, experimental client using the Telegram API via TDLib, not affiliated with Telegram. Login links a full Telegram cloud session, not a read-only permission. Relay lists chats, retrieves chat messages to identify media and downloads selected files. TDLib may cache other account information. Optional history sync writes playback metadata to Saved Messages (not end-to-end encrypted); it is off by default on new installations. Existing sync choices are preserved. No independent security audit has been completed. A secondary account is recommended. Use only content you are authorized to access and follow Telegram's API terms. Revoke this session in Telegram Settings > Devices. Never share login QR codes, codes or passwords."
    private fun openInformation(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url))) }
            .onFailure { AlertDialog.Builder(this).setTitle("Open on another device").setMessage(url).setPositiveButton("OK",null).show() }
    }
    private fun privacyDialog() {
        AlertDialog.Builder(this).setTitle(getString(R.string.account_security)).setMessage(privacyNotice)
            .setNeutralButton("Privacy policy") { _,_ -> openInformation("https://github.com/stranno/Relay/blob/main/PRIVACY.md") }
            .setNegativeButton("API terms") { _,_ -> openInformation("https://core.telegram.org/api/terms") }
            .setPositiveButton(getString(R.string.close),null).show()
    }
    private fun showPrivacyNotice() {
        screen = "auth"; clear("RELAY / before login","Review before connecting to Telegram")
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(text(privacyNotice,16f,muted))
        content.addView(button("Privacy and API terms") { privacyDialog() })
        content.addView(button("Continue to Telegram") {
            if (prefs.edit().putBoolean("privacyNoticeV1",true).commit()) connectSavedOrBuiltIn()
            else status.text = "Could not save your choice; please retry"
        })
        content.addView(button("Exit") { exitApp() })
        body.addView(ScrollView(this).apply { addView(content); isFillViewport = true },LinearLayout.LayoutParams(-1,-1))
    }
    private fun protectionUnavailable() {
        screen = "auth"; clear("RELAY / session protection","Unable to unlock the protected session. No data has been erased.")
        body.addView(text("Unlock the device if needed, then retry or restart Relay. If the problem persists, revoke Relay's session using Telegram Settings > Devices before clearing Relay's app data in Android settings. Clearing data removes local history, preferences and cache and requires login again.",16f,muted))
        body.addView(button("Retry") { connectSavedOrBuiltIn() })
        body.addView(button("Exit") { exitApp() })
    }
    private fun connectSavedOrBuiltIn() {
        if (!prefs.getBoolean("privacyNoticeV1",false)) { showPrivacyNotice(); return }
        if (Telegram.hasClient()) { renderAuth(); return }
        val saved = try { SessionSecrets.credentials(this) } catch (_: SessionSecrets.Unavailable) { protectionUnavailable(); return }
        if (saved != null) start(saved.id,saved.hash)
        else if (BuildConfig.TELEGRAM_API_ID > 0 && BuildConfig.TELEGRAM_API_HASH.isNotBlank())
            start(BuildConfig.TELEGRAM_API_ID,BuildConfig.TELEGRAM_API_HASH,remember = true)
        else credentials()
    }
    private fun makeShell() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg); setPadding(dp(16),dp(10),dp(16),dp(8)) }
        title = text("RELAY / ${BuildConfig.VERSION_NAME}",19f,green); root.addView(title,LinearLayout.LayoutParams(-1,dp(48)))
        menu = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        menuScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(menu) }; root.addView(menuScroll)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; root.addView(body,LinearLayout.LayoutParams(-1,0,1f))
        status = text("",13f,muted); root.addView(status,LinearLayout.LayoutParams(-1,dp(48)))
        setContentView(root)
        root.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> refreshFold() }
    }
    private fun bookSplit(): FoldSplit? = browserSplit?.takeIf {
        it.vertical && it.fits(dp(240)) && (screen == "topics" || screen == "files")
    }
    private fun refreshFold() {
        if(!::root.isInitialized || exiting || isDestroyed || isFinishing) return
        val next = fold?.split(root)
        if(next == browserSplit) return
        browserSplit = next
        applyBrowserFold()
        // Only re-layout loaded rows; do not discover chats or start a history scan.
        if(!busy) when(screen) {
            "files" -> showFiles()
            "topics" -> { rememberPrimarySelection(); showTopics(preserveSelection = true) }
        }
    }
    private fun applyBrowserFold() {
        if(!::root.isInitialized) return
        val baseX = dp(16); val baseTop = dp(10); val baseBottom = dp(8)
        val split = browserSplit
        val book = bookSplit()
        var left = baseX; var right = baseX; var top = baseTop; var bottom = baseBottom
        if(split != null && book == null) {
            if(split.vertical) {
                if(split.largerBefore) right += split.gap+split.after else left += split.before+split.gap
            } else {
                if(split.largerBefore) bottom += split.gap+split.after else top += split.before+split.gap
            }
        }
        if(root.paddingLeft != left || root.paddingRight != right || root.paddingTop != top || root.paddingBottom != bottom)
            root.setPadding(left,top,right,bottom)
        // Keep navigation and text out of a physical hinge; the content panels span both safe regions.
        for(v in listOf(title,menuScroll,status)) {
            val lp = v.layoutParams as LinearLayout.LayoutParams
            val width = if(book == null) ViewGroup.LayoutParams.MATCH_PARENT else ((if(book.largerBefore) book.before else book.after)-baseX).coerceAtLeast(1)
            val gravity = if(book != null && !book.largerBefore) Gravity.RIGHT else Gravity.LEFT
            if(lp.width != width || lp.gravity != gravity) {
                lp.width = width; lp.gravity = gravity; v.layoutParams = lp
            }
        }
    }
    private fun clear(header: String, message: String = "") { if(screen != "files") { stopWatchingHistory(); progressByKey = emptyMap() }; title.text = header; status.text = message; menu.removeAllViews(); body.removeAllViews(); listView = null; sideListView = null; applyBrowserFold() }
    private fun action(label: String, run: () -> Unit) { menu.addView(button(label,run)) }
    private fun start(id: Int, hash: String, remember: Boolean = false) {
        try {
            if (remember) SessionSecrets.saveCredentials(this,id,hash)
            Telegram.start(this,id,hash); renderAuth()
        }
        catch (_: SessionSecrets.Unavailable) { protectionUnavailable() }
        catch (e: Exception) { clear("RELAY / startup",e.message.orEmpty()); action("Retry") { connectSavedOrBuiltIn() } }
        catch (e: LinkageError) { clear("RELAY / native library error",e.message.orEmpty()) }
    }
    private fun credentials() {
        clear("RELAY / Telegram API", "Application credentials are protected in private app storage.")
        body.addView(text("Create your API credentials at my.telegram.org. Use your own API ID and hash.",16f,muted))
        val id = EditText(this).apply { hint = "API ID"; inputType = InputType.TYPE_CLASS_NUMBER; importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO }
        val hash = EditText(this).apply { hint = "API hash"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO }
        body.addView(id); body.addView(hash); body.addView(button(getString(R.string.connect)) {
            val number = id.text.toString().toIntOrNull(); val value = hash.text.toString().trim()
            if (number == null || number <= 0 || !value.matches(Regex("[0-9a-fA-F]{32}"))) status.text = "Invalid API credentials" else start(number,value,remember = true)
        })
    }
    private fun prompt(label: String, secret: Boolean = false, number: Boolean = false, authentication: Boolean = false, run: (String) -> Unit) {
        val edit = EditText(this).apply {
            isSingleLine = true
            inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else if(number) InputType.TYPE_CLASS_PHONE else InputType.TYPE_CLASS_TEXT
            if (authentication) {
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                imeOptions = imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            }
        }
        val dialog = AlertDialog.Builder(this).setTitle(label).setView(edit).setNegativeButton(getString(R.string.cancel),null)
            .setPositiveButton("OK") { _,_ -> run(if(secret) edit.text.toString() else edit.text.toString().trim()) }.create()
        if (authentication) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        if (authentication) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    private fun preferPhone(value: Boolean) {
        phonePreferred = value
        prefs.edit().putBoolean("phonePreferred",value).apply()
    }
    private fun requestQr() {
        if (Telegram.auth !is TdApi.AuthorizationStateWaitPhoneNumber) return
        preferPhone(false); qrRequested = true
        status.text = "Requesting login QR from Telegram…"
        body.removeAllViews()
        body.addView(text("Waiting for Telegram…",16f,muted))
        Telegram.authorize(TdApi.RequestQrCodeAuthentication(longArrayOf()))
    }
    private fun showLoginQr(link: String) {
        body.addView(text("On another device, open Telegram → Settings → Devices → Link Desktop Device. Never share this login QR.",16f,muted))
        val image = ImageView(this).apply {
            contentDescription = "Telegram login QR code"
            scaleType = ImageView.ScaleType.CENTER
        }
        // Generate exactly at the available pixel size, keeping the QR quiet zone
        // and integer-size modules. Do not interpolate a small QR on a TV.
        fun render(width: Int, height: Int) {
            val size = minOf(width,height,1024)
            if (size < 64) return
            try {
                val code = QRCodeWriter().encode(link,BarcodeFormat.QR_CODE,size,size)
                val pixels = IntArray(size*size) { if(code[it%size,it/size]) Color.BLACK else Color.WHITE }
                val bitmap = Bitmap.createBitmap(pixels,size,size,Bitmap.Config.ARGB_8888)
                bitmap.density = resources.displayMetrics.densityDpi
                image.setImageDrawable(BitmapDrawable(resources,bitmap).apply { setFilterBitmap(false) })
            } catch (e: Exception) { status.text = "Could not display login QR: ${e.javaClass.simpleName}" }
        }
        image.addOnLayoutChangeListener { _,l,t,r,b,ol,ot,orr,ob ->
            if (r-l != orr-ol || b-t != ob-ot) render(r-l,b-t)
        }
        body.addView(image,LinearLayout.LayoutParams(-1,0,1f))
        body.addView(button("Use phone number instead") {
            AlertDialog.Builder(this).setMessage("Cancel this pending QR login and restart with a phone number? Do not scan the QR after confirming.")
                .setNegativeButton(getString(R.string.cancel),null).setPositiveButton("Continue") { _,_ ->
                    if (Telegram.auth is TdApi.AuthorizationStateWaitOtherDeviceConfirmation) {
                        preferPhone(true); switchToPhone = true; status.text = "Cancelling pending QR login…"
                        body.removeAllViews()
                        body.addView(text("Cancelling pending QR login…",16f,muted))
                        // TDLib does not accept SetAuthenticationPhoneNumber in the QR state.
                        // Reset only this still-unauthenticated instance; never do so in Ready.
                        Telegram.authorize(TdApi.Destroy())
                    }
                }.show()
        })
    }
    private fun renderAuth() {
        if (!prefs.getBoolean("privacyNoticeV1",false)) { showPrivacyNotice(); return }
        val state = Telegram.auth
        if (Telegram.closedForExit && Telegram.hasClient()) {
            screen = "auth"; clear("RELAY / closing previous session", "Waiting for TDLib to close…")
            return
        }
        if (state !is TdApi.AuthorizationStateWaitPhoneNumber) qrRequested = false
        if (state is TdApi.AuthorizationStateReady) {
            switchToPhone = false
            if (!readySeen) { readySeen = true; showChats(true); if (!updateChecked) { updateChecked = true; updater.autoCheck() } }
            else if (screen == "chats") startPinLookup()
            return
        }
        if (readySeen) { stopPinLookup(); attemptedPinned.clear(); catalogAccount = 0L; chats = emptyList(); topics = emptyList(); files.clear(); entries = emptyList(); chat = null; topic = null; token++; getSharedPreferences("history",Context.MODE_PRIVATE).edit().clear().apply() }
        readySeen = false; screen = "auth"; clear("RELAY / login",Telegram.authError ?: "Connect directly to Telegram")
        fun authButton(label: String, secret: Boolean = false, number: Boolean = false, fn: (String) -> TdApi.Function<*>) {
            body.addView(button(label) { prompt(label,secret,number,authentication = true) { Telegram.authorize(fn(it)) } })
        }
        when (state) {
            is TdApi.AuthorizationStateClosed -> {
                if (switchToPhone || Telegram.closedForExit) { switchToPhone = false; connectSavedOrBuiltIn(); return }
                body.addView(button(getString(R.string.reconnect)) { connectSavedOrBuiltIn() })
                body.addView(button("Change credentials") { credentials() })
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                val pending = qrRequested && Telegram.authError == null
                if (!phonePreferred && !qrRequested && Telegram.authError == null) {
                    requestQr()
                } else if (pending) {
                    body.addView(text("Waiting for Telegram…",16f,muted))
                } else {
                    body.addView(button("Login with QR") { requestQr() })
                    authButton("Phone number (+country code)",number=true) {
                        preferPhone(true); TdApi.SetAuthenticationPhoneNumber(it,null)
                    }
                }
            }
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> {
                if (switchToPhone && Telegram.authError == null) {
                    body.addView(text("Cancelling pending QR login…",16f,muted))
                } else {
                    switchToPhone = false
                    showLoginQr(state.link)
                }
            }
            is TdApi.AuthorizationStateWaitCode -> authButton("Telegram login code",number=true) { TdApi.CheckAuthenticationCode(it) }
            is TdApi.AuthorizationStateWaitPassword -> authButton("Two-step verification password",secret=true) { TdApi.CheckAuthenticationPassword(it) }
            is TdApi.AuthorizationStateWaitEmailAddress -> authButton("Email address") { TdApi.SetAuthenticationEmailAddress(it) }
            is TdApi.AuthorizationStateWaitEmailCode -> authButton("Email verification code",number=true) { TdApi.CheckAuthenticationEmailCode(TdApi.EmailAddressAuthenticationCode(it)) }
            else -> body.addView(text("${state?.javaClass?.simpleName ?: "Starting TDLib"}\n${Telegram.authError ?: ""}",16f,muted))
        }
    }
    private data class Row(val top: String,val bottom: String = "",val progress: (() -> HistoryRecord?)? = null,val current: Boolean = false,
        val longPress: (() -> Unit)? = null,val run: () -> Unit)
    private fun rowAdapter(items: List<Row>) = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val row = recycled as? LinearLayout ?: LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(58); setPadding(dp(12),dp(7),dp(12),dp(7))
                addView(text("",17f)); addView(text("",13f,muted))
                val bar = ProgressBar(this@MainActivity,null,android.R.attr.progressBarStyleHorizontal).apply {
                    isIndeterminate = false; max = 100; isFocusable = false; isClickable = false
                    progressTintList = ColorStateList.valueOf(green)
                    progressBackgroundTintList = ColorStateList.valueOf(Color.rgb(53,64,73))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                addView(bar,LinearLayout.LayoutParams(-1,dp(6)).apply { topMargin = dp(4) })
            }
            val item = items[position]
            val record = item.progress?.invoke()
            val percent = progressPercent(record)
            val label = when {
                item.progress == null -> ""
                record == null -> "No tracked progress"
                record.completed -> "Completed · 100%"
                percent == null -> "Position ${formatPosition(record.position)} · duration unknown"
                else -> "$percent% · ${formatPosition(record.position)} / ${formatPosition(record.duration)}"
            }
            // An opened chat is independent of the transient D-pad selector.
            (row.getChildAt(0) as TextView).apply {
                text = if(item.current) "> ${item.top}" else item.top
                setTextColor(if(item.current) green else Color.WHITE)
            }
            (row.getChildAt(1) as TextView).apply {
                text = listOf(item.bottom,label).filter { it.isNotEmpty() }.joinToString(" · ")
                visibility = if(text.isEmpty()) View.GONE else View.VISIBLE
            }
            (row.getChildAt(2) as ProgressBar).apply {
                // Always reset recycled rows, including chat rows and unknown durations.
                progress = percent ?: 0
                visibility = if(item.progress != null && percent != null) View.VISIBLE else View.GONE
            }
            return row
        }
    }
    private fun formatPosition(ms: Long): String {
        val seconds = ms.coerceAtLeast(0L) / 1000
        return String.format(Locale.ROOT,"%d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60)
    }
    private fun rows(target: LinearLayout, items: List<Row>, primary: Boolean = true, selection: Int? = null): ListView {
        val lv = ListView(this).apply { id = View.generateViewId(); dividerHeight = dp(1); isFocusable = true; setItemsCanFocus(false); setSelector(android.graphics.drawable.ColorDrawable(Color.rgb(38,65,75))) }
        lv.adapter = rowAdapter(items)
        lv.setOnItemClickListener { _,_,index,_ -> if(primary) savedPosition = if(lv.isInTouchMode) lv.firstVisiblePosition else index; items[index].run() }
        if(items.any { it.longPress != null }) lv.setOnItemLongClickListener { _,_,index,_ ->
            items.getOrNull(index)?.longPress?.let { it(); true } ?: false
        }
        target.addView(lv,LinearLayout.LayoutParams(-1,0,1f))
        if(primary) listView = lv else sideListView = lv
        if(items.isNotEmpty()) lv.setSelection((selection ?: if(primary) savedPosition else 0).coerceIn(0,items.lastIndex))
        return lv
    }
    private fun wide() = resources.configuration.screenWidthDp >= 720
    private fun focusContent(lv: ListView) {
        // Never steal touch focus; wait until the primary panel has content.
        if(lv.count == 0) return
        focusContentOnNextRender = false
        if(!lv.isInTouchMode) lv.requestFocus()
    }
    private fun rememberPrimarySelection() {
        if(focusContentOnNextRender) return
        listView?.let { lv ->
            savedPosition = lv.selectedItemPosition.takeIf { it >= 0 } ?: lv.firstVisiblePosition
            if(lv.hasFocus()) focusContentOnNextRender = true
        }
    }
    private fun splitBody(right: List<Row>, sideFocus: Int? = null) {
        val book = bookSplit()
        if (book == null && (browserSplit != null || !wide())) {
            val primary = rows(body,right)
            if(focusContentOnNextRender) focusContent(primary)
            return
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            if(book != null) layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        body.addView(layout,LinearLayout.LayoutParams(-1,0,1f))
        // Show adjacent hierarchy levels, not the root chat list at every depth.
        val topicSidebar = screen == "files" && topic != null && topics.isNotEmpty()
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(text(if(topicSidebar) "# TOPICS" else "# CHATS",14f,green)) }
        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(text(if(screen == "topics") "# TOPICS" else "# FILES",14f,green)) }
        if(book == null) {
            layout.addView(side,LinearLayout.LayoutParams(0,-1,1f)); layout.addView(main,LinearLayout.LayoutParams(0,-1,2f))
        } else {
            // Reserve exactly the physical gap (zero for a seamless separating fold).
            layout.addView(side,LinearLayout.LayoutParams((book.before-root.paddingLeft).coerceAtLeast(1),-1))
            layout.addView(View(this),LinearLayout.LayoutParams(book.gap,-1))
            layout.addView(main,LinearLayout.LayoutParams(0,-1,1f))
        }
        val visibleChats = visibleChats()
        val pinned = chatPreferences().pins
        val sideRows = if(topicSidebar) topics.map { t ->
            Row(t.name,current = t.id == topic?.id) {
                // Selecting the active topic must not discard the loaded file index.
                if(t.id == topic?.id) listView?.let { focusContent(it) } else openFiles(t)
            }
        } else visibleChats.map { c -> chatRow(c,c.id == chat?.id,pinned) }
        val activeIndex = if(topicSidebar) topics.indexOfFirst { it.id == topic?.id }
            else visibleChats.indexOfFirst { it.id == chat?.id }
        val sidebar = rows(side,sideRows,false,sideFocus ?: activeIndex.coerceAtLeast(0))
        val primary = rows(main,right)
        if(right.isNotEmpty() && sideRows.isNotEmpty()) { sidebar.nextFocusRightId = primary.id; primary.nextFocusLeftId = sidebar.id }
        if(focusContentOnNextRender && right.isNotEmpty()) focusContent(primary)
        else if(sideFocus != null && !sidebar.isInTouchMode && sidebar.count > 0) sidebar.requestFocus()
    }
    private fun <T> task(work: () -> T, done: (T) -> Unit) {
        if (busy) return; busy = true; val current = token; status.text = "[TDLib] Loading…"
        worker.execute {
            // All calls through task() are read-only catalog operations. Never
            // replay writes (history uploads, authentication, logout) here.
            val account = Telegram.accountId
            val result = runCatching {
                try { work() } catch (e: TdRequestTimeout) {
                    if (Thread.currentThread().isInterrupted || !Telegram.isReady() || Telegram.accountId != account || !Telegram.reconnect()) throw e
                    runOnUiThread { if (!isDestroyed && !isFinishing && current == token) status.text = "[TDLib] Reconnecting; retrying…" }
                    work()
                }
            }
            runOnUiThread {
                if (exiting || isDestroyed || isFinishing) return@runOnUiThread
                busy = false
                if (current != token) return@runOnUiThread
                result.onSuccess(done).onFailure { status.text = "[ERROR] ${it.message} · ${Telegram.connectionLabel()}" }
            }
        }
    }
    private fun playbackOverlays() {
        if (!PlayerActivity.supportsGestures(this)) {
            AlertDialog.Builder(this).setTitle(getString(R.string.playback_settings)).setItems(arrayOf("Overlays, audio and cache",getString(R.string.next),getString(R.string.tracks_global))) { _,index ->
                when(index) { 0 -> playbackOptions(); 1 -> episodeSettings(); else -> TrackDefaults.settings(this) }
            }.setNegativeButton(getString(R.string.close),null).show()
            return
        }
        val settings = getSharedPreferences("playback",Context.MODE_PRIVATE)
        val mode = PlaybackScreenMode.from(settings.getString("screenMode",null))
        val doubleTap = settings.getBoolean("doubleTapSeek",false)
        AlertDialog.Builder(this).setTitle(getString(R.string.playback_settings))
            .setItems(arrayOf("Screen mode: ${mode.label}",
                "Seek controls: ${if(doubleTap) "Double-tap seek" else "Native player buttons"}",
                "Overlays, audio, gestures and cache",getString(R.string.next),getString(R.string.tracks_global))) { _,index ->
                when(index) {
                    0 -> {
                        val modes = PlaybackScreenMode.available()
                        AlertDialog.Builder(this).setTitle("Screen mode")
                            .setSingleChoiceItems(modes.map { it.label }.toTypedArray(),modes.indexOf(mode)) { dialog,choice ->
                                settings.edit().putString("screenMode",modes[choice].key).apply()
                                dialog.dismiss(); playbackOverlays()
                            }.setNegativeButton(getString(R.string.cancel),null).show()
                    }
                    1 -> AlertDialog.Builder(this).setTitle("Seek controls")
                        .setSingleChoiceItems(arrayOf("Native player buttons","Double-tap seek"),if(doubleTap) 1 else 0) { dialog,choice ->
                            settings.edit().putBoolean("doubleTapSeek",choice == 1).apply()
                            dialog.dismiss(); playbackOverlays()
                        }.setNegativeButton(getString(R.string.cancel),null).show()
                    2 -> playbackOptions()
                    3 -> episodeSettings()
                    4 -> TrackDefaults.settings(this)
                }
            }.setPositiveButton(getString(R.string.close),null).show()
    }
    private fun episodeSettings() {
        val settings = getSharedPreferences("playback",Context.MODE_PRIVATE)
        val mode = NextEpisodeMode.from(settings.getString("nextEpisodeMode",null))
        val seconds = nextEpisodeSeconds(settings.getInt("nextEpisodeSeconds",15))
        val preload = settings.getBoolean("nextEpisodePrefetch",true)
        AlertDialog.Builder(this).setTitle(getString(R.string.next)).setItems(arrayOf(
            "Mode: ${mode.label}","Show before ending: $seconds seconds","Preload next episode: ${if(preload) "On" else "Off"}"
        )) { _,index ->
            when(index) {
                0 -> AlertDialog.Builder(this).setTitle("Next episode mode").setSingleChoiceItems(
                    NextEpisodeMode.entries.map { it.label }.toTypedArray(),mode.ordinal) { d,i ->
                    settings.edit().putString("nextEpisodeMode",NextEpisodeMode.entries[i].key).apply(); d.dismiss(); episodeSettings()
                }.setNegativeButton(getString(R.string.cancel),null).show()
                1 -> {
                    val values = listOf(5,15,30)
                    AlertDialog.Builder(this).setTitle("Show before ending").setSingleChoiceItems(values.map { "$it seconds" }.toTypedArray(),values.indexOf(seconds)) { d,i ->
                        settings.edit().putInt("nextEpisodeSeconds",values[i]).apply(); d.dismiss(); episodeSettings()
                    }.setNegativeButton(getString(R.string.cancel),null).show()
                }
                2 -> { settings.edit().putBoolean("nextEpisodePrefetch",!preload).apply(); episodeSettings() }
            }
        }.setNegativeButton(getString(R.string.close),null).show()
    }
    private fun playbackOptions() {
        val settings = getSharedPreferences("playback",Context.MODE_PRIVATE)
        val pip = PlayerActivity.supportsPip(this)
        val options = mutableListOf("showDebug" to "Diagnostics (DBG)", "showClock" to "Clock")
        if (pip) options.add("autoPip" to "Picture-in-picture on Home")
        if (PlayerActivity.supportsGestures(this)) {
            options.add("touchGestures" to "Touch brightness / volume gestures")
            options.add("tabletop" to "Foldables: tabletop playback")
        }
        options.add("preferFfmpegAudio" to "Prefer FFmpeg audio (compatibility)")
        options.add("limitCache" to "Limit streaming disk cache")
        options.add("legacyCache" to "Legacy aggressive cache (benchmark only)")
        val keys = options.map { it.first }.toTypedArray()
        val labels = options.map { it.second }.toTypedArray()
        val checked = BooleanArray(keys.size) { settings.getBoolean(keys[it], keys[it] in setOf("autoPip","touchGestures","limitCache","tabletop")) }
        AlertDialog.Builder(this).setTitle(if(PlayerActivity.supportsGestures(this)) "Overlays, audio, gestures and cache" else getString(R.string.playback_settings))
            .setMultiChoiceItems(labels, checked) { _, index, enabled ->
                settings.edit().putBoolean(keys[index], enabled).apply()
            }
            .setPositiveButton(getString(R.string.close),null).show()
    }
    private fun cleanMediaCache() {
        if (busy || PlayerActivity.hasActivePlayback()) { status.text = "Close playback before cleaning the cache"; return }
        AlertDialog.Builder(this).setTitle(getString(R.string.clear_cache))
            .setMessage("Remove eligible local cached media outside Saved Messages? Telegram messages, login and playback history are not deleted. Media will be downloaded again when needed.")
            .setNegativeButton(getString(R.string.cancel),null).setPositiveButton("Clean") { _,_ ->
                if (busy || PlayerActivity.hasActivePlayback()) return@setPositiveButton
                busy = true; status.text = "[TDLib] Cleaning media cache…"
                MediaCache.clean { message -> runOnUiThread {
                    if (!exiting && !isDestroyed && !isFinishing) { busy = false; status.text = message }
                } }
            }.show()
    }
    private fun showChats(refresh: Boolean = false) {
        if(refresh) { stopPinLookup(); attemptedPinned.clear() }
        screen = "chats"; displayedChats = visibleChats(); clear("RELAY / chats", catalogStatus(displayedChats.size))
        action(getString(R.string.refresh)) { showChats(true) }; action(getString(R.string.more_chats)) { chatLimit += 100; showChats(true) }
        if(PlayerActivity.supportsGestures(this)) action("Relay Remote") { startActivity(android.content.Intent(this,RemoteActivity::class.java)) }
        action(getString(R.string.receive)) { receiveMedia() }
        action(getString(R.string.favorites)) { favoritesMenu() }
        action(getString(R.string.continue_watching)) { historyMenu(true) }; action(getString(R.string.history)) { historyMenu() }; action(getString(R.string.general)) { generalSettings() }; action(getString(R.string.manage_chats)) { manageChatsMenu() }; action(getString(R.string.playback_settings)) { playbackOverlays() }; action(getString(R.string.clear_cache)) { cleanMediaCache() }; action(getString(R.string.updates)) { updater.menu() }
        action(getString(R.string.reconnect)) { Telegram.reconnect(); if (!busy) showChats(true) else status.text = "[TDLib] Reconnecting…" }
        action(getString(R.string.logout)) { AlertDialog.Builder(this).setMessage("Log out of this Telegram session? You can also revoke access in the official Telegram app under Settings > Devices. Local account history and Saved Messages documents are not automatically erased.").setNegativeButton(getString(R.string.cancel),null).setPositiveButton(getString(R.string.logout)) { _,_ -> Telegram.authorize(TdApi.LogOut()) }.show() }
        val activeIndex = displayedChats.indexOfFirst { it.id == chat?.id }.takeIf { it >= 0 }
        val pinned = chatPreferences().pins
        val primary = rows(body,displayedChats.map { chatRow(it,pinned = pinned) },selection = activeIndex)
        bindChatClicks(primary)
        if(focusContentOnNextRender) focusContent(primary)
        if(refresh) task({ Telegram.chats(chatLimit) }) { chats = it; showChats() } else startPinLookup()
    }
    private fun openChat(c: TdApi.Chat) {
        if (busy) return; stopPinLookup(); token++; chat = c; topic = null; savedPosition = 0; topics = emptyList(); focusContentOnNextRender = true
        if(c.type is TdApi.ChatTypeSupergroup) {
            // isForum lives on Supergroup, not ChatTypeSupergroup.
            screen = "topics"; clear("# ${c.title}"); action(getString(R.string.back)) { onBackPressed() }
            task({
                val sg = Telegram.call(TdApi.GetSupergroup((c.type as TdApi.ChatTypeSupergroup).supergroupId)) as TdApi.Supergroup
                val forum = sg.isForum
                if(forum) Telegram.topics(c.id).also { if(it.isEmpty()) throw IllegalStateException("No accessible forum topics returned") } else emptyList()
            }) { ts -> if(ts.isEmpty()) openFiles(null) else { topics = ts; showTopics() } }
        } else openFiles(null)
    }
    private fun showTopics(preserveSelection: Boolean = false) {
        screen = "topics"; clear("# ${chat?.title} / topics", "${topics.size} topics (first page)"); action(getString(R.string.back)) { onBackPressed() }
        if(!preserveSelection) savedPosition = topics.indexOfFirst { it.id == topic?.id }.coerceAtLeast(0)
        splitBody(topics.map { t -> Row(t.name,current = t.id == topic?.id) { openFiles(t) } })
    }
    private fun openFiles(t: Telegram.Topic?) {
        if (busy) return
        token++; topic = t; screen = "files"; files.clear(); from = 0; exhausted = false; query = ""; savedPosition = 0; entries = emptyList(); focusContentOnNextRender = true; showFiles(); scan()
    }
    private fun scan() {
        val c = chat ?: return; val t = topic; if(exhausted) return
        val start = from
        task({
            // Read at most 5 pages per action. Store only file metadata, not messages.
            var cursor = start; var end = false; val out = mutableListOf<RemoteFile>()
            repeat(5) {
                if(!end) {
                    val page = Telegram.history(c.id,t,cursor); val fresh = page.filter { cursor == 0L || it.id < cursor }
                    if(fresh.isEmpty()) end = true else {
                        for(m in fresh) {
                            val topicScope = if(t != null) t.id.toString() else runCatching { m.javaClass.getField("messageThreadId").get(m).toString() }.getOrDefault("0")
                            Telegram.file(m,"${c.id}:$topicScope")?.let { out.add(it) }
                        }; cursor = fresh.minOf { it.id }
                    }
                }
            }; Triple(out,cursor,end)
        }) { (out,next,end) -> out.forEach { files[it.scope to it.id] = it }; from = next; exhausted = end; entries = Catalog.group(files.values); showFiles() }
    }
    private fun showFiles() {
        val sideFocus = if(!focusContentOnNextRender) sideListView?.takeIf { it.hasFocus() }?.selectedItemPosition?.takeIf { it >= 0 } else null
        if(screen == "files") rememberPrimarySelection()
        screen = "files"; val visible = entries.filter { it.name.contains(query,true) }; clear("# ${chat?.title}${topic?.let { " / ${it.name}" } ?: ""}", "${visible.size} entries · ${if(exhausted) "History exhausted" else "Partial index"}")
        action(getString(R.string.back)) { onBackPressed() }; action(getString(R.string.search)) { prompt("Filter loaded names") { query = it; savedPosition = 0; focusContentOnNextRender = true; showFiles() } }; action(getString(R.string.clear_filter)) { query = ""; showFiles() }
        if(!exhausted) action(getString(R.string.scan_older)) { scan() }
        watchHistory(); progressByKey = HistorySync.entries(this).associateBy { it.key }
        splitBody(visible.map { e ->
            val key = mediaHistoryKey(e)
            Row(e.name, e.issue ?: "${String.format(Locale.ROOT,"%.2f",e.size / 1e9)} GB · ${e.files.size} file(s)${if(e.archive != null) " · ${e.archive?.name} (inspect on play)" else if(e.multipart) " · RAW (unverified)" else ""}",
                progress = if (e.issue == null && key != null) ({ progressByKey[key] }) else null,
                longPress = if(e.issue == null && key != null) ({ mediaActions(key,e.name,e,null) }) else null) { choose(e) }
        },sideFocus)
    }
    private fun entryChatId(e: MediaEntry): Long = e.files.firstOrNull()?.scope?.substringBefore(':')?.toLongOrNull() ?: 0L
    private fun mediaHistoryKey(e: MediaEntry) = if(entryKeys.containsKey(e)) entryKeys[e] else calculateKey(e)
    private fun calculateKey(e: MediaEntry) = historyKey(entryChatId(e),e.files.map { it.messageId },e.files.map { it.size })
    private fun loadedEntry(key: String) = byKey[key]
    private fun legacyMediaKey(e: MediaEntry) =
        "${e.files.first().scope}:${e.files.joinToString(",") { it.id.toString() }}:${e.files.joinToString(",") { it.size.toString() }}"
    private fun choose(e: MediaEntry, fromStart: Boolean = false, verifiedKey: String? = null) {
        if (busy) { status.text = "Wait for the current request"; return }
        if(e.issue != null) { status.text = e.issue; return }
        val account = Telegram.accountId
        if(account == 0L || !Telegram.isReady()) return
        val key = mediaHistoryKey(e)
        if(verifiedKey != null && verifiedKey != key) { status.text = "Media identity changed"; return }
        fun play() {
            if(Telegram.accountId != account || !Telegram.isReady()) return
            val settings = getSharedPreferences("playback",Context.MODE_PRIVATE)
            // History can use the current topic snapshot only when the exact media is known there.
            val currentEntry = key?.let { loadedEntry(it) } ?: e
            val single = NextEpisodeMode.from(settings.getString("nextEpisodeMode",null)) == NextEpisodeMode.OFF ||
                topic == null || !currentEntry.files.all { it.scope == "${chat?.id}:${topic?.id}" }
            val queue = if(single) emptyList() else Episodes.queue(currentEntry,entries)
            val previous = if(single) emptyList() else Episodes.queue(currentEntry,entries,backwards=true)
            val intent = PlaybackLaunch.intent(this,e,fromStart,queue,previous)
            if(currentEntry !== e) intent.putExtra("trackScope",currentEntry.files.first().scope)
            val current = token
            val launch = ++playLaunchSerial
            if(HistorySync.enabled(this)) status.text = "Checking shared progress…"
            HistorySync.beforePlayback(this) {
                if(!busy && !exiting && !isFinishing && !isDestroyed && token == current && launch == playLaunchSerial && Telegram.accountId == account && Telegram.isReady()) {
                    PlayerActivity.closeExisting(); startActivity(intent)
                }
            }
        }
        if(e.multipart && e.archive == null) AlertDialog.Builder(this).setTitle(e.name).setMessage("${e.files.size} contiguous numbered parts found. A missing final volume cannot be detected from names alone. Play these parts?").setNegativeButton(getString(R.string.cancel),null).setPositiveButton(getString(R.string.play)) { _,_ -> play() }.show() else play()
    }
    private fun historyPlay(record: HistoryRecord, fromStart: Boolean, confirm: Boolean = false) {
        if(busy) { status.text = "Wait for the current request"; return }
        val account = Telegram.accountId
        if(account == 0L || !Telegram.isReady()) return
        // Refresh the snapshot's locator when other devices have since synchronized.
        val current = HistorySync.entries(this).firstOrNull { it.key == record.key }
        val source = current?.source ?: record.source
        val loaded = loadedEntry(record.key)
        if(source == null && loaded != null) { choose(loaded,fromStart,record.key); return }
        if(source == null || !source.matches(record.key)) {
            AlertDialog.Builder(this).setTitle("Source not yet known").setMessage(
                "This older history entry has no Telegram source identifiers. Open the original file once from its chat to make it playable from History. No chat scan will be performed.")
                .setPositiveButton("OK",null).show()
            return
        }
        // Explicit click only: resolve exact messages, not a catalog scan.
        task({
            val files = source.messageIds.map { id ->
                check(Telegram.accountId == account && Telegram.isReady()) { "Account changed" }
                val m = Telegram.call(TdApi.GetMessage(source.chatId,id)) as TdApi.Message
                check(m.chatId == source.chatId && m.id == id) { "Message identity changed" }
                Telegram.file(m,"${source.chatId}:history") ?: error("Original media is no longer available")
            }
            source.resolve(record.key,files) ?: error("Original media or multipart layout changed")
        }) { e ->
            if(Telegram.accountId == account) {
                if(!confirm) choose(e,fromStart,record.key)
                else if(active) AlertDialog.Builder(this).setTitle("Play on this TV?").setMessage(e.name)
                    .setNegativeButton(getString(R.string.cancel),null).setPositiveButton(getString(R.string.play)) { _,_ ->
                        if(active && Telegram.accountId == account) choose(e,fromStart,record.key)
                    }.show()
            }
        }
    }
    private fun receiveMedia() {
        val account = Telegram.accountId
        if(!active || busy || account == 0L) return
        RelayPlayback.receive(this) { raw ->
            val source = relay.core.MediaHandoff.decode(raw) ?: return@receive
            val key = historyKey(source.chatId,source.messageIds,source.sizes) ?: return@receive
            if(!active || Telegram.accountId != account || busy) return@receive
            AlertDialog.Builder(this).setTitle("Request from a paired device")
                .setMessage("Look up ${source.messageIds.size} message(s) using this TV account? You can review the file before playing.")
                .setNegativeButton(getString(R.string.cancel),null).setPositiveButton("Look up") { _,_ ->
                    if(active && Telegram.accountId == account) historyPlay(
                        HistoryRecord(key,"",0,0,0,"",false,source),false,true)
                }.show()
        }
    }

    private fun favoritesMenu() {
        val account = Telegram.accountId
        val bookmarks = Favorites(this,account)
        val rows = bookmarks.entries()
        if(rows.isEmpty()) { status.text = getString(R.string.empty_favorites); return }
        AlertDialog.Builder(this).setTitle(getString(R.string.favorites)).setItems(rows.map { it.name }.toTypedArray()) { _,i ->
            if(account == Telegram.accountId) mediaActions(rows[i].key,rows[i].name,null,rows[i])
        }.show()
    }

    private fun mediaActions(key: String, name: String, entry: MediaEntry?, record: HistoryRecord?) {
        val account = Telegram.accountId
        if(account == 0L || !Telegram.isReady()) return
        fun open(fromStart: Boolean) {
            if(Telegram.accountId != account) return
            if(entry != null) choose(entry,fromStart,key) else record?.let { historyPlay(it,fromStart) }
        }
        val favorites = Favorites(this,account)
        val source = entry?.let { e -> relay.core.HistorySource(entryChatId(e),e.files.map { it.messageId },e.files.map { it.size }) }
            ?.takeIf { it.matches(key) } ?: record?.source
        val actions = mutableListOf(getString(R.string.resume),getString(R.string.restart),getString(R.string.remove_progress))
        if(favorites.contains(key)) actions.add(getString(R.string.remove_favorite))
        else if(source != null) actions.add(getString(R.string.add_favorite))
        if(source != null && PlayerActivity.supportsGestures(this)) actions.add(getString(R.string.cast))
        AlertDialog.Builder(this).setTitle(name).setItems(actions.toTypedArray()) { _,index ->
            when(index) {
                0 -> open(false)
                1 -> open(true)
                4 -> if(source != null && Telegram.accountId == account) {
                    startActivity(android.content.Intent(this,RemoteActivity::class.java)
                        .putExtra("handoff",relay.core.MediaHandoff.encode(source)))
                }
                3 -> if(Telegram.accountId == account) {
                    if(favorites.contains(key)) favorites.remove(key)
                    else if(source != null) favorites.save(key,name,source)
                }
                2 -> AlertDialog.Builder(this).setTitle("Remove progress?")
                    .setMessage("Reset the saved position and remove this entry from History. If enabled, the reset will synchronize to your other updated Relay devices. The Telegram files are not deleted.")
                    .setNegativeButton(getString(R.string.cancel),null).setPositiveButton("Remove") { _,_ ->
                        if(Telegram.accountId == account && Telegram.isReady()) {
                            // A final checkpoint from a playing PiP instance must precede the reset.
                            PlayerActivity.closeIfPlaying(key)
                            HistorySync.remove(this,account,key,name,entry?.let { legacyMediaKey(it) })
                            refreshFileProgress()
                            status.text = "Progress removed"
                        }
                    }.show()
            }
        }.show()
    }
    private fun historyMenu(unfinished: Boolean = false) {
        val account = Telegram.accountId
        if (account == 0L) { status.text = "Waiting for account information"; return }
        val records = HistorySync.entries(this).filter { !unfinished || (!it.completed && it.position > 0) }
        val enabled = HistorySync.enabled(this)
        val historyRows = records.take(100).map { r -> Row(r.name, progress = { r }, longPress = { if(Telegram.accountId == account) mediaActions(r.key,r.name,null,r) }) {
            if(Telegram.accountId == account) historyPlay(r,false)
        } }
        val dialog = AlertDialog.Builder(this).setTitle(if(unfinished) getString(R.string.continue_watching) else "History / ${if(enabled) HistorySync.status else "Local only"}")
            .setAdapter(rowAdapter(historyRows)) { _,index -> historyRows.getOrNull(index)?.run?.invoke() }
            .setNeutralButton(getString(R.string.sync_settings)) { _,_ -> if(Telegram.accountId == account) historySettings() }
            .setNegativeButton(getString(R.string.close),null)
            .setPositiveButton(if(enabled) getString(R.string.sync_now) else getString(R.string.enable_sync)) { _,_ ->
                if(Telegram.accountId == account) {
                    if(enabled) { HistorySync.request(this); status.text = "History sync requested" } else historySettings()
                }
            }.create()
        dialog.show()
        dialog.listView.setOnItemLongClickListener { _,_,index,_ ->
            val row = historyRows.getOrNull(index) ?: return@setOnItemLongClickListener false
            dialog.dismiss()
            if(Telegram.accountId == account) row.longPress?.invoke()
            true
        }
    }
    private fun historySettings() {
        val account = Telegram.accountId
        if(account == 0L) return
        val enabled = HistorySync.enabled(this)
        val sources = HistorySync.sharesSources(this)
        AlertDialog.Builder(this).setTitle("History synchronization")
            .setItems(arrayOf(if(enabled) "Disable progress sync" else "Enable progress sync",
                if(sources) "Stop sharing source identifiers" else "Share source identifiers (resume on other devices)",
                if(HistorySync.library(this)) "Stop syncing favorites and track preferences" else "Sync favorites and track preferences")) { _,index ->
                if(Telegram.accountId == account) when(index) {
                    0 -> if(enabled) HistorySync.enable(this,false)
                    else AlertDialog.Builder(this).setTitle("Sync via Saved Messages?")
                        .setMessage("Relay uploads filenames, hashed media IDs, playback positions and durations, completion/reset flags, update times and a random installation ID. Telegram cloud chats are NOT end-to-end encrypted. No account tokens or media bytes are included. Source identifiers require separate permission. Disable sync to stop future synchronization; delete previous documents manually in Saved Messages if desired.")
                        .setNegativeButton(getString(R.string.cancel),null).setPositiveButton("Enable") { _,_ -> if(Telegram.accountId == account) HistorySync.enable(this,true) }.show()
                    2 -> when {
                        HistorySync.library(this) -> HistorySync.shareLibrary(this,false)
                        !sources || !enabled -> status.text = "Enable progress sync and source sharing first"
                        else -> AlertDialog.Builder(this).setTitle("Sync library in Saved Messages?")
                            .setMessage("Upload and merge favorite names, chat, topic and message IDs, sizes, series names, languages and track labels. Saved Messages are not end-to-end encrypted. Disabling sync does not erase older copies.")
                            .setNegativeButton(getString(R.string.cancel),null).setPositiveButton("Allow") { _,_ ->
                                if(Telegram.accountId == account) HistorySync.shareLibrary(this,true)
                            }.show()
                    }
                    1 -> if(sources) HistorySync.shareSources(this,false)
                    else AlertDialog.Builder(this).setTitle("Share Telegram source identifiers?")
                        .setMessage("When progress sync is on, Relay will additionally upload original chat IDs, ordered message IDs and part sizes in your Saved Messages JSON to allow direct playback on other devices. These identifiers may reveal the original source. Telegram does not end-to-end encrypt Saved Messages. Upgrade your other Relay devices first. You can turn this off at any time; previously uploaded documents may still contain identifiers.")
                        .setNegativeButton(getString(R.string.cancel),null).setPositiveButton("Allow") { _,_ -> if(Telegram.accountId == account) HistorySync.shareSources(this,true) }.show()
                }
            }.setNegativeButton(getString(R.string.close),null).show()
    }
    override fun onStart() { super.onStart(); foldObserver.start() }
    override fun onStop() { RelayPlayback.closePairing(); foldObserver.stop(); super.onStop() }
    override fun onResume() {
        super.onResume(); if (exiting) return; active = true; Telegram.activityResumed()
        watchHistory(); refreshFileProgress(); HistorySync.request(this); startPinLookup()
    }
    override fun onPause() { stopPinLookup(); Telegram.activityPaused(); active = false; stopWatchingHistory(); super.onPause() }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig); if(exiting || busy) return; browserSplit = fold?.split(root); applyBrowserFold(); when(screen) { "files" -> showFiles(); "topics" -> showTopics(); "chats" -> showChats(); "auth" -> if (Telegram.auth is TdApi.AuthorizationStateWaitOtherDeviceConfirmation) renderAuth() }
    }
    @Deprecated("Legacy API intentionally supported on Android TV") override fun onBackPressed() {
        if (exiting) return
        if (screen == "chats" || screen == "auth") { exitApp(); return }
        if(busy) { status.text = "Loading; wait for current request"; return }
        token++; savedPosition = 0; focusContentOnNextRender = true
        when(screen) { "files" -> if(topics.isNotEmpty()) showTopics() else showChats(); "topics" -> showChats(); else -> super.onBackPressed() }
    }
    private fun exitApp() {
        if (exiting) return
        exiting = true; active = false; token++; stopWatchingHistory(); stopPinLookup(); pinWorker.shutdownNow()
        Telegram.remove(authListener); worker.shutdownNow(); updater.close()
        PlayerActivity.closeExisting()
        clear("RELAY / closing", "Saving history and closing Telegram…")
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        // Give the existing local-first sync a short opportunity to finish; never
        // hold the user hostage to a slow connection. Pending records stay on disk.
        HistorySync.request(this)
        val syncDeadline = android.os.SystemClock.elapsedRealtime() + 2500
        handler.post(object : Runnable {
            override fun run() {
                if (isDestroyed || isFinishing) return
                if (HistorySync.isRunning() && android.os.SystemClock.elapsedRealtime() < syncDeadline) {
                    handler.postDelayed(this,100); return
                }
                Telegram.closeForExit()
                val closeDeadline = android.os.SystemClock.elapsedRealtime() + 5000
                handler.post(object : Runnable {
                    override fun run() {
                        if (isDestroyed || isFinishing) return
                        if (Telegram.hasClient() && android.os.SystemClock.elapsedRealtime() < closeDeadline) handler.postDelayed(this,100)
                        else finishAndRemoveTask()
                    }
                })
            }
        })
    }
    @Deprecated("Activity result for the Android installation permission")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (requestCode == 718) updater.permissionResult()
    }
    override fun onDestroy() { RelayPlayback.closePairing(); foldObserver.stop(); stopPinLookup(); pinWorker.shutdownNow(); stopWatchingHistory(); Telegram.remove(authListener); worker.shutdownNow(); updater.close(); super.onDestroy() }
}
