package relay.core

import java.security.MessageDigest

/** Chat/message identities are stable across Telegram installations, unlike TDLib file IDs. */
fun historyKey(chatId: Long, messageIds: List<Long>, sizes: List<Long>): String? {
    if (chatId == 0L || messageIds.isEmpty() || messageIds.size != sizes.size || messageIds.any { it <= 0 } || sizes.any { it <= 0 }) return null
    val input = "$chatId:" + messageIds.indices.joinToString(",") { "${messageIds[it]}:${sizes[it]}" }
    return MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
}

data class HistoryRecord(val key: String, val name: String, val position: Long, val duration: Long, val updated: Long, val device: String, val completed: Boolean)

/** Last meaningful playback event wins; never choose the largest position (rewinds matter). */
fun mergeHistory(vararg records: Collection<HistoryRecord>, limit: Int = 2000): List<HistoryRecord> {
    require(limit > 0)
    val order = compareBy<HistoryRecord> { it.updated }.thenBy { it.device }.thenBy { it.completed }.thenBy { it.position }.thenBy { it.duration }.thenBy { it.name }
    val byKey = HashMap<String, HistoryRecord>()
    for (record in records.asSequence().flatten()) {
        val prev = byKey[record.key]
        if (prev == null || order.compare(record, prev) > 0) byKey[record.key] = record
    }
    return byKey.values.sortedWith(order.reversed().thenBy { it.key }).take(limit)
}

/** Display only known playback progress; a completed entry stores position zero for replay. */
fun progressPercent(record: HistoryRecord?): Int? {
    if (record == null) return 0
    if (record.completed) return 100
    if (record.duration <= 0L) return null
    if (record.position >= record.duration) return 100
    // Avoid multiplying Long offsets; clamp rounding near the end of very long media.
    return (record.position.coerceAtLeast(0L).toDouble() / record.duration * 100).toInt().coerceIn(0,99)
}
