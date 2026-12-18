package relay.app

import android.os.Build

/** Independent of the manufacturer's per-app camera/cutout preference. */
internal enum class PlaybackScreenMode(val key: String, val label: String) {
    IMMERSIVE("immersive", "Immersive"),
    STATUS_BAR("status", "Show status bar"),
    CUTOUT("cutout", "Use display cutout");

    companion object {
        fun available(): List<PlaybackScreenMode> = values().filter { it != CUTOUT || Build.VERSION.SDK_INT >= 28 }
        fun from(key: String?): PlaybackScreenMode = available().firstOrNull { it.key == key } ?: IMMERSIVE
    }
}
