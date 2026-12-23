package relay.app

import android.app.Activity
import android.graphics.Rect
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import androidx.window.java.layout.WindowInfoTrackerCallbackAdapter
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import relay.core.FoldSplit

/** Only a separating or fully occluding folding feature changes layout. */
internal data class RelayFold(val vertical: Boolean, val bounds: Rect) {
    fun split(host: View): FoldSplit? {
        val location = IntArray(2)
        host.getLocationInWindow(location)
        return FoldSplit.from(vertical,host.width,host.height,
            bounds.left-location[0],bounds.top-location[1],bounds.right-location[0],bounds.bottom-location[1])
    }
}
internal class FoldObserver(private val activity: Activity, private val changed: (RelayFold?) -> Unit) {
    private var tracker: WindowInfoTrackerCallbackAdapter? = null
    private val listener = Consumer<WindowLayoutInfo> { info ->
        if (tracker != null) {
            val fold = info.displayFeatures.filterIsInstance<FoldingFeature>()
                .firstOrNull { it.isSeparating || it.occlusionType == FoldingFeature.OcclusionType.FULL }
            changed(fold?.let { RelayFold(it.orientation == FoldingFeature.Orientation.VERTICAL,Rect(it.bounds)) })
        }
    }
    fun start() {
        if (tracker != null || !PlayerActivity.supportsGestures(activity)) return
        try {
            val adapter = WindowInfoTrackerCallbackAdapter(WindowInfoTracker.getOrCreate(activity))
            tracker = adapter
            adapter.addWindowLayoutInfoListener(activity,ContextCompat.getMainExecutor(activity),listener)
        } catch (_: Exception) { stop(); changed(null) }
        catch (_: LinkageError) { stop(); changed(null) }
    }
    fun stop() {
        tracker?.let { runCatching { it.removeWindowLayoutInfoListener(listener) } }
        tracker = null
    }
}
