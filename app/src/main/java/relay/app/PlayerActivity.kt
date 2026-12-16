package relay.app

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import relay.core.Piece
import relay.core.PieceMap
import relay.core.VirtualMedia
import relay.core.remainingPlaybackMs
import relay.core.projectedEndMs
import java.util.Date
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.io.EOFException
import java.io.IOException

@OptIn(UnstableApi::class)
class VirtualDataSource(private val media: VirtualMedia, private val head: ReadHead): BaseDataSource(true) {
    private var pos = 0L; private var remaining = 0L; private var opened = false; private var currentUri: Uri? = null
    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        pos = dataSpec.position; if(pos > media.size) throw EOFException("Seek beyond stream")
        remaining = if(dataSpec.length == C.LENGTH_UNSET.toLong()) media.size-pos else minOf(dataSpec.length,media.size-pos)
        currentUri = dataSpec.uri; opened = true; transferStarted(dataSpec); return remaining
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if(length == 0) return 0
        if(remaining == 0L) return C.RESULT_END_OF_INPUT
        head.position = pos
        val n = media.readAt(pos,buffer,offset,minOf(length.toLong(),remaining).toInt())
        if(n <= 0) throw EOFException("Premature stream end")
        pos += n; remaining -= n; bytesTransferred(n); return n
    }
    override fun getUri(): Uri? = currentUri
    override fun close() { currentUri = null; if(opened) { opened = false; transferEnded() } }
}

@OptIn(UnstableApi::class)
class PlayerActivity: Activity() {
    private var player: ExoPlayer? = null
    private var media: VirtualMedia? = null
    private var reader: TdRangeReader? = null
    private var map: PieceMap? = null
    private lateinit var view: PlayerView
    private lateinit var stats: TextView
    private lateinit var clock: TextView
    private lateinit var clockButton: android.widget.Button
    private var showClock = false
    private val playbackPrefs by lazy { getSharedPreferences("playback",Context.MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private var resume = 0L
    private var playWhenReady = true
    private var debug = false
    private var diagnostics: PlaybackDiagnostics? = null
    private var key = ""
    private var stableKey: String? = null
    private var lastSaved = 0L
    private var lastSavedAt = 0L
    private var lastUploadAt = 0L
    private var played = false
    private var completedSaved = false
    private var name = ""
    private val ticker = object: Runnable {
        override fun run() {
            player?.let { p ->
                if(p.isPlaying) {
                    played = true
                    if(android.os.SystemClock.elapsedRealtime()-lastSavedAt >= 30000) checkpoint(p,false)
                } else if(p.playbackState == Player.STATE_ENDED && !completedSaved) checkpoint(p,true)
            }
            if (showClock) updateClock()
            if (debug) player?.let { p -> diagnostics?.let { stats.text = it.text(p, name, reader?.status ?: "Idle") } }
            handler.postDelayed(this,1000)
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Telegram.isReady()) { startActivity(android.content.Intent(this, MainActivity::class.java)); finish(); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val ids = intent.getIntArrayExtra("ids"); val sizes = intent.getLongArrayExtra("sizes")
        if(ids == null || sizes == null || ids.isEmpty() || ids.size != sizes.size) { finish(); return }
        map = PieceMap(ids.indices.map { Piece(ids[it],sizes[it]) }); name = intent.getStringExtra("name") ?: "Media"
        key = "${intent.getStringExtra("scope")}:${ids.joinToString(",")}:${sizes.joinToString(",")}"
        stableKey = intent.getStringExtra("historyKey")
        resume = stableKey?.let { HistorySync.position(this,it) } ?: getSharedPreferences("history",Context.MODE_PRIVATE).getLong(key,0)
        lastSaved = resume; lastSavedAt = android.os.SystemClock.elapsedRealtime(); lastUploadAt = lastSavedAt
        val layout = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        view = PlayerView(this).apply { useController = true; controllerShowTimeoutMs = 4000; setShowSubtitleButton(true); setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING); isFocusable = true }
        layout.addView(view,FrameLayout.LayoutParams(-1,-1))
        stats = TextView(this).apply { setTextColor(Color.rgb(131,217,155)); setBackgroundColor(0xB0101418.toInt()); textSize = 11f; typeface = android.graphics.Typeface.MONOSPACE; setPadding(12,12,12,12); visibility = android.view.View.GONE }
        layout.addView(stats,FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.START))
        val debugButton = android.widget.Button(this).apply { text = "DBG"; textSize = 12f; contentDescription = "Toggle stream diagnostics"; setOnClickListener { toggleDebug() } }
        // Keep the existing DBG button and add a separate clock toggle only while
        // Media3 controls are visible. The actual clock remains visible if enabled.
        val tools = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        showClock = playbackPrefs.getBoolean("showClock",false)
        clockButton = android.widget.Button(this).apply {
            text = if (showClock) "Clock ON" else "Clock OFF"
            textSize = 12f; contentDescription = "Toggle playback clock"
            setOnClickListener { toggleClock() }
        }
        tools.addView(clockButton); tools.addView(debugButton)
        layout.addView(tools,FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.END))
        clock = TextView(this).apply {
            setTextColor(Color.WHITE); setBackgroundColor(0xB0101418.toInt())
            textSize = 13f
            // Use the system Droid Sans Mono when available, without bundling a font.
            // OEMs may omit or replace the file; retain Android's monospace fallback.
            typeface = runCatching {
                android.graphics.Typeface.createFromFile("/system/fonts/DroidSansMono.ttf")
            }.getOrElse { android.graphics.Typeface.MONOSPACE }
            gravity = Gravity.END; setPadding(dp(8),dp(5),dp(8),dp(5))
            visibility = if (showClock) android.view.View.VISIBLE else android.view.View.GONE
            isClickable = false; isFocusable = false
        }
        layout.addView(clock,FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.END).apply { topMargin = dp(52); marginEnd = dp(8) })
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            clockButton.visibility = visibility
        })
        setContentView(layout)
        if (showClock) updateClock()
        view.requestFocus()
        enterImmersiveMode()
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
    private fun toggleClock() {
        showClock = !showClock
        playbackPrefs.edit().putBoolean("showClock",showClock).apply()
        clockButton.text = if (showClock) "Clock ON" else "Clock OFF"
        clock.visibility = if (showClock) android.view.View.VISIBLE else android.view.View.GONE
        if (showClock) updateClock()
    }
    private fun updateClock() {
        if (!::clock.isInitialized) return
        val now = System.currentTimeMillis()
        val timeFormat = android.text.format.DateFormat.getTimeFormat(this)
        val p = player
        val remaining = p?.let { remainingPlaybackMs(it.duration,it.currentPosition,it.playbackParameters.speed) }
        val end = projectedEndMs(now, remaining)
        val durationText = remaining?.let {
            val seconds = it / 1000 + if (it % 1000 != 0L) 1 else 0
            String.format(Locale.ROOT,"%d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60)
        } ?: "--:--:--"
        val finishText = end?.let {
            val zone = ZoneId.systemDefault()
            val days = java.time.temporal.ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(),Instant.ofEpochMilli(it).atZone(zone).toLocalDate())
            timeFormat.format(Date(it)) + if (days > 0) " (+${days}d)" else ""
        } ?: "--:--"
        val state = when {
            p == null || p.playbackState == Player.STATE_IDLE -> ""
            p.playbackState == Player.STATE_ENDED -> " · ended"
            !p.playWhenReady -> " · paused"
            p.playbackState == Player.STATE_BUFFERING -> " · buffering"
            else -> ""
        }
        clock.text = "Now ${timeFormat.format(Date(now))}\nLeft $durationText\nEnd $finishText$state"
    }
    private fun enterImmersiveMode() {
        if (!::view.isInitialized || isFinishing) return
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    override fun onResume() { super.onResume(); Telegram.activityResumed(); enterImmersiveMode() }
    override fun onPause() { Telegram.activityPaused(); super.onPause() }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enterImmersiveMode()
    }
    private fun toggleDebug() { debug = !debug; diagnostics?.visible = debug; if (debug) player?.let { p -> diagnostics?.let { stats.text = it.text(p, name, reader?.status ?: "Idle") } }; stats.visibility = if(debug) android.view.View.VISIBLE else android.view.View.GONE }
    override fun onStart() {
        super.onStart(); val m = map ?: return
        played = false; completedSaved = false; lastSaved = resume; lastSavedAt = android.os.SystemClock.elapsedRealtime(); lastUploadAt = lastSavedAt
        val r = TdRangeReader(); reader = r; val source = VirtualMedia(m,r); media = source
        val buffers = DefaultLoadControl.Builder().setBufferDurationsMs(3000,15000,1000,2000).setTargetBufferBytes(24*1024*1024).setPrioritizeTimeOverSizeThresholds(false).setBackBuffer(0,false).build()
        val p = ExoPlayer.Builder(this).setLoadControl(buffers).build(); player = p; view.player = p
        val head = ReadHead()
        val d = PlaybackDiagnostics(this, m, head); diagnostics = d; d.visible = debug
        p.addAnalyticsListener(d); p.addListener(d)
        p.addListener(object:Player.Listener { override fun onPlayerError(error:PlaybackException) { android.app.AlertDialog.Builder(this@PlayerActivity).setTitle("Playback error").setMessage(error.message + "\n" + (error.cause?.message ?: "")).setPositiveButton("Close") { _,_ -> finish() }.show() } })
        val uri = Uri.Builder().scheme("relay").authority("stream").appendPath(name).build()
        val item = MediaItem.fromUri(uri)
        p.setMediaSource(ProgressiveMediaSource.Factory(DataSource.Factory { VirtualDataSource(source, head) }).createMediaSource(item),resume)
        p.playWhenReady = playWhenReady; p.prepare(); handler.post(ticker)
    }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if(event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_MENU) { toggleDebug(); return true }
        return super.dispatchKeyEvent(event)
    }
    private fun checkpoint(p: ExoPlayer, flush: Boolean) {
        val ended = p.playbackState == Player.STATE_ENDED
        if(!played && !ended) return
        val pos = if(ended) 0L else p.currentPosition.coerceAtLeast(0)
        val now = android.os.SystemClock.elapsedRealtime(); lastSavedAt = now
        if(pos != lastSaved || ended != completedSaved) {
            getSharedPreferences("history",Context.MODE_PRIVATE).edit().putLong(key,pos).apply()
            stableKey?.let { HistorySync.record(this,it,position = pos,name = name,duration = p.duration,completed = ended) }
            lastSaved = pos; completedSaved = ended
        }
        if(flush || now-lastUploadAt >= 120000) { lastUploadAt = now; HistorySync.request(this) }
    }
    override fun onStop() {
        handler.removeCallbacks(ticker)
        diagnostics?.close(); diagnostics = null
        player?.let { p -> checkpoint(p,true); resume = if(p.playbackState == Player.STATE_ENDED) 0 else p.currentPosition.coerceAtLeast(0); playWhenReady = p.playWhenReady
            // Checkpoints update local and portable history only after actual playback.
            view.player = null
            // Interrupt an in-flight read before waiting for player release.
            reader?.cancel(); p.release()
        }; player = null; media?.close(); media = null; reader = null
        super.onStop()
    }
}
