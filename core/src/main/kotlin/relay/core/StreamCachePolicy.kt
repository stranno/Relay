package relay.core

object StreamCachePolicy {
    const val MIB = 1024L * 1024L
    // Low free space, not RAM, determines the more conservative disk policy.
    fun limit(freeBytes: Long): Long = when {
        freeBytes < 512 * MIB -> 64 * MIB
        freeBytes < 2 * 1024 * MIB -> 128 * MIB
        else -> 256 * MIB
    }
    // Never recycle a complete file or a range that can still satisfy the current read.
    fun shouldRecycle(allocated: Long, free: Long, completed: Boolean,
                      available: Long, elapsedSinceAttemptMs: Long, aggressive: Boolean = false): Boolean =
        (aggressive || free < 512 * MIB) && !completed && available <= 0 && allocated >= limit(free) && elapsedSinceAttemptMs >= 10_000
}
