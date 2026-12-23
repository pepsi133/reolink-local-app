package org.reolinklocal.bc

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BcMessageTest {
    private val cipher = BcCipher.Aes("0123456789ABCDEF".toByteArray())
    private val media = ByteArray(200) { it.toByte() }

    private fun mediaFrame(fields: String, payload: ByteArray): BcFrame {
        val extension = "<?xml version=\"1.0\"?><Extension><binaryData>1</binaryData>$fields</Extension>"
        return BcFrame(3, 5, 200, cipher.encrypt(extension.toByteArray(), 5), payload)
    }

    @Test
    fun decryptsOnlyTheGivenPrefixOfMedia() {
        val wire = cipher.encrypt(media.copyOf(32), 5) + media.copyOfRange(32, 200)
        val message = BcMessage.decode(mediaFrame("<EncryptLen>32</EncryptLen>", wire), cipher)
        assertTrue(message.isMedia)
        assertContentEquals(media, message.payload)
    }

    @Test
    fun decryptsARangeInTheMiddle() {
        val wire = media.copyOf(10) + cipher.encrypt(media.copyOfRange(10, 40), 5) + media.copyOfRange(40, 200)
        val fields = "<encryptPos>10</encryptPos><encryptLen>30</encryptLen>"
        assertContentEquals(media, BcMessage.decode(mediaFrame(fields, wire), cipher).payload)
    }

    @Test
    fun mediaWithoutAnEncryptedPartIsPlain() {
        assertContentEquals(media, BcMessage.decode(mediaFrame("", media), cipher).payload)
    }

    @Test
    fun anEncryptedLengthLargerThanThePayloadCoversAllOfIt() {
        val wire = cipher.encrypt(media, 5)
        assertContentEquals(media, BcMessage.decode(mediaFrame("<encryptLen>1024</encryptLen>", wire), cipher).payload)
        assertFailsWith<BcProtocolException> {
            BcMessage.decode(mediaFrame("<encryptPos>201</encryptPos><encryptLen>1</encryptLen>", wire), cipher)
        }
    }

    @Test
    fun loginRepliesUseXorEvenWithAnAesSession() {
        val xml = "<?xml version=\"1.0\"?><body><a>1</a></body>".toByteArray()
        val frame = BcFrame(1, 0, 200, ByteArray(0), BcCipher.Xor.encrypt(xml, 0))
        assertEquals(1, BcMessage.decode(frame, cipher).xml().int("a"))
    }
}
