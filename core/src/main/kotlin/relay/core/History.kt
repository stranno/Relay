package relay.core

import java.security.MessageDigest

/** Chat/message identities are stable across Telegram installations, unlike TDLib file IDs. */
fun historyKey(chatId: Long, messageIds: List<Long>, sizes: List<Long>): String? {
    if (chatId == 0L || messageIds.isEmpty() || messageIds.size != sizes.size || messageIds.any { it <= 0 } || sizes.any { it <= 0 }) return null
    val input = "$chatId:" + messageIds.indices.joinToString(",") { "${messageIds[it]}:${sizes[it]}" }
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    val digits = "0123456789abcdef"
    return buildString(64) {
        for(byte in digest) { val n = byte.toInt() and 255; append(digits[n ushr 4]); append(digits[n and 15]) }
    }
}

/** Bounded portable locators, never TDLib's installation-local file IDs. */
data class HistorySource(val chatId: Long, val messageIds: List<Long>, val sizes: List<Long>) {
    fun matches(key: String): Boolean = messageIds.size in 1..64 &&
        messageIds.distinct().size == messageIds.size &&
        runCatching { sizes.fold(0L) { total,size -> Math.addExact(total,size) } }.isSuccess &&
        historyKey(chatId,messageIds,sizes) == key

    /** Validate live file metadata/order and normal catalog grouping before playback. */
    fun resolve(key: String, files: List<RemoteFile>): MediaEntry? {
        if (!matches(key) || files.map { it.messageId } != messageIds ||
            files.map { it.size } != sizes || files.any { it.id <= 0 } ||
            files.map { it.id }.distinct().size != files.size || files.map { it.scope }.distinct().size != 1) return null
        return runCatching {
            Catalog.group(files).singleOrNull()?.takeIf { it.issue == null && it.files == files }
        }.getOrNull()
    }
}

data class HistoryRecord(val key: String, val name: String, val position: Long, val duration: Long, val updated: Long, val device: String,
    val completed: Boolean, val source: HistorySource? = null, val deleted: Boolean = false)

/** Keep reset markers in the merged data, but never render them or fall back to an old position. */
fun visibleHistory(records: Collection<HistoryRecord>) = records.filterNot { it.deleted }
fun historyPosition(record: HistoryRecord?): Long? = record?.let { if(it.deleted || it.completed) 0L else it.position }
fun nextHistoryTimestamp(now: Long, previous: Long?): Long =
    maxOf(now.coerceAtLeast(1L), previous?.let { if(it == Long.MAX_VALUE) it else it + 1 } ?: 1L)

/** Last meaningful playback event wins; never choose the largest position (rewinds matter). */
fun mergeHistory(vararg records: Collection<HistoryRecord>, limit: Int = 2000): List<HistoryRecord> {
    require(limit > 0)
    val order = compareBy<HistoryRecord> { it.updated }.thenBy { it.deleted }.thenBy { it.device }.thenBy { it.completed }.thenBy { it.position }.thenBy { it.duration }.thenBy { it.name }
    val byKey = HashMap<String, HistoryRecord>()
    for (record in records.asSequence().flatten()) {
        val prev = byKey[record.key]
        // A legacy writer may omit the locator even while updating progress. Keep
        // a validated locator for the same hash, except when a reset wins.
        val winner = if (prev == null || order.compare(record,prev) > 0) record else prev
        val source = if (winner.deleted) null else listOfNotNull(winner.source,record.source,prev?.source)
            .firstOrNull { it.matches(record.key) }
        byKey[record.key] = winner.copy(source = source)
    }
    return byKey.values.sortedWith(order.reversed().thenBy { it.key }).take(limit)
}

/** Display only known playback progress; a completed entry stores position zero for replay. */
fun progressPercent(record: HistoryRecord?): Int? {
    if (record == null || record.deleted) return 0
    if (record.completed) return 100
    if (record.duration <= 0L) return null
    if (record.position >= record.duration) return 100
    // Avoid multiplying Long offsets; clamp rounding near the end of very long media.
    return (record.position.coerceAtLeast(0L).toDouble() / record.duration * 100).toInt().coerceIn(0,99)
}
