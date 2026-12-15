package relay.core

import java.util.Locale

data class RemoteFile(val id: Int, val name: String, val size: Long, val scope: String, val messageId: Long = 0L)
data class MediaEntry(val name: String, val files: List<RemoteFile>, val issue: String? = null, val multipart: Boolean = false) {
    val size get() = files.fold(0L) { total, f -> Math.addExact(total, f.size) }
    fun map(): PieceMap {
        require(issue == null) { issue ?: "Invalid entry" }
        return PieceMap(files.map { Piece(it.id, it.size) })
    }
}

object Catalog {
    private val extensions = setOf("mkv", "mp4", "m4v", "webm", "avi", "mov", "ts", "m2ts", "mpg", "mpeg", "mp3", "flac", "ogg", "opus", "wav", "m4a")
    private val split = Regex("^(.+)\\.(\\d{3,5})$")
    private fun media(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in extensions
    fun group(input: Collection<RemoteFile>): List<MediaEntry> {
        val groups = linkedMapOf<Pair<String, String>, MutableList<Pair<Int, RemoteFile>>>()
        val output = mutableListOf<MediaEntry>()
        for (f in input.distinctBy { Triple(it.scope, it.id, it.name) }) {
            if (f.size <= 0) continue
            val match = split.matchEntire(f.name)
            if (match != null && media(match.groupValues[1])) {
                val base = match.groupValues[1]
                groups.getOrPut(f.scope to base) { mutableListOf() }.add(match.groupValues[2].toInt() to f)
            } else if (media(f.name)) output.add(MediaEntry(f.name, listOf(f)))
        }
        for ((key, parts) in groups) {
            val sorted = parts.sortedBy { it.first }
            val issue = when {
                sorted.withIndex().any { (i, p) -> p.first != i + 1 } -> "Missing or duplicate numbered parts"
                sorted.size < 2 -> "Only one numbered part found; scan more messages"
                else -> null
            }
            output.add(MediaEntry(key.second, sorted.map { it.second }, issue, true))
        }
        return output.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }
}
