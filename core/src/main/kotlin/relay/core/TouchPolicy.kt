package relay.core

import kotlin.math.abs
import kotlin.math.roundToInt

enum class TouchSide { BRIGHTNESS, VOLUME }
enum class DragDirection { UNDECIDED, VERTICAL, REJECTED }

object TouchPolicy {
    fun side(x: Float, width: Float): TouchSide? = when {
        width <= 0f || x < 0f || x > width -> null
        x < width / 3f -> TouchSide.BRIGHTNESS
        x > width * 2f / 3f -> TouchSide.VOLUME
        else -> null
    }
    fun direction(dx: Float, dy: Float, slop: Float): DragDirection = when {
        maxOf(abs(dx), abs(dy)) < slop -> DragDirection.UNDECIDED
        abs(dy) > abs(dx) * 1.3f -> DragDirection.VERTICAL
        abs(dx) >= abs(dy) -> DragDirection.REJECTED
        else -> DragDirection.UNDECIDED
    }
    // Full-height drag spans roughly 1.6 times the setting's full range.
    fun change(start: Float, upward: Float, height: Float): Float =
        start + upward / height.coerceAtLeast(1f) * 1.6f
    fun brightness(value: Float): Float = if (value <= 0f) -1f else value.coerceIn(0.03f, 1f)
    fun volume(value: Float, min: Int, max: Int): Int =
        if (max <= min) min else (min + value.coerceIn(0f,1f) * (max-min)).roundToInt().coerceIn(min,max)
}
