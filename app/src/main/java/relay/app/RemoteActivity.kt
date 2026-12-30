package relay.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.*
import relay.remote.PlaybackWire as Wire
import relay.remote.TrackWire
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.concurrent.Executors
import javax.net.ssl.*

/** Foreground-only remote. No Telegram requests, media names or source identifiers. */
class RemoteActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val store by lazy { getSharedPreferences("remote-tvs",0) }
    private lateinit var panel: LinearLayout
    private lateinit var status: TextView
    private lateinit var play: Button
    private lateinit var seek: SeekBar
    private var current: Wire.Snapshot? = null
    private var busy = false
    private var dragging = false
    private var visible = false
    private var ip = ""
    private var fingerprint = ""
    private var token = ""
    private var caps = emptyList<String>()
    private var session = ""
    private val poll = Runnable { refresh() }

    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(InterfaceLanguage.wrap(base))
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (resources.displayMetrics.density * 16).toInt()
            setPadding(pad,pad,pad,pad)
        }
        setContentView(ScrollView(this).apply { addView(panel) })
        status = TextView(this).apply { gravity = Gravity.CENTER; textSize = 20f }
        devices()
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { if(!busy) action() }
        panel.addView(this)
    }

    private fun devices() {
        main.removeCallbacks(poll)
        current = null
        token = ""
        session = ""
        panel.removeAllViews()
        panel.addView(status)
        status.text = "Relay Remote"
        for(host in store.all.keys.sorted()) {
            button(host) {
                val pin = store.getString(host,null) ?: return@button
                val locator = intent.getStringExtra("handoff")
                if(locator != null) {
                    AlertDialog.Builder(this).setTitle("Play on $host?")
                        .setMessage("Open Receive from phone on the TV first. Send chat ID, message IDs and sizes to this paired TV?")
                        .setNegativeButton(getString(R.string.cancel),null).setPositiveButton(getString(R.string.send)) { _,_ ->
                            runTask({
                                val credential = SessionSecrets.remoteToken(this,pin)
                                check(exchange(host,pin,"RWP1 HANDOFF $credential $locator").second == "RWP1 RECEIVED")
                            }) {
                                intent.removeExtra("handoff")
                                status.text = getString(R.string.sent)
                            }
                        }.show()
                    return@button
                }
                AlertDialog.Builder(this).setTitle(host).setItems(arrayOf(getString(R.string.connect),getString(R.string.forget_tv))) { _,i ->
                    if(i == 0) runTask({
                        SessionSecrets.remoteToken(this,pin)
                    }) { connect(host,pin,it) }
                    else {
                        store.edit().remove(host).apply()
                        SessionSecrets.forgetRemote(this,pin)
                        devices()
                    }
                }.show()
            }
        }
        button(getString(R.string.pair_tv)) { pair() }
    }

    private fun pair() {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun field(label: String) = EditText(this).apply { hint = label; isSingleLine = true; form.addView(this) }
        val host = field(getString(R.string.tv_address))
        val key = field("16 fingerprint digits (A–F, 0–9)")
        val code = field(getString(R.string.pin_label)).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this).setTitle(getString(R.string.tv_prompt)).setView(form)
            .setPositiveButton(getString(R.string.pair)) { _,_ ->
                val address = host.text.toString().trim()
                val prefix = key.text.toString().uppercase(Locale.ROOT).replace(Regex("[\\s-]"),"")
                val secret = code.text.toString()
                runTask({
                    require(prefix.matches(Regex("[A-F0-9]{16}")))
                    val (full,line) = exchange(address,prefix,Wire.pair(secret))
                    val fields = Wire.fields(line)
                    require(fields.size == 3 && fields[1] == "TOKEN" && Wire.isToken(fields[2]))
                    SessionSecrets.saveRemote(this,full,fields[2])
                    val edit = store.edit()
                    store.all.filterValues { it == full }.keys.forEach { edit.remove(it) }
                    check(edit.putString(address,full).commit())
                }) { devices(); status.text = getString(R.string.pair_done) }
            }.setNegativeButton(getString(R.string.cancel),null).show()
    }

    private fun exchange(host: String, expected: String, request: String): Pair<String,String> {
        require(expected.matches(Regex("[A-F0-9]{16}|[A-F0-9]{64}")))
        val octets = host.split('.')
        require(octets.size == 4 && octets.all { it.matches(Regex("[0-9]{1,3}")) && it.toInt() in 0..255 })
        val bytes = octets.map { it.toInt().toByte() }.toByteArray()
        require(Wire.privateIpv4(bytes))
        var verified = ""
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>,authType: String) {
                throw CertificateException()
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>,authType: String) {
                val actual = Wire.fingerprint(chain.firstOrNull() ?: throw CertificateException())
                if(!Wire.equalSecret(expected,actual.take(expected.length))) throw CertificateException()
                verified = actual
            }
        }
        val tls = SSLContext.getInstance("TLS").apply { init(null,arrayOf(trust),null) }
        return (tls.socketFactory.createSocket() as SSLSocket).use { socket ->
            socket.soTimeout = 4000
            socket.enabledProtocols = socket.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
            socket.connect(InetSocketAddress(InetAddress.getByAddress(bytes),Wire.PORT),3000)
            socket.startHandshake()
            check(Wire.isToken(verified))
            Wire.write(socket.outputStream,request)
            verified to Wire.read(socket.inputStream)
        }
    }

    private fun <T> runTask(work: () -> T, done: (T) -> Unit) {
        if(busy || !visible) return
        busy = true
        main.removeCallbacks(poll)
        worker.execute {
            val result = runCatching(work)
            main.post {
                busy = false
                if(isDestroyed || isFinishing || !visible) return@post
                result.onSuccess(done).onFailure {
                    current = null
                    status.text = getString(R.string.remote_failure)
                }
                if(token.isNotEmpty() && current != null) main.postDelayed(poll,2500)
            }
        }
    }

    private fun request(line: String) = exchange(ip,fingerprint,line).second
    private fun refresh() {
        if(token.isEmpty()) return
        runTask({
            val snap = Wire.snapshot(request(Wire.command("STATE",token,"",0)))
            if(session != snap.session) {
                val reply = Wire.fields(request("RWP1 CAPS $token ${snap.session}"))
                caps = if(reply.size >= 3 && reply[1] == "CAPS" && reply[2] == snap.session) reply.drop(3) else emptyList()
                session = snap.session
            }
            snap
        },::render)
    }
    private fun command(line: String) = runTask({ Wire.snapshot(request(line)) },::render)
    private fun time(ms: Long) = if(ms < 0) "--:--" else String.format(Locale.ROOT,"%d:%02d:%02d",ms/3600000,ms/60000%60,ms/1000%60)
    private fun render(s: Wire.Snapshot) {
        current = s
        status.text = "$ip · ${s.state}\n${time(s.positionMs)} / ${time(s.durationMs)} · ${s.speedMilli/1000f}×"
        play.text = if(s.playWhenReady) getString(R.string.pause) else getString(R.string.play)
        seek.isEnabled = "SEEK" in caps && s.seekable && s.durationMs > 0
        if(!dragging && s.durationMs > 0) seek.progress = (s.positionMs*10000/s.durationMs).toInt()
    }
    private fun jump(s: Wire.Snapshot, pos: Long) {
        if(s.seekable && s.durationMs > 0 && "SEEK" in caps)
            command("RWP1 SEEK $token ${s.session} ${pos.coerceIn(0,s.durationMs)}")
    }
    private fun connect(address: String, full: String, secret: String) {
        ip = address
        fingerprint = full
        token = secret
        panel.removeAllViews()
        panel.addView(status)
        status.text = getString(R.string.connecting)
        seek = SeekBar(this).apply {
            max = 10000
            isEnabled = false
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                var start: Wire.Snapshot? = null
                override fun onStartTrackingTouch(bar: SeekBar) { dragging = true; start = current; main.removeCallbacks(poll) }
                override fun onProgressChanged(bar: SeekBar,value: Int,user: Boolean) {}
                override fun onStopTrackingTouch(bar: SeekBar) {
                    dragging = false
                    start?.let { jump(it,it.durationMs*bar.progress/10000) }
                }
            })
            panel.addView(this)
        }
        play = button(getString(R.string.play)) { current?.let { command(Wire.command(if(it.playWhenReady) "PAUSE" else "PLAY",token,it.session,0)) } }
        for(delta in listOf(-10,10)) button(if(delta < 0) "−10 s" else "+10 s") { current?.let { jump(it,it.positionMs + delta*1000) } }
        button(getString(R.string.chapters)) {
            val s = current ?: return@button
            val times = s.chapters()
            AlertDialog.Builder(this).setTitle(getString(R.string.chapters)).setItems(times.map(::time).toTypedArray()) { _,i ->
                command(Wire.command("CHAPTER",token,s.session,times[i]))
            }.show()
        }
        for(kind in TrackWire.Kind.values()) button(if(kind == TrackWire.Kind.TEXT) "Subtitles" else "Audio") {
            current?.let { tracks(it,kind) }
        }
        button(getString(R.string.speed)) {
            val s = current ?: return@button
            if("SPEED" !in caps) return@button
            val rates = listOf(500,750,1000,1250,1500,1750,2000)
            AlertDialog.Builder(this).setTitle(getString(R.string.speed)).setItems(rates.map { "${it/1000f}×" }.toTypedArray()) { _,i ->
                command("RWP1 SPEED $token ${s.session} ${rates[i]}")
            }.show()
        }
        for((verb,label) in listOf("PREVIOUS" to getString(R.string.previous),"NEXT" to getString(R.string.next),"SAVE" to getString(R.string.save_series))) {
            button(label) {
                val s = current ?: return@button
                if(verb in caps) {
                    command("RWP1 $verb $token ${s.session}")
                    Toast.makeText(this,getString(R.string.confirm_tv),Toast.LENGTH_SHORT).show()
                }
            }
        }
        button(getString(R.string.refresh)) { refresh() }
        button(getString(R.string.disconnect)) { devices() }
        refresh()
    }

    private fun tracks(s: Wire.Snapshot, kind: TrackWire.Kind) {
        runTask({
            val rows = mutableListOf<TrackWire.Row>()
            var revision = "-"
            do {
                val line = request(TrackWire.request(token,s.session,kind,revision,rows.size,false))
                val page = TrackWire.parse(line,s.session,kind,revision,rows.size)
                revision = page.revision()
                rows.addAll(page.rows())
            } while(rows.size < page.total())
            revision to rows
        }) { (revision,rows) ->
            val labels = rows.mapIndexed { i,r ->
                val flags = listOf(1 to "forced",2 to "commentary",4 to "description",8 to "SDH")
                    .filter { r.flags() and it.first != 0 }.joinToString(" ") { it.second }
                (if(r.selected()) "✓ " else "") + "${i+1} · ${r.language()} · ${r.codec()} $flags"
            }.toMutableList()
            if(kind == TrackWire.Kind.TEXT) labels.add("Off")
            AlertDialog.Builder(this).setTitle(getString(R.string.tracks)).setItems(labels.toTypedArray()) { _,i ->
                command(TrackWire.request(token,s.session,kind,revision,if(i == rows.size) 0 else i+1,true))
            }.show()
        }
    }

    override fun onStart() { super.onStart(); visible = true; refresh() }
    override fun onStop() { visible = false; main.removeCallbacks(poll); super.onStop() }
    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }
}
