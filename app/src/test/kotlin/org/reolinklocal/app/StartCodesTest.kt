package org.reolinklocal.app

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertSame

class StartCodesTest {
    private fun bytes(hex: String) = hex.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun makesShortStartCodesLonger() {
        assertContentEquals(
            bytes("00000001 40ff 00000001 2680 00000001 02"),
            withLongStartCodes(bytes("00000001 40ff 000001 2680 000001 02")),
        )
        assertContentEquals(bytes("00000001 26"), withLongStartCodes(bytes("000001 26")))
    }

    @Test
    fun keepsAFrameThatIsCorrect() {
        val frame = bytes("00000001 40 000003 01 80 00000001 2600 01")
        assertSame(frame, withLongStartCodes(frame))
    }
}
