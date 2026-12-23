package org.reolinklocal.bc

import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Decodes a real capture. The capture is private, so this test runs only on a machine that has it:
 * BC_CAPTURE_DIR holds `*.cam.bin` files (camera to app, one TCP stream each), BC_CAPTURE_PASS the password.
 */
class CaptureReplayTest {
    @Test
    fun everyFrameOfTheCaptureDecodes() {
        val directory = System.getenv("BC_CAPTURE_DIR").orEmpty()
        val password = System.getenv("BC_CAPTURE_PASS").orEmpty()
        assumeTrue(directory.isNotEmpty() && password.isNotEmpty(), "no private capture")
        val files = File(directory).listFiles { file -> file.name.endsWith(".cam.bin") }.orEmpty()
        assertTrue(files.isNotEmpty())
        for (file in files) {
            var cipher: BcCipher = BcCipher.Xor
            val demuxers = mutableMapOf<Pair<Int, Int>, MediaDemuxer>()
            val counts = sortedMapOf<String, Int>()
            val streams = mutableSetOf<Pair<Int, Int>>()
            var frames = 0
            file.inputStream().buffered().use { input ->
                while (true) {
                    val frame = BcFrame.read(input) ?: break
                    frames++
                    val stream = frame.command to frame.number
                    val message = BcMessage.decode(frame, cipher, continuesMedia = stream in streams)
                    if (message.isMedia) streams += stream
                    if (message.isMedia && message.command in listOf(3, 5, 143, 298)) {
                        demuxers.getOrPut(stream) { MediaDemuxer() }.feed(message.payload)
                            .forEach { counts.merge("${message.command} ${describe(it)}", 1, Int::plus) }
                    } else if (!message.isMedia && message.payload.isNotEmpty()) {
                        val nonce = message.xml().find("Encryption")?.string("nonce")
                        if (nonce != null) cipher = BcCipher.Aes(BcHash.aesKey(nonce, password))
                    }
                }
            }
            println("${file.name}: $frames frames, $counts")
            for ((stream, demuxer) in demuxers) assertEquals(0, demuxer.skippedBytes, "skipped bytes in $stream")
        }
    }

    private fun describe(record: MediaRecord) = when (record) {
        is MediaRecord.StreamInfo -> "info"
        is MediaRecord.Video -> "${record.codec} ${if (record.isKeyFrame) "I" else "P"}"
        is MediaRecord.Aac -> "aac"
        is MediaRecord.Adpcm -> "adpcm"
    }
}
