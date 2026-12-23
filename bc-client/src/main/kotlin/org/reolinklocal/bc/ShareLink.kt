package org.reolinklocal.bc

import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The content of a `reolink://shareV2` link, which the official app shows as a QR code. */
public class ShareLink private constructor(
    /** Pass it to [BcClient.redeem]. */
    public val authCode: String,
    public val deviceName: String,
) {
    override fun toString(): String = "ShareLink(***)"

    public companion object {
        private const val PREFIX = "reolink://shareV2"
        private val FIELD = Regex("\"(authCode|deviceName)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

        /** Decrypts [link] with the authorization key that its creator selected. Null if one of them is wrong. */
        public fun open(link: String, authorizationKey: String): ShareLink? {
            val text = link.trim()
            if (!text.startsWith(PREFIX)) return null
            val key = hex("SHA-256", authorizationKey).take(16)
            val iv = hex("MD5", authorizationKey).take(16)
            val plain = try {
                Cipher.getInstance("AES/CBC/NoPadding").run {
                    init(Cipher.DECRYPT_MODE, SecretKeySpec(key.toByteArray(), "AES"), IvParameterSpec(iv.toByteArray()))
                    doFinal(Base64.getDecoder().decode(text.removePrefix(PREFIX).filterNot { it.isWhitespace() }))
                }
            } catch (_: GeneralSecurityException) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            }
            // The first byte is the length of the JSON text. The rest is padding.
            val length = plain.firstOrNull()?.toInt()?.and(0xff) ?: return null
            if (length >= plain.size) return null
            val json = String(plain, 1, length, Charsets.UTF_8)
            if (!json.startsWith("{")) return null
            val fields = FIELD.findAll(json).associate { it.groupValues[1] to it.groupValues[2] }
            val code = fields["authCode"]?.takeIf { it.isNotEmpty() } ?: return null
            return ShareLink(code, fields["deviceName"].orEmpty().replace(Regex("\\\\(.)"), "$1"))
        }

        private fun hex(algorithm: String, text: String): String =
            MessageDigest.getInstance(algorithm).digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
