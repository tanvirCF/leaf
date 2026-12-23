package app.leaf.viewer.doc

import org.w3c.dom.Element
import java.util.Locale

/**
 * Converts the body of a .docx to HTML that reflows to the screen width.
 * Keeps styles, lists, tables, images, links, notes and text boxes; page geometry,
 * headers and footers are left out because there are no fixed pages on a phone.
 */
internal class DocxConverter(private val pkg: OoxmlPackage) {

    private data class RunStyle(
        val bold: Boolean? = null, val italic: Boolean? = null, val underline: Boolean? = null,
        val strike: Boolean? = null, val caps: Boolean? = null, val hidden: Boolean? = null,
        val color: String? = null, val background: String? = null, val halfPoints: Int? = null,
        val vertical: String? = null, val mono: Boolean? = null,
    ) {
        fun over(base: RunStyle) = RunStyle(
            bold ?: base.bold, italic ?: base.italic, underline ?: base.underline, strike ?: base.strike,
            caps ?: base.caps, hidden ?: base.hidden, color ?: base.color, background ?: base.background,
            halfPoints ?: base.halfPoints, vertical ?: base.vertical, mono ?: base.mono,
        )
    }

    private data class ParaStyle(
        val align: String? = null, val left: Int? = null, val first: Int? = null,
        val before: Int? = null, val after: Int? = null, val line: Double? = null,
        val numId: String? = null, val level: Int? = null, val outline: Int? = null, val background: String? = null,
    ) {
        fun over(base: ParaStyle) = ParaStyle(
            align ?: base.align, left ?: base.left, first ?: base.first, before ?: base.before,
            after ?: base.after, line ?: base.line, numId ?: base.numId, level ?: base.level,
            outline ?: base.outline, background ?: base.background,
        )
    }

    private class Style(val run: RunStyle, val para: ParaStyle, val bordered: Boolean?)
    private class Level(val start: Int, val format: String, val text: String, val para: ParaStyle)
    private class Numbering(val abstractId: String, val levels: Map<Int, Level>)

    private val part = pkg.mainPart()
    private val dir = part.substringBeforeLast('/', "")
    private val documentRels = pkg.relationships(part)
    private var rels = documentRels

    private val styleElements = HashMap<String, Element>()
    private val styles = HashMap<String, Style>()
    private var defaultParagraphStyle: String? = null
    private var defaults = Style(RunStyle(), ParaStyle(), null)

    private val numbering = HashMap<String, Numbering>()
    private val counters = HashMap<String, IntArray>()

    private val notes = ArrayList<Pair<String, String>>()
    private val out = StringBuilder()
    private var depth = 0

    fun convert(): String {
        loadStyles()
        loadNumbering()
        val body = pkg.xml(part)?.child("body") ?: throw DocException(DocError.Damaged)
        blocks(body)
        appendNotes()
        return htmlPage(
            out.toString(),
            PROSE_CSS + ".p{min-height:1.2em}h1,h2,h3,h4,h5,h6{font-size:inherit;font-weight:inherit;margin:0;line-height:1.3}" +
                ".m{display:inline-block;text-indent:0;padding-right:6px}.pb{display:block;border-top:1px dashed #c9cecb;margin:24px 0}" +
                ".tb{border:1px solid #c9cecb;padding:8px 12px;margin:8px 0;text-indent:0}.t{display:inline-block;width:2em}" +
                ".missing{color:#5d6461;font-style:italic}.notes{margin-top:32px;padding-top:12px;border-top:1px solid #c9cecb;font-size:.9em}",
        )
    }

    // Styles

    private fun related(type: String): String? = documentRels.values.firstOrNull { it.type == type }?.target

    private fun loadStyles() {
        val root = pkg.xml(related("styles") ?: "$dir/styles.xml") ?: return
        root.child("docDefaults")?.let { d ->
            defaults = Style(
                runStyle(d.path("rPrDefault", "rPr")), paraStyle(d.path("pPrDefault", "pPr")), null,
            )
        }
        for (style in root.children("style")) {
            val id = style.attr("styleId") ?: continue
            styleElements[id] = style
            if (style.attr("type") == "paragraph" && style.attr("default") in setOf("1", "true")) defaultParagraphStyle = id
        }
    }

    private fun style(id: String?, seen: Set<String> = emptySet()): Style {
        val empty = Style(RunStyle(), ParaStyle(), null)
        if (id == null || id in seen) return empty
        styles[id]?.let { return it }
        val element = styleElements[id] ?: return empty
        val base = style(element.child("basedOn")?.attr("val"), seen + id)
        val name = element.child("name")?.attr("val").orEmpty().lowercase(Locale.ROOT)
        var para = paraStyle(element.child("pPr"))
        if (para.outline == null && name.startsWith("heading ")) {
            para = para.copy(outline = name.removePrefix("heading ").trim().toIntOrNull()?.minus(1))
        }
        return Style(
            runStyle(element.child("rPr")).over(base.run), para.over(base.para),
            borders(element.child("tblPr")) ?: base.bordered,
        ).also { styles[id] = it }
    }

    private fun runStyle(p: Element?): RunStyle {
        if (p == null) return RunStyle()
        val font = p.child("rFonts")?.let { it.attr("ascii") ?: it.attr("hAnsi") }
        return RunStyle(
            bold = p.toggle("b"), italic = p.toggle("i"), underline = p.toggle("u"),
            strike = p.toggle("strike") ?: p.toggle("dstrike"), caps = p.toggle("caps") ?: p.toggle("smallCaps"),
            hidden = p.toggle("vanish"),
            // "auto" has to override an inherited colour, so it is kept as a value of its own.
            color = p.child("color")?.attr("val"),
            background = p.child("highlight")?.attr("val")?.let { highlights[it] ?: "auto" } ?: p.child("shd")?.attr("fill"),
            halfPoints = p.child("sz")?.intAttr("val"),
            vertical = p.child("vertAlign")?.attr("val"),
            mono = font?.let { f -> monospace.any { f.contains(it, ignoreCase = true) } },
        )
    }

    private fun paraStyle(p: Element?): ParaStyle {
        if (p == null) return ParaStyle()
        val ind = p.child("ind")
        val spacing = p.child("spacing")
        val rule = spacing?.attr("lineRule")
        return ParaStyle(
            align = p.child("jc")?.attr("val"),
            left = ind?.let { it.intAttr("left") ?: it.intAttr("start") },
            first = ind?.let { i -> i.intAttr("hanging")?.let { -it } ?: i.intAttr("firstLine") },
            before = spacing?.intAttr("before"), after = spacing?.intAttr("after"),
            line = if (rule == null || rule == "auto") spacing?.intAttr("line")?.let { it / 240.0 } else null,
            numId = p.path("numPr", "numId")?.attr("val"), level = p.path("numPr", "ilvl")?.intAttr("val"),
            outline = p.child("outlineLvl")?.intAttr("val"), background = p.child("shd")?.attr("fill"),
        )
    }

    // Lists

    private fun loadNumbering() {
        val root = pkg.xml(related("numbering") ?: "$dir/numbering.xml") ?: return
        val abstracts = root.children("abstractNum").associate { a ->
            a.attr("abstractNumId").orEmpty() to a.children("lvl").associate { (it.intAttr("ilvl") ?: 0) to level(it) }
        }
        for (n in root.children("num")) {
            val id = n.attr("numId") ?: continue
            val abstractId = n.child("abstractNumId")?.attr("val").orEmpty()
            val levels = HashMap(abstracts[abstractId].orEmpty())
            var restarted = false
            for (o in n.children("lvlOverride")) {
                val i = o.intAttr("ilvl") ?: continue
                o.child("lvl")?.let { levels[i] = level(it) }
                val start = o.child("startOverride")?.intAttr("val")
                val current = levels[i]
                if (start != null && current != null) {
                    levels[i] = Level(start, current.format, current.text, current.para)
                    restarted = true
                }
            }
            // Lists that share a definition continue each other's numbers, unless one restarts.
            numbering[id] = Numbering(if (restarted) "num:$id" else abstractId, levels)
        }
    }

    private fun level(e: Element) = Level(
        e.child("start")?.intAttr("val") ?: 1, e.child("numFmt")?.attr("val") ?: "decimal",
        e.child("lvlText")?.attr("val").orEmpty(), paraStyle(e.child("pPr")),
    )

    private fun marker(num: Numbering, index: Int): String {
        val level = num.levels[index] ?: return ""
        val counts = counters.getOrPut(num.abstractId) { IntArray(9) { UNSET } }
        counts[index] = if (counts[index] == UNSET) level.start else counts[index] + 1
        for (i in index + 1 until counts.size) counts[i] = UNSET
        if (level.format == "none") return ""
        if (level.format == "bullet") return level.text.map(::bullet).joinToString("")
        return Regex("%([1-9])").replace(level.text) { m ->
            val i = m.groupValues[1].toInt() - 1
            val value = if (counts[i] == UNSET) num.levels[i]?.start ?: 1 else counts[i]
            formatNumber(value, num.levels[i]?.format ?: "decimal")
        }
    }

    // Blocks

    private fun blocks(parent: Element) {
        if (++depth > MAX_DEPTH) { depth--; return }
        for (e in parent.children()) when (e.local) {
            "p" -> paragraph(e)
            "tbl" -> table(e)
            "sdt" -> e.child("sdtContent")?.let(::blocks)
            "ins", "moveTo", "customXml", "smartTag" -> blocks(e)
            "AlternateContent" -> (e.child("Choice") ?: e.child("Fallback"))?.let(::blocks)
            "oMathPara", "oMath" -> { out.append("<div class=p>"); math(e); out.append("</div>") }
        }
        depth--
    }

    private fun paragraph(p: Element) {
        val props = p.child("pPr")
        val named = style(props?.child("pStyle")?.attr("val") ?: defaultParagraphStyle)
        val direct = paraStyle(props)
        val listed = direct.over(named.para)
        val num = listed.numId?.takeIf { it != "0" }?.let(numbering::get)
        val index = (listed.level ?: 0).coerceIn(0, 8)
        // Word lets a list level's indent win over the style, and the paragraph's own indent win over both.
        val fromList = num?.levels?.get(index)?.para?.let { ParaStyle(left = it.left, first = it.first) } ?: ParaStyle()
        val style = direct.over(fromList).over(named.para).over(defaults.para)

        val tag = style.outline?.takeIf { it in 0..5 }?.let { "h${it + 1}" } ?: "div"
        out.append('<').append(tag).append(" class=p style=\"")
        when (style.align) {
            "center" -> out.append("text-align:center;")
            "right", "end" -> out.append("text-align:right;")
            "both", "distribute" -> out.append("text-align:justify;")
        }
        val left = (style.left ?: 0).coerceIn(0, 7200) * INDENT_SCALE
        val first = (style.first ?: 0).coerceIn(-7200, 7200) * INDENT_SCALE
        if (left > 0) out.append("padding-left:${num(left)}pt;")
        if (first != 0.0) out.append("text-indent:${num(maxOf(first, -left))}pt;")
        out.append("margin:${num((style.before ?: 0).coerceIn(0, 1440) / 20.0)}pt 0 ${num((style.after ?: 0).coerceIn(0, 1440) / 20.0)}pt;")
        style.line?.let { out.append("line-height:${num((it * 1.3).coerceIn(1.0, 4.0))};") }
        cssColor(style.background)?.let { out.append("background:$it;") }
        out.append("\">")

        val base = named.run.over(defaults.run)
        if (num != null) {
            val text = marker(num, index)
            if (text.isNotEmpty()) {
                val markStyle = runStyle(props?.child("rPr")).over(base).copy(underline = null, strike = null, hidden = null)
                span(markStyle) { out.append("<span class=m style=\"min-width:${num(maxOf(-first, 0.0))}pt\">${esc(text)}</span>") }
            }
        }
        inline(p, base)
        out.append("</").append(tag).append('>')
    }

    private fun inline(parent: Element, base: RunStyle) {
        if (++depth > MAX_DEPTH) { depth--; return }
        for (e in parent.children()) when (e.local) {
            "r" -> run(e, base)
            "hyperlink" -> {
                val url = e.relAttr("id")?.let(rels::get)?.takeIf { it.external }?.target?.let(::safeLink)
                val href = url ?: e.attr("anchor")?.let { "#b-$it" }
                if (href != null) out.append("<a href=\"${esc(href)}\">")
                inline(e, base)
                if (href != null) out.append("</a>")
            }
            "bookmarkStart" -> e.attr("name")?.let { out.append("<span id=\"b-${esc(it)}\"></span>") }
            "ins", "moveTo", "smartTag", "customXml", "fldSimple", "dir", "bdo" -> inline(e, base)
            "sdt" -> e.child("sdtContent")?.let { inline(it, base) }
            "oMath", "oMathPara" -> math(e)
        }
        depth--
    }

    /** Nesting of complex fields: true while inside a field's instructions, which are not shown. */
    private val fields = ArrayList<Boolean>()

    private fun run(r: Element, base: RunStyle) {
        for (e in r.children("fldChar")) when (e.attr("fldCharType")) {
            "begin" -> fields.add(true)
            "separate" -> if (fields.isNotEmpty()) fields[fields.size - 1] = false
            "end" -> if (fields.isNotEmpty()) fields.removeAt(fields.size - 1)
        }
        if (fields.any { it }) return
        val props = r.child("rPr")
        val style = runStyle(props).over(style(props?.child("rStyle")?.attr("val")).run).over(base)
        if (style.hidden == true) return
        span(style) { r.children().forEach(::runContent) }
    }

    private fun span(style: RunStyle, content: () -> Unit) {
        val css = StringBuilder()
        if (style.bold == true) css.append("font-weight:bold;")
        if (style.italic == true) css.append("font-style:italic;")
        if (style.underline == true || style.strike == true) {
            css.append("text-decoration:")
            if (style.underline == true) css.append("underline ")
            if (style.strike == true) css.append("line-through")
            css.append(';')
        }
        if (style.caps == true) css.append("text-transform:uppercase;")
        if (style.mono == true) css.append("font-family:monospace;")
        cssColor(style.color)?.let { css.append("color:$it;") }
        cssColor(style.background)?.let { css.append("background:$it;") }
        val script = style.vertical == "superscript" || style.vertical == "subscript"
        style.halfPoints?.let { css.append("font-size:${num(it.coerceIn(8, 144) / 2.0 * if (script) .7 else 1.0)}pt;") }
        if (script) css.append(if (style.vertical == "superscript") "vertical-align:super;line-height:0;" else "vertical-align:sub;line-height:0;")
        if (css.isEmpty()) content() else {
            out.append("<span style=\"").append(css).append("\">")
            content()
            out.append("</span>")
        }
    }

    private fun runContent(e: Element) {
        when (e.local) {
            "t" -> out.append(esc(e.textContent))
            "tab" -> out.append("<span class=t></span>")
            "br" -> out.append(if (e.attr("type") == "page") "<span class=pb></span>" else "<br>")
            "cr" -> out.append("<br>")
            "noBreakHyphen" -> out.append('\u2011')
            "sym" -> e.attr("char")?.toIntOrNull(16)?.let { out.append(esc(bullet(it.toChar()).toString())) }
            "drawing", "pict", "object" -> drawing(e)
            "AlternateContent" -> (e.child("Choice") ?: e.child("Fallback"))?.children()?.forEach(::runContent)
            "footnoteReference", "endnoteReference" -> {
                val id = e.attr("id") ?: return
                val key = (if (e.local == "footnoteReference") "footnotes" else "endnotes") to id
                notes += key
                out.append("<sup><a id=\"r${notes.size}\" href=\"#n${notes.size}\">${notes.size}</a></sup>")
            }
        }
    }

    private fun drawing(e: Element) {
        val box = e.find("txbxContent")
        if (box != null) {
            out.append("<div class=tb>")
            blocks(box)
            out.append("</div>")
            return
        }
        val id = e.find("blip")?.let { it.relAttr("embed") ?: it.relAttr("link") } ?: e.find("imagedata")?.relAttr("id") ?: return
        val rel = rels[id] ?: return
        val url = if (rel.external) null else imageUrl(rel.target)
        val alt = e.find("docPr")?.attr("descr").orEmpty()
        if (url == null) {
            out.append("<span class=missing>[${esc(alt.ifEmpty { "Image can’t be shown" })}]</span>")
            return
        }
        val width = e.find("extent")?.attr("cx")?.toDoubleOrNull()?.div(12700)
        out.append("<img alt=\"${esc(alt)}\" src=\"${esc(url)}\"")
        if (width != null && width > 0) out.append(" style=\"width:${num(width)}pt\"")
        out.append('>')
    }

    private fun math(e: Element) {
        if (++depth > MAX_DEPTH) { depth--; return }
        when (e.local) {
            "t" -> out.append(esc(e.textContent))
            "f" -> {
                out.append('('); e.child("num")?.let(::math); out.append(")/("); e.child("den")?.let(::math); out.append(')')
            }
            "sup" -> { out.append("<sup>"); e.children().forEach(::math); out.append("</sup>") }
            "sub" -> { out.append("<sub>"); e.children().forEach(::math); out.append("</sub>") }
            "rad" -> { out.append("√("); e.child("e")?.let(::math); out.append(')') }
            "nary" -> {
                out.append(esc(e.path("naryPr", "chr")?.attr("val") ?: "∫"))
                e.children().forEach(::math)
            }
            "d" -> {
                out.append(esc(e.path("dPr", "begChr")?.attr("val") ?: "("))
                e.children().forEach(::math)
                out.append(esc(e.path("dPr", "endChr")?.attr("val") ?: ")"))
            }
            else -> e.children().forEach(::math)
        }
        depth--
    }

    // Tables

    private fun borders(tblPr: Element?): Boolean? {
        return visible(tblPr?.child("tblBorders") ?: return null)
    }

    private fun visible(borders: Element?): Boolean =
        borders?.children().orEmpty().any { (it.attr("val") ?: "none") !in setOf("none", "nil") }

    private class Cell(val element: Element, val column: Int, val span: Int, val merge: String?)

    private fun table(tbl: Element) {
        val props = tbl.child("tblPr")
        val rows = tbl.children().flatMap { if (it.local == "sdt") it.child("sdtContent")?.children("tr").orEmpty() else listOf(it) }
            .filter { it.local == "tr" }
            .map { tr ->
                var column = tr.path("trPr", "gridBefore")?.intAttr("val") ?: 0
                tr.children().flatMap { if (it.local == "sdt") it.child("sdtContent")?.children("tc").orEmpty() else listOf(it) }
                    .filter { it.local == "tc" }
                    .map { tc ->
                        val p = tc.child("tcPr")
                        val span = (p?.child("gridSpan")?.intAttr("val") ?: 1).coerceIn(1, 100)
                        val merge = p?.child("vMerge")?.let { it.attr("val") ?: "continue" }
                        Cell(tc, column, span, merge).also { column += span }
                    }
            }
        // LibreOffice and Google Docs often put borders on the cells rather than on the table.
        val bordered = borders(props) == true || style(props?.child("tblStyle")?.attr("val")).bordered == true && borders(props) == null ||
            rows.any { row -> row.any { visible(it.element.path("tcPr", "tcBorders")) } }
        out.append(if (bordered) "<div class=tw><table class=grid>" else "<div class=tw><table>")
        rows.forEachIndexed { r, cells ->
            out.append("<tr>")
            for (cell in cells) {
                if (cell.merge == "continue") continue
                var height = 1
                if (cell.merge == "restart") {
                    while (rows.getOrNull(r + height)?.any { it.column == cell.column && it.merge == "continue" } == true) height++
                }
                out.append("<td")
                if (cell.span > 1) out.append(" colspan=").append(cell.span)
                if (height > 1) out.append(" rowspan=").append(height)
                cssColor(cell.element.path("tcPr", "shd")?.attr("fill"))?.let { out.append(" style=\"background:$it\"") }
                out.append('>')
                blocks(cell.element)
                out.append("</td>")
            }
            out.append("</tr>")
        }
        out.append("</table></div>")
    }

    private fun appendNotes() {
        if (notes.isEmpty()) return
        val sources = notes.map { it.first }.distinct().associateWith { type ->
            val path = related(type) ?: "$dir/$type.xml"
            pkg.relationships(path) to pkg.xml(path)?.children().orEmpty().associateBy { it.attr("id") }
        }
        out.append("<div class=notes>")
        // Indexed on purpose: a note can itself add references to the list.
        var i = 0
        while (i < notes.size && i < 5000) {
            val (type, id) = notes[i]
            val source = sources[type]
            rels = source?.first.orEmpty()
            out.append("<div id=n${i + 1}><a href=\"#r${i + 1}\">${i + 1}</a> ")
            source?.second?.get(id)?.let(::blocks)
            out.append("</div>")
            i++
        }
        out.append("</div>")
    }

    companion object {
        private const val MAX_DEPTH = 60
        private const val UNSET = Int.MIN_VALUE

        /** Twips to points, narrowed so that nested lists still fit a phone. */
        private const val INDENT_SCALE = 0.6 / 20

        private val monospace = listOf("Courier", "Consolas", "Mono", "Menlo")
        private val highlights = mapOf(
            "yellow" to "FFFF00", "green" to "00FF00", "cyan" to "00FFFF", "magenta" to "FF00FF", "blue" to "0000FF",
            "red" to "FF0000", "darkBlue" to "000080", "darkCyan" to "008080", "darkGreen" to "008000",
            "darkMagenta" to "800080", "darkRed" to "800000", "darkYellow" to "808000", "darkGray" to "808080",
            "lightGray" to "C0C0C0", "black" to "000000", "white" to "FFFFFF",
        )

        /** Symbol and Wingdings store glyphs in the private use area; map the common ones to real characters. */
        fun bullet(c: Char): Char = when (c.code) {
            0xF0A7, 0xF06E -> '▪'
            0xF0D8 -> '➢'
            0xF0FC -> '✓'
            0xF0E0, 0xF0E8 -> '→'
            0xF0A8, 0xF06F -> '□'
            0xF02D -> '–'
            'o'.code -> '◦'
            in 0xE000..0xF8FF -> '•'
            else -> c
        }

        fun formatNumber(value: Int, format: String): String = when (format) {
            "lowerLetter", "upperLetter" -> {
                // Word repeats the letter after z: aa, bb, cc.
                val letter = if (value < 1) "" else ('a' + (value - 1) % 26).toString().repeat(((value - 1) / 26 + 1).coerceAtMost(20))
                if (format == "upperLetter") letter.uppercase(Locale.ROOT) else letter
            }
            "lowerRoman" -> roman(value).lowercase(Locale.ROOT)
            "upperRoman" -> roman(value)
            "decimalZero" -> value.toString().padStart(2, '0')
            else -> value.toString()
        }

        private fun roman(value: Int): String {
            if (value !in 1..3999) return value.toString()
            var n = value
            val out = StringBuilder()
            for ((amount, symbol) in romans) while (n >= amount) { out.append(symbol); n -= amount }
            return out.toString()
        }

        private val romans = listOf(
            1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC",
            50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I",
        )
    }
}
