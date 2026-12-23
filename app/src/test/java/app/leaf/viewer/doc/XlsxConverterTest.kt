package app.leaf.viewer.doc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XlsxConverterTest {
    private fun f(value: Double, code: String) = CellFormat.format(value, code)

    @Test fun `numbers follow their format`() {
        assertEquals("0.3", f(0.1 + 0.2, "General"))
        assertEquals("1234567", f(1234567.0, "General"))
        assertEquals("1,234.50", f(1234.5, "#,##0.00"))
        assertEquals("12.5%", f(0.125, "0.0%"))
        assertEquals("-$1,200.00", f(-1200.0, "\"$\"#,##0.00"))
        assertEquals("(1,200)", f(-1200.0, "#,##0;(#,##0)"))
        assertEquals("€5.00", f(5.0, "[\$€-407]#,##0.00"))
        assertEquals("5 kg", f(5.0, "0\" kg\""))
        assertEquals("007", f(7.0, "000"))
        assertEquals("1.23E04", f(12345.0, "0.00E+00"))
        assertEquals("$1,234.00", f(1234.0, "_(\"$\"* #,##0.00_)")) // Padding is dropped.
    }

    @Test fun `dates and times`() {
        assertEquals("12/23/2026", f(46379.0, "m/d/yyyy"))
        assertEquals("2026-12-23", f(46379.0, "yyyy\\-mm\\-dd"))
        assertEquals("23-Dec-26", f(46379.0, "d-mmm-yy"))
        assertEquals("1:30 PM", f(0.5625, "h:mm AM/PM"))
        assertEquals("13:30:15", f(0.5625 + 15 / 86400.0, "hh:mm:ss"))
        assertEquals("30:00", f(1.25, "[h]:mm"))
        assertEquals("1/1/1900", f(1.0, "m/d/yyyy"))
    }

    @Test fun `cell references`() {
        assertEquals(0 to 0, XlsxConverter.parseRef("A1"))
        assertEquals(9 to 27, XlsxConverter.parseRef("AB10"))
        assertEquals("AB", columnName(27))
    }

    @Test fun `workbook with shared strings, merges and a hidden sheet`() {
        val sheet = "<worksheet><sheetData><row r='1'><c r='A1' t='s'><v>1</v></c></row>" +
            "<row r='3'><c r='B3' s='1'><v>0.5</v></c><c r='C3' t='b'><v>1</v></c><c t='inlineStr'><is><t>a&lt;b</t></is></c></row></sheetData>" +
            "<mergeCells><mergeCell ref='A1:C1'/></mergeCells></worksheet>"
        val file = office(
            "xl/workbook.xml",
            "xl/workbook.xml" to "<workbook $NS><sheets><sheet name='Main' sheetId='1' r:id='a'/><sheet name='Secret' state='hidden' sheetId='2' r:id='b'/><sheet name='Blank' sheetId='3' r:id='b'/></sheets></workbook>",
            "xl/_rels/workbook.xml.rels" to rels(Triple("a", "worksheet", "worksheets/s1.xml"), Triple("b", "worksheet", "/xl/worksheets/s2.xml"), Triple("s", "sharedStrings", "strings.xml"), Triple("t", "styles", "styles.xml")),
            "xl/worksheets/s1.xml" to sheet, "xl/worksheets/s2.xml" to "<worksheet><sheetData/></worksheet>",
            "xl/strings.xml" to "<sst><si><t>zero</t></si><si><r><t>Ti</t></r><r><t>tle</t></r><rPh><t>x</t></rPh></si></sst>",
            "xl/styles.xml" to "<styleSheet><fonts><font/><font><b/></font></fonts><cellXfs><xf/><xf numFmtId='9' fontId='1'/></cellXfs></styleSheet>",
        )
        convertOffice(file).document.use { doc -> assertEquals(listOf("Main", "Blank"), doc.pages.map { it.title }) }
        val html = html(file)
        assertTrue(html, "<td colspan=3>Title</td>" in html)
        assertTrue(html, "<td class=\"n b\">50%</td><td>TRUE</td><td>a&lt;b</td>" in html)
        assertTrue(html, "<th>2</th>" in html)
        assertTrue("empty" in html(file, 1))
    }
}
