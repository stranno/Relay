package relay.core

/** Bounded diagnostics with exception classes and code locations only, no messages/URLs. */
fun playbackErrorReport(code: String, error: Throwable): String {
    val result = mutableListOf(code.take(100))
    val seen = java.util.IdentityHashMap<Throwable,Boolean>()
    var cause: Throwable? = error
    repeat(4) {
        val current = cause ?: return@repeat
        if(seen.put(current,true) != null) { cause = null; return@repeat }
        result += current.javaClass.simpleName.take(80)
        current.stackTrace.firstOrNull {
            it.className.startsWith("relay.") || it.className.startsWith("androidx.media3.")
        }?.let { frame -> result += "  ${frame.className.substringAfterLast('.').take(80)}.${frame.methodName.take(80)}:${frame.lineNumber}" }
        cause = current.cause
    }
    return result.joinToString("\n").take(800)
}
