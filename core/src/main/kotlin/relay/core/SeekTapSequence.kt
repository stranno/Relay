package relay.core

/** Classifies short, nearby taps on the same side. The first tap never seeks. */
class SeekTapSequence(private val timeoutMs: Long, private val distancePx: Float, private val maxTapMs: Long) {
    enum class Result { IGNORE, WAIT, SEEK }
    private var lastSide: TouchSide? = null
    private var lastUp = 0L
    private var lastX = 0f
    private var lastY = 0f

    fun tap(side: TouchSide, down: Long, up: Long, x: Float, y: Float): Result {
        if (up < down || up - down > maxTapMs || !x.isFinite() || !y.isFinite()) {
            reset()
            return Result.IGNORE
        }
        val dx = x - lastX; val dy = y - lastY
        val consecutive = lastSide == side && down >= lastUp && down - lastUp <= timeoutMs &&
            dx * dx + dy * dy <= distancePx * distancePx
        lastSide = side; lastUp = up; lastX = x; lastY = y
        return if (consecutive) Result.SEEK else Result.WAIT
    }

    fun reset() { lastSide = null }
}
