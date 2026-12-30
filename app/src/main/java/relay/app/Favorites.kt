package relay.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import relay.core.HistoryRecord
import relay.core.HistorySource

/** Explicit bookmarks never enter synchronized progress snapshots. */
internal class Favorites(context: Context, account: Long) {
    private val prefs = context.getSharedPreferences("favorites-$account",0)
    fun contains(key: String) = prefs.contains(key)
    fun remove(key: String) = prefs.edit().remove(key).apply()
    fun save(key: String, name: String, source: HistorySource) {
        require(source.matches(key))
        val row = JSONObject().put("name",name.take(512)).put("chat",source.chatId)
            .put("ids",JSONArray(source.messageIds)).put("sizes",JSONArray(source.sizes))
        prefs.edit().putString(key,row.toString()).apply()
    }
    fun entries() = prefs.all.mapNotNull { (key,value) ->
        runCatching {
            val row = JSONObject(value as String)
            fun list(field: String) = row.getJSONArray(field).let { array -> List(array.length()) { array.getLong(it) } }
            val source = HistorySource(row.getLong("chat"),list("ids"),list("sizes"))
            require(source.matches(key))
            HistoryRecord(key,row.getString("name"),0,0,0,"",false,source)
        }.getOrNull()
    }.sortedWith(compareBy(relay.core.NaturalOrder) { it.name })
}
