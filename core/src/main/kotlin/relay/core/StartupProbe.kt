package relay.core

/**
 * Bounded, session-local startup measurements. The reader and player callbacks
 * have different threads. Freeze I/O counters at the first rendered-frame
 * callback; player milestones can still arrive afterwards.
 */
class StartupProbe(val startedAtMs: Long) {
    data class Range(
        val id: Int, val offset: Long, val sentMs: Long,
        val ackMs: Long? = null, val firstDataMs: Long? = null
    )
    data class Snapshot(
        val firstOpenMs: Long?, val firstByteMs: Long?, val opens: Int,
        val bytesRead: Long, val getFileCount: Int, val getFileMs: Long,
        val rangeCount: Int, val ranges: List<Range>
    )
    @Volatile var collecting = true; private set
    private var firstOpenMs: Long? = null
    private var firstByteMs: Long? = null
    private var opens = 0
    private var bytesRead = 0L
    private var getFileCount = 0
    private var getFileMs = 0L
    private var rangeCount = 0
    private val ranges = ArrayList<Range>(4)
    fun elapsed(nowMs: Long): Long = (nowMs - startedAtMs).coerceAtLeast(0)
    @Synchronized fun opened(nowMs: Long) {
        if (!collecting) return
        opens++
        if (firstOpenMs == null) firstOpenMs = elapsed(nowMs)
    }
    @Synchronized fun queried(durationMs: Long) {
        if (!collecting) return
        getFileCount++
        getFileMs += durationMs.coerceAtLeast(0)
    }
    @Synchronized fun requested(id: Int, offset: Long, nowMs: Long) {
        if (!collecting) return
        rangeCount++
        if (ranges.size < 4) ranges.add(Range(id, offset, elapsed(nowMs)))
    }
    @Synchronized fun acknowledged(id: Int, nowMs: Long) {
        if (!collecting) return
        val i = ranges.indexOfFirst { it.id == id }
        if (i >= 0 && ranges[i].ackMs == null) ranges[i] = ranges[i].copy(ackMs = elapsed(nowMs))
    }
    @Synchronized fun read(bytes: Int, rangeId: Int?, nowMs: Long) {
        if (!collecting || bytes <= 0) return
        bytesRead += bytes.toLong()
        if (firstByteMs == null) firstByteMs = elapsed(nowMs)
        if (rangeId != null) {
            val i = ranges.indexOfFirst { it.id == rangeId }
            if (i >= 0 && ranges[i].firstDataMs == null)
                ranges[i] = ranges[i].copy(firstDataMs = elapsed(nowMs))
        }
    }
    @Synchronized fun finish(): Snapshot {
        collecting = false
        return snapshot()
    }
    @Synchronized fun snapshot(): Snapshot = Snapshot(firstOpenMs, firstByteMs, opens, bytesRead,
        getFileCount, getFileMs, rangeCount, ranges.toList())
}
