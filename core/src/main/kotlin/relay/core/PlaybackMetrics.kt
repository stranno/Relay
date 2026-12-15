package relay.core

/** Cumulative RX counters sampled on a monotonic clock. Reset on unavailable/reset counters. */
class ReceiveRate {
    private var startBytes = -1L
    private var startMs = 0L
    private var lastBytes = -1L
    private var lastMs = 0L
    data class Sample(val currentMbps: Double?, val averageMbps: Double?)
    fun sample(bytes: Long, nowMs: Long): Sample {
        if (bytes < 0 || lastBytes < 0 || bytes < lastBytes || nowMs <= lastMs) {
            startBytes = bytes; lastBytes = bytes; startMs = nowMs; lastMs = nowMs
            return Sample(null, null)
        }
        val current = (bytes - lastBytes) * 0.008 / (nowMs - lastMs)
        val average = (bytes - startBytes) * 0.008 / (nowMs - startMs)
        lastBytes = bytes; lastMs = nowMs
        return Sample(current, average)
    }
}

/** Counts unplanned buffering only after playback has started. Called on player thread. */
class RebufferStats {
    private var started = false
    private var seeking = false
    private var since: Long? = null
    private var elapsed = 0L
    var count = 0; private set
    fun seek(nowMs: Long) { finish(nowMs); seeking = true }
    fun update(nowMs: Long, playing: Boolean, buffering: Boolean, ready: Boolean, wantsPlay: Boolean) {
        if (ready) seeking = false
        if (playing) started = true
        if (started && !seeking && buffering && wantsPlay) {
            if (since == null) { since = nowMs; count++ }
        } else finish(nowMs)
    }
    private fun finish(nowMs: Long) { since?.let { elapsed += (nowMs - it).coerceAtLeast(0) }; since = null }
    fun totalMs(nowMs: Long) = elapsed + (since?.let { (nowMs - it).coerceAtLeast(0) } ?: 0L)
    val active: Boolean get() = since != null
}
