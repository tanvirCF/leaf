package app.leaf.viewer.doc

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.leaf.viewer.ui.PdfViewState
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

sealed interface LoadedDocument : Closeable {
    val kind: DocKind

    /** Where the reader is. Kept with the document so it survives rotation. */
    var place: Place

    class Pdf(val pdf: PdfDocument) : LoadedDocument {
        override val kind = DocKind.Pdf

        val viewState = PdfViewState(pdf)
        override var place by viewState::place
        override fun close() = pdf.close()
    }

    class Html(override val kind: DocKind, val document: HtmlDocument) : LoadedDocument {
        /** The page or sheet on screen. */
        var page by mutableIntStateOf(0)

        /** How far down it, from 0 to 1. */
        var offset = 0f

        override var place
            get() = Place(page, offset)
            set(value) {
                page = value.page.coerceIn(document.pages.indices)
                offset = if (page == value.page) value.offset else 0f
            }

        override fun close() = document.close()
    }
}

class FileInfo(val name: String, val size: Long?)

class DocumentLoader(private val context: Context) {
    private val resolver get() = context.contentResolver

    fun info(uri: Uri): FileInfo {
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    return FileInfo(
                        c.getString(0) ?: uri.lastPathSegment.orEmpty(),
                        if (c.isNull(1)) null else c.getLong(1),
                    )
                }
            }
        } catch (_: Exception) {
            // Some providers refuse queries. Opening the file gives the real error, if there is one.
        }
        return FileInfo(uri.lastPathSegment.orEmpty().substringAfterLast('/'), null)
    }

    /** Blocking; call from a background thread. Throws [DocException]. */
    fun load(uri: Uri, name: String, password: String? = null): LoadedDocument = try {
        val head = stream(uri).use { readUpTo(it, 4096) }
        val mime = try { resolver.getType(uri) } catch (_: Exception) { null }
        when (val format = sniff(head, name, mime)) {
            Format.Pdf -> LoadedDocument.Pdf(openPdf(uri, password))
            Format.Office -> withCopy(uri) { convertOffice(it) }.let { LoadedDocument.Html(it.kind, it.document) }
            else -> {
                val bytes = stream(uri).use { readUpTo(it, MAX_TEXT_BYTES) }
                convertText(bytes, format).let { LoadedDocument.Html(it.kind, it.document) }
            }
        }
    } catch (e: DocException) {
        throw e
    } catch (e: FileNotFoundException) {
        throw DocException(DocError.Missing, e)
    } catch (e: SecurityException) {
        throw DocException(DocError.Missing, e)
    } catch (e: OutOfMemoryError) {
        throw DocException(DocError.TooLarge, e)
    } catch (e: StackOverflowError) {
        throw DocException(DocError.Damaged, e)
    } catch (e: Exception) {
        throw DocException(DocError.Damaged, e)
    }

    private fun stream(uri: Uri): InputStream =
        resolver.openInputStream(uri) ?: throw DocException(DocError.Missing)

    private fun openPdf(uri: Uri, password: String?): PdfDocument {
        val direct = resolver.openFileDescriptor(uri, "r") ?: throw DocException(DocError.Missing)
        // The renderer needs random access, which cloud providers often can't offer.
        if (direct.statSize > 0) {
            try {
                return pdf(direct, password)
            } catch (_: IllegalArgumentException) {
                // Not seekable after all: use a copy.
            }
        } else {
            direct.close()
        }
        return withCopy(uri) { pdf(ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY), password) }
    }

    private fun pdf(descriptor: ParcelFileDescriptor, password: String?): PdfDocument = try {
        PdfDocument(descriptor, password)
    } catch (e: SecurityException) {
        descriptor.close()
        throw DocException(DocError.Password, e)
    } catch (e: Exception) {
        descriptor.close()
        throw e
    }

    /** The copy is deleted right away: an open file stays readable until it is closed. */
    private fun <T> withCopy(uri: Uri, block: (File) -> T): T {
        val file = File.createTempFile("open", null, context.cacheDir)
        try {
            stream(uri).use { input -> file.outputStream().use { input.copyTo(it) } }
            return block(file)
        } finally {
            file.delete()
        }
    }

    @Throws(IOException::class)
    private fun readUpTo(input: InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(minOf(limit, 64 * 1024))
        while (out.size() < limit) {
            val n = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private companion object {
        const val MAX_TEXT_BYTES = 8 * 1024 * 1024
    }
}
