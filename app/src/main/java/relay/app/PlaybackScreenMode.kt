package relay.app

import android.os.Build

/** Independent of the manufacturer's per-app camera/cutout preference. */
internal enum class PlaybackScreenMode(val key: String, val label: String) {
    IMMERSIVE("immersive", "Immersive"),
    STATUS_BAR("status", "Show status bar"),
    CUTOUT("cutout", "Use display cutout"),
    OVERLAY_STATUS_BAR("overlay_status", "Overlay status bar");

    val edgeToEdge: Boolean get() = this == CUTOUT || this == OVERLAY_STATUS_BAR
    val showsStatusBar: Boolean get() = this == STATUS_BAR || this == OVERLAY_STATUS_BAR

    companion object {
        fun available(): List<PlaybackScreenMode> = values().filter { it != CUTOUT || Build.VERSION.SDK_INT >= 28 }
        fun from(key: String?): PlaybackScreenMode = available().firstOrNull { it.key == key } ?: IMMERSIVE
    }
}
