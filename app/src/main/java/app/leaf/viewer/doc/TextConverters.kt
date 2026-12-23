package app.leaf.viewer.doc

private const val MAX_TEXT_CHARS = 2_000_000
private const val MAX_TABLE_CELLS = 60_000

internal const val TABLE_CSS = """
body{font-size:13px;padding-bottom:64px}
table{border-collapse:separate;border-spacing:0;width:max-content}
td,th{border-right:1px solid #dfe3e1;border-bottom:1px solid #dfe3e1;padding:6px 10px;white-space:pre-wrap;max-width:320px;vertical-align:top}
td.n{text-align:right;font-variant-numeric:tabular-nums;white-space:nowrap}td.b{font-weight:bold}td.c{text-align:center}td.l{text-align:left}td.r{text-align:right}
th{background:#f3f5f4;color:#5d6461;font-weight:normal;position:sticky;text-align:center}
thead th{top:0;z-index:2}tbody th{left:0;z-index:1}thead th:first-child{left:0;z-index:3}
"""

internal const val TRUNCATED_NOTE =
    "<p class=note>This file is very large, so only the first part is shown.</p>"

/** Spreadsheet column name: 0 is A, 26 is AA. */
internal fun columnName(index: Int): String {
    var n = index + 1
    var out = ""
    while (n > 0) {
        n--
        out = ('A' + n % 26) + out
        n /= 26
    }
    return out
}

internal fun textToHtml(text: String): String {
    val note = if (text.length > MAX_TEXT_CHARS) TRUNCATED_NOTE else ""
    return htmlPage(
        "<pre>${esc(text.take(MAX_TEXT_CHARS))}</pre>$note",
        "pre{margin:0;padding:20px 20px 64px;font:13px/1.6 monospace;white-space:pre-wrap}",
    )
}

internal fun parseCsv(text: String): List<List<String>> {
    val firstLine = text.lineSequence().firstOrNull().orEmpty()
    val delimiter = listOf(',', ';', '\t').maxBy { d -> firstLine.count { it == d } }
    val rows = ArrayList<List<String>>()
    var row = ArrayList<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    fun endCell() { row.add(cell.toString()); cell.setLength(0) }
    fun endRow() { endCell(); rows.add(row); row = ArrayList() }
    while (i < text.length) {
        val c = text[i]
        when {
            quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
            quoted -> if (c == '"') quoted = false else cell.append(c)
            c == '"' && cell.isEmpty() -> quoted = true
            c == delimiter -> endCell()
            c == '\n' -> endRow()
            c == '\r' -> if (text.getOrNull(i + 1) != '\n') endRow()
            else -> cell.append(c)
        }
        i++
    }
    if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
    return rows
}

internal fun csvToHtml(text: String): String {
    val rows = parseCsv(text.take(MAX_TEXT_CHARS))
    val columns = rows.maxOfOrNull { it.size } ?: 0
    val shown = rows.take(if (columns == 0) 0 else maxOf(1, MAX_TABLE_CELLS / columns))
    val body = StringBuilder("<table><thead><tr><th></th>")
    for (c in 0 until columns) body.append("<th>").append(columnName(c)).append("</th>")
    body.append("</tr></thead><tbody>")
    shown.forEachIndexed { r, row ->
        body.append("<tr><th>").append(r + 1).append("</th>")
        for (c in 0 until columns) {
            val value = row.getOrElse(c) { "" }
            body.append(if (value.toDoubleOrNull() != null) "<td class=n>" else "<td>").append(esc(value)).append("</td>")
        }
        body.append("</tr>")
    }
    body.append("</tbody></table>")
    if (shown.size < rows.size || text.length > MAX_TEXT_CHARS) body.append(TRUNCATED_NOTE)
    return htmlPage(body.toString(), TABLE_CSS)
}

/** The everyday parts of Markdown: headings, lists, quotes, code, tables and inline styles. */
internal object Markdown {
    private val heading = Regex("^(#{1,6})\\s+(.*?)\\s*#*$")
    private val rule = Regex("^ {0,3}([-*_])( *\\1){2,} *$")
    private val item = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)$")
    private val tableRule = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")

    fun toHtml(text: String): String =
        htmlPage(
            blocks(text.take(MAX_TEXT_CHARS).lines()) + if (text.length > MAX_TEXT_CHARS) TRUNCATED_NOTE else "",
            PROSE_CSS + "h1,h2,h3,h4{line-height:1.25;margin:1.4em 0 .5em}h1:first-child{margin-top:0}" +
                "pre{background:#f3f5f4;padding:12px;overflow-x:auto;border-radius:6px}code{font-family:monospace;font-size:.92em}" +
                "blockquote{margin:1em 0;padding-left:14px;border-left:3px solid #c9cecb;color:#5d6461}" +
                "hr{border:0;border-top:1px solid #c9cecb;margin:24px 0}ul,ol{padding-left:24px}",
        )

    fun blocks(lines: List<String>, depth: Int = 0): String {
        val out = StringBuilder()
        val paragraph = ArrayList<String>()
        fun flush() {
            if (paragraph.isNotEmpty()) out.append("<p>").append(inline(paragraph.joinToString("\n"))).append("</p>")
            paragraph.clear()
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val fence = line.trimStart().takeIf { it.startsWith("```") || it.startsWith("~~~") }?.take(3)
            val head = heading.find(line)
            when {
                fence != null -> {
                    flush()
                    val code = ArrayList<String>()
                    i++
                    while (i < lines.size && !lines[i].trimStart().startsWith(fence)) code += lines[i++]
                    out.append("<pre><code>").append(esc(code.joinToString("\n"))).append("</code></pre>")
                }
                line.isBlank() -> flush()
                head != null -> {
                    flush()
                    val level = head.groupValues[1].length
                    out.append("<h$level>").append(inline(head.groupValues[2])).append("</h$level>")
                }
                rule.matches(line) -> { flush(); out.append("<hr>") }
                line.trimStart().startsWith(">") && depth < 8 -> {
                    flush()
                    val quote = ArrayList<String>()
                    while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                        quote += lines[i++].trimStart().drop(1).removePrefix(" ")
                    }
                    out.append("<blockquote>").append(blocks(quote, depth + 1)).append("</blockquote>")
                    continue
                }
                item.matches(line) -> { flush(); i = list(lines, i, out, depth); continue }
                line.contains('|') && i + 1 < lines.size && lines[i + 1].contains('-') && tableRule.matches(lines[i + 1]) -> {
                    flush()
                    out.append("<div class=tw><table class=grid>")
                    row(line, "th", out)
                    i += 2
                    while (i < lines.size && lines[i].contains('|')) row(lines[i++], "td", out)
                    out.append("</table></div>")
                    continue
                }
                else -> paragraph += line.trim()
            }
            i++
        }
        flush()
        return out.toString()
    }

    private fun row(line: String, tag: String, out: StringBuilder) {
        out.append("<tr>")
        line.trim().removePrefix("|").removeSuffix("|").split('|').forEach {
            out.append("<$tag>").append(inline(it.trim())).append("</$tag>")
        }
        out.append("</tr>")
    }

    private fun list(lines: List<String>, start: Int, out: StringBuilder, depth: Int): Int {
        val first = item.find(lines[start])!!
        val indent = first.groupValues[1].length
        val ordered = first.groupValues[2][0].isDigit()
        val tag = if (ordered) "ol" else "ul"
        out.append("<$tag")
        if (ordered) out.append(" start=").append(first.groupValues[2].dropLast(1).take(9))
        out.append(">")
        var i = start
        while (i < lines.size) {
            val m = item.find(lines[i]) ?: break
            if (m.groupValues[1].length != indent || m.groupValues[2][0].isDigit() != ordered) break
            val content = arrayListOf<String>()
            i++
            while (i < lines.size) {
                val next = lines[i]
                val nextIndent = next.length - next.trimStart().length
                if (next.isBlank()) {
                    val after = lines.getOrNull(i + 1) ?: break
                    if (after.isBlank() || after.length - after.trimStart().length <= indent) break
                } else if (nextIndent <= indent) {
                    break
                }
                content += next.drop(minOf(nextIndent, indent + 2))
                i++
            }
            val text = m.groupValues[3]
            val label = when {
                text.startsWith("[ ] ") -> "☐ " + text.drop(4)
                text.startsWith("[x] ", ignoreCase = true) -> "☑ " + text.drop(4)
                else -> text
            }
            out.append("<li>").append(inline(label))
            if (content.isNotEmpty()) out.append(if (depth < 8) blocks(content, depth + 1) else esc(content.joinToString("\n")))
            out.append("</li>")
            while (i < lines.size && lines[i].isBlank() && lines.getOrNull(i + 1)?.let { item.find(it) }?.groupValues?.get(1)?.length == indent) i++
        }
        out.append("</$tag>")
        return i
    }

    private val code = Regex("(`+)(.+?)\\1", RegexOption.DOT_MATCHES_ALL)
    private val image = Regex("!\\[([^\\]]*)]\\([^)]*\\)")
    private val link = Regex("\\[([^\\]]+)]\\(([^)\\s]+)[^)]*\\)")
    private val bold = Regex("(\\*\\*|__)(?=\\S)(.+?)(?<=\\S)\\1", RegexOption.DOT_MATCHES_ALL)
    private val italic = Regex("(?<![\\w*])([*_])(?=\\S)([^*_]+?)(?<=\\S)\\1(?![\\w*])")
    private val strike = Regex("~~(.+?)~~")

    fun inline(raw: String): String {
        val spans = ArrayList<String>()
        fun keep(html: String): String { spans += html; return "\u0001${spans.size - 1}\u0002" }
        // Input is stripped of control characters first, so placeholders can't be forged.
        var s = raw.replace('\u0001', ' ').replace('\u0002', ' ')
        s = code.replace(s) { keep("<code>${esc(it.groupValues[2].trim())}</code>") }
        s = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        s = image.replace(s) { "<i>${it.groupValues[1]}</i>" }
        s = link.replace(s) { m ->
            val url = safeLink(m.groupValues[2])
            if (url == null) m.groupValues[1] else keep("<a href=\"$url\">") + m.groupValues[1] + "</a>"
        }
        s = bold.replace(s, "<b>$2</b>")
        s = italic.replace(s, "<i>$2</i>")
        s = strike.replace(s, "<s>$1</s>")
        s = s.replace("  \n", "<br>\n")
        return Regex("\u0001(\\d+)\u0002").replace(s) { spans[it.groupValues[1].toInt()] }
    }
}
