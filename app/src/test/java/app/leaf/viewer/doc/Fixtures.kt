package app.leaf.viewer.doc

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
const val NS = "xmlns:w=\"urn:w\" xmlns:r=\"$REL\" xmlns:a=\"urn:a\" xmlns:p=\"urn:p\" xmlns:mc=\"urn:mc\" xmlns:wp=\"urn:wp\" xmlns:m=\"urn:m\""

fun rels(vararg entries: Triple<String, String, String>, external: Set<String> = emptySet()) =
    "<Relationships>" + entries.joinToString("") { (id, type, target) ->
        "<Relationship Id=\"$id\" Type=\"$REL/$type\" Target=\"$target\"${if (id in external) " TargetMode=\"External\"" else ""}/>"
    } + "</Relationships>"

fun office(main: String, vararg parts: Pair<String, String>): File {
    val file = File.createTempFile("leaf", ".zip").apply { deleteOnExit() }
    ZipOutputStream(file.outputStream()).use { zip ->
        val all = listOf("[Content_Types].xml" to "<Types/>", "_rels/.rels" to rels(Triple("r1", "officeDocument", main))) + parts
        for ((name, content) in all) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(content.toByteArray())
        }
    }
    return file
}

fun docx(body: String, vararg parts: Pair<String, String>) =
    office("word/document.xml", "word/document.xml" to "<w:document $NS><w:body>$body</w:body></w:document>", *parts)

/** Body of the first page, without the head. */
fun html(file: File, page: Int = 0): String =
    convertOffice(file).document.use { it.pages[page].html.substringAfter("<body>").substringBefore("</body>") }

fun text(html: String) = html.replace(Regex("<[^>]*>"), "")

fun errorOf(block: () -> Unit): DocError? = try { block(); null } catch (e: DocException) { e.error }
