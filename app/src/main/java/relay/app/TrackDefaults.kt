package relay.app

import android.app.Activity
import android.app.AlertDialog
import android.widget.EditText
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionOverride
import org.json.JSONArray
import relay.core.Episodes
import relay.core.TrackPolicy
import relay.core.TrackPolicy.Track
import java.util.Locale

/** Preferences stay local unless library sync is enabled. Only explicit saves affect future episodes. */
internal class TrackDefaults(
    private val host: Activity, private val player: Player, private val account: Long,
    scope: String, key: String?, name: String, innerName: String,
    private val extras: Map<String,() -> Unit>
) : Player.Listener {
    private val prefs = host.getSharedPreferences("tracks-$account",0)
    private val scopes = linkedMapOf<Int,String>()
    private val pending = mutableSetOf(C.TRACK_TYPE_AUDIO,C.TRACK_TYPE_TEXT)
    private val audio = C.TRACK_TYPE_AUDIO
    private val text = C.TRACK_TYPE_TEXT
    private data class Option(val group: Tracks.Group, val index: Int, val track: Track, val title: String)

    init {
        val original = scope.takeIf { it.matches(Regex("-?[0-9]+:[0-9]+")) }
        if(key != null) scopes[R.string.tracks_file] = "file/$key"
        if(original != null) {
            val series = listOf(name,innerName).firstNotNullOfOrNull {
                Episodes.identify(it)?.series?.takeIf(String::isNotBlank)
            }
            if(series != null) scopes[R.string.tracks_series] = "series/$original/$series"
            if(original.substringAfter(':',"").toLongOrNull()?.let { it > 0 } == true)
                scopes[R.string.tracks_topic] = "topic/$original"
        }
    }

    private fun options(type: Int) = buildList {
        for(g in player.currentTracks.groups) if(g.type == type) for(i in 0 until g.length) {
            if(!g.isTrackSupported(i)) continue
            val f = g.getTrackFormat(i)
            val label = TrackPolicy.words(f.label)
            val role = when {
                f.roleFlags and C.ROLE_FLAG_COMMENTARY != 0 || commentary.containsMatchIn(label) -> "commentary"
                f.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0 || description.containsMatchIn(label) -> "description"
                type == audio -> "main"
                f.selectionFlags and C.SELECTION_FLAG_FORCED != 0 || forced.containsMatchIn(label) -> "forced"
                f.roleFlags and C.ROLE_FLAG_CAPTION != 0 || captions.containsMatchIn(label) -> "sdh"
                else -> "full"
            }
            val tag = TrackPolicy.language(f.language,f.label)
            val codec = f.sampleMimeType?.substringAfter('/') ?: ""
            val title = listOfNotNull(tag,f.label?.take(100),role,codec,f.channelCount.takeIf { it > 0 }?.let { "${it}ch" })
                .joinToString(" · ")
            add(Option(g,i,Track(tag,role,codec,f.channelCount,label),title))
        }
    }

    private fun apply(type: Int, option: Option?) {
        val b = player.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
            .setTrackTypeDisabled(type,option == null)
        if(option != null) b.setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup,option.index))
        player.trackSelectionParameters = b.build()
    }

    override fun onTracksChanged(tracks: Tracks) {
        if(pending.isEmpty() || tracks.groups.isEmpty() || account != Telegram.accountId) return
        val choices = options(audio)
        var spoken = choices.firstOrNull { it.group.isTrackSelected(it.index) }?.track?.tag
        for(type in listOf(audio,text)) {
            if(type !in pending) continue
            val available = if(type == audio) choices else options(text)
            val saved = scopes.values.firstNotNullOfOrNull { prefs.getString("$it/$type",null) }
            val mode = prefs.getString("mode","auto")
            if(type == text && (saved == "off" || saved == null && mode == "off")) {
                pending.remove(type)
                apply(text,null)
                continue
            }
            if(available.isEmpty()) continue
            pending.remove(type)
            val global = prefs.getString("lang/$type",null)
            val row = saved?.let { runCatching { JSONArray(it) }.getOrNull() }
            val want = if(row != null && row.length() == 6)
                Track(row.optString(0),row.optString(1),row.optString(2),row.optInt(3),row.optString(4))
            else {
                if(type == text && mode == "diff" && global != null && spoken?.substringBefore('-') == global.substringBefore('-')) {
                    apply(text,null)
                    continue
                }
                val role = if(type == audio) "main" else if(mode == "forced") "forced" else "full"
                val tag = global ?: if(type == text && mode in listOf("forced","full")) spoken else null
                if(tag == null) {
                    if(type == text && mode == "forced") apply(type,null)
                    continue
                }
                Track(tag,role,"",0,"")
            }
            val index = TrackPolicy.choose(want,available.map { it.track },row?.optInt(5) ?: -1)
            if(index != null) {
                if(type == audio) spoken = available[index].track.tag
                apply(type,available[index])
            } else if(type == text) apply(type,null)
        }
    }

    private fun menu(title: Int, rows: List<String>, select: (Int) -> Unit) {
        AlertDialog.Builder(host).setTitle(title).setItems(rows.toTypedArray()) { _,i ->
            if(account == Telegram.accountId && !host.isFinishing && !host.isDestroyed && player.playbackState != Player.STATE_IDLE)
                select(i)
        }.show()
    }

    fun show() {
        val actions = listOf(R.string.tracks_audio,R.string.tracks_text,R.string.tracks_save,
            R.string.tracks_reset,R.string.tracks_global)
        menu(R.string.tracks_title,actions.map { host.getString(it) } + extras.keys) { action ->
            when(action) {
                0,1 -> {
                    val type = if(action == 0) audio else text
                    val list = options(type)
                    val rows = list.map { (if(it.group.isTrackSelected(it.index)) "✓ " else "") + it.title }
                    if(rows.isEmpty() && type == audio) unavailable()
                    else menu(actions[action],if(type == text) rows + host.getString(R.string.tracks_off) else rows) { i ->
                        val option = list.getOrNull(i)
                        if(option != null && options(type).none { it.group.mediaTrackGroup == option.group.mediaTrackGroup && it.index == option.index })
                            return@menu unavailable()
                        pending.remove(type)
                        apply(type,option)
                        show()
                    }
                }
                2,3 -> menu(actions[action],scopes.keys.map { host.getString(it) }) { i ->
                    val scope = scopes.values.elementAt(i)
                    menu(scopes.keys.elementAt(i),listOf(R.string.tracks_audio,R.string.tracks_text,R.string.tracks_both).map { host.getString(it) }) { which ->
                        save(scope,which,action == 3)
                    }
                }
                4 -> settings(host)
                else -> extras.values.elementAt(action-actions.size).invoke()
            }
        }
    }

    private fun unavailable() = Toast.makeText(host,R.string.tracks_none,Toast.LENGTH_SHORT).show()

    fun saveSeries() {
        scopes[R.string.tracks_series]?.let { save(it,2,false) } ?: unavailable()
    }

    private fun save(scope: String, which: Int, reset: Boolean) {
        val changes = mutableMapOf<String,String?>()
        for((i,type) in listOf(audio,text).withIndex()) {
            if(which != 2 && which != i) continue
            val key = "$scope/$type"
            if(reset) { changes[key] = null; continue }
            val list = options(type)
            val index = list.indexOfFirst { it.group.isTrackSelected(it.index) }
            if(index < 0 && type == audio) return unavailable()
            val value = if(index < 0) "off" else with(list[index].track) {
                JSONArray().put(tag).put(role).put(codec).put(channels).put(label).put(index).toString()
            }
            changes[key] = value
        }
        LibrarySync.update(prefs,changes)
        Toast.makeText(host,if(reset) R.string.tracks_reset else R.string.tracks_saved,Toast.LENGTH_SHORT).show()
    }

    companion object {
        private val commentary = Regex("\\b(commentary|comentarios)\\b")
        private val description = Regex("\\b(audio description|audiodescripcion)\\b")
        private val forced = Regex("\\b(forced|forzados?|forzadas?)\\b")
        private val captions = Regex("\\b(sdh|cc)\\b")
        fun settings(host: Activity) {
            val prefs = host.getSharedPreferences("tracks-${Telegram.accountId}",0)
            val types = listOf(C.TRACK_TYPE_AUDIO,C.TRACK_TYPE_TEXT)
            val modes = listOf("auto","off","forced","full","diff")
            val labels = listOf(R.string.tracks_auto,R.string.tracks_off,R.string.tracks_forced,R.string.tracks_full,R.string.tracks_diff).map { host.getString(it) }
            val mode = modes.indexOf(prefs.getString("mode","auto")).coerceAtLeast(0)
            val timing = host.getSharedPreferences("playback",0)
            val offsets = listOf("audioDelay","textDelay")
            val rows = listOf(R.string.tracks_audio,R.string.tracks_text).mapIndexed { i,id ->
                host.getString(id) + " · " + prefs.getString("lang/${types[i]}",labels.first())
            } + (host.getString(R.string.tracks_mode) + " · " + labels[mode]) +
                listOf(R.string.audio_delay,R.string.subtitle_delay).mapIndexed { i,id ->
                    host.getString(id) + " · " + timing.getInt(offsets[i],0) + " ms"
                } + host.getString(R.string.saved_defaults)
            AlertDialog.Builder(host).setTitle(R.string.tracks_global).setItems(rows.toTypedArray()) { _,i ->
                if(i == 5) {
                    val keys = prefs.all.keys.filter {
                        it.startsWith("series/") || it.startsWith("topic/") || it.startsWith("file/")
                    }.sorted()
                    if(keys.isEmpty()) Toast.makeText(host,R.string.no_defaults,Toast.LENGTH_SHORT).show()
                    else {
                        val titles = keys.map { key ->
                            val scope = key.substringBeforeLast('/')
                            val kind = if(key.endsWith("/1")) R.string.tracks_audio else R.string.tracks_text
                            val raw = prefs.getString(key,null)
                            val language = if(raw == "off") host.getString(R.string.tracks_off)
                                else runCatching { JSONArray(raw).getString(0) }.getOrDefault("—")
                            "$scope · ${host.getString(kind)} · $language"
                        }
                        AlertDialog.Builder(host).setTitle(R.string.saved_defaults).setItems(titles.toTypedArray()) { _,j ->
                            AlertDialog.Builder(host).setTitle(R.string.tracks_reset).setMessage(titles[j])
                                .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok) { _,_ ->
                                    LibrarySync.update(prefs,mapOf(keys[j] to null))
                                }.show()
                        }.show()
                    }
                } else if(i >= 3) {
                    val key = offsets[i-3]
                    val bound = if(i == 3) 2000 else 5000
                    val values = (-bound..bound step (if(i == 3) 50 else 100)).toList()
                    AlertDialog.Builder(host).setTitle(R.string.timing_note)
                        .setSingleChoiceItems(values.map { "$it ms" }.toTypedArray(),values.indexOf(timing.getInt(key,0))) { dialog,j ->
                            timing.edit().putInt(key,values[j]).apply()
                            dialog.dismiss()
                            settings(host)
                        }.show()
                } else if(i == 2) {
                    AlertDialog.Builder(host).setTitle(R.string.tracks_mode).setItems(labels.toTypedArray()) { _,j ->
                        LibrarySync.update(prefs,mapOf("mode" to modes[j]))
                        settings(host)
                    }.show()
                } else {
                    val tags = listOf("es-ES","es-419","en","ja","fr","de","it","pt-PT","pt-BR")
                    val values = listOf(labels.first()) + tags + host.getString(R.string.tracks_custom)
                    fun store(tag: String?) {
                        LibrarySync.update(prefs,mapOf("lang/${types[i]}" to tag?.lowercase(Locale.ROOT)))
                        settings(host)
                    }
                    AlertDialog.Builder(host).setTitle(R.string.tracks_language).setItems(values.toTypedArray()) { _,j ->
                        if(j != values.lastIndex) store(tags.getOrNull(j-1))
                        else {
                            val input = EditText(host)
                            AlertDialog.Builder(host).setTitle(R.string.tracks_language).setView(input)
                                .setPositiveButton(android.R.string.ok) { _,_ ->
                                    val tag = input.text.toString().trim()
                                    if(tag.matches(Regex("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8}){0,2}"))) store(tag)
                                    else Toast.makeText(host,R.string.tracks_language,Toast.LENGTH_SHORT).show()
                                }.show()
                        }
                    }.show()
                }
            }.show()
        }
    }
}
