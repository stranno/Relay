package relay.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import relay.core.MediaEntry
import relay.core.HistorySource
import relay.core.historyKey

/** A bounded snapshot of consecutive episodes, carried only inside the private player activity.
 * No global library scan or TDLib request is required to build the queue. */
internal object PlaybackLaunch {
    const val QUEUE = "episodeQueue"
    private fun data(entry: MediaEntry,fromStart: Boolean): Bundle {
        val scope = entry.files.first().scope
        val chatId = scope.substringBefore(':').toLongOrNull() ?: 0L
        val messages = entry.files.map { it.messageId }
        val sizes = entry.files.map { it.size }
        val key = historyKey(chatId,messages,sizes)
        return Bundle().apply {
            putString("historyKey",key); putString("name",entry.name.take(512))
            putIntArray("ids",entry.files.map { it.id }.toIntArray()); putLongArray("sizes",sizes.toLongArray())
            putString("scope",scope); putBoolean("fromStart",fromStart)
            putString("archive",entry.archive?.name)
            if(key != null && HistorySource(chatId,messages,sizes).matches(key)) {
                putLong("historyChat",chatId); putLongArray("historyMessages",messages.toLongArray())
            }
        }
    }
    fun intent(context: Context,entry: MediaEntry,fromStart: Boolean,queue: List<MediaEntry>): Intent =
        make(context,data(entry,fromStart),ArrayList(queue.take(24).map { data(it,false) }))

    private fun make(context: Context,bundle: Bundle,queue: ArrayList<Bundle>): Intent =
        Intent(context,PlayerActivity::class.java).putExtras(bundle).putParcelableArrayListExtra(QUEUE,queue)

    @Suppress("DEPRECATION")
    fun queue(intent: Intent): ArrayList<Bundle> = intent.getParcelableArrayListExtra<Bundle>(QUEUE)
        ?.take(24)?.let { ArrayList(it) } ?: arrayListOf()

    fun first(queue: List<Bundle>): Bundle? = queue.firstOrNull()?.takeIf {
        val ids = it.getIntArray("ids"); val sizes = it.getLongArray("sizes")
        ids != null && sizes != null && ids.size in 1..64 && ids.size == sizes.size &&
            ids.all { id -> id > 0 } && sizes.all { size -> size > 0 } && !it.getString("name").isNullOrEmpty()
    }
    fun advance(context: Context,queue: ArrayList<Bundle>): Intent? =
        first(queue)?.let { make(context,it,ArrayList(queue.drop(1))) }
}
