package app.leaf.viewer.doc

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Converts each visible worksheet to an HTML table, using the values Excel saved with the file. */
internal class XlsxConverter(private val pkg: OoxmlPackage) {

    private class CellStyle(val bold: Boolean, val align: String?, val format: String)
    private class Cell(val text: String, val number: Boolean, val style: CellStyle?)

    private val part = pkg.mainPart()
    private val rels = pkg.relationships(part)
    private var shared: List<String> = emptyList()
    private var styles: List<CellStyle> = emptyList()
    private var date1904 = false

    fun convert(): List<HtmlPage> {
        val workbook = pkg.xml(part) ?: throw DocException(DocError.Damaged)
        date1904 = workbook.child("workbookPr")?.attr("date1904") in setOf("1", "true")
        rels.values.firstOrNull { it.type == "sharedStrings" }?.let { shared = loadStrings(it.target) }
        rels.values.firstOrNull { it.type == "styles" }?.let { styles = loadStyles(it.target) }
        val pages = workbook.child("sheets")?.children("sheet").orEmpty()
            .filter { it.attr("state") !in setOf("hidden", "veryHidden") }
            .mapNotNull { sheet ->
                val rel = sheet.relAttr("id")?.let(rels::get)?.takeIf { it.type == "worksheet" } ?: return@mapNotNull null
                val bytes = pkg.bytes(rel.target) ?: return@mapNotNull null
                HtmlPage(sheet.attr("name").orEmpty(), sheetToHtml(bytes))
            }
        if (pages.isEmpty()) throw DocException(DocError.Damaged)
        return pages
    }

    private fun loadStrings(path: String): List<String> {
        val bytes = pkg.bytes(path) ?: return emptyList()
        val strings = ArrayList<String>()
        val text = StringBuilder()
        parseSax(bytes, object : DefaultHandler() {
            var capture = false
            var phonetic = 0
            override fun startElement(uri: String?, localName: String, qName: String, a: Attributes) {
                when (name(localName, qName)) {
                    "si" -> text.setLength(0)
                    "rPh" -> phonetic++
                    "t" -> capture = phonetic == 0
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (capture) text.append(ch, start, length)
            }
            override fun endElement(uri: String?, localName: String, qName: String) {
                when (name(localName, qName)) {
                    "si" -> strings += text.toString()
                    "rPh" -> phonetic--
                    "t" -> capture = false
                }
            }
        })
        return strings
    }

    private fun loadStyles(path: String): List<CellStyle> {
        val root = pkg.xml(path) ?: return emptyList()
        val formats = root.child("numFmts")?.children("numFmt").orEmpty()
            .associate { it.intAttr("numFmtId") to it.attr("formatCode").orEmpty() }
        val bold = root.child("fonts")?.children("font").orEmpty().map { it.toggle("b") == true }
        return root.child("cellXfs")?.children("xf").orEmpty().map { xf ->
            val id = xf.intAttr("numFmtId") ?: 0
            CellStyle(
                bold.getOrElse(xf.intAttr("fontId") ?: 0) { false },
                xf.child("alignment")?.attr("horizontal"), formats[id] ?: CellFormat.builtIn(id),
            )
        }
    }

    private fun sheetToHtml(bytes: ByteArray): String {
        val rows = java.util.TreeMap<Int, java.util.TreeMap<Int, Cell>>()
        val merges = ArrayList<IntArray>()
        var cells = 0
        var truncated = false

        parseSax(bytes, object : DefaultHandler() {
            var row = -1
            var column = -1
            var type: String? = null
            var style: CellStyle? = null
            var capture = false
            var phonetic = 0
            val text = StringBuilder()

            override fun startElement(uri: String?, localName: String, qName: String, a: Attributes) {
                when (name(localName, qName)) {
                    "row" -> { row = a.local("r")?.toIntOrNull()?.minus(1) ?: (row + 1); column = -1 }
                    "c" -> {
                        column = a.local("r")?.let(::parseRef)?.second ?: (column + 1)
                        type = a.local("t")
                        style = a.local("s")?.toIntOrNull()?.let(styles::getOrNull)
                        text.setLength(0)
                    }
                    "rPh" -> phonetic++
                    "v" -> capture = true
                    "t" -> capture = phonetic == 0
                    "mergeCell" -> {
                        val ends = a.local("ref")?.split(':')?.mapNotNull(::parseRef).orEmpty()
                        if (ends.size == 2) merges += intArrayOf(ends[0].first, ends[0].second, ends[1].first, ends[1].second)
                    }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (capture) text.append(ch, start, length)
            }

            override fun endElement(uri: String?, localName: String, qName: String) {
                when (name(localName, qName)) {
                    "rPh" -> phonetic--
                    "v", "t" -> capture = false
                    "c" -> if (text.isNotEmpty()) {
                        if (cells >= MAX_CELLS || row >= MAX_ROWS || column >= MAX_COLUMNS) { truncated = true; return }
                        cells++
                        rows.getOrPut(row) { java.util.TreeMap() }[column] = cell(text.toString(), type, style)
                    }
                }
            }
        })

        if (rows.isEmpty()) return htmlPage("<p class=note>This sheet is empty.</p>", TABLE_CSS)
        return htmlPage(table(rows, merges) + if (truncated) TRUNCATED_NOTE else "", TABLE_CSS)
    }

    private fun cell(raw: String, type: String?, style: CellStyle?): Cell = when (type) {
        "s" -> Cell(raw.trim().toIntOrNull()?.let(shared::getOrNull).orEmpty(), false, style)
        "str", "inlineStr", "e", "d" -> Cell(raw, false, style)
        "b" -> Cell(if (raw.trim() == "1") "TRUE" else "FALSE", false, style)
        else -> {
            val value = raw.trim().toDoubleOrNull()
            if (value == null) Cell(raw, false, style)
            else Cell(CellFormat.format(value, style?.format ?: "General", date1904), true, style)
        }
    }

    private fun table(rows: java.util.TreeMap<Int, java.util.TreeMap<Int, Cell>>, merges: List<IntArray>): String {
        val columns = rows.values.maxOf { it.lastKey() } + 1
        val lastRow = rows.lastKey()
        val spans = HashMap<Long, IntArray>()
        val covered = HashSet<Long>()
        fun key(r: Int, c: Int) = r.toLong() shl 32 or c.toLong()
        for (m in merges) {
            val bottom = minOf(m[2], lastRow)
            val right = minOf(m[3], columns - 1)
            if (m[0] > bottom || m[1] > right || (bottom - m[0] + 1L) * (right - m[1] + 1L) > MAX_CELLS) continue
            spans[key(m[0], m[1])] = intArrayOf(bottom - m[0] + 1, right - m[1] + 1)
            for (r in m[0]..bottom) for (c in m[1]..right) if (r != m[0] || c != m[1]) covered += key(r, c)
        }
        val out = StringBuilder("<table><thead><tr><th></th>")
        for (c in 0 until columns) out.append("<th>").append(columnName(c)).append("</th>")
        out.append("</tr></thead><tbody>")
        var previous = -1
        for ((r, row) in rows) {
            // Long empty stretches are cut short; the row numbers still show the jump.
            for (gap in (previous + 1 until r).take(MAX_GAP)) {
                out.append("<tr><th>").append(gap + 1).append("</th><td colspan=").append(columns).append("></td></tr>")
            }
            previous = r
            out.append("<tr><th>").append(r + 1).append("</th>")
            for (c in 0 until columns) {
                if (key(r, c) in covered) continue
                val cell = row[c]
                val classes = listOfNotNull(
                    "n".takeIf { cell?.number == true }, "b".takeIf { cell?.style?.bold == true },
                    when (cell?.style?.align) { "center" -> "c"; "right" -> "r"; "left" -> "l"; else -> null },
                )
                out.append("<td")
                if (classes.isNotEmpty()) out.append(" class=\"").append(classes.joinToString(" ")).append('"')
                spans[key(r, c)]?.let { (height, width) ->
                    // Rows cut from a gap would throw a tall merge off, so only merge across rows that exist.
                    val present = (r until r + height).takeWhile(rows::containsKey).size
                    if (present > 1) out.append(" rowspan=").append(present)
                    if (width > 1) out.append(" colspan=").append(width)
                }
                out.append('>').append(esc(cell?.text.orEmpty())).append("</td>")
            }
            out.append("</tr>")
        }
        return out.append("</tbody></table>").toString()
    }

    companion object {
        private const val MAX_CELLS = 60_000
        private const val MAX_ROWS = 20_000
        private const val MAX_COLUMNS = 256
        private const val MAX_GAP = 20

        private fun name(local: String, qualified: String) = local.ifEmpty { qualified.substringAfter(':') }

        /** "B3" becomes row 2, column 1. */
        fun parseRef(ref: String): Pair<Int, Int>? {
            val letters = ref.takeWhile { it in 'A'..'Z' }
            if (letters.isEmpty() || letters.length > 3) return null
            val row = ref.drop(letters.length).toIntOrNull() ?: return null
            return row - 1 to letters.fold(0) { n, c -> n * 26 + (c - 'A' + 1) } - 1
        }
    }
}

/** Applies the parts of Excel number formats that change how a value reads. */
internal object CellFormat {
    private val builtIns = mapOf(
        1 to "0", 2 to "0.00", 3 to "#,##0", 4 to "#,##0.00", 9 to "0%", 10 to "0.00%", 11 to "0.00E+00",
        14 to "m/d/yyyy", 15 to "d-mmm-yy", 16 to "d-mmm", 17 to "mmm-yy", 18 to "h:mm AM/PM", 19 to "h:mm:ss AM/PM",
        20 to "h:mm", 21 to "h:mm:ss", 22 to "m/d/yyyy h:mm", 37 to "#,##0", 38 to "#,##0", 39 to "#,##0.00",
        40 to "#,##0.00", 45 to "mm:ss", 46 to "[h]:mm:ss", 47 to "mm:ss", 48 to "0.0E+0",
    )

    fun builtIn(id: Int): String = builtIns[id] ?: "General"

    private val currency = Regex("\\[\\$([^\\]-]*)[^\\]]*]")
    private val elapsed = Regex("\\[(h+|m+|s+)]", RegexOption.IGNORE_CASE)
    private val brackets = Regex("\\[[^\\]]*]")
    private val padding = Regex("[_*].")
    private val literal = Regex("\"([^\"]*)\"|\\\\(.)")

    fun format(value: Double, code: String, date1904: Boolean = false): String {
        val sections = code.split(';')
        val negativeSection = value < 0 && sections.size > 1 && sections[1].isNotBlank()
        val section = (if (negativeSection) sections[1] else sections[0])
            .replace(currency) { "\"${it.groupValues[1]}\"" }.replace(padding, "")
        val bare = section.replace(literal, "")
        if (bare.trim().equals("General", ignoreCase = true) || bare.isBlank() || bare.trim() == "@") return general(value)
        elapsed.find(bare)?.let { return elapsedTime(value, bare) }
        val plain = bare.replace(brackets, "")
        if (plain.any { it in "yYdDhHsS" } || plain.contains("mm", ignoreCase = true)) {
            return date(value, section.replace(brackets, ""), date1904) ?: general(value)
        }
        return number(if (negativeSection) -value else value, section.replace(brackets, ""), plain)
    }

    fun general(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return value.toString()
        val rounded = BigDecimal(value).round(MathContext(11, RoundingMode.HALF_UP)).stripTrailingZeros()
        if (rounded.signum() == 0) return "0"
        val exponent = rounded.precision() - rounded.scale() - 1
        return if (exponent > 14 || exponent < -9) rounded.toString() else rounded.toPlainString()
    }

    private fun number(value: Double, section: String, plain: String): String {
        val digits = plain.filter { it in "0#?.,%Ee+" }
        if (digits.none { it in "0#?" }) return literalText(section)
        val mantissa = digits.substringBefore('E').substringBefore('e')
        val whole = mantissa.substringBefore('.')
        val fraction = mantissa.substringAfter('.', "").filter { it in "0#?" }
        val pattern = buildString {
            append(if (Regex("[#0?],[#0?]").containsMatchIn(whole)) "#,##" else "")
            append("0".repeat(whole.count { it == '0' }.coerceIn(if (whole.contains('0')) 1 else 0, 20)).ifEmpty { "#" })
            if (fraction.isNotEmpty()) append('.').append(fraction.map { if (it == '0') '0' else '#' }.joinToString(""))
            if (digits.contains('E', ignoreCase = true)) append("E00")
        }
        // Each comma after the last digit divides by a thousand.
        val scale = Math.pow(1000.0, whole.takeLastWhile { it == ',' }.length.toDouble())
        val scaled = (if (digits.contains('%')) value * 100 else value) / scale
        val formatter = DecimalFormat(pattern, DecimalFormatSymbols(Locale.US)).apply { roundingMode = RoundingMode.HALF_UP }
        val body = formatter.format(BigDecimal(scaled).round(MathContext(15, RoundingMode.HALF_UP)))

        val first = section.indexOfFirstDigit()
        val last = section.indexOfLastDigit()
        val prefix = literalText(section.substring(0, first))
        val suffix = literalText(section.substring(last + 1))
        return if (body.startsWith("-")) "-$prefix${body.drop(1)}$suffix" else "$prefix$body$suffix"
    }

    private fun digitPositions(s: String): List<Int> {
        var quoted = false
        return s.indices.filter { i ->
            if (s[i] == '"') quoted = !quoted
            !quoted && s[i] in "0#?" && s.getOrNull(i - 1) != '\\'
        }
    }
    private fun String.indexOfFirstDigit() = digitPositions(this).first()
    private fun String.indexOfLastDigit() = digitPositions(this).last()

    private fun literalText(s: String): String =
        s.replace(literal) { it.groupValues[1] + it.groupValues[2] }.trimStart(',')

    private fun elapsedTime(value: Double, code: String): String {
        val seconds = Math.round(value * 86400)
        val s = Math.abs(seconds)
        val sign = if (seconds < 0) "-" else ""
        val lower = code.lowercase(Locale.ROOT)
        return sign + when {
            "[h" in lower -> String.format(Locale.ROOT, if ("s" in lower) "%d:%02d:%02d" else "%d:%02d", s / 3600, s / 60 % 60, s % 60)
            "[m" in lower -> String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60)
            else -> s.toString()
        }
    }

    private fun date(serial: Double, code: String, date1904: Boolean): String? {
        if (serial < 0 || serial > 2_958_466) return null
        val epoch = if (date1904) LocalDateTime.of(1904, 1, 1, 0, 0)
        // Excel counts a 29 February 1900 that never happened, so early dates are off by one.
        else LocalDateTime.of(1899, 12, if (serial < 60) 31 else 30, 0, 0)
        val moment = epoch.plusSeconds(Math.round(serial * 86400))
        return DateTimeFormatter.ofPattern(datePattern(code), Locale.US).format(moment)
    }

    /** Translates an Excel date code to a java.time pattern. `m` is minutes next to hours or seconds. */
    fun datePattern(code: String): String {
        val out = StringBuilder()
        val twelveHour = code.contains("AM/PM", ignoreCase = true) || code.contains("A/P", ignoreCase = true)
        var afterHour = false
        var i = 0
        fun quote(s: String) { if (s.isNotEmpty()) out.append('\'').append(s.replace("'", "''")).append('\'') }
        while (i < code.length) {
            val c = code[i].lowercaseChar()
            var n = 1
            while (i + n < code.length && code[i + n].lowercaseChar() == c) n++
            when {
                code.startsWith("AM/PM", i, ignoreCase = true) -> { out.append('a'); i += 5; continue }
                code.startsWith("A/P", i, ignoreCase = true) -> { out.append('a'); i += 3; continue }
                c == 'y' -> out.append(if (n <= 2) "yy" else "yyyy")
                c == 'd' -> { out.append(when (n) { 1 -> "d"; 2 -> "dd"; 3 -> "EEE"; else -> "EEEE" }) }
                c == 'h' -> { out.append((if (twelveHour) "h" else "H").repeat(minOf(n, 2))); afterHour = true }
                c == 's' -> { out.append("s".repeat(minOf(n, 2))); afterHour = false }
                c == 'm' -> {
                    val next = code.drop(i + n).firstOrNull { it.isLetter() }?.lowercaseChar()
                    if (n <= 2 && (afterHour || next == 's')) out.append("m".repeat(n))
                    else out.append("M".repeat(minOf(n, 4)))
                    afterHour = false
                }
                c == '"' -> {
                    val end = code.indexOf('"', i + 1).let { if (it < 0) code.length else it }
                    quote(code.substring(i + 1, end)); i = end + 1; continue
                }
                c == '\\' -> { quote(code.substring(minOf(i + 1, code.length), minOf(i + 2, code.length))); i += 2; continue }
                c == '0' && out.endsWith("'.'") -> { out.setLength(out.length - 3) }
                else -> quote(code.substring(i, i + n))
            }
            i += n
        }
        return out.toString()
    }
}
