package relay.app

import android.content.*
import org.drinkless.tdlib.TdApi
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import relay.core.*

object Telegram {
    var accountId = 1L
    fun isReady() = true
    fun call(q: TdApi.Function<*>): TdApi.Object = error("No network")
    fun awaitMessageSent(old: Long, chat: Long): Unit = error("No network")
}

class Memory : ContextWrapper(null) {
    val stores = ConcurrentHashMap<String,SharedPreferences>()
    override fun getApplicationContext() = this
    override fun getSharedPreferences(name: String,mode: Int) = stores.computeIfAbsent(name) {
        val data = mutableMapOf<String,Any?>()
        Proxy.newProxyInstance(javaClass.classLoader,arrayOf(SharedPreferences::class.java)) { _,method,args ->
            synchronized(data) {
                when(method.name) {
                    "getAll" -> data.toMap()
                    "contains" -> data.containsKey(args[0])
                    "getLong","getBoolean","getString" -> data[args[0]] ?: args[1]
                    "edit" -> {
                        val changes = mutableMapOf<String,Any?>()
                        Proxy.newProxyInstance(javaClass.classLoader,arrayOf(SharedPreferences.Editor::class.java)) { edit,m,params ->
                            when(m.name) {
                                "putString","putBoolean","putLong" -> { changes[params[0] as String] = params[1]; edit }
                                "remove" -> { changes[params[0] as String] = null; edit }
                                "apply","commit" -> synchronized(data) {
                                    changes.forEach { (k,v) -> if(v == null) data.remove(k) else data[k] = v }
                                    true
                                }
                                else -> error(m.name)
                            }
                        }
                    }
                    else -> error(method.name)
                }
            }
        } as SharedPreferences
    }
}
fun main() {
    try {
        val c = Memory()
        val key = "a".repeat(64)
        repeat(100) {
            HistorySync.record(c,key,"Test",it.toLong(),100,false)
            check(HistorySync.position(c,key) == it.toLong())
        }
        HistorySync.remove(c,1,key,"Test",null)
        check(HistorySync.position(c,key) == 0L)
        check(HistorySync.entries(c).isEmpty())
        Telegram.accountId = 2L
        check(HistorySync.position(c,key) == null)
        Telegram.accountId = 1L
        val p = c.getSharedPreferences("tracks-1",0)
        LibrarySync.update(p,mapOf("lang/1" to "es-es","mode" to "off","origin/x" to "secret"))
        val source = HistorySource(-4,listOf(2L),listOf(400L))
        val id = historyKey(-4,source.messageIds,source.sizes)!!
        Favorites(c,1).save(id,"File",source)
        val raw = LibrarySync.export(c,1)
        check(!raw.contains("secret"))
        val other = Memory()
        LibrarySync.merge(other,1,JSONArray(raw))
        check(Favorites(other,1).entries().isEmpty())
        other.getSharedPreferences("relay-history-1",0).edit().putBoolean("enabled",true).putBoolean("shareSources",true).putBoolean("library",true).apply()
        LibrarySync.merge(other,1,JSONArray(raw))
        check(Favorites(other,1).entries().single().source == source)
        check(other.getSharedPreferences("tracks-1",0).getString("mode",null) == "off")
        Favorites(c,1).remove(id)
        LibrarySync.merge(other,1,JSONArray(LibrarySync.export(c,1)))
        LibrarySync.merge(other,1,JSONArray(raw))
        check(Favorites(other,1).entries().isEmpty())
        println("PASS history checkpoints, reset, isolation, library opt-in, round trip and stale deletion")
        kotlin.system.exitProcess(0)
    } catch (e: Throwable) { e.printStackTrace(); kotlin.system.exitProcess(1) }
}
