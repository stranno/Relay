package relay.core

/** Native PiP jumps are in media time; clamp at zero, duration and Long.MAX_VALUE. */
fun pipSeekPosition(position: Long, duration: Long, forward: Boolean): Long {
    val start = position.coerceAtLeast(0L)
    val target = if (forward) start.coerceAtMost(Long.MAX_VALUE - 10000L) + 10000L
        else (start - 10000L).coerceAtLeast(0L)
    return if (duration >= 0L) target.coerceAtMost(duration) else target
}
