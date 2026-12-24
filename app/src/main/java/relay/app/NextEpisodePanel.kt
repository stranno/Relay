package relay.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import relay.core.NextEpisodeMode

/** Native Views: no images, animation, external metadata or extra decoder. */
internal class NextEpisodePanel(
    context: Context, title: String, onPlay: () -> Unit, onCancel: () -> Unit
): LinearLayout(context) {
    private val green = Color.rgb(131,217,155)
    private fun dp(value: Int) = (value*resources.displayMetrics.density+0.5f).toInt()
    private fun surface(color: Int,border: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(4).toFloat(); border?.let { setStroke(dp(1),it) }
    }
    private fun text(value: String,size: Float,color: Int) = TextView(context).apply {
        text = value; textSize = size; setTextColor(color); typeface = Typeface.MONOSPACE
    }
    private val countdown = text("",13f,Color.rgb(190,201,206))
    private val timeline = ProgressBar(context,null,android.R.attr.progressBarStyleHorizontal).apply {
        isIndeterminate = false; progressTintList = ColorStateList.valueOf(green)
        progressBackgroundTintList = ColorStateList.valueOf(Color.rgb(59,73,79)); isFocusable = false
    }
    private fun button(label: String,primary: Boolean,callback: () -> Unit) = Button(context).apply {
        text = label; isAllCaps = false; textSize = 14f; typeface = Typeface.MONOSPACE
        setTextColor(if(primary) green else Color.WHITE)
        minHeight = dp(44); minimumHeight = dp(44); minimumWidth = 0; minWidth = 0
        setPadding(dp(6),0,dp(6),0)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused),surface(Color.rgb(54,79,77),green))
            addState(intArrayOf(android.R.attr.state_pressed),surface(Color.rgb(54,79,77),green))
            addState(intArrayOf(),surface(if(primary) Color.rgb(34,58,56) else Color.rgb(40,47,51)))
        }
        id = View.generateViewId()
        setOnClickListener { callback() }
    }
    private val play = button("Play now",true,onPlay)
    private val cancel = button("Cancel",false,onCancel)
    init {
        orientation = VERTICAL; setPadding(dp(12),dp(10),dp(12),dp(10))
        background = surface(Color.rgb(21,27,31),Color.rgb(67,83,87))
        isClickable = true; isFocusable = false
        addView(text("NEXT EPISODE",12f,green))
        addView(text(title,15f,Color.WHITE).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END },
            LayoutParams(-1,-2).apply { topMargin = dp(5) })
        addView(countdown,LayoutParams(-1,-2).apply { topMargin = dp(6) })
        addView(timeline,LayoutParams(-1,dp(4)).apply { topMargin = dp(7); bottomMargin = dp(8) })
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(play,LayoutParams(0,dp(44),1f).apply { marginEnd = dp(5) })
        row.addView(cancel,LayoutParams(0,dp(44),1f))
        play.nextFocusRightId = cancel.id; cancel.nextFocusLeftId = play.id
        addView(row,LayoutParams(-1,-2))
        visibility = GONE
    }
    fun update(left: Long,threshold: Int,mode: NextEpisodeMode,ended: Boolean) {
        val sec = (left+999)/1000
        countdown.text = if(ended) "Episode ended" else if(mode == NextEpisodeMode.AUTOMATIC) "Starting in $sec s" else "Episode ends in $sec s"
        timeline.max = threshold*1000
        timeline.progress = left.coerceIn(0L,timeline.max.toLong()).toInt()
    }
    fun focusCancel() { cancel.requestFocus() }
}
