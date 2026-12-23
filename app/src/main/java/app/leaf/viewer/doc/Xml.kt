package app.leaf.viewer.doc

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.SAXParserFactory

// Elements are matched by local name only, so files that use unusual namespace prefixes still work.

/** Office files never contain a DTD; refusing one rules out entity-expansion attacks. */
private fun rejectDoctype(bytes: ByteArray) {
    val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1).replace("\u0000", "")
    if (head.contains("<!DOCTYPE", ignoreCase = true)) throw DocException(DocError.Damaged)
}

internal fun parseXml(bytes: ByteArray): Element {
    rejectDoctype(bytes)
    val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
    return factory.newDocumentBuilder().parse(InputSource(ByteArrayInputStream(bytes))).documentElement
}

internal fun parseSax(bytes: ByteArray, handler: DefaultHandler) {
    rejectDoctype(bytes)
    val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
    factory.newSAXParser().parse(ByteArrayInputStream(bytes), handler)
}

internal val Element.local: String get() = localName ?: tagName.substringAfter(':')

internal fun Element.children(): List<Element> {
    val out = ArrayList<Element>()
    var node: Node? = firstChild
    while (node != null) {
        if (node is Element) out += node
        node = node.nextSibling
    }
    return out
}

internal fun Element.children(name: String): List<Element> = children().filter { it.local == name }

internal fun Element.child(name: String): Element? {
    var node: Node? = firstChild
    while (node != null) {
        if (node is Element && node.local == name) return node
        node = node.nextSibling
    }
    return null
}

/** Follows a chain of child names. */
internal fun Element.path(vararg names: String): Element? {
    var current: Element = this
    for (name in names) current = current.child(name) ?: return null
    return current
}

/** First descendant with this name, in document order. */
internal fun Element.find(name: String): Element? {
    for (child in children()) {
        if (child.local == name) return child
        child.find(name)?.let { return it }
    }
    return null
}

private fun isRelationship(uri: String?) = uri != null && uri.endsWith("/relationships")

internal fun Element.attr(name: String): String? = attribute(name, relationship = false)

/** Attributes such as `r:id` and `r:embed`, which can sit next to a plain `id`. */
internal fun Element.relAttr(name: String): String? = attribute(name, relationship = true)

private fun Element.attribute(name: String, relationship: Boolean): String? {
    val map = attributes
    for (i in 0 until map.length) {
        val a = map.item(i)
        val local = a.localName ?: a.nodeName.substringAfter(':')
        if (local == name && isRelationship(a.namespaceURI) == relationship) return a.nodeValue
    }
    return null
}

internal fun Element.intAttr(name: String): Int? = attr(name)?.toDoubleOrNull()?.toInt()

/** `<w:b/>` means on; `<w:b w:val="0"/>` means off. */
internal fun Element.toggle(name: String): Boolean? =
    child(name)?.let { it.attr("val") !in setOf("0", "false", "off", "none") }

internal fun Attributes.local(name: String): String? {
    for (i in 0 until length) {
        val local = getLocalName(i).ifEmpty { getQName(i).substringAfter(':') }
        if (local == name && !isRelationship(getURI(i))) return getValue(i)
    }
    return null
}
