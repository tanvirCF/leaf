package app.leaf.viewer.doc

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.Charset
import java.util.Locale

/** Works out what a file is from its first bytes; the name only tells text formats apart. */
internal fun sniff(head: ByteArray, name: String, mime: String?): Format {
    fun starts(vararg bytes: Int) = head.size >= bytes.size && bytes.indices.all { head[it] == bytes[it].toByte() }
    val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when {
        // The PDF marker may follow a little junk.
        String(head, 0, minOf(head.size, 1024), Charsets.ISO_8859_1).contains("%PDF-") -> Format.Pdf
        starts(0x50, 0x4B, 0x03, 0x04) -> Format.Office
        // Container of .doc/.xls/.ppt, and of any password-protected Office file.
        starts(0xD0, 0xCF, 0x11, 0xE0) -> throw DocException(DocError.Legacy)
        extension == "pdf" || head.isEmpty() -> throw DocException(DocError.Damaged)
        starts(0xFF, 0xFE) || starts(0xFE, 0xFF) || head.none { it == 0.toByte() } -> when {
            extension in setOf("md", "markdown") || mime == "text/markdown" -> Format.Markdown
            extension in setOf("csv", "tsv") || mime in setOf("text/csv", "text/comma-separated-values", "text/tab-separated-values") -> Format.Csv
            extension == "rtf" -> throw DocException(DocError.Unsupported)
            else -> Format.Text
        }
        else -> throw DocException(DocError.Unsupported)
    }
}

internal enum class Format { Pdf, Office, Markdown, Csv, Text }

internal class Converted(val kind: DocKind, val document: HtmlDocument)

/** Converts an Office file. The returned document keeps the file open to read images from it. */
internal fun convertOffice(file: File): Converted {
    val pkg = OoxmlPackage(file)
    try {
        if (!pkg.has("[Content_Types].xml")) throw DocException(DocError.Unsupported)
        val main = pkg.mainPart()
        val root = pkg.xml(main)?.local
        return when (root) {
            "document" -> Converted(DocKind.Word, HtmlDocument(listOf(HtmlPage("", DocxConverter(pkg).convert())), source = pkg, open = pkg::open))
            "workbook" -> Converted(DocKind.Sheet, HtmlDocument(XlsxConverter(pkg).convert(), source = pkg, open = pkg::open))
            "presentation" -> Converted(DocKind.Slides, HtmlDocument(listOf(HtmlPage("", PptxConverter(pkg).convert())), adaptsToDark = false, source = pkg, open = pkg::open))
            else -> throw DocException(DocError.Unsupported)
        }
    } catch (e: Throwable) {
        pkg.close()
        throw e
    }
}

internal fun convertText(bytes: ByteArray, format: Format): Converted {
    val text = decode(bytes).removePrefix("\uFEFF")
    val (kind, html) = when (format) {
        Format.Markdown -> DocKind.Markdown to Markdown.toHtml(text)
        Format.Csv -> DocKind.Csv to csvToHtml(text)
        else -> DocKind.Text to textToHtml(text)
    }
    return Converted(kind, HtmlDocument(listOf(HtmlPage("", html))))
}

/** UTF-16 if marked as such, else UTF-8, else the common Windows encoding. */
internal fun decode(bytes: ByteArray): String {
    if (bytes.size >= 2) {
        val mark = (bytes[0].toInt() and 0xFF shl 8) or (bytes[1].toInt() and 0xFF)
        if (mark == 0xFFFE || mark == 0xFEFF) return String(bytes, Charsets.UTF_16)
    }
    return try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        String(bytes, Charset.forName("windows-1252"))
    }
}
