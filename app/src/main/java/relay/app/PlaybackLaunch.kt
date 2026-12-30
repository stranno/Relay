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
    private const val PREVIOUS = "previousEpisodes"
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
    fun intent(context: Context,entry: MediaEntry,fromStart: Boolean,queue: List<MediaEntry>,previous: List<MediaEntry>): Intent =
        make(context,data(entry,fromStart),ArrayList(queue.take(24).map { data(it,false) }))
            .putParcelableArrayListExtra(PREVIOUS,ArrayList(previous.take(24).map { data(it,false) }))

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
    @Suppress("DEPRECATION")
    fun previous(intent: Intent) = ArrayList(intent.getParcelableArrayListExtra<Bundle>(PREVIOUS).orEmpty())

    fun move(context: Context, intent: Intent, backwards: Boolean): Intent? {
        val past = previous(intent)
        val future = queue(intent)
        val target = if(backwards) past else future
        val episode = first(target) ?: return null
        val current = Bundle(intent.extras ?: return null).apply {
            remove(QUEUE)
            remove(PREVIOUS)
            putBoolean("fromStart",false)
        }
        val opposite = if(backwards) future else past
        if(first(listOf(current)) != null) opposite.add(0,current)
        if(opposite.size > 24) opposite.removeAt(24)
        target.removeAt(0)
        return make(context,episode,future).putParcelableArrayListExtra(PREVIOUS,past)
    }
}
