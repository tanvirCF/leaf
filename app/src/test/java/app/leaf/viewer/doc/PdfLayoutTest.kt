package app.leaf.viewer.doc

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfLayoutTest {
    // Three pages, 100 wide: 200, 50 and 200 high, with gaps of 10.
    private val layout = PdfLayout(floatArrayOf(2f, .5f, 2f), 100f, 10f)

    @Test fun `a place is found again at another screen width`() {
        val place = layout.place(270f)
        assertEquals(2, place.page)
        val wide = PdfLayout(floatArrayOf(2f, .5f, 2f), 300f, 10f)
        assertEquals(wide.tops[2] + place.offset * 600f, wide.topOf(place), .01f)
        assertEquals(270f, layout.topOf(place), .01f)
    }

    @Test fun `a place past the end of a changed file is moved to the last page`() {
        assertEquals(layout.tops[2] + 100f, layout.topOf(Place(9, .5f)), .01f)
    }

    @Test fun `going to a page makes it the current page`() {
        for (page in 0..2) {
            val top = layout.clamp(layout.topFor(page, 120f), layout.height, 120f)
            assertEquals(page, layout.currentPage(top, 120f))
        }
    }

    @Test fun `an empty document has no place to go`() {
        val empty = PdfLayout(FloatArray(0), 100f, 10f)
        assertEquals(Place(0, 0f), empty.place(0f))
        assertEquals(0f, empty.topOf(Place(3, .5f)), 0f)
    }
}
