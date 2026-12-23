package app.leaf.viewer.doc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable

/** A PDF opened with the renderer built into Android. Every function returns null once it is closed. */
class PdfDocument(descriptor: ParcelFileDescriptor, password: String? = null) : Closeable {
    private val engine = PdfEngine.open(descriptor, password)
    private val mutex = Mutex() // The renderer allows one open page at a time.
    private val lock = Any()
    private var closed = false

    /** Page widths in points, the unit of all positions on a page. */
    val widths = IntArray(engine.pageCount)

    /** Page heights relative to their widths. */
    val aspects = FloatArray(engine.pageCount)

    val readsText get() = PdfEngine.readsText

    init {
        for (i in widths.indices) engine.open(i).use {
            widths[i] = it.width.coerceAtLeast(1)
            aspects[i] = it.height.toFloat() / widths[i]
        }
    }

    /** Draws a whole page at the given width. */
    suspend fun page(index: Int, width: Int): Bitmap? {
        val height = (width * aspects[index]).toInt().coerceIn(1, 8192)
        return region(width, height, listOf(index to RectF(0f, 0f, width.toFloat(), height.toFloat())))
    }

    /** Draws parts of pages into one bitmap; each rectangle says where the full page would lie. */
    suspend fun region(width: Int, height: Int, pages: List<Pair<Int, RectF>>): Bitmap? = exclusive {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val white = Paint().apply { color = Color.WHITE }
        for ((index, target) in pages) {
            canvas.drawRect(target, white)
            val clip = Rect().also { target.roundOut(it) }
            if (!clip.intersect(0, 0, width, height)) continue
            engine.open(index).use { page ->
                val matrix = Matrix().apply {
                    setScale(target.width() / page.width, target.height() / page.height)
                    postTranslate(target.left, target.top)
                }
                page.render(bitmap, clip, matrix)
            }
        }
        bitmap
    }

    /** The areas covered by each match on a page. A match that wraps to a new line has several. */
    suspend fun find(index: Int, text: String): List<List<RectF>>? =
        exclusive { engine.open(index).use { it.find(text) }.filter { it.isNotEmpty() } }

    suspend fun links(index: Int): List<PdfLink>? = exclusive { engine.open(index).use { it.links() } }

    /** Selects the text between two places, or the word there if both are the same point. */
    suspend fun select(index: Int, from: PdfEdge, to: PdfEdge): PdfSelection? =
        exclusive { engine.open(index).use { it.select(from, to) } }

    private suspend fun <T> exclusive(block: () -> T): T? = withContext(Dispatchers.Default) {
        mutex.withLock { synchronized(lock) { if (closed) null else block() } }
    }

    override fun close() = synchronized(lock) {
        if (!closed) {
            closed = true
            engine.close()
        }
    }
}
