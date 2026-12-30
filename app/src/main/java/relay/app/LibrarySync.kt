package relay.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import relay.core.HistorySource
import relay.core.nextHistoryTimestamp

/** Only allowlisted library fields may enter the optional history extension. */
internal object LibrarySync {
    private const val MAX_ROWS = 1000
    private const val MAX_BYTES = 384 * 1024
    private val languages = Regex("[a-z]{2,3}(-[a-z0-9]{2,8}){0,2}")
    private val trackKeys = Regex("(file/[a-f0-9]{64}|topic/-?[0-9]+:[0-9]+|series/-?[0-9]+:[0-9]+/.{1,512})/[13]")
    private val favorites = Regex("[a-f0-9]{64}")
    private val groups = listOf("tracks","favorites")

    // Keep a timestamp even after a reset to prevent older devices restoring deleted rules.
    @Synchronized fun update(prefs: SharedPreferences, changes: Map<String,String?>) {
        val edit = prefs.edit()
        for((key,value) in changes) {
            val stamp = nextHistoryTimestamp(System.currentTimeMillis(),prefs.getLong("@$key",0))
            edit.putString(key,value).putLong("@$key",stamp)
        }
        edit.apply()
    }

    private fun valid(group: String,key: String,value: String?): Boolean = runCatching {
        require(key.length <= 640 && (value == null || value.length <= 8192))
        if(group == "favorites") {
            require(favorites.matches(key))
            if(value != null) {
                val row = JSONObject(value)
                fun numbers(field: String) = row.getJSONArray(field).let { array ->
                    require(array.length() in 1..64)
                    List(array.length()) { array.getLong(it) }
                }
                require(row.getString("name").length <= 512)
                require(HistorySource(row.getLong("chat"),numbers("ids"),numbers("sizes")).matches(key))
            }
        } else when(key) {
            "mode" -> require(value == null || value in listOf("auto","off","forced","full","diff"))
            "lang/1","lang/3" -> require(value == null || languages.matches(value))
            else -> {
                require(trackKeys.matches(key))
                if(value == "off") require(key.endsWith("/3"))
                else if(value != null) {
                    val row = JSONArray(value)
                    require(row.length() == 6 && languages.matches(row.getString(0)))
                    require(row.getString(1) in listOf("main","commentary","description","forced","full","sdh"))
                    require(row.getString(2).length <= 80 && row.getString(4).length <= 512)
                    require(row.getInt(3) in -1..256 && row.getInt(5) in 0..4096)
                }
            }
        }
        true
    }.getOrDefault(false)

    @Synchronized fun migrate(c: Context,account: Long) {
        for(group in groups) {
            val prefs = c.getSharedPreferences("$group-$account",0)
            val all = prefs.all
            val edit = prefs.edit()
            for((key,value) in all) if(value is String && "@$key" !in all && valid(group,key,value))
                edit.putLong("@$key",1L)
            edit.apply()
        }
    }

    fun export(c: Context,account: Long): String {
        val rows = JSONArray()
        for(group in groups) {
            val all = c.getSharedPreferences("$group-$account",0).all
            for(field in all.keys.filter { it.startsWith("@") }.sorted()) {
                val key = field.drop(1)
                val value = all[key] as? String
                if(!valid(group,key,value)) continue
                require(rows.length() < MAX_ROWS)
                rows.put(JSONArray().put(group).put(key).put(all[field] as Long).put(value ?: JSONObject.NULL))
            }
        }
        return rows.toString().also { require(it.toByteArray().size <= MAX_BYTES) }
    }

    fun merge(c: Context,account: Long,rows: JSONArray) {
        if(rows.length() > MAX_ROWS || rows.toString().toByteArray().size > MAX_BYTES) return
        val now = System.currentTimeMillis()
        val updates = groups.associateWith { mutableMapOf<String,Pair<Long,String?>>() }
        for(i in 0 until rows.length()) {
            val row = rows.optJSONArray(i) ?: continue
            val group = row.optString(0)
            val key = row.optString(1)
            val stamp = row.optLong(2)
            val value = if(row.isNull(3)) null else row.optString(3)
            if(row.length() != 4 || group !in groups || stamp !in 1..now+300000 || !valid(group,key,value)) continue
            updates.getValue(group)[key] = stamp to value
        }
        synchronized(this) {
            val settings = c.getSharedPreferences("relay-history-$account",0)
            if(Telegram.accountId != account || !settings.getBoolean("enabled",false) ||
                !settings.getBoolean("shareSources",false) || !settings.getBoolean("library",false)) return
            for((group,changes) in updates) {
                val prefs = c.getSharedPreferences("$group-$account",0)
                val edit = prefs.edit()
                for((key,change) in changes) {
                    val (stamp,value) = change
                    val last = prefs.getLong("@$key",0)
                    val prior = prefs.getString(key,null)
                    if(stamp > last || stamp == last && prior != null && (value == null || value > prior))
                        edit.putString(key,value).putLong("@$key",stamp)
                }
                edit.apply()
            }
        }
    }
}
