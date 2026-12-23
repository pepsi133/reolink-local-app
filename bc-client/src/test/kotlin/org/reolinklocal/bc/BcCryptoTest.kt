package org.reolinklocal.bc

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** The expected values come from an independent Python implementation with invented secrets. */
class BcCryptoTest {
    private val nonce = "13BCECE33DA453DB-synthetic"
    private val password = "Zażółć-test_1!"

    @Test
    fun loginHashHas31UppercaseDigits() {
        assertEquals("21232F297A57A5A743894A0E4A801FC", BcHash.login("admin", ""))
        assertEquals("37B2639668F37AB47D61F8C00A0269B", BcHash.login("viewer", nonce))
        assertEquals("6C6D3B5316A81AFB668AFB494BB4086", BcHash.login(password, nonce))
    }

    @Test
    fun aesKeyAndCipherMatchTheReference() {
        val key = BcHash.aesKey(nonce, password)
        assertEquals("411E42EF5C82C0C7", String(key))
        val plain = "<body><LinkType version=\"1.1\"/></body>".toByteArray()
        val expected = hex("c775ee7d62217a33f8134aa2e22d5deecaa6e4d03c3a91bc72a310ed9e6470b941a911b46799")
        val cipher = BcCipher.Aes(key)
        assertContentEquals(expected, cipher.encrypt(plain, 7))
        assertContentEquals(plain, cipher.decrypt(expected, 7))
        assertContentEquals(expected, cipher.encrypt(plain, 8), "every unit must start from the IV again")
    }

    @Test
    fun xorUsesTheLowByteOfTheMessageNumber() {
        val plain = "<?xml version=\"1.0\"".toByteArray()
        assertContentEquals(hex("2312442636490e9a6d5e552434545ace311d1e"), BcCipher.Xor.encrypt(plain, 0))
        val at201 = hex("d8cafafecc9140b39686ebfcce8c14e7cac5a0")
        assertContentEquals(at201, BcCipher.Xor.encrypt(plain, 201))
        assertContentEquals(at201, BcCipher.Xor.encrypt(plain, 201 + 256))
        assertContentEquals(plain, BcCipher.Xor.decrypt(at201, 201))
    }
}
