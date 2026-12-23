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

    /** The page to name on screen: the one in the middle, except at either end of the document. */
    fun currentPage(top: Float, viewport: Float): Int = when {
        top <= 0f -> 0
        top + viewport >= height - 1 -> maxOf(0, tops.size - 1)
        else -> pageAt(top + viewport / 2)
    }

    /** Where to scroll to show a page: its top, or its middle if more than half the screen would show other pages. */
    fun topFor(page: Int, viewport: Float): Float =
        if (heights[page] > viewport / 2) tops[page] else tops[page] - (viewport - heights[page]) / 2

    fun place(top: Float): Place {
        val page = pageAt(top)
        return Place(page, if (heights.isEmpty()) 0f else ((top - tops[page]) / heights[page].coerceAtLeast(1f)).coerceIn(0f, 1f))
    }

    fun topOf(place: Place): Float {
        if (tops.isEmpty()) return 0f
        val page = place.page.coerceIn(tops.indices)
        return tops[page] + place.offset * heights[page]
    }

    fun visible(top: Float, bottom: Float): IntRange =
        if (tops.isEmpty()) IntRange.EMPTY else pageAt(top)..pageAt(bottom)

    /** Keeps the scroll offset inside the document; content smaller than the screen is centred. */
    fun clamp(offset: Float, content: Float, viewport: Float): Float =
        if (content <= viewport) (content - viewport) / 2 else offset.coerceIn(0f, content - viewport)
}
