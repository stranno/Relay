package relay.core

import java.text.Normalizer
import java.util.Locale

/** Regional metadata takes precedence over conservative whole-word label hints. */
object TrackPolicy {
    private val latin = Regex("\\b(latino|latina|latam|latin american?|latinoamerica(?:no)?|spa lat|mexicano)\\b")
    private val spain = Regex("\\b(castellano|castilian|espana|spain|european spanish|spa esp|spa es)\\b")
    private val americas = "ar bo cl co cr cu do ec gt hn mx ni pa pe pr py sv uy ve".split(" ").toSet()
    private val marks = Regex("\\p{M}+")
    private val separators = Regex("[^a-z0-9]+")
    fun words(label: String?) = Normalizer.normalize(label.orEmpty().take(256),Normalizer.Form.NFD)
        .lowercase(Locale.ROOT).replace(marks,"").replace(separators," ").trim()

    @JvmStatic fun language(raw: String?, label: String?): String {
        val tag = raw?.lowercase(Locale.ROOT)?.replace('_','-') ?: "und"
        if(tag != "es" && tag != "spa" && tag != "und") return tag
        val words = words(label)
        val a = latin.containsMatchIn(words)
        val b = spain.containsMatchIn(words)
        return when {
            a && !b -> "es-419"
            b && !a -> "es-es"
            tag == "spa" -> "es"
            else -> tag
        }
    }

    data class Track(val tag: String, val role: String, val codec: String, val channels: Int, val label: String)

    // A generic language can match either region. An explicitly different region cannot.
    fun choose(want: Track, tracks: List<Track>, ordinal: Int = -1): Int? {
        if(want.tag == "und" && want.label.isEmpty()) return null
        return tracks.indices.mapNotNull { i ->
            val t = tracks[i]
            if(t.role != want.role || (want.tag == "und" && t.label != want.label)) return@mapNotNull null
            val score = when {
                want.tag == t.tag -> 100
                want.tag == "es-419" && t.tag.startsWith("es-") && t.tag.substringAfterLast('-') in americas -> 90
                want.tag == t.tag.substringBefore('-') || t.tag == want.tag.substringBefore('-') -> 60
                else -> return@mapNotNull null
            }
            i to score + (if(t.label.isNotBlank() && t.label == want.label) 12 else 0) +
                (if(t.channels == want.channels) 4 else 0) + (if(t.codec == want.codec) 2 else 0) +
                (if(i == ordinal) 1 else 0)
        }.maxByOrNull { it.second }?.first
    }
}
