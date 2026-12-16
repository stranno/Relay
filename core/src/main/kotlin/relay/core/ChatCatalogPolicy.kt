package relay.core

import java.util.Locale

/** Metadata-only heuristic; not a claim that a file is a movie. */
object ChatCatalogPolicy {
    const val MIN_MEDIA_BYTES = 20_000_000L
    private val video = setOf("mkv", "mp4", "m4v", "webm", "avi", "mov", "ts", "m2ts", "mpg", "mpeg", "wmv", "flv")
    private val raw = Regex("^(.+)\\.\\d{3,5}$")
    private val archive = Regex(".*(?:\\.part\\d+\\.rar|\\.r\\d{2,3}|\\.(?:rar|7z|zip)(?:\\.\\d{3,5})?)$")
    fun probable(name: String, size: Long, nativeVideo: Boolean = false): Boolean {
        if (size < MIN_MEDIA_BYTES) return false
        if (nativeVideo) return true
        val lower = name.lowercase(Locale.ROOT)
        val base = raw.matchEntire(lower)?.groupValues?.get(1) ?: lower
        return base.substringAfterLast('.', "") in video || archive.matches(lower)
    }
    fun visible(pinned: Boolean, probable: Boolean?, showAll: Boolean): Boolean = showAll || pinned || probable != false
    fun <T> ordered(items: List<T>, id: (T) -> Long, pins: Set<Long>): List<T> =
        items.sortedBy { if (id(it) in pins) 0 else 1 }
}
