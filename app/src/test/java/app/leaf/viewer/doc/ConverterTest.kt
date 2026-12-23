package app.leaf.viewer.doc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConverterTest {
    private fun sniff(head: String, name: String) = sniff(head.toByteArray(Charsets.ISO_8859_1), name, null)

    @Test fun `content decides the format`() {
        assertEquals(Format.Pdf, sniff("%PDF-1.7", "wrong.docx"))
        assertEquals(Format.Office, sniff("PK\u0003\u0004", "noextension"))
        assertEquals(Format.Markdown, sniff("# Hi", "README.MD"))
        assertEquals(Format.Csv, sniff("a,b", "x.csv"))
        assertEquals(Format.Text, sniff("hello", "x.log"))
        assertEquals(DocError.Legacy, errorOf { sniff("\u00D0\u00CF\u0011\u00E0", "old.doc") })
        assertEquals(DocError.Unsupported, errorOf { sniff("\u0000\u0001", "x.bin") })
        assertEquals(DocError.Damaged, errorOf { sniff("", "x.pdf") })
    }

    @Test fun `broken files give a clear error`() {
        assertEquals(DocError.Unsupported, errorOf { convertOffice(office("a.xml", "a.xml" to "<something/>")) })
        assertEquals(DocError.Damaged, errorOf { convertOffice(office("missing.xml").also { it.writeBytes("PK\u0003\u0004junk".toByteArray()) }) })
        val bomb = "<!DOCTYPE x [<!ENTITY a 'aaaa'>]><x>&a;</x>"
        assertEquals(DocError.Damaged, errorOf { convertOffice(office("a.xml", "a.xml" to bomb)) })
        assertEquals(DocError.TooLarge, errorOf { convertOffice(office("a.xml", "a.xml" to " ".repeat(49 * 1024 * 1024))) })
    }

    @Test fun `text encodings`() {
        assertEquals("héllo", decode("héllo".toByteArray()))
        assertEquals("h\u00E9llo", decode("h\u00E9llo".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("hé", decode("hé".toByteArray(Charsets.UTF_16)))
    }

    @Test fun `csv quoting and delimiters`() {
        assertEquals(listOf(listOf("a", "b, \"c\"\nd"), listOf("", "2")), parseCsv("a,\"b, \"\"c\"\"\nd\"\r\n,2\r\n"))
        assertEquals(listOf(listOf("Preis", "Ort"), listOf("1,5", "x")), parseCsv("Preis;Ort\n1,5;x"))
    }

    @Test fun `markdown blocks`() {
        fun md(s: String) = Markdown.blocks(s.trimIndent().lines())
        assertEquals("<h2>Hi <b>there</b></h2><p>one\ntwo</p>", md("## Hi **there**\none\ntwo"))
        assertEquals("<ul><li>a<ul><li>b</li></ul></li><li>☑ c</li></ul>", md("- a\n  - b\n- [x] c"))
        assertEquals("<ol start=3><li>x</li><li>y</li></ol>", md("3. x\n4. y"))
        assertEquals("<pre><code>**a** &lt;b&gt;</code></pre>", md("```kt\n**a** <b>\n```"))
        assertEquals("<blockquote><p>q</p></blockquote><hr>", md("> q\n\n---"))
        assertTrue("<th>a</th><th>b</th></tr><tr><td>1</td>" in md("| a | b |\n|---|:-:|\n| 1 | 2 |"))
    }

    @Test fun `markdown inline is escaped and links are filtered`() {
        assertEquals("<code>a_b_c</code> snake_case_name &lt;i&gt;", Markdown.inline("`a_b_c` snake_case_name <i>"))
        assertEquals("<a href=\"https://x.y/a_b_c\">t</a>", Markdown.inline("[t](https://x.y/a_b_c)"))
        assertFalse("javascript" in Markdown.inline("[t](javascript:alert(1))"))
    }

    @Test fun `package paths`() {
        assertEquals("ppt/media/a.png", OoxmlPackage.resolve("ppt/slides", "../media/a.png"))
        assertEquals("xl/a.xml", OoxmlPackage.resolve("ppt", "/xl/a.xml"))
        assertEquals("a.xml", OoxmlPackage.resolve("", "../../a.xml"))
    }

    @Test fun `pdf layout`() {
        val layout = PdfLayout(floatArrayOf(2f, 1f, 1f), 100f, 10f)
        assertEquals(420f, layout.height, 0f)
        assertEquals(listOf(0, 0, 1, 2), listOf(0f, 205f, 210f, 9999f).map(layout::pageAt))
        assertEquals(0..1, layout.visible(150f, 250f))
        assertEquals(20f, layout.clamp(999f, 420f, 400f), 0f)
        assertEquals(-40f, layout.clamp(5f, 420f, 500f), 0f)
    }
}
