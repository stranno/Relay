package relay.core

import kotlin.math.ceil

/** Remaining wall-clock playback time, excluding future pauses and buffering. */
fun remainingPlaybackMs(duration: Long, position: Long, speed: Float): Long? {
    if (duration < 0 || !speed.isFinite() || speed <= 0f) return null
    val remaining = duration - position.coerceIn(0L, duration)
    val wall = ceil(remaining.toDouble() / speed.toDouble())
    return if (wall >= Long.MAX_VALUE.toDouble()) null else wall.toLong()
}

fun projectedEndMs(now: Long, remaining: Long?): Long? {
    if (remaining == null || remaining < 0 || now > Long.MAX_VALUE - remaining) return null
    return now + remaining
}
