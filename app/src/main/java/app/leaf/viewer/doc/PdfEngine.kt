package app.leaf.viewer.doc

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.graphics.pdf.RenderParams
import android.graphics.pdf.content.PdfPageGotoLinkContent
import android.graphics.pdf.content.PdfPageLinkContent
import android.graphics.pdf.models.PageMatchBounds
import android.graphics.pdf.models.selection.PageSelection
import android.graphics.pdf.models.selection.SelectionBoundary
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import java.io.Closeable

/** A link on a page: either an address or a place in the same document. Rectangles are in page points. */
class PdfLink(val areas: List<RectF>, val url: String?, val page: Int, val y: Float)

/** One end of a text selection: a character position, or a point on the page when [index] is negative. */
class PdfEdge(val index: Int, val x: Int = 0, val y: Int = 0)

class PdfSelection(val page: Int, val text: String, val areas: List<RectF>, val start: PdfEdge, val stop: PdfEdge)

/** Hides which of Android's PDF renderers is in use. One page may be open at a time. */
internal interface PdfEngine : Closeable {
    val pageCount: Int
    fun open(index: Int): PdfPage

    companion object {
        /** Whether this phone can search and select text, follow links and open protected files. */
        val readsText = Build.VERSION.SDK_INT >= 35 || hasPreV()

        fun open(file: ParcelFileDescriptor, password: String?): PdfEngine = when {
            Build.VERSION.SDK_INT >= 35 -> CurrentEngine(file, password)
            hasPreV() -> @SuppressLint("NewApi") PreVEngine(file, password)
            else -> BasicEngine(file)
        }

        /** Android 12 to 14 get the newer renderer through Google Play system updates. */
        private fun hasPreV() =
            Build.VERSION.SDK_INT >= 31 && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13
    }
}

internal interface PdfPage : Closeable {
    val width: Int
    val height: Int
    fun render(bitmap: Bitmap, clip: Rect, matrix: Matrix)
    fun find(text: String): List<List<RectF>> = emptyList()
    fun links(): List<PdfLink> = emptyList()
    fun select(from: PdfEdge, to: PdfEdge): PdfSelection? = null
}

private class BasicEngine(file: ParcelFileDescriptor) : PdfEngine {
    private val renderer = PdfRenderer(file)
    override val pageCount get() = renderer.pageCount
    override fun close() = renderer.close()
    override fun open(index: Int) = object : PdfPage {
        private val page = renderer.openPage(index)
        override val width get() = page.width
        override val height get() = page.height
        override fun render(bitmap: Bitmap, clip: Rect, matrix: Matrix) =
            page.render(bitmap, clip, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        override fun close() = page.close()
    }
}

@RequiresApi(35)
@SuppressLint("NewApi") // Android 15 includes everything the extension adds to older versions.
private class CurrentEngine(file: ParcelFileDescriptor, password: String?) : PdfEngine {
    private val renderer = PdfRenderer(file, loadParams(password))
    override val pageCount get() = renderer.pageCount
    override fun close() = renderer.close()
    override fun open(index: Int) = object : PdfPage {
        private val page = renderer.openPage(index)
        override val width get() = page.width
        override val height get() = page.height
        override fun render(bitmap: Bitmap, clip: Rect, matrix: Matrix) =
            page.render(bitmap, clip, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        override fun find(text: String) = page.searchText(text).map(PageMatchBounds::getBounds)
        override fun links() = links(page.linkContents, page.gotoLinks)
        override fun select(from: PdfEdge, to: PdfEdge) = page.selectContent(boundary(from), boundary(to))?.let { selection(index, it) }
        override fun close() = page.close()
    }
}

@RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
private class PreVEngine(file: ParcelFileDescriptor, password: String?) : PdfEngine {
    private val renderer = PdfRendererPreV(file, loadParams(password))
    override val pageCount get() = renderer.pageCount
    override fun close() = renderer.close()
    override fun open(index: Int) = object : PdfPage {
        private val page = renderer.openPage(index)
        override val width get() = page.width
        override val height get() = page.height
        override fun render(bitmap: Bitmap, clip: Rect, matrix: Matrix) =
            page.render(bitmap, clip, matrix, RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY).build())
        override fun find(text: String) = page.searchText(text).map(PageMatchBounds::getBounds)
        override fun links() = links(page.linkContents, page.gotoLinks)
        override fun select(from: PdfEdge, to: PdfEdge) = page.selectContent(boundary(from), boundary(to))?.let { selection(index, it) }
        override fun close() = page.close()
    }
}

@RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
private fun loadParams(password: String?) = LoadParams.Builder().apply { if (password != null) setPassword(password) }.build()

@RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
private fun links(web: List<PdfPageLinkContent>, inside: List<PdfPageGotoLinkContent>) =
    web.map { PdfLink(it.bounds, it.uri.toString(), 0, 0f) } +
        inside.map { PdfLink(it.bounds, null, it.destination.pageNumber, it.destination.yCoordinate) }

@RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
private fun boundary(edge: PdfEdge) =
    if (edge.index >= 0) SelectionBoundary(edge.index) else SelectionBoundary(Point(edge.x, edge.y))

@RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
private fun selection(page: Int, found: PageSelection): PdfSelection? {
    fun edge(b: SelectionBoundary) = PdfEdge(b.index, b.point?.x ?: 0, b.point?.y ?: 0)
    val text = found.selectedTextContents.joinToString("") { it.text }.replace("\r\n", "\n")
    val areas = found.selectedTextContents.flatMap { it.bounds }
    if (text.isBlank() || areas.isEmpty()) return null
    return PdfSelection(page, text, areas, edge(found.start), edge(found.stop))
}
