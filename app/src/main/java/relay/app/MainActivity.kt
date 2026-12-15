package relay.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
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
import relay.core.MediaEntry
import relay.core.RemoteFile
import java.util.concurrent.Executors
import java.util.Locale

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val green = Color.rgb(131,217,155)
    private val muted = Color.rgb(151,171,187)
    private val bg = Color.rgb(16,20,24)
    private lateinit var root: LinearLayout
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var body: LinearLayout
    private lateinit var menu: LinearLayout
    private var screen = "auth"
    private var chat: TdApi.Chat? = null
    private var topic: Telegram.Topic? = null
    private var chats = listOf<TdApi.Chat>()
    private var topics = listOf<Telegram.Topic>()
    private val files = linkedMapOf<Pair<String,Int>,RemoteFile>()
    private var from = 0L
    private var exhausted = false
    private var busy = false
    private var token = 0
    private var chatLimit = 100
    private var query = ""
    private var entries = listOf<MediaEntry>()
    private var listView: ListView? = null
    private var savedPosition = 0
    private var readySeen = false
    private val authListener: () -> Unit = { runOnUiThread { if (!isFinishing && !isDestroyed) renderAuth() } }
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); makeShell(); Telegram.observe(authListener)
        val id = prefs.getInt("apiId",0); val hash = prefs.getString("apiHash", "").orEmpty()
        if (id > 0 && hash.isNotBlank()) start(id,hash) else credentials()
    }
    private fun makeShell() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg); setPadding(dp(16),dp(10),dp(16),dp(8)) }
        title = text("RELAY / 0.1.0",19f,green); root.addView(title,LinearLayout.LayoutParams(-1,dp(48)))
        menu = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(menu) }; root.addView(scroll)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; root.addView(body,LinearLayout.LayoutParams(-1,0,1f))
        status = text("",13f,muted); root.addView(status,LinearLayout.LayoutParams(-1,dp(48)))
        setContentView(root)
    }
    private fun clear(header: String, message: String = "") { title.text = header; status.text = message; menu.removeAllViews(); body.removeAllViews(); listView = null }
    private fun action(label: String, run: () -> Unit) { menu.addView(button(label,run)) }
    private fun start(id: Int, hash: String) {
        try { prefs.edit().putInt("apiId",id).putString("apiHash",hash).apply(); Telegram.start(this,id,hash); renderAuth() }
        catch (e: Exception) { clear("RELAY / startup",e.message.orEmpty()); action("Credentials") { credentials() } }
        catch (e: LinkageError) { clear("RELAY / native library error",e.message.orEmpty()) }
    }
    private fun credentials() {
        clear("RELAY / Telegram API", "Credentials are stored only in this app's private data.")
        body.addView(text("Create your API credentials at my.telegram.org. Use your own API ID and hash.",16f,muted))
        val id = EditText(this).apply { hint = "API ID"; inputType = InputType.TYPE_CLASS_NUMBER }
        val hash = EditText(this).apply { hint = "API hash"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        body.addView(id); body.addView(hash); body.addView(button("Connect") {
            val number = id.text.toString().toIntOrNull(); val value = hash.text.toString().trim()
            if (number == null || number <= 0 || !value.matches(Regex("[0-9a-fA-F]{32}"))) status.text = "Invalid API credentials" else start(number,value)
        })
    }
    private fun prompt(label: String, secret: Boolean = false, number: Boolean = false, run: (String) -> Unit) {
        val edit = EditText(this).apply { isSingleLine = true; inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else if(number) InputType.TYPE_CLASS_PHONE else InputType.TYPE_CLASS_TEXT }
        AlertDialog.Builder(this).setTitle(label).setView(edit).setNegativeButton("Cancel",null).setPositiveButton("OK") { _,_ -> run(if(secret) edit.text.toString() else edit.text.toString().trim()) }.show()
    }
    private fun renderAuth() {
        val state = Telegram.auth
        if (state is TdApi.AuthorizationStateReady) {
            if (!readySeen) { readySeen = true; showChats(true) }
            return
        }
        if (readySeen) { chats = emptyList(); topics = emptyList(); files.clear(); entries = emptyList(); chat = null; topic = null; token++; getSharedPreferences("history",Context.MODE_PRIVATE).edit().clear().apply() }
        readySeen = false; screen = "auth"; clear("RELAY / login",Telegram.authError ?: "Connect directly to Telegram")
        fun authButton(label: String, secret: Boolean = false, number: Boolean = false, fn: (String) -> TdApi.Function<*>) {
            body.addView(button(label) { prompt(label,secret,number) { Telegram.authorize(fn(it)) } })
        }
        when (state) {
            is TdApi.AuthorizationStateClosed -> {
                body.addView(button("Reconnect") { start(prefs.getInt("apiId",0),prefs.getString("apiHash", "").orEmpty()) })
                body.addView(button("Change credentials") { credentials() })
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                body.addView(button("Login with QR") { Telegram.authorize(TdApi.RequestQrCodeAuthentication(longArrayOf())) })
                authButton("Phone number (+country code)",number=true) { TdApi.SetAuthenticationPhoneNumber(it,null) }
            }
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> {
                body.addView(text("Telegram > Settings > Devices > Link Desktop Device",16f,muted))
                val code = QRCodeWriter().encode(state.link,BarcodeFormat.QR_CODE,320,320)
                val pixels = IntArray(320*320) { if(code[it%320,it/320]) Color.BLACK else Color.WHITE }
                val image = ImageView(this).apply { setImageBitmap(Bitmap.createBitmap(pixels,320,320,Bitmap.Config.ARGB_8888)); contentDescription = "Telegram login QR code"; adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER }
                body.addView(image,LinearLayout.LayoutParams(-1,0,1f))
            }
            is TdApi.AuthorizationStateWaitCode -> authButton("Telegram login code",number=true) { TdApi.CheckAuthenticationCode(it) }
            is TdApi.AuthorizationStateWaitPassword -> authButton("Two-step verification password",secret=true) { TdApi.CheckAuthenticationPassword(it) }
            is TdApi.AuthorizationStateWaitEmailAddress -> authButton("Email address") { TdApi.SetAuthenticationEmailAddress(it) }
            is TdApi.AuthorizationStateWaitEmailCode -> authButton("Email verification code",number=true) { TdApi.CheckAuthenticationEmailCode(TdApi.EmailAddressAuthenticationCode(it)) }
            else -> body.addView(text("${state?.javaClass?.simpleName ?: "Starting TDLib"}\n${Telegram.authError ?: ""}",16f,muted))
        }
    }
    private data class Row(val top: String,val bottom: String = "",val run: () -> Unit)
    private fun rows(target: LinearLayout, items: List<Row>, primary: Boolean = true) {
        val lv = ListView(this).apply { dividerHeight = dp(1); isFocusable = true; setItemsCanFocus(false); setSelector(android.graphics.drawable.ColorDrawable(Color.rgb(38,65,75))) }
        lv.adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(position: Int) = items[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
                val row = recycled as? LinearLayout ?: LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(58); setPadding(dp(12),dp(7),dp(12),dp(7)); addView(text("",17f)); addView(text("",13f,muted))
                }
                val item = items[position]; (row.getChildAt(0) as TextView).text = item.top; (row.getChildAt(1) as TextView).apply { text = item.bottom; visibility = if(item.bottom.isEmpty()) View.GONE else View.VISIBLE }; return row
            }
        }
        lv.setOnItemClickListener { _,_,index,_ -> if(primary) savedPosition = lv.firstVisiblePosition; items[index].run() }
        target.addView(lv,LinearLayout.LayoutParams(-1,0,1f)); if(primary) { listView = lv; lv.setSelection(savedPosition.coerceAtMost((items.size-1).coerceAtLeast(0))) }
    }
    private fun wide() = resources.configuration.screenWidthDp >= 720
    private fun splitBody(right: List<Row>) {
        if (!wide()) { rows(body,right); return }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        body.addView(layout,LinearLayout.LayoutParams(-1,0,1f))
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(text("# CHATS",14f,green)) }
        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(text("# FILES / TOPICS",14f,green)) }
        layout.addView(side,LinearLayout.LayoutParams(0,-1,1f)); layout.addView(main,LinearLayout.LayoutParams(0,-1,2f))
        rows(side,chats.map { c -> Row(c.title) { openChat(c) } },false); rows(main,right)
    }
    private fun <T> task(work: () -> T, done: (T) -> Unit) {
        if (busy) return; busy = true; val current = token; status.text = "[TDLib] Loading…"
        worker.execute {
            val result = runCatching(work)
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                busy = false
                if (current != token) return@runOnUiThread
                result.onSuccess(done).onFailure { status.text = "[ERROR] ${it.message}" }
            }
        }
    }
    private fun showChats(refresh: Boolean = false) {
        screen = "chats"; clear("RELAY / chats", "${chats.size} chats · Main list")
        action("Refresh") { showChats(true) }; action("More chats") { chatLimit += 100; showChats(true) }
        action("Logout") { AlertDialog.Builder(this).setMessage("Log out of this Telegram session?").setNegativeButton("Cancel",null).setPositiveButton("Logout") { _,_ -> Telegram.authorize(TdApi.LogOut()) }.show() }
        rows(body,chats.map { c -> Row(c.title) { openChat(c) } })
        if(refresh) task({ Telegram.chats(chatLimit) }) { chats = it; showChats() }
    }
    private fun openChat(c: TdApi.Chat) {
        if (busy) return; token++; chat = c; topic = null; savedPosition = 0; topics = emptyList()
        if(c.type is TdApi.ChatTypeSupergroup) {
            // isForum lives on Supergroup, not ChatTypeSupergroup.
            screen = "topics"; clear("# ${c.title}"); action("Back") { onBackPressed() }
            task({
                val sg = Telegram.call(TdApi.GetSupergroup((c.type as TdApi.ChatTypeSupergroup).supergroupId)) as TdApi.Supergroup
                val forum = sg.isForum
                if(forum) Telegram.topics(c.id).also { if(it.isEmpty()) throw IllegalStateException("No accessible forum topics returned") } else emptyList()
            }) { ts -> if(ts.isEmpty()) openFiles(null) else { topics = ts; showTopics() } }
        } else openFiles(null)
    }
    private fun showTopics() {
        screen = "topics"; clear("# ${chat?.title} / topics", "${topics.size} topics (first page)"); action("Back") { onBackPressed() }
        splitBody(topics.map { t -> Row(t.name) { openFiles(t) } })
    }
    private fun openFiles(t: Telegram.Topic?) {
        token++; topic = t; screen = "files"; files.clear(); from = 0; exhausted = false; query = ""; savedPosition = 0; entries = emptyList(); showFiles(); scan()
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
        screen = "files"; val visible = entries.filter { it.name.contains(query,true) }; clear("# ${chat?.title}${topic?.let { " / ${it.name}" } ?: ""}", "${visible.size} entries · ${if(exhausted) "History exhausted" else "Partial index"}")
        action("Back") { onBackPressed() }; action("Search") { prompt("Filter loaded names") { query = it; savedPosition = 0; showFiles() } }; action("Clear filter") { query = ""; showFiles() }
        if(!exhausted) action("Scan older") { scan() }
        splitBody(visible.map { e -> Row(e.name, e.issue ?: "${String.format(Locale.ROOT,"%.2f",e.size / 1e9)} GB · ${e.files.size} file(s)${if(e.multipart) " · RAW (unverified)" else ""}") { choose(e) } })
    }
    private fun choose(e: MediaEntry) {
        if(e.issue != null) { status.text = e.issue; return }
        fun play() {
            val intent = Intent(this,PlayerActivity::class.java).apply {
                putExtra("name",e.name); putExtra("ids",e.files.map { it.id }.toIntArray()); putExtra("sizes",e.files.map { it.size }.toLongArray()); putExtra("scope",e.files.first().scope)
            }; startActivity(intent)
        }
        if(e.multipart) AlertDialog.Builder(this).setTitle(e.name).setMessage("${e.files.size} contiguous numbered parts found. A missing final volume cannot be detected from names alone. Play these parts?").setNegativeButton("Cancel",null).setPositiveButton("Play") { _,_ -> play() }.show() else play()
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig); if(busy) return; when(screen) { "files" -> showFiles(); "topics" -> showTopics(); "chats" -> showChats() }
    }
    @Deprecated("Legacy API intentionally supported on Android TV") override fun onBackPressed() {
        if(busy) { status.text = "Loading; wait for current request"; return }
        token++; savedPosition = 0
        when(screen) { "files" -> if(topics.isNotEmpty()) showTopics() else showChats(); "topics" -> showChats(); else -> super.onBackPressed() }
    }
    override fun onDestroy() { Telegram.remove(authListener); worker.shutdownNow(); super.onDestroy() }
}
