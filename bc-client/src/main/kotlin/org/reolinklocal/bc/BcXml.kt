package org.reolinklocal.bc

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.time.DateTimeException
import java.time.LocalDateTime
import javax.xml.parsers.DocumentBuilderFactory

/** Read-only XML element. Name lookups ignore the case, because the firmware is not consistent. */
internal class XmlNode(val name: String, val text: String, val children: List<XmlNode>) {
    fun child(name: String): XmlNode? = children.firstOrNull { it.name.equals(name, ignoreCase = true) }
    fun children(name: String): List<XmlNode> = children.filter { it.name.equals(name, ignoreCase = true) }
    fun string(name: String): String? = child(name)?.text?.takeIf { it.isNotEmpty() }
    fun int(name: String): Int? = string(name)?.toIntOrNull()
    fun long(name: String): Long? = string(name)?.toLongOrNull()

    /** First descendant with this name, or this element itself. */
    fun find(name: String): XmlNode? {
        if (this.name.equals(name, ignoreCase = true)) return this
        return children.firstNotNullOfOrNull { it.find(name) }
    }

    fun time(name: String): LocalDateTime? {
        val node = child(name) ?: return null
        return try {
            LocalDateTime.of(
                node.int("year") ?: return null,
                node.int("month") ?: return null,
                node.int("day") ?: return null,
                node.int("hour") ?: 0,
                node.int("minute") ?: 0,
                node.int("second") ?: 0,
            )
        } catch (_: DateTimeException) {
            null
        }
    }

    companion object {
        fun parse(bytes: ByteArray): XmlNode {
            val text = String(bytes, Charsets.UTF_8).trim { it == '\u0000' || it.isWhitespace() }
            // Android does not support the "disallow-doctype-decl" feature, so refuse a DTD here.
            if (text.contains("<!DOCTYPE", ignoreCase = true) || text.contains("<!ENTITY", ignoreCase = true)) {
                throw BcProtocolException("The camera sent XML with a DTD")
            }
            try {
                val builder = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                builder.setErrorHandler(null)
                return convert(builder.parse(InputSource(StringReader(text))).documentElement)
            } catch (e: org.xml.sax.SAXException) {
                // The parser message can quote the content, so do not repeat it.
                throw BcProtocolException("The camera sent XML that is not valid (${bytes.size} bytes)", e)
            }
        }

        private fun convert(element: Element): XmlNode {
            val children = mutableListOf<XmlNode>()
            val text = StringBuilder()
            var node: Node? = element.firstChild
            while (node != null) {
                when (node.nodeType) {
                    Node.ELEMENT_NODE -> children += convert(node as Element)
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> text.append(node.nodeValue)
                }
                node = node.nextSibling
            }
            return XmlNode(element.tagName, text.toString().trim(), children)
        }
    }
}

/**
 * Replaces the text of one element and keeps every other character of [xml], also the attributes that [XmlNode] drops.
 *
 * [path] has the names of nested elements, each one directly inside the one before it. The first name can be at any
 * depth. The first match counts. [value] goes into the document as it is, so it must not need an XML escape.
 * The result is null if the path does not exist, or if its last element has no plain text between two tags.
 */
internal fun replaceXmlText(xml: String, path: List<String>, value: String): String? {
    val open = mutableListOf<String>()
    var start = xml.indexOf('<')
    while (start >= 0) {
        val end = markupEnd(xml, start) ?: return null
        when {
            // Comments, CDATA and the prolog open no element.
            xml.startsWith("<!", start) || xml.startsWith("<?", start) -> Unit
            xml.startsWith("</", start) -> open.removeLastOrNull()
            xml.startsWith("/>", end - 2) -> Unit
            else -> {
                open += xml.substring(start + 1, end - 1).takeWhile { !it.isWhitespace() }
                val inner = open.takeLast(path.size)
                if (inner.size == path.size && inner.indices.all { inner[it].equals(path[it], ignoreCase = true) }) {
                    val textEnd = xml.indexOf('<', end)
                    if (textEnd < 0 || !xml.startsWith("</", textEnd)) return null
                    return xml.substring(0, end) + value + xml.substring(textEnd)
                }
            }
        }
        start = xml.indexOf('<', end)
    }
    return null
}

/** The index after the tag, comment, CDATA or prolog that starts at [start], or null if it has no end. */
private fun markupEnd(xml: String, start: Int): Int? {
    fun after(mark: String, from: Int): Int? = xml.indexOf(mark, from).takeIf { it >= 0 }?.plus(mark.length)
    if (xml.startsWith("<!--", start)) return after("-->", start + 4)
    if (xml.startsWith("<![CDATA[", start)) return after("]]>", start + 9)
    if (xml.startsWith("<?", start)) return after("?>", start + 2)
    // An attribute value can contain the end mark.
    var quote: Char? = null
    for (i in start + 1 until xml.length) {
        val c = xml[i]
        when {
            quote != null -> if (c == quote) quote = null
            c == '"' || c == '\'' -> quote = c
            c == '>' -> return i + 1
        }
    }
    return null
}

/** Writes the XML that the camera expects. */
internal class XmlWriter {
    private val out = StringBuilder()

    fun node(name: String, version: String? = null, content: XmlWriter.() -> Unit) {
        out.append('<').append(name)
        if (version != null) out.append(" version=\"").append(version).append('"')
        out.append(">\n")
        content()
        out.append("</").append(name).append(">\n")
    }

    fun leaf(name: String, value: Any) {
        out.append('<').append(name).append('>')
        for (c in value.toString()) {
            when (c) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                else -> out.append(c)
            }
        }
        out.append("</").append(name).append(">\n")
    }

    fun time(name: String, value: LocalDateTime) {
        node(name) {
            leaf("year", value.year)
            leaf("month", value.monthValue)
            leaf("day", value.dayOfMonth)
            leaf("hour", value.hour)
            leaf("minute", value.minute)
            leaf("second", value.second)
        }
    }

    companion object {
        private const val PROLOG = "<?xml version=\"1.0\" encoding=\"UTF-8\" ?>\n"

        /** A message body: `<body><[name] version="1.1">...`. */
        fun body(name: String, content: XmlWriter.() -> Unit): ByteArray =
            document { node("body") { node(name, "1.1", content) } }

        fun document(content: XmlWriter.() -> Unit): ByteArray =
            (PROLOG + XmlWriter().apply(content).out).toByteArray(Charsets.UTF_8)
    }
}
