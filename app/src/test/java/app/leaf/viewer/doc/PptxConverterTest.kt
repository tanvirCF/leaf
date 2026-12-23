package app.leaf.viewer.doc

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PptxConverterTest {
    private fun sp(ph: String, props: String, text: String) =
        "<p:sp><p:nvSpPr><p:nvPr>$ph</p:nvPr></p:nvSpPr><p:spPr>$props</p:spPr><p:txBody><a:bodyPr/><a:p><a:r><a:t>$text</a:t></a:r></a:p></p:txBody></p:sp>"
    private fun xfrm(x: Int, y: Int, w: Int, h: Int) = "<a:xfrm><a:off x='$x' y='$y'/><a:ext cx='$w' cy='$h'/></a:xfrm>"
    private fun tree(tag: String, shapes: String, extra: String = "") = "<p:$tag $NS><p:cSld><p:spTree>$shapes</p:spTree></p:cSld>$extra</p:$tag>"

    @Test fun `placeholders take position, size and colour from layout and master`() {
        val title = "<p:ph type='title'/>"
        val group = "<p:grpSp><p:grpSpPr><a:xfrm><a:off x='500' y='0'/><a:ext cx='100' cy='100'/><a:chOff x='0' y='0'/><a:chExt cx='200' cy='200'/></a:xfrm></p:grpSpPr>${sp("", xfrm(100, 100, 100, 100), "grouped")}</p:grpSp>"
        val file = office(
            "ppt/presentation.xml",
            "ppt/presentation.xml" to "<p:presentation $NS><p:sldIdLst><p:sldId id='256' r:id='s'/></p:sldIdLst><p:sldSz cx='1000' cy='500'/></p:presentation>",
            "ppt/_rels/presentation.xml.rels" to rels(Triple("s", "slide", "slides/slide1.xml")),
            "ppt/slides/slide1.xml" to tree("sld", sp(title, "", "Hello") + group),
            "ppt/slides/_rels/slide1.xml.rels" to rels(Triple("l", "slideLayout", "../slideLayouts/l.xml")),
            "ppt/slideLayouts/l.xml" to tree("sldLayout", sp(title, "", "Click to edit")),
            "ppt/slideLayouts/_rels/l.xml.rels" to rels(Triple("m", "slideMaster", "../slideMasters/m.xml")),
            "ppt/slideMasters/m.xml" to tree(
                "sldMaster", sp(title, xfrm(100, 50, 800, 100), "Prompt") + sp("", xfrm(0, 0, 10, 10), "Logo"),
                "<p:clrMap bg1='lt1' tx1='dk1' bg2='lt2' tx2='dk2'/><p:txStyles><p:titleStyle><a:lvl1pPr algn='ctr'><a:defRPr sz='4400' b='1'><a:solidFill><a:schemeClr val='tx2'><a:lumMod val='50000'/></a:schemeClr></a:solidFill></a:defRPr></a:lvl1pPr></p:titleStyle></p:txStyles>",
            ),
            "ppt/slideMasters/_rels/m.xml.rels" to rels(Triple("t", "theme", "../theme/theme1.xml")),
            "ppt/theme/theme1.xml" to "<a:theme $NS><a:themeElements><a:clrScheme><a:dk1><a:srgbClr val='111111'/></a:dk1><a:lt1><a:srgbClr val='FFFFFF'/></a:lt1><a:dk2><a:srgbClr val='808080'/></a:dk2></a:clrScheme></a:themeElements></a:theme>",
        )
        val html = html(file)
        fun has(part: String) = assertTrue("Expected “$part” in: $html", part in html)
        has("left:10%;top:10%;width:80%;height:20%;")
        has("text-align:center;")
        has("font-weight:bold;color:rgb(64,64,64)\">Hello")
        has("left:55%;top:10%;width:5%;height:10%;")
        has("Logo")
        assertFalse("Prompt" in html || "Click to edit" in html)
    }

    @Test fun `a shape that is a line is drawn as one`() {
        val shape = "<p:sp><p:spPr>${xfrm(100, 100, 500, 0)}<a:prstGeom prst='line'/><a:ln w='10'><a:solidFill><a:srgbClr val='7F59AE'/></a:solidFill><a:headEnd type='oval'/></a:ln></p:spPr></p:sp>"
        val html = html(
            office(
                "ppt/presentation.xml",
                "ppt/presentation.xml" to "<p:presentation $NS><p:sldIdLst><p:sldId id='256' r:id='s'/></p:sldIdLst><p:sldSz cx='1000' cy='500'/></p:presentation>",
                "ppt/_rels/presentation.xml.rels" to rels(Triple("s", "slide", "slides/slide1.xml")),
                "ppt/slides/slide1.xml" to tree("sld", shape),
            ),
        )
        assertTrue(html, "<line x1=0 y1=50 x2=100 y2=50 stroke=\"rgb(127,89,174)\"" in html)
        assertTrue(html, "<line x1=0 y1=50 x2=0 y2=50 stroke=\"rgb(127,89,174)\" stroke-linecap=round" in html)
        assertFalse(html, "box-shadow" in html)
    }
}
