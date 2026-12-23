package org.reolinklocal.bc

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class BcXmlTest {
    @Test
    fun writesTheFormatOfTheOfficialApp() {
        val xml = String(XmlWriter.body("Preview") {
            leaf("channelId", 0)
            leaf("streamType", "subStream")
        })
        assertEquals(
            """
            <?xml version="1.0" encoding="UTF-8" ?>
            <body>
            <Preview version="1.1">
            <channelId>0</channelId>
            <streamType>subStream</streamType>
            </Preview>
            </body>

            """.trimIndent(),
            xml,
        )
    }

    @Test
    fun escapedTextAndTimesSurviveARoundTrip() {
        val time = LocalDateTime.of(2026, 2, 3, 4, 5, 6)
        val node = XmlNode.parse(XmlWriter.body("Test") {
            leaf("text", "a<b>&c ż")
            time("startTime", time)
        }).find("Test")!!
        assertEquals("a<b>&c ż", node.string("text"))
        assertEquals(time, node.time("startTime"))
    }

    @Test
    fun ignoresTheCaseOfNamesAndTrailingZeros() {
        val node = XmlNode.parse("<Extension><EncryptLen>1024</EncryptLen></Extension>\n\u0000".toByteArray())
        assertEquals(1024, node.int("encryptLen"))
        assertNull(node.int("binaryData"))
    }

    @Test
    fun badTimeIsNull() {
        val node = XmlNode.parse(
            "<a><t><year>2026</year><month>13</month><day>1</day></t></a>".toByteArray(),
        )
        assertNull(node.time("t"))
    }

    @Test
    fun refusesBrokenXmlAndDtd() {
        assertFailsWith<BcProtocolException> { XmlNode.parse("<a><b></a>".toByteArray()) }
        assertFailsWith<BcProtocolException> { XmlNode.parse(ByteArray(0)) }
        assertFailsWith<BcProtocolException> {
            XmlNode.parse("<!DOCTYPE a [<!ENTITY x SYSTEM \"file:///etc/hostname\">]><a>&x;</a>".toByteArray())
        }
    }
}
