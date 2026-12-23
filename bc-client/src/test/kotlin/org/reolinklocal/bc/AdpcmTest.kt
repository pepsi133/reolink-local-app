package org.reolinklocal.bc

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdpcmTest {
    @Test
    fun silenceIsARecordOfZeros() {
        val record = AdpcmCoder().record(ShortArray(1024))
        assertEquals(528, record.size)
        assertEquals("01wb", String(record, 0, 4, Charsets.US_ASCII))
        val header = ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(listOf(520, 520), listOf(header.getShort(4).toInt(), header.getShort(6).toInt()))
        assertContentEquals(byteArrayOf(0, 1, 2, 0), record.copyOfRange(8, 12))
        assertTrue(record.drop(12).all { it == 0.toByte() })
    }

    @Test
    fun aToneSurvivesTheCoderAndEachRecordStartsWithTheStateOfTheCoder() {
        val tone = ShortArray(4096) { (8000 * sin(2 * PI * 440 * it / 16000)).toInt().toShort() }
        val coder = AdpcmCoder()
        val records = tone.toList().chunked(1024).map { coder.record(it.toShortArray()) }
        val decoded = AdpcmCoder.decode(records.flatMap { it.drop(16) }.toByteArray())
        // The coder needs some samples to find the right step size.
        val error = (200 until tone.size).maxOf { abs(decoded[it] - tone[it]) }
        assertTrue(error < 1200, "largest error $error")
        // The state in the second record is the last decoded value of the first record.
        val state = ByteBuffer.wrap(records[1]).order(ByteOrder.LITTLE_ENDIAN).getShort(12)
        assertEquals(decoded[1023], state)
    }
}
