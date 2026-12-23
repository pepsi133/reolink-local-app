package org.reolinklocal.bc

/** A received frame after decryption. */
internal class BcMessage(
    val command: Int,
    val number: Int,
    val flags: Int,
    val isMedia: Boolean,
    val payload: ByteArray,
) {
    val status: Int get() = flags and 0xffff

    fun xml(): XmlNode = XmlNode.parse(payload)

    fun requireOk(): BcMessage {
        if (status != STATUS_OK) throw BcStatusException(command, status)
        return this
    }

    companion object {
        /**
         * @param continuesMedia true after the first media message of a stream. The camera splits a large
         * frame into several messages. The later ones are plain. They have no extension, or on newer models an
         * extension without `binaryData`.
         */
        fun decode(frame: BcFrame, sessionCipher: BcCipher, continuesMedia: Boolean = false): BcMessage {
            if (continuesMedia && frame.extension.isEmpty() && frame.payload.isNotEmpty()) {
                return BcMessage(frame.command, frame.number, frame.flags, isMedia = true, frame.payload)
            }
            // The camera never uses AES for login replies, because the client can lack the key.
            val cipher = if (frame.command == Command.LOGIN) BcCipher.Xor else sessionCipher
            val extension = if (frame.extension.isEmpty()) null else {
                XmlNode.parse(decryptXml(frame.extension, cipher, frame.number))
            }
            val isMedia = extension != null && frame.payload.isNotEmpty() &&
                (continuesMedia || extension.int("binaryData") == 1)
            val payload = when {
                frame.payload.isEmpty() -> frame.payload
                isMedia -> decryptMedia(frame.payload, extension, cipher, frame.number)
                else -> decryptXml(frame.payload, cipher, frame.number)
            }
            return BcMessage(frame.command, frame.number, frame.flags, isMedia, payload)
        }

        private fun decryptXml(data: ByteArray, cipher: BcCipher, number: Int): ByteArray =
            if (isPlainXml(data)) data else cipher.decrypt(data, number)

        private fun isPlainXml(data: ByteArray): Boolean =
            data.size >= 5 && String(data, 0, 5, Charsets.US_ASCII) == "<?xml"

        /** Only a part of a media payload is encrypted. The extension gives its position and length. */
        private fun decryptMedia(data: ByteArray, extension: XmlNode, cipher: BcCipher, number: Int): ByteArray {
            val length = extension.int("encryptLen") ?: 0
            val start = extension.int("encryptPos") ?: 0
            if (length == 0) return data
            if (length < 0 || start < 0 || start > data.size) {
                throw BcProtocolException("Bad encrypted range $start+$length in ${data.size} bytes")
            }
            val end = minOf(data.size.toLong(), start.toLong() + length).toInt()
            val result = data.copyOf()
            cipher.decrypt(data.copyOfRange(start, end), number).copyInto(result, start)
            return result
        }
    }
}
