package app.leaf.viewer.doc

import java.io.Closeable
import java.io.InputStream

enum class DocKind(val label: String) {
    Pdf("PDF"), Word("DOC"), Sheet("XLS"), Slides("PPT"), Markdown("MD"), Csv("CSV"), Text("TXT")
}

enum class DocError { Legacy, Password, Unsupported, Missing, Damaged, TooLarge }

class DocException(val error: DocError, cause: Throwable? = null) : Exception(error.name, cause)

/** A reading position: a page (or sheet) and how far down it, from 0 to 1. */
data class Place(val page: Int, val offset: Float)

/** One HTML page. Workbooks have a page per sheet; everything else has a single page. */
class HtmlPage(val title: String, val html: String)

/** A document converted to HTML, plus access to the images it refers to. */
class HtmlDocument(
    val pages: List<HtmlPage>,
    /** Slides carry their own colours, so they must not be recoloured in dark mode. */
    val adaptsToDark: Boolean = true,
    private val source: Closeable? = null,
    private val open: (String) -> InputStream? = { null },
) : Closeable {
    fun resource(path: String): InputStream? = open(path)
    override fun close() { source?.close() }
}
