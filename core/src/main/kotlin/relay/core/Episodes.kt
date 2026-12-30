package relay.core

import java.util.Locale

data class EpisodeNumber(val series: String,val season: Int?,val episode: Int)

object Episodes {
    private val numbered = Regex("(?i)(?:^|[\\s._-])(?:s(\\d{1,3})[\\s._-]*e(\\d{1,4})|(\\d{1,3})x(\\d{1,4}))(?![0-9a-z])")
    private val plain = Regex("(?i)(?:^|[\\s._-])(?:episodio|episode|cap[ií]tulo|ep)[\\s._-]*(\\d{1,4})(?![0-9a-z])")
    private fun prefix(name: String, at: Int) = name.substring(0,at).lowercase(Locale.ROOT)
        .replace(Regex("[\\s._-]+")," ").trim()
    fun identify(name: String): EpisodeNumber? {
        val base = name.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.',name)
        val a = numbered.find(base)
        if(a != null) {
            val season = (a.groupValues[1].ifEmpty { a.groupValues[3] }).toIntOrNull() ?: return null
            val ep = (a.groupValues[2].ifEmpty { a.groupValues[4] }).toIntOrNull() ?: return null
            if(ep <= 0 || numbered.find(base,a.range.last+1) != null ||
                Regex("(?i)^[\\s._-]*e\\d").containsMatchIn(base.substring(a.range.last+1))) return null
            return EpisodeNumber(prefix(base,a.range.first),season,ep)
        }
        val b = plain.find(base) ?: return null
        val ep = b.groupValues[1].toIntOrNull() ?: return null
        if(ep <= 0 || plain.find(base,b.range.last+1) != null) return null
        return EpisodeNumber(prefix(base,b.range.first),null,ep)
    }
    /** Only an unambiguous consecutive episode in the exact same topic/series. Never cross a gap or season. */
    fun queue(current: MediaEntry, catalog: Collection<MediaEntry>, maxEpisodes: Int = 24,maxParts: Int = 256, backwards: Boolean = false): List<MediaEntry> {
        val scope = current.files.firstOrNull()?.scope ?: return emptyList()
        if(scope.substringAfter(':',"").isEmpty() || scope.endsWith(":history")) return emptyList()
        val start = identify(current.name) ?: return emptyList()
        if(current.archive == null && !Catalog.video(current.name)) return emptyList()
        val matches = catalog.asSequence().filter {
            it.issue == null && it.files.isNotEmpty() && it.files.all { f -> f.scope == scope } &&
                (it.archive != null || Catalog.video(it.name))
        }.mapNotNull { entry -> identify(entry.name)?.let { number -> number to entry } }
            .filter { it.first.series == start.series && it.first.season == start.season }.groupBy({it.first.episode},{it.second})
        val result = mutableListOf<MediaEntry>()
        var parts = 0
        for(i in 1..maxEpisodes.coerceIn(0,24)) {
            val next = matches[if(backwards) start.episode-i else start.episode+i]?.singleOrNull() ?: break
            if(next.files.size > 64 || parts+next.files.size > maxParts) break
            if(next.files.any { f -> current.files.any { it.id == f.id } ||
                    result.any { prior -> prior.files.any { it.id == f.id } } }) break
            result.add(next); parts += next.files.size
        }
        return result
    }
}

enum class NextEpisodeMode(val key: String,val label: String) {
    OFF("off","Off"), MANUAL("manual","Manual"), AUTOMATIC("automatic","Automatic");
    companion object { fun from(key: String?) = entries.firstOrNull { it.key == key } ?: MANUAL }
}
fun nextEpisodeSeconds(value: Int) = if(value in listOf(5,15,30)) value else 15

/** Countdown follows media time and playback speed; the ended event, not the timer, triggers advancement. */
fun nextEpisodeRemaining(duration: Long,position: Long,speed: Float,seconds: Int): Long? {
    val left = remainingPlaybackMs(duration,position,speed) ?: return null
    return left.takeIf { it <= nextEpisodeSeconds(seconds)*1000L }
}
