package org.reolinklocal.bc

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Moves the lens of a real camera by one zoom step, and puts zoom and focus back.
 *
 * It runs only if BC_LIVE_LENS is 1, with the variables of [LiveCameraTest]. The picture of the camera changes for
 * about 30 seconds.
 */
class LensCameraTest {
    @Test
    fun movesTheZoomByOneStepAndBack() {
        val host = System.getenv("BC_LIVE_HOST").orEmpty()
        val user = System.getenv("BC_LIVE_USER").orEmpty()
        val password = System.getenv("BC_LIVE_PASS").orEmpty()
        assumeTrue(System.getenv("BC_LIVE_LENS") == "1" && host.isNotEmpty() && user.isNotEmpty(), "no lens test asked")
        runBlocking {
            val client = BcClient.connect(host, BcCredentials(user, password, isShared = System.getenv("BC_LIVE_SHARED") == "1"))
            try {
                val before = client.lens()
                val zoom = checkNotNull(before.zoom) { "The camera reports no zoom" }
                val focus = checkNotNull(before.focus) { "The camera reports no focus" }
                println("before: zoom ${zoom.position} in ${zoom.min}..${zoom.max}, focus ${focus.position} in ${focus.min}..${focus.max}")
                val target = if (zoom.position > zoom.min) zoom.position - 1 else zoom.position + 1
                try {
                    client.moveZoom(target)
                    println("after the move to $target: ${settle(client)}")
                    assertEquals(target, client.lens().zoom?.position)
                } finally {
                    client.moveZoom(zoom.position)
                    println("after the move back: ${settle(client)}")
                    client.moveFocus(focus.position)
                    println("after the focus move: ${settle(client)}")
                }
                val after = client.lens()
                assertEquals(zoom.position, after.zoom?.position)
                assertEquals(focus.position, after.focus?.position)
            } finally {
                client.close()
            }
        }
    }

    /** Waits until the lens reports the same position two times. */
    private suspend fun settle(client: BcClient): String {
        var last = ""
        val seen = mutableListOf<String>()
        repeat(20) {
            delay(1_000)
            val now = client.lens().run { "zoom ${zoom?.position} focus ${focus?.position}" }
            if (now != seen.lastOrNull()) seen += now
            if (now == last && it >= 3) return seen.joinToString(" -> ")
            last = now
        }
        return seen.joinToString(" -> ") + " (not stable)"
    }
}
