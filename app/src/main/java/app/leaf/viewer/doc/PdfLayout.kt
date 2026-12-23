package app.leaf.viewer.doc

/**
 * Pages stacked vertically at the width of the screen. All values are in pixels at zoom 1;
 * zooming scales everything, gaps included, so a point keeps its place under the fingers.
 */
class PdfLayout(aspects: FloatArray, val width: Float, val gap: Float) {
    val tops = FloatArray(aspects.size)
    val heights = FloatArray(aspects.size) { aspects[it] * width }
    val height: Float

    init {
        var y = 0f
        for (i in aspects.indices) {
            tops[i] = y
            y += heights[i] + gap
        }
        height = (y - gap).coerceAtLeast(0f)
    }

    /** The page at a height, counting the gap below a page as part of it. */
    fun pageAt(y: Float): Int {
        val found = tops.binarySearch(y)
        return (if (found >= 0) found else -found - 2).coerceIn(0, maxOf(0, tops.size - 1))
    }

    fun visible(top: Float, bottom: Float): IntRange =
        if (tops.isEmpty()) IntRange.EMPTY else pageAt(top)..pageAt(bottom)

    /** Keeps the scroll offset inside the document; content smaller than the screen is centred. */
    fun clamp(offset: Float, content: Float, viewport: Float): Float =
        if (content <= viewport) (content - viewport) / 2 else offset.coerceIn(0f, content - viewport)
}
