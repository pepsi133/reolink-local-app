package org.reolinklocal.bc

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The link comes from an independent Python implementation with invented values. */
class ShareLinkTest {
    private val link = "reolink://shareV2 " +
        "cDHBDeiUXvxVp/WXRYONF65qwh9y7shTPiYCZAebFOKmnf22rpD48OxrtUUzQ79otFPdO3Vy3hMX" +
        "y74QFg6/Rsl1C5knDDXeHmbuR2ncAEX7OCAHov76R2Qz17IvVxsS"

    @Test
    fun opensALinkWithItsKey() {
        val content = ShareLink.open(" $link\n", "Test-Key_1")
        assertEquals("123456789", content?.authCode)
        assertEquals("Yard \"A\"", content?.deviceName)
    }

    @Test
    fun rejectsAWrongKeyOrLink() {
        assertNull(ShareLink.open(link, "Test-Key_2"))
        assertNull(ShareLink.open("reolink://shareV2 abc", "Test-Key_1"))
        assertNull(ShareLink.open("reolink://shareV2", "Test-Key_1"))
        assertNull(ShareLink.open("https://example.com", "Test-Key_1"))
    }
}
