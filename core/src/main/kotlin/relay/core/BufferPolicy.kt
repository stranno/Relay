package relay.core

/** Byte targets are Media3 allocator thresholds, not hard process-memory limits. */
data class BufferPolicy(val minMs: Int, val maxMs: Int, val startMs: Int, val rebufferMs: Int, val targetBytes: Int) {
    companion object {
        fun forDevice(lowRam: Boolean, totalRamBytes: Long): BufferPolicy {
            // Some 1 GB/2 GB TV devices do not advertise themselves as low-RAM.
            val limited = lowRam || totalRamBytes <= 2L * 1024 * 1024 * 1024
            return BufferPolicy(6000, 30000, 1000, 3000, (if (limited) 24 else 48) * 1024 * 1024)
        }
    }
}
