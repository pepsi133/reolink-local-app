package org.reolinklocal.bc

import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Command numbers. Source: docs/protocol/bc-message-catalog.md. */
internal object Command {
    const val LOGIN = 1
    const val LOGOUT = 2
    const val LIVE_START = 3
    const val LIVE_STOP = 4
    const val PLAY_START = 5
    const val PLAY_STOP = 7
    const val TALK_ABILITY = 10
    const val TALK_CLOSE = 11
    const val FILE_DETAILS = 13
    const val FILE_SEARCH_OPEN = 14
    const val FILE_SEARCH_NEXT = 15
    const val FILE_SEARCH_CLOSE = 16
    const val PTZ_MOVE = 18
    const val PTZ_PRESET = 19
    const val PICTURE_SET = 25
    const val PICTURE_GET = 26
    const val ALARM_STATE = 33
    const val KEEPALIVE = 93
    const val STORAGE = 102
    const val CLOCK_GET = 104
    const val CLOCK_SET = 105
    const val PLAY_SEEK = 123
    const val RECORDING_DAYS = 142
    const val DOWNLOAD_START = 143
    const val DOWNLOAD_STOP = 144
    const val PTZ_PRESETS = 190
    const val ALARM_WATCH = 192
    const val ABILITIES = 199
    const val TALK_OPEN = 201
    const val TALK_SOUND = 202
    const val LED_GET = 208
    const val LED_SET = 209
    const val SPOTLIGHT_SWITCH = 288
    const val SPOTLIGHT_STATE = 289
    const val LIGHT_STATE = 291
    const val LENS_STATE = 294
    const val LENS_MOVE = 295
    const val COVER = 298

    /** The camera sends these by itself, after [ALARM_WATCH]. */
    val PUSHES = setOf(ALARM_STATE, LIGHT_STATE)
}

internal const val STATUS_OK = 200
internal const val STATUS_END = 300

/**
 * One frame as it is on the wire. [extension] and [payload] are still encrypted.
 *
 * [flags] holds header bytes 16 to 19. They are status and class in most frames, but a seek
 * sequence number in recorded media (command 5).
 */
internal class BcFrame(
    val command: Int,
    val number: Int,
    val flags: Int,
    val extension: ByteArray,
    val payload: ByteArray,
) {
    val status: Int get() = flags and 0xffff

    fun encode(): ByteArray {
        val headerSize = headerSize(command, flags)
        val bodySize = extension.size + payload.size
        val buffer = ByteBuffer.allocate(headerSize + bodySize).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(MAGIC).putInt(command).putInt(bodySize).putInt(number).putInt(flags)
        if (headerSize == LONG_HEADER) buffer.putInt(extension.size)
        return buffer.put(extension).put(payload).array()
    }

    companion object {
        const val MAGIC = 0x0abcdef0
        const val MAGIC_REVERSED = 0x0fedcba0

        /** Class 0x6514 with status 0xdc12: "I support every encryption mode up to full AES". */
        const val FLAGS_HANDSHAKE_REQUEST = 0x6514dc12
        const val FLAGS_REQUEST = 0x64140000
        const val CLASS_HANDSHAKE_REPLY = 0x6614

        private const val CLASS_HANDSHAKE_REQUEST = 0x6514
        private const val SHORT_HEADER = 20
        private const val LONG_HEADER = 24
        private const val MAX_BODY = 16 * 1024 * 1024
        private val EMPTY = ByteArray(0)

        fun handshake(number: Int): BcFrame =
            BcFrame(Command.LOGIN, number, FLAGS_HANDSHAKE_REQUEST, EMPTY, EMPTY)

        /** Only login frames can have the short header. The class field is not reliable for command 5. */
        private fun headerSize(command: Int, flags: Int): Int {
            val messageClass = flags ushr 16
            val short = command == Command.LOGIN &&
                (messageClass == CLASS_HANDSHAKE_REQUEST || messageClass == CLASS_HANDSHAKE_REPLY)
            return if (short) SHORT_HEADER else LONG_HEADER
        }

        /** Reads the next frame, or returns null if the stream ends between two frames. */
        fun read(input: InputStream): BcFrame? {
            val head = ByteArray(SHORT_HEADER)
            val first = input.read()
            if (first < 0) return null
            head[0] = first.toByte()
            input.readExactly(head, 1)
            val header = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
            val magic = header.getInt()
            if (magic != MAGIC && magic != MAGIC_REVERSED) {
                throw BcProtocolException("Bad frame magic 0x${Integer.toHexString(magic)}")
            }
            val command = header.getInt()
            val bodySize = header.getInt()
            val number = header.getInt()
            val flags = header.getInt()
            if (bodySize !in 0..MAX_BODY) throw BcProtocolException("Bad body size $bodySize in command $command")

            var extensionSize = 0
            if (headerSize(command, flags) == LONG_HEADER) {
                val rest = ByteArray(LONG_HEADER - SHORT_HEADER)
                input.readExactly(rest)
                extensionSize = ByteBuffer.wrap(rest).order(ByteOrder.LITTLE_ENDIAN).getInt()
                if (extensionSize !in 0..bodySize) {
                    throw BcProtocolException("Bad extension size $extensionSize in command $command")
                }
            }
            val extension = ByteArray(extensionSize).also { input.readExactly(it) }
            val payload = ByteArray(bodySize - extensionSize).also { input.readExactly(it) }
            return BcFrame(command, number, flags, extension, payload)
        }

        private fun InputStream.readExactly(target: ByteArray, start: Int = 0) {
            var offset = start
            while (offset < target.size) {
                val count = read(target, offset, target.size - offset)
                if (count < 0) throw EOFException("The stream ended inside a frame")
                offset += count
            }
        }
    }
}
