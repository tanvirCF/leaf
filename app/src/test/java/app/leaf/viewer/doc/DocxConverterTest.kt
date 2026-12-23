package app.leaf.viewer.doc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocxConverterTest {
    private fun p(text: String, props: String = "", run: String = "") =
        "<w:p><w:pPr>$props</w:pPr><w:r><w:rPr>$run</w:rPr><w:t>$text</w:t></w:r></w:p>"

    private fun has(html: String, part: String) = assertTrue("Expected “$part” in: $html", part in html)

    @Test fun `styles inherit and can be switched off`() {
        val styles = "<w:styles $NS>" +
            "<w:style w:type='paragraph' w:styleId='A'><w:name w:val='Base'/><w:rPr><w:b/><w:color w:val='FF0000'/></w:rPr></w:style>" +
            "<w:style w:type='paragraph' w:styleId='B'><w:name w:val='heading 2'/><w:basedOn w:val='A'/><w:rPr><w:i/></w:rPr></w:style></w:styles>"
        val html = html(docx(p("One", "<w:pStyle w:val='B'/>") + p("Two", "<w:pStyle w:val='B'/>", "<w:b w:val='0'/>"), "word/styles.xml" to styles))
        has(html, "<h2")
        has(html, "font-weight:bold;font-style:italic;color:#FF0000;\">One")
        has(html, "<span style=\"font-style:italic;color:#FF0000;\">Two")
    }

    @Test fun `circular styles do not hang`() {
        val styles = "<w:styles $NS><w:style w:type='paragraph' w:styleId='A'><w:basedOn w:val='B'/></w:style>" +
            "<w:style w:type='paragraph' w:styleId='B'><w:basedOn w:val='A'/></w:style></w:styles>"
        has(html(docx(p("Hi", "<w:pStyle w:val='A'/>"), "word/styles.xml" to styles)), "Hi")
    }

    @Test fun `nested lists count and restart`() {
        fun lvl(i: Int, fmt: String, text: String) = "<w:lvl w:ilvl='$i'><w:start w:val='1'/><w:numFmt w:val='$fmt'/><w:lvlText w:val='$text'/></w:lvl>"
        val numbering = "<w:numbering $NS><w:abstractNum w:abstractNumId='7'>${lvl(0, "decimal", "%1.")}${lvl(1, "lowerLetter", "%1.%2)")}</w:abstractNum>" +
            "<w:abstractNum w:abstractNumId='8'>${lvl(0, "bullet", "\uF0B7")}</w:abstractNum>" +
            "<w:num w:numId='1'><w:abstractNumId w:val='7'/></w:num><w:num w:numId='2'><w:abstractNumId w:val='8'/></w:num></w:numbering>"
        fun item(t: String, level: Int, id: Int = 1) = p(t, "<w:numPr><w:ilvl w:val='$level'/><w:numId w:val='$id'/></w:numPr>")
        val body = item("a", 0) + item("b", 1) + item("c", 1) + item("d", 0) + item("e", 1) + item("f", 0, 2)
        assertEquals("1.a1.a)b1.b)c2.d2.a)e•f", text(html(docx(body, "word/numbering.xml" to numbering))))
    }

    @Test fun `tables keep merged cells`() {
        fun tc(t: String, props: String = "") = "<w:tc><w:tcPr>$props</w:tcPr>${p(t)}</w:tc>"
        val table = "<w:tbl><w:tblPr><w:tblBorders><w:top w:val='single'/></w:tblBorders></w:tblPr>" +
            "<w:tr>${tc("tall", "<w:vMerge w:val='restart'/>")}${tc("wide", "<w:gridSpan w:val='2'/>")}</w:tr>" +
            "<w:tr>${tc("hidden", "<w:vMerge/>")}${tc("x")}${tc("y")}</w:tr></w:tbl>"
        val html = html(docx(table))
        has(html, "class=grid")
        has(html, "<td rowspan=2>")
        has(html, "<td colspan=2>")
        assertFalse("hidden" in html)
    }

    @Test fun `borders set on cells count as table borders`() {
        fun table(border: String) = html(docx("<w:tbl><w:tr><w:tc><w:tcPr><w:tcBorders><w:top w:val='$border'/></w:tcBorders></w:tcPr>${p("x")}</w:tc></w:tr></w:tbl>"))
        has(table("single"), "class=grid")
        assertFalse("class=grid" in table("nil"))
    }

    @Test fun `links, images and notes resolve through relationships`() {
        val body = "<w:p><w:hyperlink r:id='l'><w:r><w:t>site</w:t></w:r></w:hyperlink><w:hyperlink r:id='bad'><w:r><w:t>evil</w:t></w:r></w:hyperlink>" +
            "<w:r><w:drawing><wp:extent cx='1270000'/><wp:docPr id='1' descr='A &quot;cat&quot;'/><a:blip r:embed='i'/></w:drawing></w:r>" +
            "<w:r><w:drawing><a:blip r:embed='e'/></w:drawing></w:r><w:r><w:footnoteReference w:id='4'/></w:r></w:p>"
        val html = html(docx(
            body,
            "word/_rels/document.xml.rels" to rels(
                Triple("l", "hyperlink", "https://example.com/?a=1&amp;b=2"), Triple("bad", "hyperlink", "javascript:alert(1)"),
                Triple("i", "image", "media/my pic.png"), Triple("e", "image", "media/x.emf"), Triple("f", "footnotes", "footnotes.xml"),
                external = setOf("l", "bad"),
            ),
            "word/footnotes.xml" to "<w:footnotes $NS><w:footnote w:id='4'>${p("The note")}</w:footnote></w:footnotes>",
        ))
        has(html, "<a href=\"https://example.com/?a=1&amp;b=2\">")
        assertFalse("javascript" in html)
        has(html, "src=\"${DOC_ORIGIN}word/media/my%20pic.png\" style=\"width:100pt\"")
        has(html, "alt=\"A &quot;cat&quot;\"")
        has(html, "Image can’t be shown")
        has(html, "The note")
    }

    @Test fun `field codes and deleted text stay hidden`() {
        val body = "<w:p><w:r><w:fldChar w:fldCharType='begin'/></w:r><w:r><w:instrText>PAGE</w:instrText><w:t>code</w:t></w:r>" +
            "<w:r><w:fldChar w:fldCharType='separate'/></w:r><w:r><w:t>7</w:t></w:r><w:r><w:fldChar w:fldCharType='end'/></w:r>" +
            "<w:del><w:r><w:delText>old</w:delText><w:t>old</w:t></w:r></w:del><w:ins><w:r><w:t> new</w:t></w:r></w:ins></w:p>"
        assertEquals("7 new", text(html(docx(body))))
    }

    @Test fun `text box appears once`() {
        val box = "<w:txbxContent>${p("boxed")}</w:txbxContent>"
        val body = "<w:p><w:r><mc:AlternateContent><mc:Choice><w:drawing>$box</w:drawing></mc:Choice><mc:Fallback><w:pict>$box</w:pict></mc:Fallback></mc:AlternateContent></w:r></w:p>"
        assertEquals("boxed", text(html(docx(body))))
    }

    @Test fun `text and colours can not inject markup`() {
        val html = html(docx(p("&lt;script&gt;x&lt;/script&gt;", "", "<w:color w:val='red;}\"&gt;&lt;b'/>")))
        has(html, "&lt;script&gt;")
        assertFalse("red;" in html)
    }

    @Test fun `number formats`() {
        fun f(n: Int, s: String) = DocxConverter.formatNumber(n, s)
        assertEquals(listOf("a", "z", "aa", "XIV", "iv", "07"), listOf(f(1, "lowerLetter"), f(26, "lowerLetter"), f(27, "lowerLetter"), f(14, "upperRoman"), f(4, "lowerRoman"), f(7, "decimalZero")))
    }
}
