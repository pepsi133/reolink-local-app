package org.reolinklocal.bc

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Encryption of one session. Each call handles one unit: an extension, an XML body or a media prefix. */
internal sealed interface BcCipher {
    fun encrypt(data: ByteArray, number: Int): ByteArray
    fun decrypt(data: ByteArray, number: Int): ByteArray

    data object Plain : BcCipher {
        override fun encrypt(data: ByteArray, number: Int): ByteArray = data
        override fun decrypt(data: ByteArray, number: Int): ByteArray = data
    }

    /** Fixed-key obfuscation. It hides nothing from an attacker, but every login starts with it. */
    data object Xor : BcCipher {
        private val KEY = intArrayOf(0x1f, 0x2d, 0x3c, 0x4b, 0x5a, 0x69, 0x78, 0xff)

        override fun encrypt(data: ByteArray, number: Int): ByteArray {
            val offset = number and 0xff
            return ByteArray(data.size) { i ->
                (data[i].toInt() xor KEY[(offset + i) % KEY.size] xor offset).toByte()
            }
        }

        override fun decrypt(data: ByteArray, number: Int): ByteArray = encrypt(data, number)
    }

    /** AES-128-CFB128. The cipher starts again from the fixed IV for every unit. */
    class Aes(key: ByteArray) : BcCipher {
        private val key = SecretKeySpec(key, "AES")

        override fun encrypt(data: ByteArray, number: Int): ByteArray = run(Cipher.ENCRYPT_MODE, data)
        override fun decrypt(data: ByteArray, number: Int): ByteArray = run(Cipher.DECRYPT_MODE, data)

        private fun run(mode: Int, data: ByteArray): ByteArray {
            if (data.isEmpty()) return data
            val cipher = Cipher.getInstance("AES/CFB/NoPadding")
            cipher.init(mode, key, IV)
            return cipher.doFinal(data)
        }

        private companion object {
            val IV = IvParameterSpec("0123456789abcdef".toByteArray(Charsets.US_ASCII))
        }
    }
}

internal object BcHash {
    private const val HEX = "0123456789ABCDEF"

    fun md5Hex(text: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (byte in digest) {
                append(HEX[(byte.toInt() ushr 4) and 0xf])
                append(HEX[byte.toInt() and 0xf])
            }
        }
    }

    /** User name or password as the login message carries it. The protocol drops the last digit. */
    fun login(value: String, nonce: String): String = md5Hex(value + nonce).take(31)

    fun aesKey(nonce: String, password: String): ByteArray =
        md5Hex("$nonce-$password").take(16).toByteArray(Charsets.US_ASCII)
}
