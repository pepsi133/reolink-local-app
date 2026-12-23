package org.reolinklocal.bc

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun hex(text: String): ByteArray =
    ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

/** Builds synthetic media records. */
internal object MediaBytes {
    fun info(width: Int = 640, height: Int = 360, fps: Int = 15): ByteArray =
        ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
            .put("1002".toByteArray()).putInt(32).putInt(width).putInt(height)
            .put(1).put(fps.toByte())
            .put(byteArrayOf(126, 12, 22, 11, 32, 41)).put(byteArrayOf(126, 12, 22, 11, 34, 44))
            .array()

    fun video(key: Boolean, micros: Long, data: ByteArray, codec: String = "H264", utc: Int = 1_700_000_000): ByteArray {
        val extra = if (key) 8 else 0
        val buffer = ByteBuffer.allocate(24 + extra + padded(data.size)).order(ByteOrder.LITTLE_ENDIAN)
            .put(if (key) "00dc".toByteArray() else "01dc".toByteArray()).put(codec.toByteArray())
            .putInt(data.size).putInt(extra).putLong(micros)
        if (key) buffer.putInt(utc).putInt(0)
        return buffer.put(data).array()
    }

    fun audio(data: ByteArray, tag: String = "05wb"): ByteArray =
        ByteBuffer.allocate(8 + padded(data.size)).order(ByteOrder.LITTLE_ENDIAN)
            .put(tag.toByteArray()).putShort(data.size.toShort()).putShort(data.size.toShort())
            .put(data).array()

    private fun padded(size: Int) = (size + 7) / 8 * 8
}
