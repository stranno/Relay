package relay.core

/** Pure geometry in host-local pixels. Zero-width/height separating folds are valid. */
data class FoldSplit(val vertical: Boolean, val before: Int, val gap: Int, val after: Int) {
    val total: Int get() = before + gap + after
    val largerBefore: Boolean get() = before >= after
    fun fits(minimum: Int): Boolean = before >= minimum && after >= minimum

    companion object {
        fun from(vertical: Boolean, width: Int, height: Int, left: Int, top: Int, right: Int, bottom: Int): FoldSplit? {
            if (width <= 0 || height <= 0 || left > right || top > bottom) return null
            val axis = if(vertical) width else height
            val start = if(vertical) left else top
            val end = if(vertical) right else bottom
            val crossStart = if(vertical) top else left
            val crossEnd = if(vertical) bottom else right
            val crossSize = if(vertical) height else width
            // A feature that does not separate this host must not trigger a split.
            if (start <= 0 || end >= axis || crossStart > 0 || crossEnd < crossSize) return null
            return FoldSplit(vertical,start,end-start,axis-end)
        }
    }
}
