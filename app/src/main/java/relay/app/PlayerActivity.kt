package relay.app

import android.app.Activity
import android.app.ActivityManager
import android.app.PictureInPictureParams
import android.app.PendingIntent
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
import android.os.Build
import android.util.Rational
import android.view.View
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.media.AudioManager
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.core.view.ViewCompat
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
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import androidx.media3.ui.PlayerControlView
import android.widget.LinearLayout
import org.drinkless.tdlib.TdApi
import relay.core.ArchiveKind
import relay.core.ArchiveException
import relay.core.StoredArchives
import relay.core.NextEpisodeMode
import relay.core.nextEpisodeSeconds
import relay.core.nextEpisodeRemaining
import relay.core.FoldSplit
import relay.core.HistorySource
import relay.core.playbackErrorReport
import relay.core.Piece
import relay.core.BufferPolicy
import relay.core.StartupProbe
import relay.core.PieceMap
import relay.core.VirtualMedia
import relay.core.remainingPlaybackMs
import relay.core.projectedEndMs
import relay.core.pipSeekPosition
import java.util.Date
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.io.EOFException
import java.io.IOException

@OptIn(UnstableApi::class)
class VirtualDataSource(private val media: VirtualMedia, private val head: ReadHead, private val startup: StartupProbe): BaseDataSource(true) {
    private var pos = 0L; private var remaining = 0L; private var opened = false; private var currentUri: Uri? = null
    override fun open(dataSpec: DataSpec): Long {
        if (startup.collecting) startup.opened(android.os.SystemClock.elapsedRealtime())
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
    private var watchPlayback: RelayPlayback.Session? = null
    private var media: VirtualMedia? = null
    private var reader: TdRangeReader? = null
    private var map: PieceMap? = null
    private var physicalMap: PieceMap? = null
    private var archiveKind: ArchiveKind? = null
    private var archiveReader: TdRangeReader? = null
    private var archiveWorker: Thread? = null
    private var archiveGeneration = 0
    private var archiveStatus: TextView? = null
    private var archiveResolveMs = 0L
    private var started = false
    private var foreground = false
    private var actualName = ""
    private var nextQueue = arrayListOf<Bundle>()
    private var nextMode = NextEpisodeMode.MANUAL
    private var nextSeconds = 15
    private var nextPanel: NextEpisodePanel? = null
    private var nextCancelled = false
    private var nextArmed = false
    private var advancing = false
    private var retryPrefetchAfter = 0L
    private var prefetchId = -1
    private var nextPanelTouch = false
    private lateinit var view: PlayerView
    private lateinit var playbackLayout: FrameLayout
    private var trackDefaults: TrackDefaults? = null

    private fun attachTrackMenu(controls: PlayerControlView) {
        controls.setVrButtonListener { trackDefaults?.show() }
        controls.setShowVrButton(true)
        controls.findViewById<android.widget.ImageButton>(androidx.media3.ui.R.id.exo_vr)?.apply {
            setImageResource(android.R.drawable.ic_menu_preferences)
            contentDescription = getString(R.string.tracks_title)
        }
    }

    private var nativeControls: View? = null
    private var fold: RelayFold? = null
    private var foldSplit: FoldSplit? = null
    private var foldWidth = 0
    private var foldHeight = 0
    private var tabletop = false
    private var tabletopPanel: LinearLayout? = null
    private var tabletopControls: PlayerControlView? = null
    private var tabletopClock: TextView? = null
    private var doubleTapEnabled = false
    private var safeInsets = intArrayOf(0,0,0,0)
    private var controllerPadding = intArrayOf(0,0,0,0)
    private val foldObserver = FoldObserver(this) { next -> fold = next; refreshFold() }
    private var screenMode = PlaybackScreenMode.IMMERSIVE
    private lateinit var stats: TextView
    private lateinit var clock: TextView
    private var gestures: PlaybackGestures? = null
    private var showClock = false
    private var pipAvailable = false
    private var autoPip = false
    private var lastPipAuto: Boolean? = null
    private var lastPipRatio: Rational? = null
    private data class PipControls(val pause: Boolean, val canPlayPause: Boolean, val canSeek: Boolean)
    private var lastPipControls: PipControls? = null
    // Unique per player instance; old PiP actions cannot address a new player.
    private val pipControlAction = "relay.app.PIP_CONTROL.${java.util.UUID.randomUUID()}"
    private var pipReceiverRegistered = false
    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != pipControlAction || !isInPictureInPictureMode || leaving || isFinishing) return
            val p = player ?: return
            when (intent.getIntExtra("control", 0)) {
                1, 3 -> if (p.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
                    val forward = intent.getIntExtra("control", 0) == 3
                    p.seekTo(pipSeekPosition(p.currentPosition, p.duration, forward))
                }
                2 -> if (p.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) {
                    if (p.playWhenReady && p.playbackState != Player.STATE_ENDED) p.pause()
                    else {
                        if (p.playbackState == Player.STATE_ENDED && p.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) p.seekTo(0L)
                        p.play()
                    }
                }
            }
            updatePip()
        }
    }
    private var leaving = false
    companion object {
        private var current = java.lang.ref.WeakReference<PlayerActivity>(null)
        // Called on the main thread before a new video or explicit app exit.
        fun closeExisting() {
            current.get()?.let {
                it.leaving = true
                it.stopPlayback()
                if (!it.isFinishing) it.finish()
            }
        }
        fun closeIfPlaying(historyKey: String) {
            if(current.get()?.stableKey == historyKey) closeExisting()
        }
        fun hasActivePlayback(): Boolean = current.get()?.let { it.player != null || it.archiveWorker != null } == true
        // Kept only in this process, without exception messages or personal data.
        private var lastPlaybackError: String? = null
        fun supportsGestures(context: Context): Boolean =
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) &&
                (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) != UI_MODE_TYPE_TELEVISION
        fun supportsPip(context: Context): Boolean =
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
                (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) != UI_MODE_TYPE_TELEVISION
    }
    private val playbackPrefs by lazy { getSharedPreferences("playback",Context.MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private var resume = 0L
    private var playWhenReady = true
    private var debug = false
    private var diagnostics: PlaybackDiagnostics? = null
    private var key = ""
    private var stableKey: String? = null
    private var historySource: HistorySource? = null
    private var playbackAccount = 0L
    private var lastSaved = 0L
    private var lastSavedAt = 0L
    private var lastUploadAt = 0L
    private var played = false
    private var completedSaved = false
    private var sourceCheckpointed = false
    private var name = ""
    private val ticker = object: Runnable {
        override fun run() {
            player?.let { p ->
                if(p.isPlaying) {
                    played = true
                    if(android.os.SystemClock.elapsedRealtime()-lastSavedAt >= 30000) checkpoint(p,false)
                } else if(p.playbackState == Player.STATE_ENDED && !completedSaved) checkpoint(p,true)
            }
            if (showClock && !isInPictureInPictureMode) updateClock()
            if (debug && !isInPictureInPictureMode) player?.let { p -> diagnostics?.let {
                stats.text = it.text(p, actualName, reader?.status ?: "Idle") +
                    (if(archiveKind != null) "\nArchive: ${archiveKind} / metadata ${archiveResolveMs} ms" else "") +
                    (if(foldSplit != null) "\nFold: ${if(tabletop) "tabletop" else "safe region"}" else "") +
                    (lastPlaybackError?.let { report -> "\nLast playback error: $report" } ?: "")
            } }
            player?.let { updateNext(it) }
            if(player != null && !leaving) handler.postDelayed(this,1000)
        }
    }
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(InterfaceLanguage.wrap(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Telegram.isReady()) { startActivity(android.content.Intent(this, MainActivity::class.java)); finish(); return }
        current = java.lang.ref.WeakReference(this)
        pipAvailable = supportsPip(this)
        autoPip = pipAvailable && playbackPrefs.getBoolean("autoPip",true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val ids = intent.getIntArrayExtra("ids"); val sizes = intent.getLongArrayExtra("sizes")
        if(ids == null || sizes == null || ids.isEmpty() || ids.size != sizes.size) { finish(); return }
        val physical = runCatching { PieceMap(ids.indices.map { Piece(ids[it],sizes[it]) }) }.getOrNull()
        if(physical == null) { finish(); return }
        physicalMap = physical
        val archive = intent.getStringExtra("archive")
        archiveKind = archive?.let { runCatching { ArchiveKind.valueOf(it) }.getOrNull() }
        if(archive != null && archiveKind == null) { finish(); return }
        map = if(archiveKind == null) physical else null
        name = intent.getStringExtra("name") ?: "Media"; actualName = name
        key = "${intent.getStringExtra("scope")}:${ids.joinToString(",")}:${sizes.joinToString(",")}"
        stableKey = intent.getStringExtra("historyKey")
        playbackAccount = Telegram.accountId
        historySource = intent.getLongArrayExtra("historyMessages")?.let { messageIds ->
            HistorySource(intent.getLongExtra("historyChat",0),messageIds.toList(),sizes.toList())
                .takeIf { source -> stableKey?.let { source.matches(it) } == true }
        }
        resume = if(intent.getBooleanExtra("fromStart",false)) 0 else
            (stableKey?.let { HistorySync.position(this,it) } ?: getSharedPreferences("history",Context.MODE_PRIVATE).getLong(key,0))
        lastSaved = resume; lastSavedAt = android.os.SystemClock.elapsedRealtime(); lastUploadAt = lastSavedAt
        debug = playbackPrefs.getBoolean("showDebug",false)
        showClock = playbackPrefs.getBoolean("showClock",false)
        val touch = supportsGestures(this)
        screenMode = if(touch) PlaybackScreenMode.from(playbackPrefs.getString("screenMode",null)) else PlaybackScreenMode.IMMERSIVE
        val doubleTapSeek = touch && playbackPrefs.getBoolean("doubleTapSeek",false)
        doubleTapEnabled = doubleTapSeek
        val verticalGestures = touch && playbackPrefs.getBoolean("touchGestures",true)
        configureScreenWindow()
        val layout = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        playbackLayout = layout
        view = PlayerView(this).apply {
            useController = true; controllerShowTimeoutMs = 4000; setShowSubtitleButton(true)
            if (doubleTapSeek) { setShowRewindButton(false); setShowFastForwardButton(false) }
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING); isFocusable = true
        }
        nativeControls = view.findViewById<View>(androidx.media3.ui.R.id.exo_controller)
        (nativeControls as? PlayerControlView)?.let { attachTrackMenu(it) }
        nativeControls?.let { controllerPadding = intArrayOf(it.paddingLeft,it.paddingTop,it.paddingRight,it.paddingBottom) }
        layout.addView(view,FrameLayout.LayoutParams(-1,-1))
        stats = TextView(this).apply { setTextColor(Color.rgb(131,217,155)); setBackgroundColor(0xB0101418.toInt()); textSize = 11f; typeface = android.graphics.Typeface.MONOSPACE; setPadding(12,12,12,12); visibility = if(debug) android.view.View.VISIBLE else android.view.View.GONE; isClickable = false; isFocusable = false }
        layout.addView(stats,FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.START))
        clock = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 19.5f
            // Use the system Droid Sans Mono when available, without bundling a font.
            // OEMs may omit or replace the file; retain Android's monospace fallback.
            typeface = runCatching {
                android.graphics.Typeface.createFromFile("/system/fonts/DroidSansMono.ttf")
            }.getOrElse { android.graphics.Typeface.MONOSPACE }
            gravity = Gravity.END
            visibility = if (showClock) android.view.View.VISIBLE else android.view.View.GONE
            isClickable = false; isFocusable = false
        }
        layout.addView(clock,FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.END).apply { topMargin = dp(16); marginEnd = dp(20) })
        if(archiveKind != null) {
            archiveStatus = TextView(this).apply {
                text = "Reading archive metadata…"; setTextColor(Color.WHITE)
                typeface = android.graphics.Typeface.MONOSPACE; textSize = 15f; gravity = Gravity.CENTER
                setPadding(dp(16),dp(12),dp(16),dp(12))
            }
            layout.addView(archiveStatus,FrameLayout.LayoutParams(-1,-2,Gravity.CENTER))
        }
        nextMode = NextEpisodeMode.from(playbackPrefs.getString("nextEpisodeMode",null))
        nextSeconds = nextEpisodeSeconds(playbackPrefs.getInt("nextEpisodeSeconds",15))
        nextQueue = PlaybackLaunch.queue(intent)
        val next = PlaybackLaunch.first(nextQueue)
        if(nextMode != NextEpisodeMode.OFF && next != null) {
            nextPanel = NextEpisodePanel(this,next.getString("name") ?: "", { advanceEpisode() }, {
                nextCancelled = true; hideNextPanel(); cancelPrefetch()
            })
            layout.addView(nextPanel,FrameLayout.LayoutParams(dp(320),-2,Gravity.BOTTOM or Gravity.RIGHT).apply {
                rightMargin = dp(16); bottomMargin = dp(76)
            })
        }
        if (verticalGestures || doubleTapSeek) {
            if (verticalGestures) volumeControlStream = AudioManager.STREAM_MUSIC
            gestures = PlaybackGestures(this,layout,verticalGestures,doubleTapSeek,
                onSingleTap = { if (!isFinishing && !isInPictureInPictureMode && hasWindowFocus() && !view.isControllerFullyVisible) view.showController() },
                onSeek = { forward -> seekByTap(forward) })
        }
        if (screenMode.edgeToEdge) installCutoutInsets(layout)
        setContentView(layout)
        layout.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> refreshFold() }
        if (screenMode.edgeToEdge) ViewCompat.requestApplyInsets(layout)
        if (pipAvailable) {
            ContextCompat.registerReceiver(this, pipReceiver, IntentFilter(pipControlAction), ContextCompat.RECEIVER_NOT_EXPORTED)
            pipReceiverRegistered = true
        }
        if (showClock) updateClock()
        view.requestFocus()
        applyScreenMode()
    }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if(event.actionMasked == MotionEvent.ACTION_DOWN) {
            nextPanelTouch = nextPanel?.let { panel ->
                if(panel.visibility != View.VISIBLE) false else {
                    val xy = IntArray(2); panel.getLocationOnScreen(xy)
                    event.rawX >= xy[0] && event.rawX < xy[0]+panel.width &&
                        event.rawY >= xy[1] && event.rawY < xy[1]+panel.height
                }
            } ?: false
        }
        if(nextPanelTouch) {
            if(event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) nextPanelTouch = false
            return super.dispatchTouchEvent(event)
        }
        val controls = gestures
        if (controls == null || !::view.isInitialized || isInPictureInPictureMode || foldSplit != null ||
            (event.source and android.view.InputDevice.SOURCE_TOUCHSCREEN) != android.view.InputDevice.SOURCE_TOUCHSCREEN)
            return super.dispatchTouchEvent(event)
        return controls.dispatch(event,view.isControllerFullyVisible || nativeControls?.isShown == true) { super.dispatchTouchEvent(it) }
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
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
        clock.text = "Now ${timeFormat.format(Date(now))}\nLeft $durationText\nEnd $finishText"
        tabletopClock?.text = clock.text
    }
    /** The video surface stays attached to the same PlayerView. The Media3 controls
     * in the lower region are created only when needed and use that same player. */
    private fun ensureTabletopPanel(): LinearLayout {
        tabletopPanel?.let { return it }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(28,33,39))
            setPadding(dp(12),dp(8),dp(12),dp(8))
            visibility = View.GONE
        }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val label = TextView(this).apply {
            text = name; textSize = 14f; typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(Color.WHITE); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        heading.addView(label,LinearLayout.LayoutParams(0,-2,1f))
        val time = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.END
            typeface = clock.typeface; text = clock.text
            visibility = if(showClock) View.VISIBLE else View.GONE
        }
        tabletopClock = time
        heading.addView(time,LinearLayout.LayoutParams(-2,-2).apply { marginStart = dp(8) })
        panel.addView(heading,LinearLayout.LayoutParams(-1,-2))
        // Use the stock Media3 controls, not a second media source or decoder.
        val controls = PlayerControlView(this).apply {
            setShowTimeoutMs(0); setShowSubtitleButton(true)
        }
        attachTrackMenu(controls)
        tabletopControls = controls
        panel.addView(controls,LinearLayout.LayoutParams(-1,0,1f))
        playbackLayout.addView(panel,FrameLayout.LayoutParams(-1,-1))
        tabletopPanel = panel
        return panel
    }
    private fun region(width: Int, height: Int, left: Int, top: Int) =
        FrameLayout.LayoutParams(width,height,Gravity.TOP or Gravity.LEFT).apply { leftMargin = left; topMargin = top }
    private fun place(view: View, params: FrameLayout.LayoutParams) {
        val old = view.layoutParams as? FrameLayout.LayoutParams
        if(old == null || old.width != params.width || old.height != params.height ||
            old.leftMargin != params.leftMargin || old.topMargin != params.topMargin || old.gravity != params.gravity)
            view.layoutParams = params
    }
    private fun refreshFold(force: Boolean = false) {
        if(!::playbackLayout.isInitialized || !::view.isInitialized || isFinishing || isDestroyed) return
        val split = if(isInPictureInPictureMode) null else fold?.split(playbackLayout)
        val w = playbackLayout.width; val h = playbackLayout.height
        if(!force && split == foldSplit && w == foldWidth && h == foldHeight) return
        foldWidth = w; foldHeight = h
        val wasTabletop = tabletop
        foldSplit = split
        tabletop = split?.let { !it.vertical && it.fits(dp(240)) && playbackPrefs.getBoolean("tabletop",true) } == true
        gestures?.clear()
        var left = 0; var top = 0; var width = w; var height = h
        if(split != null) {
            if(tabletop) height = split.before
            else if(split.vertical) {
                width = if(split.largerBefore) split.before else split.after
                if(!split.largerBefore) left = split.before + split.gap
            } else {
                height = if(split.largerBefore) split.before else split.after
                if(!split.largerBefore) top = split.before + split.gap
            }
        }
        place(view,if(split == null) FrameLayout.LayoutParams(-1,-1) else region(width,height,left,top))
        if(tabletop && split != null) {
            val panel = ensureTabletopPanel()
            place(panel,region(w,split.after,0,split.before+split.gap))
            val safe = safeInsets
            panel.setPadding(dp(12)+safe[0],dp(8),dp(12)+safe[2],dp(8)+safe[3])
            panel.visibility = View.VISIBLE
            val controls = tabletopControls!!
            if(controls.player !== player) controls.player = player
            controls.show()
        } else {
            tabletopControls?.let { it.hide(); it.player = null }
            tabletopPanel?.visibility = View.GONE
        }
        view.useController = !isInPictureInPictureMode && !tabletop
        view.setShowRewindButton(!doubleTapEnabled || split != null)
        view.setShowFastForwardButton(!doubleTapEnabled || split != null)
        if(wasTabletop && !tabletop && !isInPictureInPictureMode) view.showController()
        if(tabletop) {
            view.hideController()
            if(!wasTabletop && !view.isInTouchMode) tabletopControls?.requestFocus()
        }
        stats.visibility = if(debug && !isInPictureInPictureMode) View.VISIBLE else View.GONE
        clock.visibility = if(showClock && !isInPictureInPictureMode && !tabletop) View.VISIBLE else View.GONE
        applyOverlayInsets()
    }
    private fun applyOverlayInsets() {
        val s = safeInsets
        val split = foldSplit
        val h = playbackLayout.height
        var left = 0; var top = 0; var right = 0; var bottom = 0
        if(split != null) {
            if(tabletop) bottom = split.gap+split.after
            else if(split.vertical) {
                if(split.largerBefore) right = split.gap+split.after else left = split.before+split.gap
            } else {
                if(split.largerBefore) bottom = split.gap+split.after else top = split.before+split.gap
            }
        }
        val l = (s[0]-left).coerceAtLeast(0); val t = (s[1]-top).coerceAtLeast(0)
        val r = (s[2]-right).coerceAtLeast(0); val b = (s[3]-bottom).coerceAtLeast(0)
        nativeControls?.setPadding(controllerPadding[0]+l,controllerPadding[1]+t,controllerPadding[2]+r,controllerPadding[3]+b)
        val rtl = playbackLayout.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val statsParams = stats.layoutParams as FrameLayout.LayoutParams
        val start = if(rtl) right+r else left+l
        val topInset = top+t
        if(statsParams.marginStart != start || statsParams.topMargin != topInset || statsParams.marginEnd != (if(rtl) left+l else right+r)) {
            statsParams.marginStart = start; statsParams.topMargin = topInset
            statsParams.marginEnd = if(rtl) left+l else right+r
            stats.layoutParams = statsParams
        }
        stats.maxHeight = if(split == null) Int.MAX_VALUE else (h-top-bottom-t-b).coerceAtLeast(1)
        val clockParams = clock.layoutParams as FrameLayout.LayoutParams
        val end = dp(20)+(if(rtl) left+l else right+r)
        val clockTop = dp(16)+topInset
        val clockStart = if(rtl) right+r else left+l
        if(clockParams.marginEnd != end || clockParams.topMargin != clockTop || clockParams.marginStart != clockStart) {
            clockParams.marginEnd = end; clockParams.topMargin = clockTop; clockParams.marginStart = clockStart; clock.layoutParams = clockParams
        }
        nextPanel?.let { panel ->
            val w = playbackLayout.width
            val lp = panel.layoutParams as FrameLayout.LayoutParams
            val rm = right+r+dp(12)
            val bm = bottom+b+dp(if(tabletop) 8 else 76)
            val width = minOf(dp(320),(w-left-l-rm-dp(12)).coerceAtLeast(1))
            if(w > 0 && (lp.width != width || lp.rightMargin != rm || lp.bottomMargin != bm)) {
                lp.width = width; lp.rightMargin = rm; lp.bottomMargin = bm; panel.layoutParams = lp
            }
        }
        gestures?.setSafeInsets(s[0],s[2])
    }
    /** A status bar is independent of navigation and the physical camera cutout. */
    private fun configureScreenWindow() {
        WindowCompat.setDecorFitsSystemWindows(window,!screenMode.edgeToEdge)
        if (screenMode == PlaybackScreenMode.STATUS_BAR) window.statusBarColor = Color.BLACK
        if (screenMode == PlaybackScreenMode.OVERLAY_STATUS_BAR) {
            window.statusBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 29) window.isStatusBarContrastEnforced = false
        }
        if (screenMode.edgeToEdge && Build.VERSION.SDK_INT >= 28) {
            val attrs = window.attributes
            attrs.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30)
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = attrs
        }
    }
    /** Video may extend into the cutout area, but interactive controls and overlays may not. */
    private fun installCutoutInsets(layout: FrameLayout) {
        ViewCompat.setOnApplyWindowInsetsListener(layout) { _,insets ->
            val types = WindowInsetsCompat.Type.displayCutout() or
                (if(screenMode.showsStatusBar) WindowInsetsCompat.Type.statusBars() else 0)
            val safe = insets.getInsetsIgnoringVisibility(types)
            safeInsets = if(isInPictureInPictureMode) intArrayOf(0,0,0,0) else intArrayOf(safe.left,safe.top,safe.right,safe.bottom)
            applyOverlayInsets()
            if(tabletop) tabletopPanel?.setPadding(dp(12)+safeInsets[0],dp(8),dp(12)+safeInsets[2],dp(8)+safeInsets[3])
            insets
        }
    }
    private fun applyScreenMode() {
        if (!::view.isInitialized || isFinishing || isInPictureInPictureMode) return
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (screenMode.showsStatusBar) {
                isAppearanceLightStatusBars = false
                hide(WindowInsetsCompat.Type.navigationBars())
                show(WindowInsetsCompat.Type.statusBars())
            } else hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    /** Delegate to the same Media3 commands and increments as the native buttons. */
    private fun seekByTap(forward: Boolean): Long? {
        val p = player ?: return null
        if (isFinishing || isInPictureInPictureMode || !p.isCommandAvailable(
            if(forward) Player.COMMAND_SEEK_FORWARD else Player.COMMAND_SEEK_BACK)) return null
        val from = p.currentPosition.coerceAtLeast(0L)
        val delta = if (forward) {
            val remaining = if (p.duration >= 0L) (p.duration-from).coerceAtLeast(0L) else Long.MAX_VALUE-from
            minOf(p.seekForwardIncrement,remaining)
        } else -minOf(p.seekBackIncrement,from)
        if (delta == 0L) return null
        if (forward) p.seekForward() else p.seekBack()
        return delta
    }
    private fun pipWanted(): Boolean = autoPip && !leaving && !isFinishing &&
        player?.let { it.playWhenReady && (it.playbackState == Player.STATE_READY || it.playbackState == Player.STATE_BUFFERING) } == true
    private fun pipRatio(): Rational {
        val v = player?.videoSize ?: return Rational(16,9)
        val ratio = if (v.height > 0) v.width.toDouble() * v.pixelWidthHeightRatio / v.height else 0.0
        return if (ratio.isFinite() && ratio > 0) Rational((ratio.coerceIn(1.0/2.39,2.39)*1000).toInt().coerceAtLeast(419),1000) else Rational(16,9)
    }
    private fun pipControls(): PipControls? = player?.let { p ->
        PipControls(p.playWhenReady && p.playbackState != Player.STATE_ENDED,
            p.isCommandAvailable(Player.COMMAND_PLAY_PAUSE),
            p.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
    }
    private fun pipAction(code: Int, icon: Int, title: String, enabled: Boolean): RemoteAction {
        val intent = Intent(pipControlAction).setPackage(packageName).putExtra("control", code)
        val pending = PendingIntent.getBroadcast(this, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return RemoteAction(Icon.createWithResource(this, icon), title, title, pending).apply { setEnabled(enabled) }
    }
    private fun pipActions(controls: PipControls?): List<RemoteAction> {
        if (controls == null || leaving || !pipReceiverRegistered) return emptyList()
        val toggle = pipAction(2, if (controls.pause) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            if (controls.pause) getString(R.string.pause) else getString(R.string.play), controls.canPlayPause)
        val rewind = pipAction(1, android.R.drawable.ic_media_rew, "Back 10 seconds", controls.canSeek)
        val forward = pipAction(3, android.R.drawable.ic_media_ff, "Forward 10 seconds", controls.canSeek)
        // Prefer play/pause if an OEM exposes fewer than three action slots.
        return when (maxNumPictureInPictureActions) {
            0 -> emptyList()
            1 -> listOf(toggle)
            2 -> listOf(toggle, forward)
            else -> listOf(rewind, toggle, forward)
        }
    }
    private fun pipParams(automatic: Boolean): PictureInPictureParams = PictureInPictureParams.Builder().apply {
        setAspectRatio(pipRatio())
        setActions(pipActions(pipControls()))
        if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(automatic)
    }.build()
    private fun updatePip() {
        if (!pipAvailable) return
        val wanted = pipWanted(); val ratio = pipRatio(); val controls = if (leaving) null else pipControls()
        if (wanted == lastPipAuto && ratio == lastPipRatio && controls == lastPipControls) return
        runCatching {
            setPictureInPictureParams(pipParams(wanted))
            lastPipAuto = wanted; lastPipRatio = ratio; lastPipControls = controls
        }
    }
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && pipWanted() && !isInPictureInPictureMode) {
            runCatching { enterPictureInPictureMode(pipParams(false)) }
        }
    }
    override fun onPictureInPictureModeChanged(inPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPictureInPictureMode,newConfig)
        if (!::view.isInitialized) return
        gestures?.pipChanged(inPictureInPictureMode)
        if (inPictureInPictureMode) { view.hideController(); hideNextPanel(); cancelPrefetch(); nextArmed = false }
        view.useController = !inPictureInPictureMode
        refreshFold(force = true)
        stats.visibility = if (debug && !inPictureInPictureMode) View.VISIBLE else View.GONE
        clock.visibility = if (showClock && !inPictureInPictureMode && !tabletop) View.VISIBLE else View.GONE
        diagnostics?.visible = debug && !inPictureInPictureMode
        if (::playbackLayout.isInitialized && screenMode.edgeToEdge) ViewCompat.requestApplyInsets(playbackLayout)
        if (!inPictureInPictureMode) { applyScreenMode(); if (showClock) updateClock() }
    }
    @Deprecated("Legacy API intentionally supported on Android TV") override fun onBackPressed() {
        leaving = true; updatePip(); finish()
    }
    override fun onResume() { super.onResume(); foreground = true; Telegram.activityResumed(); applyScreenMode(); updatePip() }
    override fun onPause() { foreground = false; nextArmed = false; hideNextPanel(); cancelPrefetch(); gestures?.clear(); Telegram.activityPaused(); super.onPause() }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyScreenMode() else gestures?.clear()
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        gestures?.clear()
        refreshFold(force = true)
        applyScreenMode()
        if (::playbackLayout.isInitialized && screenMode.edgeToEdge) ViewCompat.requestApplyInsets(playbackLayout)
    }
    override fun onStart() {
        super.onStart()
        if(leaving || isFinishing || !::view.isInitialized) return
        started = true; foldObserver.start()
        val m = map
        if(m == null) resolveArchive() else startPlayback(m)
    }
    private fun resolveArchive() {
        val physical = physicalMap ?: return
        val kind = archiveKind ?: return
        if(!started || leaving || archiveWorker != null || map != null) return
        val generation = archiveGeneration
        val began = android.os.SystemClock.elapsedRealtime()
        val r = TdRangeReader(this,StartupProbe(began),recycleCache=false,window=128L*1024)
        archiveReader = r
        archiveWorker = Thread({
            val outcome = runCatching { r.use { StoredArchives.resolve(kind,physical,it,SevenHeaderDecoder) } }
            handler.post {
                archiveReader = null; archiveWorker = null
                if(!started || leaving || isFinishing || isDestroyed || Telegram.accountId != playbackAccount) return@post
                if(generation != archiveGeneration) { resolveArchive(); return@post }
                outcome.onSuccess { result ->
                    archiveResolveMs = android.os.SystemClock.elapsedRealtime()-began
                    actualName = result.name; map = result.map; archiveStatus?.visibility = View.GONE
                    startPlayback(result.map)
                }.onFailure { error ->
                    archiveStatus?.text = "Archive could not be opened"
                    android.app.AlertDialog.Builder(this).setTitle("Archive not supported")
                        .setMessage(if(error is ArchiveException) error.message else "Could not read archive metadata. Check all volumes and your connection.")
                        .setPositiveButton(getString(R.string.close)) { _,_ -> finish() }.setOnCancelListener { finish() }.show()
                }
            }
        },"Relay archive metadata").apply { start() }
    }
    private fun startPlayback(m: PieceMap) {
        if(player != null || isFinishing || leaving || !started) return
        played = false; completedSaved = false; sourceCheckpointed = false; lastSaved = resume; lastSavedAt = android.os.SystemClock.elapsedRealtime(); lastUploadAt = lastSavedAt
        val startup = StartupProbe(android.os.SystemClock.elapsedRealtime())
        val r = TdRangeReader(this,startup,recycleCache = playbackPrefs.getBoolean("limitCache",true), aggressive = playbackPrefs.getBoolean("legacyCache",false)); reader = r; val source = VirtualMedia(m,r); media = source
        val am = getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        val policy = BufferPolicy.forDevice(am?.isLowRamDevice != false,info.totalMem)
        val buffers = DefaultLoadControl.Builder().setBufferDurationsMs(policy.minMs,policy.maxMs,policy.startMs,policy.rebufferMs)
            .setTargetBufferBytes(policy.targetBytes).setPrioritizeTimeOverSizeThresholds(false).setBackBuffer(0,false).build()
        // Default mode keeps platform decoding/passthrough first. A preference is
        // available for devices which advertise a native audio path but fail to play it.
        val preferFfmpeg = playbackPrefs.getBoolean("preferFfmpegAudio",false)
        val renderers = DefaultRenderersFactory(this).setExtensionRendererMode(
            if (preferFfmpeg) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
            else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        val p = ExoPlayer.Builder(this,renderers).setLoadControl(buffers).build(); player = p; view.player = p
        if(tabletop) tabletopControls?.let { it.player = p; it.show() }
        trackDefaults = TrackDefaults(this,p,playbackAccount,intent.getStringExtra("trackScope") ?: intent.getStringExtra("scope").orEmpty(),
            stableKey,name,actualName,buildMap {
                if(PlaybackLaunch.first(PlaybackLaunch.previous(intent)) != null)
                    put(getString(R.string.previous)) { switchEpisode(true,false) }
                if(PlaybackLaunch.first(nextQueue) != null)
                    put(getString(R.string.next)) { switchEpisode(false,false) }
            }).also { p.addListener(it) }
        val head = ReadHead()
        val d = PlaybackDiagnostics(this, m, head, r, preferFfmpeg, startup); diagnostics = d; d.visible = debug && !isInPictureInPictureMode
        p.addAnalyticsListener(d); p.addListener(d)
        p.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) { updatePip() }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,newPosition: Player.PositionInfo,reason: Int) {
                if(reason == Player.DISCONTINUITY_REASON_SEEK) { nextArmed = false; hideNextPanel(); cancelPrefetch() }
            }
            override fun onPlaybackStateChanged(state: Int) {
                if(player !== p || leaving) return
                if(state == Player.STATE_ENDED) checkpoint(p,true)
                updateNext(p)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if(player === p && !leaving) {
                    if(isPlaying) played = true
                    updateNext(p)
                }
            }
        })
        p.addListener(object:Player.Listener {
            override fun onPlayerError(error:PlaybackException) {
                nextCancelled = true; hideNextPanel(); cancelPrefetch()
                val report = playbackErrorReport(error.errorCodeName,error)
                lastPlaybackError = report
                if(!isFinishing && !isDestroyed) android.app.AlertDialog.Builder(this@PlayerActivity).setTitle("Playback error")
                    .setMessage(report).setPositiveButton(getString(R.string.close)) { _,_ -> finish() }.show()
            }
        })
        val uri = Uri.Builder().scheme("relay").authority("stream").appendPath(actualName).build()
        val item = MediaItem.fromUri(uri)
        val chapters = java.util.concurrent.atomic.AtomicReference(LongArray(0))
        watchPlayback = RelayPlayback.start(this, p, chapters) { verb ->
            if(player === p && foreground && !leaving && !isInPictureInPictureMode && hasWindowFocus()) {
                val title = when(verb) {
                    "SAVE" -> "Save current audio and subtitles for this series?"
                    "NEXT" -> "Play the next episode?"
                    else -> "Play the previous episode?"
                }
                android.app.AlertDialog.Builder(this).setTitle(title).setNegativeButton(getString(R.string.cancel),null)
                    .setPositiveButton(getString(R.string.confirm)) { _,_ ->
                        if(player === p && foreground && playbackAccount == Telegram.accountId) {
                            if(verb == "SAVE") trackDefaults?.saveSeries() else switchEpisode(verb == "PREVIOUS",false)
                        }
                    }.show()
            }
        }
        val listener = if(watchPlayback == null) null else java.util.function.Consumer<LongArray> { chapters.set(it) }
        val extractors = RelayExtractorsFactory(listener,
            playbackPrefs.getInt("audioDelay",0).coerceIn(-2000,2000),
            playbackPrefs.getInt("textDelay",0).coerceIn(-5000,5000))
        p.setMediaSource(ProgressiveMediaSource.Factory(DataSource.Factory { VirtualDataSource(source, head, startup) }, extractors).createMediaSource(item),resume)
        p.playWhenReady = playWhenReady; d.markPrepare(); p.prepare(); updatePip(); handler.post(ticker)
    }
    private fun hideNextPanel() {
        nextPanel?.let {
            if(it.visibility == View.VISIBLE) {
                if(it.hasFocus()) (if(tabletop) tabletopControls else view)?.requestFocus()
                it.visibility = View.GONE
            }
        }
    }
    private fun cancelPrefetch() {
        val id = prefetchId
        prefetchId = -1
        if(id > 0 && Telegram.isReady() && Telegram.accountId == playbackAccount)
            runCatching { Telegram.send(TdApi.CancelDownloadFile(id,false)) }
    }
    private fun prefetchNext(p: ExoPlayer) {
        if(prefetchId > 0 || android.os.SystemClock.elapsedRealtime() < retryPrefetchAfter || !playbackPrefs.getBoolean("nextEpisodePrefetch",true) || !p.isPlaying ||
            !Telegram.isReady() || Telegram.accountId != playbackAccount ||
            (p.totalBufferedDuration < 8000 && p.bufferedPosition < p.duration-250)) return
        val next = PlaybackLaunch.first(nextQueue) ?: return
        val id = next.getIntArray("ids")?.firstOrNull() ?: return
        val size = next.getLongArray("sizes")?.firstOrNull() ?: return
        if(physicalMap?.pieces?.any { it.fileId == id } != false) return
        prefetchId = id
        retryPrefetchAfter = android.os.SystemClock.elapsedRealtime() + 3000L
        runCatching { Telegram.send(TdApi.DownloadFile(id,4,0,minOf(512L*1024,size),false)) }
            .onFailure { prefetchId = -1 }
    }
    private fun updateNext(p: ExoPlayer) {
        val panel = nextPanel ?: return
        if(nextCancelled || leaving || advancing || !foreground || isInPictureInPictureMode || p.playerError != null) {
            hideNextPanel(); cancelPrefetch(); return
        }
        val ended = p.playbackState == Player.STATE_ENDED
        val left = if(ended) 0L else nextEpisodeRemaining(p.duration,p.currentPosition,p.playbackParameters.speed,nextSeconds)
        if(left == null) { nextArmed = false; hideNextPanel(); cancelPrefetch(); return }
        if(p.isPlaying) nextArmed = true
        if(!played && !nextArmed && !ended) { hideNextPanel(); cancelPrefetch(); return }
        if(ended && nextMode == NextEpisodeMode.AUTOMATIC && nextArmed) {
            handler.post {
                if(player === p && p.playbackState == Player.STATE_ENDED && nextArmed) advanceEpisode()
            }
            return
        }
        if(panel.visibility != View.VISIBLE) {
            panel.visibility = View.VISIBLE; panel.bringToFront()
            if(!panel.isInTouchMode) panel.focusCancel()
        }
        panel.update(left,nextSeconds,nextMode,ended)
        if(p.isPlaying && !ended) prefetchNext(p) else cancelPrefetch()
    }
    private fun advanceEpisode() {
        if(!nextCancelled) switchEpisode(false,true)
    }
    private fun switchEpisode(backwards: Boolean, completed: Boolean) {
        if(leaving || advancing || !foreground || isInPictureInPictureMode ||
            !Telegram.isReady() || Telegram.accountId != playbackAccount) return
        if(player == null) return
        val launch = PlaybackLaunch.move(this,intent,backwards)
        if(launch == null) {
            android.widget.Toast.makeText(this,"Episode unavailable",android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        advancing = true; leaving = true
        // Explicit play now from the end prompt counts as completing this episode.
        // The release checkpoint records completion rather than a partial position.
        stopPlayback(markCompleted=completed)
        startActivity(launch); finish()
    }
    private fun checkpoint(p: ExoPlayer, flush: Boolean, markCompleted: Boolean = false) {
        val ended = markCompleted || p.playbackState == Player.STATE_ENDED
        if((!played && !ended) || playbackAccount == 0L || Telegram.accountId != playbackAccount) return
        val pos = if(ended) 0L else p.currentPosition.coerceAtLeast(0)
        val now = android.os.SystemClock.elapsedRealtime(); lastSavedAt = now
        if(pos != lastSaved || ended != completedSaved || (!sourceCheckpointed && historySource != null && played)) {
            val legacy = getSharedPreferences("history",Context.MODE_PRIVATE).edit().putLong(key,pos)
            stableKey?.let { legacy.putString("stable:$it",key) }
            legacy.apply()
            stableKey?.let { HistorySync.record(this,it,position = pos,name = name,duration = p.duration,completed = ended,source = historySource,account = playbackAccount) }
            lastSaved = pos; completedSaved = ended; sourceCheckpointed = true
        }
        if(flush || now-lastUploadAt >= 120000) { lastUploadAt = now; HistorySync.request(this) }
    }
    private fun stopPlayback(markCompleted: Boolean = false) {
        trackDefaults = null
        watchPlayback?.close(); watchPlayback = null
        started = false; archiveGeneration++; archiveReader?.cancel(); archiveWorker?.interrupt()
        hideNextPanel(); cancelPrefetch(); nextArmed = false
        gestures?.clear()
        handler.removeCallbacks(ticker)
        diagnostics?.close(); diagnostics = null
        player?.let { p -> checkpoint(p,true,markCompleted); resume = if(markCompleted || p.playbackState == Player.STATE_ENDED) 0 else p.currentPosition.coerceAtLeast(0); playWhenReady = p.playWhenReady
            // Checkpoints update local and portable history only after actual playback.
            tabletopControls?.player = null
            view.player = null
            // Interrupt an in-flight read before waiting for player release.
            reader?.cancel(); p.release()
        }; player = null; media?.close(); media = null; reader = null
        updatePip()
    }
    override fun onStop() {
        foldObserver.stop()
        stopPlayback()
        super.onStop()
    }
    override fun onDestroy() {
        leaving = true
        foldObserver.stop()
        stopPlayback()
        if (pipReceiverRegistered) {
            unregisterReceiver(pipReceiver)
            pipReceiverRegistered = false
        }
        if (current.get() === this) current.clear()
        super.onDestroy()
    }
}
