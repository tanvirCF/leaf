package app.leaf.viewer.doc

import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.zip.ZipException
import java.util.zip.ZipFile

internal class Relationship(val target: String, val external: Boolean, val type: String)

/** The zip container shared by .docx, .xlsx and .pptx. */
internal class OoxmlPackage(file: File) : Closeable {
    private val zip = try {
        ZipFile(file)
    } catch (e: ZipException) {
        throw DocException(DocError.Damaged, e)
    }

    fun has(path: String) = zip.getEntry(path) != null

    fun open(path: String): InputStream? = zip.getEntry(path)?.let(zip::getInputStream)

    fun bytes(path: String): ByteArray? = open(path)?.use { input ->
        // Counted while inflating: the size stated in a zip header can't be trusted.
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > MAX_PART_BYTES) throw DocException(DocError.TooLarge)
            out.write(buffer, 0, n)
        }
        out.toByteArray()
    }

    fun xml(path: String): Element? = bytes(path)?.let(::parseXml)

    fun relationships(part: String): Map<String, Relationship> {
        val dir = part.substringBeforeLast('/', "")
        val name = part.substringAfterLast('/')
        val rels = xml(if (dir.isEmpty()) "_rels/$name.rels" else "$dir/_rels/$name.rels") ?: return emptyMap()
        return rels.children("Relationship").associate { r ->
            val external = r.attr("TargetMode") == "External"
            val target = r.attr("Target").orEmpty()
            r.attr("Id").orEmpty() to Relationship(
                if (external) target else resolve(dir, target), external,
                r.attr("Type").orEmpty().substringAfterLast('/'),
            )
        }
    }

    /** The main part, for example `word/document.xml`. */
    fun mainPart(): String =
        relationships("").values.firstOrNull { it.type == "officeDocument" }?.target
            ?: throw DocException(DocError.Damaged)

    override fun close() = zip.close()

    companion object {
        private const val MAX_PART_BYTES = 48 * 1024 * 1024

        fun resolve(dir: String, target: String): String {
            if (target.startsWith("/")) return target.drop(1)
            val parts = ArrayList<String>()
            for (p in "$dir/$target".split('/')) when (p) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts += p
            }
            return parts.joinToString("/")
        }

        // removeLast() on MutableList clashes with a newer Java API on older Android versions.
        private fun ArrayList<String>.removeLastOrNull() { if (isNotEmpty()) removeAt(size - 1) }
    }
}
