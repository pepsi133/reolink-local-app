package org.reolinklocal.bc

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Talks to a real camera. It only reads: no settings, no lens movement, no sound.
 *
 * It runs only if BC_LIVE_HOST, BC_LIVE_USER and BC_LIVE_PASS are set. If BC_LIVE_OUT is set, the
 * test writes the raw video and audio of each stream to that directory.
 */
class LiveCameraTest {
    private val out = System.getenv("BC_LIVE_OUT")?.takeIf { it.isNotEmpty() }?.let(::File)

    private class Summary {
        var info: MediaRecord.StreamInfo? = null
        var codec: VideoCodec? = null
        var keyFrames = 0
        val badKeyFrames = mutableListOf<Int>()
        var frames = 0
        var audio = 0
        var bytes = 0L
        var firstMicros: Long? = null
        var lastMicros = 0L
        var mp4Headers = 0
        var mp4Video = 0L
        var mp4Audio = 0L
        val width get() = info?.width ?: 0
        val videoSeconds get() = (lastMicros - (firstMicros ?: lastMicros)) / 1e6

        override fun toString() =
            "${info?.width}x${info?.height} $codec, $frames frames ($keyFrames key), $audio audio, $bytes bytes, " +
                "%.1f s of video".format(videoSeconds)
    }

    private fun Summary.add(name: String, record: MediaRecord) {
        when (record) {
            is MediaRecord.StreamInfo -> {
                if (info == null) out?.let { File(it, "$name.video").delete(); File(it, "$name.aac").delete() }
                info = record
            }
            is MediaRecord.Video -> {
                codec = record.codec
                frames++
                if (record.isKeyFrame) {
                    keyFrames++
                    val expected = if (record.codec == VideoCodec.H265) 0x40 else 0x67
                    if (record.data.size < 5 || record.data[4].toInt() != expected) badKeyFrames += keyFrames
                }
                if (firstMicros == null) firstMicros = record.timestampMicros
                lastMicros = record.timestampMicros
                bytes += record.data.size
                out?.let { File(it, "$name.video").appendBytes(record.data) }
            }
            is MediaRecord.Aac -> {
                audio++
                out?.let { File(it, "$name.aac").appendBytes(record.data) }
            }
            is MediaRecord.Adpcm -> audio++
        }
    }

    /** Each key frame must start with the parameter sets of the reported codec. */
    private fun Summary.checkCodec(name: String) = assertEquals(emptyList(), badKeyFrames, "$name: wrong codec")

    private suspend fun watch(name: String, seconds: Int, flow: Flow<MediaRecord>): Summary {
        val summary = Summary()
        val started = System.nanoTime()
        val ended = withTimeoutOrNull(seconds * 1000L) { flow.collect { summary.add(name, it) } } != null
        summary.checkCodec(name)
        println("$name: $summary, ${(System.nanoTime() - started) / 1_000_000} ms, normal end: $ended")
        assertNotNull(summary.info, "$name sent no stream info")
        assertTrue(summary.keyFrames > 0, "$name sent no key frame")
        return summary
    }

    private suspend fun BcClient.save(name: String, start: LocalDateTime, seconds: Long, quality: StreamQuality): Summary {
        val summary = Summary()
        val mp4 = Mp4SampleBuilder()
        fun addMp4(events: List<Mp4Event>) = events.forEach { event ->
            when (event) {
                is Mp4Event.Header -> summary.mp4Headers++
                is Mp4Event.Video -> {
                    assertTrue(summary.mp4Video == 0L || event.timeMicros > summary.mp4Video, "$name: video time")
                    summary.mp4Video = event.timeMicros
                }
                is Mp4Event.Audio -> {
                    assertTrue(summary.mp4Audio == 0L || event.timeMicros > summary.mp4Audio, "$name: audio time")
                    summary.mp4Audio = event.timeMicros
                }
            }
        }
        val began = System.nanoTime()
        var expected = 0L
        download(start, start.plusSeconds(seconds), quality).collect { event ->
            when (event) {
                is DownloadEvent.Started -> expected = event.sizeBytes
                is DownloadEvent.Media -> {
                    summary.add(name, event.record)
                    addMp4(mp4.add(event.record))
                }
            }
        }
        summary.checkCodec(name)
        println("$name: $summary, announced $expected bytes, ${(System.nanoTime() - began) / 1_000_000} ms")
        assertTrue(summary.keyFrames > 0)
        addMp4(mp4.finish())
        println("$name as MP4: video ${summary.mp4Video / 1000} ms, audio ${summary.mp4Audio / 1000} ms")
        assertEquals(1, summary.mp4Headers, "$name: MP4 headers")
        assertTrue(kotlin.math.abs(summary.mp4Video - summary.mp4Audio) < 600_000, "$name: audio and video differ")
        return summary
    }

    @Test
    fun readsEverythingFromARealCamera() {
        val host = System.getenv("BC_LIVE_HOST").orEmpty()
        val user = System.getenv("BC_LIVE_USER").orEmpty()
        val password = System.getenv("BC_LIVE_PASS").orEmpty()
        assumeTrue(host.isNotEmpty() && user.isNotEmpty() && password.isNotEmpty(), "no camera configured")
        out?.mkdirs()
        runBlocking {
            val client = BcClient.connect(host, BcCredentials(user, password, isShared = System.getenv("BC_LIVE_SHARED") == "1"))
            try {
                println("login: type ${client.deviceInfo.type}, storage ${client.deviceInfo.hasStorage}")
                val lens = try {
                    client.lens().run { listOfNotNull(zoom?.let { "zoom" to it }, focus?.let { "focus" to it }) }
                        .joinToString { (name, range) -> "$name ${range.position} in ${range.min}..${range.max}" }
                } catch (e: BcStatusException) {
                    "status ${e.status}"
                }
                println("lens (ptzMode ${client.deviceInfo.ptzMode}): $lens")
                println("alarms now: ${kotlinx.coroutines.withTimeoutOrNull(3_000) { client.alarms().first() } ?: "no state message"}")
                println("spotlight: ${client.spotlight()?.let { "yes, on for ${it.secondsOn} s" } ?: "none"}")
                for (quality in StreamQuality.entries) watch("live-$quality", 5, client.live(quality))

                val days = client.recordingDays(YearMonth.now())
                println("days with recordings this month: ${days.size}")
                val day = days.last { it < java.time.LocalDate.now() }
                val sub = client.recordings(day, StreamQuality.SUB)
                val main = client.recordings(day, StreamQuality.MAIN)
                println("recordings of the last full day: ${sub.size} sub, ${main.size} main")
                // A camera can have one file more in one of the qualities, and the two files of one event do not
                // start at the same second.
                fun mainOf(file: Recording) = main.minBy { Duration.between(file.start, it.start).abs() }
                val offsets = sub.map { Duration.between(it.start, mainOf(it).start).abs().seconds }
                println("largest start difference between sub and main: ${offsets.max()} s")
                assertTrue(offsets.count { it > 10 } <= 1)

                val short = sub.minBy { Duration.between(it.start, it.end) }
                println("shortest recording: ${Duration.between(short.start, short.end).seconds} s")
                val whole = watch("play-to-end", 90, client.play(short))
                val half = Duration.between(short.start, short.end).dividedBy(2)
                val seek = watch("play-from-half", 90, client.play(short, short.start.plus(half)))
                assertTrue(seek.videoSeconds < whole.videoSeconds, "the seek had no effect")

                val shortMain = mainOf(short)
                val mainPlay = watch("play-MAIN", 90, client.play(shortMain))
                assertTrue(mainPlay.width > whole.width, "main playback sent the sub stream")

                val long = sub.maxBy { Duration.between(it.start, it.end) }
                val length = Duration.between(long.start, long.end).seconds
                println("longest recording: $length s")
                client.save("download-SUB-long", long.start, minOf(length, 300), StreamQuality.SUB)
                val saved = client.save("download-MAIN-10s", mainOf(long).start, 10, StreamQuality.MAIN)
                assertTrue(saved.width > whole.width, "main download sent the sub stream")

                // A range over two recordings and the gap between them.
                val pair = sub.zipWithNext()
                    .filter { (a, b) -> Duration.between(a.end, b.start).seconds in 20..600 }
                    .minByOrNull { (a, b) -> Duration.between(a.start, b.end) }
                if (pair == null) {
                    println("range over a gap: the day has no two recordings with a short gap")
                } else {
                    val (first, second) = pair
                    val range = Duration.between(first.start, second.end).seconds
                    val recorded = range - Duration.between(first.end, second.start).seconds
                    println("range over a gap: $range s, of which $recorded s are recorded")
                    val gap = client.save("download-SUB-gap", first.start, range, StreamQuality.SUB)
                    assertTrue(gap.mp4Video / 1e6 < recorded + 5, "the gap is still in the MP4 times")
                }
                println("storage: " + client.storage().joinToString { "${it.freeMegabytes} of ${it.totalMegabytes} MB free, ready ${it.isFormatted && it.isMounted}" })
                println("clock: ${client.clock().run { Duration.between(readAt, time).seconds }} s ahead of this computer")
                val cover = client.cover(short.start, StreamQuality.SUB).toList()
                println("cover: ${cover.filterIsInstance<MediaRecord.Video>().firstOrNull()?.data?.size ?: 0} bytes")
                val fast = watch("play-16x", 30, client.play(short, speed = 16))
                assertTrue(fast.videoSeconds > 0, "the fast playback sent no video")
                assertTrue(client.isOpen)
            } finally {
                client.close()
            }
        }
    }
}
