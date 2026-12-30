package relay.core

/** Private locator sent only on an explicit Play on TV action. No titles or paths. */
object MediaHandoff {
    fun encode(source: HistorySource): String {
        val key = requireNotNull(historyKey(source.chatId,source.messageIds,source.sizes))
        require(source.matches(key))
        return source.chatId.toString(36) + ":" + source.messageIds.indices.joinToString(",") {
            source.messageIds[it].toString(36) + "." + source.sizes[it].toString(36)
        }
    }

    fun decode(value: String): HistorySource? = runCatching {
        require(value.length in 5..1850)
        val chat = value.substringBefore(':').toLong(36)
        val parts = value.substringAfter(':').split(',')
        require(parts.size in 1..64)
        val source = HistorySource(chat,parts.map { it.substringBefore('.').toLong(36) },
            parts.map { it.substringAfter('.').toLong(36) })
        require(encode(source) == value)
        source
    }.getOrNull()
}
