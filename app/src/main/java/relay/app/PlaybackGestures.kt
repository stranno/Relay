package relay.app

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout

import android.widget.TextView
import relay.core.DragDirection
import relay.core.TouchPolicy
import relay.core.TouchSide
import kotlin.math.roundToInt

/** Observes touches without stealing taps or the Media3 controller's own gestures. */
internal class PlaybackGestures(private val activity: Activity, layout: FrameLayout) {
    private val audio = activity.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()
    private val root = layout
    private var side: TouchSide? = null
    private var claimed = false
    private var abandoned = false
    private var x = 0f; private var y = 0f; private var baseline = 0f
    private var minVolume = 0; private var maxVolume = 0
    private var brightnessBeforePip: Float? = null
    private fun dp(n: Int) = (n * activity.resources.displayMetrics.density + .5f).toInt()
    private val label = TextView(activity).apply {
        textSize = 17f; setTextColor(Color.WHITE); typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER
    }
    private val bar = object : View(activity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var level: Int? = null
        fun setLevel(value: Int?) { level = value; invalidate() }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val r = dp(4).toFloat(); val w = width.toFloat(); val h = height.toFloat()
            paint.color = 0x55FFFFFF
            canvas.drawRoundRect(RectF(0f,0f,w,h),r,r,paint)
            level?.let { value ->
                val top = h * (1f - value.coerceIn(0,100)/100f)
                if (top < h) { paint.color = Color.WHITE; canvas.drawRoundRect(RectF(0f,top,w,h),r,r,paint) }
            }
        }
    }
    private val panel = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(10),dp(10),dp(10),dp(10))
        background = GradientDrawable().apply { setColor(0xC0101418.toInt()); cornerRadius = dp(8).toFloat() }
        addView(bar,LinearLayout.LayoutParams(dp(9),dp(100)))
        addView(label,LinearLayout.LayoutParams(-2,-2).apply { topMargin = dp(8) })
        visibility = View.GONE; isClickable = false; isFocusable = false
    }
    private val hide = Runnable { panel.visibility = View.GONE }
    init { layout.addView(panel,FrameLayout.LayoutParams(-2,-2,Gravity.CENTER_VERTICAL or Gravity.START)) }
    private fun show(which: TouchSide, text: String, percent: Int?) {
        // Place feedback on the opposite side of the screen, outside the touching third.
        panel.layoutParams = FrameLayout.LayoutParams(-2,-2,Gravity.CENTER_VERTICAL or
            (if (which == TouchSide.BRIGHTNESS) Gravity.RIGHT else Gravity.LEFT)).apply {
            leftMargin = dp(24); rightMargin = dp(24)
        }
        label.text = text; bar.visibility = if (percent == null) View.GONE else View.VISIBLE
        bar.setLevel(percent); panel.visibility = View.VISIBLE
        handler.removeCallbacks(hide); handler.postDelayed(hide,850)
    }
    private fun systemBrightness(): Float = runCatching {
        Settings.System.getInt(activity.contentResolver,Settings.System.SCREEN_BRIGHTNESS,128).coerceIn(0,255) / 255f
    }.getOrDefault(.5f)
    private fun start(which: TouchSide): Boolean {
        when (which) {
            TouchSide.BRIGHTNESS -> baseline = activity.window.attributes.screenBrightness.takeIf { it >= 0f } ?: systemBrightness()
            TouchSide.VOLUME -> {
                val a = audio ?: return false
                if (a.isVolumeFixed) return false
                maxVolume = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                minVolume = if (Build.VERSION.SDK_INT >= 28) a.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0
                if (maxVolume <= minVolume) return false
                baseline = (a.getStreamVolume(AudioManager.STREAM_MUSIC)-minVolume).toFloat()/(maxVolume-minVolume)
            }
        }
        return true
    }
    private fun update(which: TouchSide, dy: Float) {
        val value = TouchPolicy.change(baseline,-dy,root.height.toFloat())
        when (which) {
            TouchSide.BRIGHTNESS -> {
                val brightness = TouchPolicy.brightness(value)
                val attrs = activity.window.attributes; attrs.screenBrightness = brightness; activity.window.attributes = attrs
                val p = (brightness*100).roundToInt()
                show(which,if(brightness < 0f) "Brightness\nAUTO" else "Brightness\n$p%",p.takeIf { brightness >= 0f })
            }
            TouchSide.VOLUME -> {
                val a = audio ?: return
                val target = TouchPolicy.volume(value,minVolume,maxVolume)
                runCatching { if (a.getStreamVolume(AudioManager.STREAM_MUSIC) != target) a.setStreamVolume(AudioManager.STREAM_MUSIC,target,0) }
                val current = a.getStreamVolume(AudioManager.STREAM_MUSIC)
                val p = ((current-minVolume)*100f/(maxVolume-minVolume)).roundToInt().coerceIn(0,100)
                show(which,"Volume\n$p%",p)
            }
        }
    }
    fun dispatch(event: MotionEvent, controllerVisible: Boolean, forward: (MotionEvent) -> Boolean): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                claimed = false; abandoned = false; x = event.x; y = event.y
                side = if(controllerVisible) null else TouchPolicy.side(x,root.width.toFloat())
            }
            MotionEvent.ACTION_POINTER_DOWN -> { side = null; abandoned = true }
            MotionEvent.ACTION_MOVE -> {
                val which = side
                if (!abandoned && which != null && event.pointerCount == 1) {
                    val dx = event.x-x; val dy = event.y-y
                    if (!claimed) when(TouchPolicy.direction(dx,dy,slop)) {
                        DragDirection.REJECTED -> { side = null; abandoned = true }
                        DragDirection.UNDECIDED -> Unit
                        DragDirection.VERTICAL -> if (!controllerVisible && start(which)) {
                            val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                            try { forward(cancel) } finally { cancel.recycle() }
                            claimed = true
                        } else { side = null; abandoned = true }
                    }
                    if (claimed) update(which,dy)
                }
                if (claimed) return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val consume = claimed; claimed = false; side = null; abandoned = false
                if (consume) return true
            }
        }
        return if (claimed) true else forward(event)
    }
    fun pipChanged(inPip: Boolean) {
        clear()
        if (inPip) {
            if (brightnessBeforePip == null) brightnessBeforePip = activity.window.attributes.screenBrightness
            val attrs = activity.window.attributes; attrs.screenBrightness = -1f; activity.window.attributes = attrs
        } else brightnessBeforePip?.let { saved ->
            val attrs = activity.window.attributes; attrs.screenBrightness = saved; activity.window.attributes = attrs
            brightnessBeforePip = null
        }
    }
    fun clear() { claimed = false; side = null; abandoned = false; handler.removeCallbacks(hide); panel.visibility = View.GONE }
}
