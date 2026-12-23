package app.leaf.viewer.doc

import org.w3c.dom.Element

/**
 * Draws slides as positioned HTML. Sizes use `cqw` (percent of slide width), so slides scale to any screen.
 * Charts, SmartArt, animations and unusual shape outlines are not drawn.
 */
internal class PptxConverter(private val pkg: OoxmlPackage) {

    /** A slide, layout or master, with what is needed to resolve references made from it. */
    private class Sheet(val root: Element, val rels: Map<String, Relationship>) {
        val shapes: Element? = root.path("cSld", "spTree")
        fun related(type: String) = rels.values.firstOrNull { it.type == type }?.target
    }

    /** Maps group coordinates to slide coordinates. */
    private class Transform(val sx: Double, val sy: Double, val dx: Double, val dy: Double)
    private class Frame(val x: Double, val y: Double, val w: Double, val h: Double, val rotation: Double, val flipH: Boolean, val flipV: Boolean)

    private val sheets = HashMap<String, Sheet?>()
    private val themes = HashMap<String, Map<String, String>>()
    private val out = StringBuilder()
    private var width = 12192000.0
    private var height = 6858000.0
    private var defaultText: Element? = null
    private var gradients = 0

    // State for the slide being drawn.
    private var layout: Sheet? = null
    private var master: Sheet? = null
    private var colors: Map<String, String> = emptyMap()

    fun convert(): String {
        val part = pkg.mainPart()
        val root = pkg.xml(part) ?: throw DocException(DocError.Damaged)
        val rels = pkg.relationships(part)
        root.child("sldSz")?.let {
            width = it.attr("cx")?.toDoubleOrNull()?.takeIf { v -> v > 0 } ?: width
            height = it.attr("cy")?.toDoubleOrNull()?.takeIf { v -> v > 0 } ?: height
        }
        defaultText = root.child("defaultTextStyle")
        var number = 0
        for (id in root.child("sldIdLst")?.children("sldId").orEmpty()) {
            val slide = id.relAttr("id")?.let(rels::get)?.let { sheet(it.target) } ?: continue
            number++
            if (slide.root.attr("show") != "0") slide(slide, number)
        }
        return htmlPage(
            out.toString(),
            ":root{color-scheme:light dark}body{padding:12px 12px 64px;background:#eceeed;overflow-wrap:normal}" +
                ".s{position:relative;overflow:hidden;container-type:inline-size;aspect-ratio:${num(width)}/${num(height)};background:#fff;color:#000;margin:0 auto 12px;max-width:1100px}" +
                ".x{position:absolute;display:flex;flex-direction:column}.x>*{flex-shrink:0}.x img{position:absolute;max-width:none}" +
                ".s svg{position:absolute;left:0;top:0;width:100%;height:100%;min-width:1px;min-height:1px;overflow:visible}.p{position:relative;white-space:pre-wrap}" +
                ".s table{border-collapse:collapse;width:100%;height:100%;table-layout:fixed}.s td{border:1px solid #c9cecb;vertical-align:top}" +
                ".missing{margin:auto;color:#5d6461;font-size:1.6cqw}" +
                "@media(prefers-color-scheme:dark){body{background:#121413}}",
        )
    }

    private fun sheet(path: String): Sheet? =
        sheets.getOrPut(path) { pkg.xml(path)?.let { Sheet(it, pkg.relationships(path)) } }

    private fun slide(slide: Sheet, number: Int) {
        layout = slide.related("slideLayout")?.let(::sheet)
        master = layout?.related("slideMaster")?.let(::sheet)
        val theme = master?.related("theme")?.let { path -> themes.getOrPut(path) { theme(path) } }.orEmpty()
        val map = (slide.root.path("clrMapOvr", "overrideClrMapping")
            ?: layout?.root?.path("clrMapOvr", "overrideClrMapping") ?: master?.root?.child("clrMap"))
        colors = theme + listOf("bg1" to "lt1", "tx1" to "dk1", "bg2" to "lt2", "tx2" to "dk2").associate { (name, fallback) ->
            name to theme[map?.attr(name) ?: fallback].orEmpty()
        }
        out.append("<div class=s role=group aria-label=\"Slide $number\"")
        val background = listOfNotNull(slide, layout, master).firstNotNullOfOrNull { s ->
            s.root.path("cSld", "bg")?.let { it to s }
        }
        val fill = background?.first?.let { bg -> bg.child("bgPr")?.let(::fill) ?: bg.child("bgRef")?.let(::color) }
        val text = colors["tx1"]?.let(::cssColor)
        out.append(" style=\"")
        if (fill != null) out.append("background:$fill;")
        if (text != null) out.append("color:$text")
        out.append("\">")
        background?.let { (bg, owner) -> bg.path("bgPr", "blipFill")?.let { picture(it, owner) } }

        val identity = Transform(1.0, 1.0, 0.0, 0.0)
        if (slide.root.attr("showMasterSp") != "0") {
            if (layout?.root?.attr("showMasterSp") != "0") master?.let { m -> m.shapes?.let { shapes(it, m, identity, false, 0) } }
            layout?.let { l -> l.shapes?.let { shapes(it, l, identity, false, 0) } }
        }
        slide.shapes?.let { shapes(it, slide, identity, true, 0) }
        out.append("</div>")
    }

    // Colours

    private fun theme(path: String): Map<String, String> {
        val scheme = pkg.xml(path)?.path("themeElements", "clrScheme") ?: return emptyMap()
        return scheme.children().associate { c ->
            c.local to (c.child("srgbClr")?.attr("val") ?: c.child("sysClr")?.attr("lastClr") ?: "000000")
        }
    }

    /** Reads the colour element inside [parent] and applies its brightness and opacity changes. */
    private fun color(parent: Element): String? {
        val c = parent.children().firstOrNull { it.local.endsWith("Clr") } ?: return null
        val hex = when (c.local) {
            "srgbClr" -> c.attr("val")
            "sysClr" -> c.attr("lastClr")
            "schemeClr" -> colors[c.attr("val")]
            "prstClr" -> presetColors[c.attr("val")]
            else -> null
        }
        if (cssColor(hex) == null) return null
        var rgb = IntArray(3) { hex!!.substring(it * 2, it * 2 + 2).toInt(16) }
        var alpha = 1.0
        for (change in c.children()) {
            val v = (change.intAttr("val") ?: continue) / 100000.0
            when (change.local) {
                "lumMod" -> rgb = lightness(rgb) { it * v }
                "lumOff" -> rgb = lightness(rgb) { it + v }
                "shade" -> rgb = IntArray(3) { (rgb[it] * v).toInt() }
                "tint" -> rgb = IntArray(3) { (255 - (255 - rgb[it]) * v).toInt() }
                "alpha" -> alpha = v
            }
        }
        val (r, g, b) = rgb.map { it.coerceIn(0, 255) }
        return if (alpha < 1) "rgba($r,$g,$b,${num(alpha.coerceIn(0.0, 1.0))})" else "rgb($r,$g,$b)"
    }

    private fun lightness(rgb: IntArray, change: (Double) -> Double): IntArray {
        val c = rgb.map { it / 255.0 }
        val max = c.max()
        val min = c.min()
        val l = (max + min) / 2
        val target = change(l).coerceIn(0.0, 1.0)
        if (max == min) return IntArray(3) { Math.round(target * 255).toInt() }
        val d = max - min
        val s = if (l > .5) d / (2 - max - min) else d / (max + min)
        val h = when (max) {
            c[0] -> (c[1] - c[2]) / d + (if (c[1] < c[2]) 6 else 0)
            c[1] -> (c[2] - c[0]) / d + 2
            else -> (c[0] - c[1]) / d + 4
        } / 6
        val q = if (target < .5) target * (1 + s) else target + s - target * s
        val p = 2 * target - q
        fun channel(offset: Double): Int {
            val t = ((h + offset) % 1 + 1) % 1
            val v = when {
                t < 1 / 6.0 -> p + (q - p) * 6 * t
                t < .5 -> q
                t < 2 / 3.0 -> p + (q - p) * (2 / 3.0 - t) * 6
                else -> p
            }
            return Math.round(v * 255).toInt()
        }
        return intArrayOf(channel(1 / 3.0), channel(0.0), channel(-1 / 3.0))
    }

    /** CSS background for a fill, or null when nothing (or only a picture) is specified. */
    private fun fill(props: Element): String? {
        props.child("solidFill")?.let { return color(it) }
        val gradient = props.child("gradFill") ?: return null
        val stops = stops(gradient)
        if (stops.size < 2) return stops.firstOrNull()?.second
        val angle = (gradient.child("lin")?.intAttr("ang") ?: 5400000) / 60000 + 90
        return "linear-gradient(${angle}deg,${stops.joinToString(",") { "${it.second} ${it.first}%" }})"
    }

    private fun stops(gradient: Element): List<Pair<Int, String>> =
        gradient.child("gsLst")?.children("gs").orEmpty()
            .mapNotNull { gs -> color(gs)?.let { (gs.intAttr("pos") ?: 0) / 1000 to it } }.sortedBy { it.first }

    /** Writes an SVG gradient definition and returns a reference to it. */
    private fun svgGradient(gradient: Element): String {
        val angle = Math.toRadians((gradient.child("lin")?.intAttr("ang") ?: 5400000) / 60000.0)
        val dx = Math.cos(angle) / 2
        val dy = Math.sin(angle) / 2
        val id = "g${++gradients}"
        out.append("<linearGradient id=$id x1=\"${num(.5 - dx)}\" y1=\"${num(.5 - dy)}\" x2=\"${num(.5 + dx)}\" y2=\"${num(.5 + dy)}\">")
        stops(gradient).forEach { (offset, color) -> out.append("<stop offset=\"$offset%\" stop-color=\"$color\"/>") }
        out.append("</linearGradient>")
        return "url(#$id)"
    }

    // Shapes

    private fun shapes(tree: Element, sheet: Sheet, t: Transform, placeholders: Boolean, depth: Int) {
        if (depth > 20) return
        for (e in tree.children()) when (e.local) {
            "sp" -> {
                val isPlaceholder = e.path("nvSpPr", "nvPr", "ph") != null
                // Placeholders on a layout or master are prompts such as "Click to add title".
                if (placeholders || !isPlaceholder) shape(e, sheet, t)
            }
            "pic" -> shape(e, sheet, t)
            "cxnSp" -> connector(e, t)
            "graphicFrame" -> graphic(e, sheet, t)
            "grpSp" -> shapes(e, sheet, group(e, t), placeholders, depth + 1)
            "AlternateContent" -> (e.child("Fallback")?.takeIf { it.firstChild != null } ?: e.child("Choice"))
                ?.let { shapes(it, sheet, t, placeholders, depth + 1) }
        }
    }

    private fun group(e: Element, t: Transform): Transform {
        val x = e.path("grpSpPr", "xfrm") ?: return t
        fun value(child: String, attr: String) = x.child(child)?.attr(attr)?.toDoubleOrNull() ?: 0.0
        val cw = value("chExt", "cx")
        val ch = value("chExt", "cy")
        val sx = if (cw > 0) value("ext", "cx") / cw else 1.0
        val sy = if (ch > 0) value("ext", "cy") / ch else 1.0
        return Transform(
            t.sx * sx, t.sy * sy,
            t.dx + t.sx * (value("off", "x") - value("chOff", "x") * sx),
            t.dy + t.sy * (value("off", "y") - value("chOff", "y") * sy),
        )
    }

    private fun frame(xfrm: Element, t: Transform): Frame? {
        val off = xfrm.child("off") ?: return null
        val ext = xfrm.child("ext") ?: return null
        fun Element.d(name: String) = attr(name)?.toDoubleOrNull() ?: 0.0
        return Frame(
            t.dx + off.d("x") * t.sx, t.dy + off.d("y") * t.sy, ext.d("cx") * t.sx, ext.d("cy") * t.sy,
            (xfrm.intAttr("rot") ?: 0) / 60000.0, xfrm.attr("flipH") == "1", xfrm.attr("flipV") == "1",
        )
    }

    private fun position(f: Frame) = buildString {
        append("left:${num(f.x / width * 100)}%;top:${num(f.y / height * 100)}%;")
        append("width:${num(f.w / width * 100)}%;height:${num(f.h / height * 100)}%;")
        if (f.rotation != 0.0) append("transform:rotate(${num(f.rotation)}deg);")
    }

    private fun cq(emu: Double) = num(emu / width * 100) + "cqw"

    /** The matching placeholders on the layout and master, nearest first. */
    private fun inherited(ph: Element?): List<Element> {
        if (ph == null) return emptyList()
        val type = ph.attr("type") ?: "body"
        val index = ph.attr("idx")
        fun candidates(sheet: Sheet?) = sheet?.shapes?.children("sp").orEmpty()
            .mapNotNull { s -> s.path("nvSpPr", "nvPr", "ph")?.let { it to s } }
        fun family(name: String?) = when (name) { "ctrTitle", "title" -> "title"; null, "body", "obj", "subTitle" -> "body"; else -> name }
        val onLayout = candidates(layout).let { all ->
            all.firstOrNull { index != null && it.first.attr("idx") == index }
                ?: all.firstOrNull { (it.first.attr("type") ?: "body") == type } ?: all.firstOrNull { family(it.first.attr("type")) == family(type) && index == null }
        }
        val wanted = family(onLayout?.first?.attr("type") ?: ph.attr("type"))
        val onMaster = candidates(master).firstOrNull { family(it.first.attr("type")) == wanted }
        return listOfNotNull(onLayout?.second, onMaster?.second)
    }

    private fun shape(e: Element, sheet: Sheet, t: Transform) {
        val ph = e.path(if (e.local == "pic") "nvPicPr" else "nvSpPr", "nvPr", "ph")
        val chain = listOf(e) + inherited(ph)
        val frame = chain.firstNotNullOfOrNull { it.path("spPr", "xfrm") }?.let { frame(it, t) } ?: return
        val props = chain.mapNotNull { it.child("spPr") }

        val css = StringBuilder(position(frame))
        val geometry = props.firstNotNullOfOrNull { it.child("prstGeom") }?.attr("prst")
        // Shapes without text skip the text padding, which would stretch thin lines and bars.
        val body = e.child("txBody")?.takeIf { it.find("t") != null }
        val isLine = geometry == "line" || geometry == "straightConnector1"
        if (isLine) {
            connector(e, t)
            if (body == null) return
        }
        val outline = props.firstNotNullOfOrNull { it.child("custGeom") }?.let(::customPath)
        val paint = props.firstNotNullOfOrNull { p ->
            if (p.child("noFill") != null) "" else fill(p)
        } ?: e.path("style", "fillRef")?.takeIf { it.attr("idx") != "0" }?.let(::color)
        val line = props.firstNotNullOfOrNull { it.child("ln") }
        val lineColor = if (isLine || line?.child("noFill") != null) null
        else line?.child("solidFill")?.let(::color) ?: e.path("style", "lnRef")?.takeIf { it.attr("idx") != "0" }?.let(::color)
        val lineWidth = cq((line?.intAttr("w") ?: 9525).toDouble())

        when (geometry) {
            "ellipse" -> css.append("border-radius:50%;")
            "roundRect" -> {
                val radius = props.firstNotNullOfOrNull { it.path("prstGeom", "avLst", "gd") }?.attr("fmla")?.removePrefix("val ")?.toDoubleOrNull() ?: 16667.0
                css.append("border-radius:${cq(minOf(frame.w, frame.h) * radius.coerceIn(0.0, 50000.0) / 100000)};")
            }
            else -> clips[geometry]?.let { css.append("clip-path:polygon($it);") }
        }
        if (outline == null) {
            if (!paint.isNullOrEmpty()) css.append("background:$paint;")
            if (lineColor != null) css.append("box-shadow:inset 0 0 0 $lineWidth $lineColor;")
        }

        val bodyProps = chain.mapNotNull { it.path("txBody", "bodyPr") }
        fun bodyAttr(name: String) = bodyProps.firstNotNullOfOrNull { it.attr(name) }
        if (body != null) {
            fun inset(name: String, default: Double) = cq(bodyAttr(name)?.toDoubleOrNull() ?: default)
            css.append("padding:${inset("tIns", 45720.0)} ${inset("rIns", 91440.0)} ${inset("bIns", 45720.0)} ${inset("lIns", 91440.0)};")
            when (bodyAttr("anchor")) {
                "ctr" -> css.append("justify-content:center;")
                "b" -> css.append("justify-content:flex-end;")
            }
            if (bodyAttr("anchorCtr") == "1") css.append("align-items:center;")
        }
        out.append("<div class=x style=\"").append(css).append("\">")
        if (outline != null) {
            out.append("<svg viewBox=\"${outline.first}\" preserveAspectRatio=\"none\">")
            val gradient = props.firstOrNull { it.child("noFill") != null || fill(it) != null }?.child("gradFill")
            val svgFill = if (gradient != null) svgGradient(gradient) else paint?.ifEmpty { null } ?: "none"
            out.append("<path d=\"${outline.second}\" fill=\"$svgFill\"")
            if (lineColor != null) out.append(" stroke=\"$lineColor\" vector-effect=\"non-scaling-stroke\"")
            out.append("/></svg>")
        }
        (e.child("blipFill") ?: e.path("spPr", "blipFill"))?.let {
            picture(it, sheet, e.path("nvPicPr", "cNvPr")?.attr("descr").orEmpty(), frame)
        }
        if (body != null) {
            val scale = body.path("bodyPr", "normAutofit")?.intAttr("fontScale")?.div(100000.0) ?: 1.0
            val type = ph?.let { it.attr("type") ?: "body" }
            val lists = chain.mapNotNull { it.path("txBody", "lstStyle") } + listOfNotNull(
                master?.root?.path(
                    "txStyles",
                    when (type) { "title", "ctrTitle" -> "titleStyle"; "body", "subTitle", "obj" -> "bodyStyle"; else -> "otherStyle" },
                ),
                defaultText,
            )
            val fallback = e.path("style", "fontRef")?.let(::color)
            text(body, lists, scale, fallback, bodyAttr("wrap") == "none")
        }
        out.append("</div>")
    }

    private fun picture(blipFill: Element, sheet: Sheet, alt: String = "", frame: Frame? = null) {
        val target = blipFill.child("blip")?.relAttr("embed")?.let(sheet.rels::get)?.takeIf { !it.external }?.target ?: return
        val url = imageUrl(target)
        if (url == null) {
            out.append("<div class=missing>${esc(alt.ifEmpty { "Image can’t be shown" })}</div>")
            return
        }
        val crop = blipFill.child("srcRect")
        fun side(name: String) = ((crop?.intAttr(name) ?: 0) / 100000.0).coerceIn(0.0, .99)
        val w = (1 - side("l") - side("r")).coerceAtLeast(.01)
        val h = (1 - side("t") - side("b")).coerceAtLeast(.01)
        if (crop != null) out.append("<div style=\"position:absolute;inset:0;overflow:hidden\">")
        out.append("<img alt=\"${esc(alt)}\" src=\"${esc(url)}\" style=\"width:${num(100 / w)}%;height:${num(100 / h)}%;left:${num(-side("l") / w * 100)}%;top:${num(-side("t") / h * 100)}%")
        if (frame != null && (frame.flipH || frame.flipV)) out.append(";transform:scale(${if (frame.flipH) -1 else 1},${if (frame.flipV) -1 else 1})")
        out.append("\">")
        if (crop != null) out.append("</div>")
    }

    private fun connector(e: Element, t: Transform) {
        val f = e.path("spPr", "xfrm")?.let { frame(it, t) } ?: return
        val line = e.path("spPr", "ln")
        if (line?.child("noFill") != null) return
        val stroke = line?.child("solidFill")?.let(::color) ?: line?.child("gradFill")?.let(::stops)?.firstOrNull()?.second
            ?: e.path("style", "lnRef")?.takeIf { it.attr("idx") != "0" }?.let(::color) ?: return
        val lineWidth = (line?.intAttr("w") ?: 9525).toDouble()
        // A level line sits in the middle of its box, which is never less than a pixel high.
        val x = if (f.w <= 0) 50 to 50 else if (f.flipH) 100 to 0 else 0 to 100
        val y = if (f.h <= 0) 50 to 50 else if (f.flipV) 100 to 0 else 0 to 100
        fun draw(x1: Int, y1: Int, x2: Int, y2: Int, width: String) = out.append(
            "<line x1=$x1 y1=$y1 x2=$x2 y2=$y2 stroke=\"$stroke\"${if (x1 == x2 && y1 == y2) " stroke-linecap=round" else ""} vector-effect=\"non-scaling-stroke\" style=\"stroke-width:$width\"/>",
        )
        out.append("<div class=x style=\"${position(f)}\"><svg viewBox=\"0 0 100 100\" preserveAspectRatio=\"none\">")
        draw(x.first, y.first, x.second, y.second, "max(1px,${cq(lineWidth)})")
        // A line without length and with round ends is a dot.
        if (line?.child("headEnd")?.attr("type") == "oval") draw(x.first, y.first, x.first, y.first, cq(lineWidth * 3))
        if (line?.child("tailEnd")?.attr("type") == "oval") draw(x.second, y.second, x.second, y.second, cq(lineWidth * 3))
        out.append("</svg></div>")
    }

    /** View box and SVG path for a freeform shape, or null if it uses arcs or formulas. */
    private fun customPath(geometry: Element): Pair<String, String>? {
        val path = geometry.child("pathLst")?.children("path")?.singleOrNull() ?: return null
        val w = path.intAttr("w") ?: return null
        val h = path.intAttr("h") ?: return null
        val d = StringBuilder()
        for (step in path.children()) {
            val command = when (step.local) { "moveTo" -> "M"; "lnTo" -> "L"; "cubicBezTo" -> "C"; "quadBezTo" -> "Q"; "close" -> "Z"; else -> return null }
            d.append(command)
            for (pt in step.children("pt")) d.append(pt.intAttr("x") ?: return null).append(' ').append(pt.intAttr("y") ?: return null).append(' ')
        }
        return "0 0 ${maxOf(w, 1)} ${maxOf(h, 1)}" to d.toString()
    }

    private fun graphic(e: Element, sheet: Sheet, t: Transform) {
        val f = e.child("xfrm")?.let { frame(it, t) } ?: return
        val data = e.path("graphic", "graphicData")
        out.append("<div class=x style=\"${position(f)}\">")
        val table = data?.child("tbl")
        val fallback = data?.find("pic")
        when {
            table != null -> table(table)
            fallback != null -> fallback.child("blipFill")?.let { picture(it, sheet) }
            else -> out.append("<div class=missing>${if (data?.child("chart") != null) "Chart can’t be shown" else "Graphic can’t be shown"}</div>")
        }
        out.append("</div>")
    }

    private fun table(tbl: Element) {
        val columns = tbl.child("tblGrid")?.children("gridCol").orEmpty().map { it.attr("w")?.toDoubleOrNull() ?: 0.0 }
        val total = columns.sum().takeIf { it > 0 } ?: 1.0
        out.append("<table><colgroup>")
        columns.forEach { out.append("<col style=\"width:${num(it / total * 100)}%\">") }
        out.append("</colgroup>")
        for (tr in tbl.children("tr")) {
            out.append("<tr style=\"height:${cq(tr.attr("h")?.toDoubleOrNull() ?: 0.0)}\">")
            for (tc in tr.children("tc")) {
                if (tc.attr("hMerge") == "1" || tc.attr("vMerge") == "1") continue
                val p = tc.child("tcPr")
                out.append("<td")
                tc.intAttr("gridSpan")?.let { out.append(" colspan=$it") }
                tc.intAttr("rowSpan")?.let { out.append(" rowspan=$it") }
                out.append(" style=\"padding:${cq(45720.0)} ${cq(91440.0)};")
                p?.let(::fill)?.let { out.append("background:$it;") }
                if (p?.attr("anchor") == "ctr") out.append("vertical-align:middle")
                out.append("\">")
                tc.child("txBody")?.let { text(it, listOfNotNull(master?.root?.path("txStyles", "otherStyle"), defaultText), 1.0, null, false) }
                out.append("</td>")
            }
            out.append("</tr>")
        }
        out.append("</table>")
    }

    // Text

    private fun text(body: Element, lists: List<Element>, scale: Double, fallback: String?, nowrap: Boolean) {
        val counters = IntArray(9)
        for (p in body.children("p")) {
            val direct = p.child("pPr")
            val level = (direct?.intAttr("lvl") ?: 0).coerceIn(0, 8)
            val props = listOfNotNull(direct) + lists.mapNotNull { it.child("lvl${level + 1}pPr") }
            val runDefaults = props.mapNotNull { it.child("defRPr") }
            fun attr(name: String) = props.firstNotNullOfOrNull { it.attr(name) }
            fun size(own: Element?) = (listOfNotNull(own) + runDefaults).firstNotNullOfOrNull { it.intAttr("sz") } ?: 1800
            val runs = p.children().filter { it.local in setOf("r", "br", "fld") }
            val firstRun = runs.firstOrNull { it.local != "br" }?.child("rPr") ?: p.child("endParaRPr")
            val lineSize = size(firstRun) / 100.0 * scale

            out.append("<div class=p style=\"font-size:${cq(lineSize * 12700)};")
            when (attr("algn")) { "ctr" -> out.append("text-align:center;"); "r" -> out.append("text-align:right;"); "just" -> out.append("text-align:justify;") }
            if (nowrap) out.append("white-space:pre;")
            val spacing = props.firstNotNullOfOrNull { it.path("lnSpc", "spcPct") }?.intAttr("val")?.div(100000.0) ?: 1.0
            out.append("line-height:${num((spacing * 1.2).coerceIn(.6, 4.0))};")
            for ((name, side) in listOf("spcBef" to "top", "spcAft" to "bottom")) {
                val space = props.firstNotNullOfOrNull { it.child(name) } ?: continue
                val points = space.child("spcPts")?.intAttr("val")?.div(100.0) ?: ((space.child("spcPct")?.intAttr("val") ?: 0) / 100000.0 * lineSize)
                if (points > 0) out.append("margin-$side:${cq(points * scale * 12700)};")
            }
            val left = attr("marL")?.toDoubleOrNull() ?: 0.0
            val indent = attr("indent")?.toDoubleOrNull() ?: 0.0
            if (left > 0) out.append("padding-left:${cq(left)};")

            val bullet = props.firstNotNullOfOrNull { l -> l.children().firstOrNull { it.local in setOf("buNone", "buChar", "buAutoNum") } }
            for (i in level + 1 until counters.size) counters[i] = 0
            val mark = when {
                runs.isEmpty() -> null
                bullet?.local == "buChar" -> bullet.attr("char")?.map(DocxConverter::bullet)?.joinToString("")
                bullet?.local == "buAutoNum" -> {
                    counters[level] = if (counters[level] == 0) bullet.intAttr("startAt") ?: 1 else counters[level] + 1
                    autoNumber(counters[level], bullet.attr("type").orEmpty())
                }
                else -> null
            }
            if (bullet?.local != "buAutoNum") counters[level] = 0
            out.append(if (mark == null) "text-indent:${cq(indent)}\">" else "\">")
            if (mark != null) {
                val color = (listOfNotNull(firstRun) + runDefaults).firstNotNullOfOrNull { it.child("solidFill") }?.let(::color) ?: fallback
                out.append("<span style=\"display:inline-block;margin-left:${cq(minOf(indent, 0.0))};min-width:${cq(-minOf(indent, 0.0))};")
                if (indent >= 0) out.append("padding-right:.5em;")
                if (color != null) out.append("color:$color")
                out.append("\">${esc(mark)}</span>")
            }
            if (runs.isEmpty()) out.append("<br>")
            for (r in runs) {
                if (r.local == "br") { out.append("<br>"); continue }
                run(r, runDefaults, size(r.child("rPr")) / 100.0 * scale, fallback)
            }
            out.append("</div>")
        }
    }

    private fun run(r: Element, defaults: List<Element>, points: Double, fallback: String?) {
        val chain = listOfNotNull(r.child("rPr")) + defaults
        fun attr(name: String) = chain.firstNotNullOfOrNull { it.attr(name) }
        // A shape's own style colour beats the general text defaults, but not colour set on the run.
        val color = r.path("rPr", "solidFill")?.let(::color) ?: fallback ?: defaults.firstNotNullOfOrNull { it.child("solidFill") }?.let(::color)
        val shift = attr("baseline")?.toIntOrNull() ?: 0
        out.append("<span style=\"font-size:${cq(points * 12700 * if (shift != 0) .66 else 1.0)};")
        if (attr("b") in on) out.append("font-weight:bold;")
        if (attr("i") in on) out.append("font-style:italic;")
        val underline = attr("u").let { it != null && it != "none" }
        val strike = attr("strike").let { it != null && it != "noStrike" }
        if (underline || strike) out.append("text-decoration:${if (underline) "underline " else ""}${if (strike) "line-through" else ""};")
        if (attr("cap") == "all") out.append("text-transform:uppercase;")
        if (shift != 0) out.append("vertical-align:${if (shift > 0) "super" else "sub"};line-height:0;")
        if (color != null) out.append("color:$color")
        out.append("\">").append(esc(r.child("t")?.textContent.orEmpty())).append("</span>")
    }

    private fun autoNumber(value: Int, type: String): String {
        val text = DocxConverter.formatNumber(
            value,
            when {
                type.startsWith("alphaLc") -> "lowerLetter"
                type.startsWith("alphaUc") -> "upperLetter"
                type.startsWith("romanLc") -> "lowerRoman"
                type.startsWith("romanUc") -> "upperRoman"
                else -> "decimal"
            },
        )
        return when {
            type.endsWith("ParenBoth") -> "($text) "
            type.endsWith("ParenR") -> "$text) "
            type.endsWith("Plain") -> "$text "
            else -> "$text. "
        }
    }

    private companion object {
        val on = setOf("1", "true")
        val presetColors = mapOf(
            "black" to "000000", "white" to "FFFFFF", "red" to "FF0000", "green" to "008000", "blue" to "0000FF",
            "yellow" to "FFFF00", "gray" to "808080", "orange" to "FFA500",
        )
        val clips = mapOf(
            "triangle" to "50% 0,100% 100%,0 100%", "rtTriangle" to "0 0,100% 100%,0 100%",
            "diamond" to "50% 0,100% 50%,50% 100%,0 50%", "parallelogram" to "25% 0,100% 0,75% 100%,0 100%",
            "hexagon" to "25% 0,75% 0,100% 50%,75% 100%,25% 100%,0 50%", "homePlate" to "0 0,75% 0,100% 50%,75% 100%,0 100%",
            "chevron" to "0 0,75% 0,100% 50%,75% 100%,0 100%,25% 50%",
            "rightArrow" to "0 25%,65% 25%,65% 0,100% 50%,65% 100%,65% 75%,0 75%",
            "leftArrow" to "100% 25%,35% 25%,35% 0,0 50%,35% 100%,35% 75%,100% 75%",
            "downArrow" to "25% 0,75% 0,75% 65%,100% 65%,50% 100%,0 65%,25% 65%",
            "upArrow" to "25% 100%,75% 100%,75% 35%,100% 35%,50% 0,0 35%,25% 35%",
        )
    }
}
