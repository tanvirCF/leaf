package app.leaf.viewer.doc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable

/** A PDF opened with the renderer built into Android. */
class PdfDocument(descriptor: ParcelFileDescriptor) : Closeable {
    private val renderer = PdfRenderer(descriptor)
    private val mutex = Mutex() // The renderer allows one open page at a time.
    private val lock = Any()
    private var closed = false

    /** Page heights relative to their widths. */
    val aspects: FloatArray = FloatArray(renderer.pageCount) { i ->
        renderer.openPage(i).use { it.height.toFloat() / it.width.coerceAtLeast(1) }
    }

    /** Draws a whole page at the given width. Returns null once the document is closed. */
    suspend fun page(index: Int, width: Int): Bitmap? {
        val height = (width * aspects[index]).toInt().coerceIn(1, 8192)
        return region(width, height, listOf(index to RectF(0f, 0f, width.toFloat(), height.toFloat())))
    }

    /** Draws parts of pages into one bitmap; each rectangle says where the full page would lie. */
    suspend fun region(width: Int, height: Int, pages: List<Pair<Int, RectF>>): Bitmap? =
        withContext(Dispatchers.Default) {
            mutex.withLock {
                synchronized(lock) {
                    if (closed) return@synchronized null
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bitmap)
                    val white = Paint().apply { color = Color.WHITE }
                    for ((index, target) in pages) {
                        canvas.drawRect(target, white)
                        val clip = Rect().also { target.roundOut(it) }
                        if (!clip.intersect(0, 0, width, height)) continue
                        renderer.openPage(index).use { page ->
                            val matrix = Matrix().apply {
                                setScale(target.width() / page.width, target.height() / page.height)
                                postTranslate(target.left, target.top)
                            }
                            page.render(bitmap, clip, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    }
                    bitmap
                }
            }
        }

    override fun close() = synchronized(lock) {
        if (!closed) {
            closed = true
            renderer.close()
        }
    }
}
