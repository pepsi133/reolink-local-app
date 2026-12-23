package org.reolinklocal.bc

import java.io.EOFException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class BcFrameTest {
    private fun roundTrip(frame: BcFrame) = BcFrame.read(frame.encode().inputStream())!!

    @Test
    fun handshakeHasTheShortHeader() {
        assertContentEquals(hex("f0debc0a01000000000000000000000012dc1465"), BcFrame.handshake(0).encode())
        assertEquals(BcFrame.FLAGS_HANDSHAKE_REQUEST, roundTrip(BcFrame.handshake(0)).flags)
    }

    @Test
    fun requestHasTheLongHeaderWithTheExtensionSize() {
        val frame = BcFrame(142, 0x28, BcFrame.FLAGS_REQUEST, byteArrayOf(1, 2, 3), byteArrayOf(9, 8))
        assertContentEquals(hex("f0debc0a8e000000050000002800000000001464030000000102030908"), frame.encode())
        val read = roundTrip(frame)
        assertEquals(142, read.command)
        assertEquals(0x28, read.number)
        assertContentEquals(byteArrayOf(1, 2, 3), read.extension)
        assertContentEquals(byteArrayOf(9, 8), read.payload)
    }

    @Test
    fun seekSequenceThatLooksLikeAShortHeaderClassDoesNotBreakPlayback() {
        // Bytes 18 and 19 of recorded media are a part of the sequence number.
        val frame = BcFrame(5, 1, 0x6614_0001, byteArrayOf(7), byteArrayOf(1, 2, 3, 4))
        val read = roundTrip(frame)
        assertEquals(0x6614_0001, read.flags)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), read.payload)
    }

    @Test
    fun readsFramesThatFollowEachOtherAndThenTheEnd() {
        val input = (BcFrame.handshake(1).encode() + BcFrame.handshake(2).encode()).inputStream()
        assertEquals(1, BcFrame.read(input)!!.number)
        assertEquals(2, BcFrame.read(input)!!.number)
        assertNull(BcFrame.read(input))
    }

    @Test
    fun refusesBrokenHeaders() {
        fun read(text: String) = BcFrame.read(hex(text).inputStream())
        assertFailsWith<BcProtocolException>("magic") { read("00debc0a8e0000000000000028000000000014640000000000") }
        assertFailsWith<BcProtocolException>("huge body") { read("f0debc0a8e000000ffffff7f28000000000014640000000000") }
        assertFailsWith<BcProtocolException>("negative body") { read("f0debc0a8e000000ffffffff28000000000014640000000000") }
        assertFailsWith<BcProtocolException>("extension > body") {
            read("f0debc0a8e00000002000000280000000000146403000000000000")
        }
        assertFailsWith<EOFException>("cut body") { read("f0debc0a8e000000050000002800000000001464000000000102") }
    }
}
