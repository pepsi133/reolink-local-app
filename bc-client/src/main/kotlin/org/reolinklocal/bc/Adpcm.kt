package org.reolinklocal.bc

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * IMA ADPCM, the sound format that a camera accepts for talk: 4 bits for each 16-bit sample.
 *
 * The coder keeps its state from one record to the next, and each record starts with that state. This is the public
 * IMA algorithm with its standard tables. In a byte, the first sample is in the high half.
 */
internal class AdpcmCoder {
    private var predictor = 0
    private var index = 0

    /**
     * One talk record for [samples]: the mark `01wb`, the size two times, four bytes about the block, the state
     * of the coder before the first sample, and the sound data.
     */
    fun record(samples: ShortArray): ByteArray {
        require(samples.size % 2 == 0) { "A record needs an even number of samples" }
        val data = samples.size / 2
        val buffer = ByteBuffer.allocate(RECORD_HEADER + STATE_SIZE + data).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(MARK).putShort((STATE_SIZE + data).toShort()).putShort((STATE_SIZE + data).toShort())
        // These four bytes were 00 01 02 00 in every record of a capture of the official client (1024 samples).
        buffer.putShort((data / 2).toShort()).putShort(2)
        buffer.putShort(predictor.toShort()).put(index.toByte()).put(0)
        for (i in samples.indices step 2) {
            buffer.put(((encode(samples[i].toInt()) shl 4) or encode(samples[i + 1].toInt())).toByte())
        }
        return buffer.array()
    }

    private fun encode(sample: Int): Int {
        val step = STEPS[index]
        var difference = sample - predictor
        var code = 0
        if (difference < 0) {
            code = 8
            difference = -difference
        }
        if (difference >= step) {
            code = code or 4
            difference -= step
        }
        if (difference >= step shr 1) {
            code = code or 2
            difference -= step shr 1
        }
        if (difference >= step shr 2) code = code or 1
        predictor = next(predictor, step, code)
        index = (index + INDEX_CHANGES[code and 7]).coerceIn(0, STEPS.lastIndex)
        return code
    }

    companion object {
        const val RECORD_HEADER = 8
        const val STATE_SIZE = 8
        private val MARK = "01wb".toByteArray(Charsets.US_ASCII)
        private val INDEX_CHANGES = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)
        private val STEPS = intArrayOf(
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97,
            107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
            876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428,
            4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350,
            22385, 24623, 27086, 29794, 32767,
        )

        /** The value that a decoder gets for [code]. The coder must follow the decoder, so both use this. */
        private fun next(predictor: Int, step: Int, code: Int): Int {
            var difference = step shr 3
            if (code and 4 != 0) difference += step
            if (code and 2 != 0) difference += step shr 1
            if (code and 1 != 0) difference += step shr 2
            val value = if (code and 8 != 0) predictor - difference else predictor + difference
            return value.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
        }

        /** Decodes the sound data of records that follow each other, from the state 0. Only the tests need this. */
        fun decode(data: ByteArray): ShortArray {
            var predictor = 0
            var index = 0
            val out = ShortArray(data.size * 2)
            data.forEachIndexed { position, byte ->
                for (half in 0..1) {
                    val code = if (half == 0) (byte.toInt() shr 4) and 15 else byte.toInt() and 15
                    predictor = next(predictor, STEPS[index], code)
                    index = (index + INDEX_CHANGES[code and 7]).coerceIn(0, STEPS.lastIndex)
                    out[position * 2 + half] = predictor.toShort()
                }
            }
            return out
        }
    }
}
