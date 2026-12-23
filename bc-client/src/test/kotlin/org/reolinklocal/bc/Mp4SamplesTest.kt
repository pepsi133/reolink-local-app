package org.reolinklocal.bc

import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Mp4SamplesTest {
    private val sps = hex("0000000167640033ac")
    private val pps = hex("0000000168ee3cb0")
    private val slice = hex("0000000165") + ByteArray(50) { 9 }
    private val info = MediaRecord.StreamInfo(640, 360, 10, null, null)

    private fun key(micros: Long, data: ByteArray = sps + pps + slice, codec: VideoCodec = VideoCodec.H264) =
        MediaRecord.Video(codec, true, micros, null, data)

    private fun delta(micros: Long) = MediaRecord.Video(VideoCodec.H264, false, micros, null, hex("000000014101"))

    /** AAC-LC, 16 kHz, mono: 64 ms for each frame. */
    private fun aac(fill: Int = 5): MediaRecord.Aac {
        val length = 7 + 20
        val header = byteArrayOf(-1, 0xf1.toByte(), 0x60, (0x40 or (length ushr 11)).toByte(), (length ushr 3).toByte(),
            ((length and 7 shl 5) or 0x1f).toByte(), 0xfc.toByte())
        return MediaRecord.Aac(header + ByteArray(20) { fill.toByte() })
    }

    private fun run(vararg records: MediaRecord): List<Mp4Event> =
        runBlocking { records.asList().asFlow().toMp4Samples().toList() }

    private fun List<Mp4Event>.videoTimes() = filterIsInstance<Mp4Event.Video>().map { it.timeMicros }
    private fun List<Mp4Event>.audioTimes() = filterIsInstance<Mp4Event.Audio>().map { it.timeMicros }

    @Test
    fun theHeaderComesFirstAndHasTheFormats() {
        val events = run(info, key(5_000_000), delta(5_100_000), aac(), delta(5_200_000), aac(7))
        val header = assertIs<Mp4Event.Header>(events.first())
        assertEquals(1, events.count { it is Mp4Event.Header })
        assertEquals(listOf(640, 360), listOf(header.video.width, header.video.height))
        assertEquals(VideoCodec.H264, header.video.codec)
        assertContentEquals(sps, header.video.parameterSets[0])
        assertContentEquals(pps, header.video.parameterSets[1])
        val audio = header.audio!!
        assertEquals(listOf(16_000, 1), listOf(audio.sampleRate, audio.channels))
        assertContentEquals(hex("1408"), audio.specificConfig)
        assertEquals(listOf(0L, 100_000, 200_000), events.videoTimes())
        assertEquals(listOf(100_000L, 164_000), events.audioTimes())
        assertContentEquals(ByteArray(20) { 7 }, events.filterIsInstance<Mp4Event.Audio>().last().data)
    }

    @Test
    fun h265HasThreeParameterSets() {
        val vps = hex("0000000140010c01ff")
        val sps5 = hex("00000001420101016000")
        val pps5 = hex("000000014401c172")
        val data = vps + sps5.copyOf(sps5.size) + pps5 + hex("000000012601") + ByteArray(40) { 3 }
        val header = assertIs<Mp4Event.Header>(run(info, key(1, data, VideoCodec.H265)).first())
        assertEquals(VideoCodec.H265, header.video.codec)
        assertEquals(3, header.video.parameterSets.size)
        assertContentEquals(vps, header.video.parameterSets[0])
        assertContentEquals(pps5, header.video.parameterSets[2])
        assertNull(header.audio)
    }

    @Test
    fun recordsBeforeTheFirstKeyFrameAreDropped() {
        val events = run(info, aac(), delta(900_000), key(1_000_000), aac())
        assertEquals(listOf(0L), events.videoTimes())
        assertEquals(listOf(0L), events.audioTimes())
    }

    @Test
    fun aGapIsCutOutAndTheAudioFollows() {
        val events = run(
            info, key(0), aac(), delta(100_000), aac(),
            // 34 s without a recording. The frame without its key frame is not usable.
            delta(34_000_000), aac(), key(34_100_000), aac(), delta(34_200_000),
        )
        assertEquals(listOf(0L, 100_000, 200_000, 300_000), events.videoTimes())
        assertEquals(listOf(0L, 64_000, 200_000), events.audioTimes())
    }

    @Test
    fun aRestartOfTheCameraClockIsAGapToo() {
        val events = run(info, key(9_000_000), delta(9_100_000), key(50_000), delta(150_000))
        assertEquals(listOf(0L, 100_000, 200_000, 300_000), events.videoTimes())
    }

    @Test
    fun lostAudioMovesTheAudioToTheVideoTime() {
        val video = (1L..20).map { delta(it * 100_000) }.toTypedArray()
        val events = run(info, key(0), aac(), *video, aac(), aac())
        assertEquals(listOf(0L, 2_000_000, 2_064_000), events.audioTimes())
    }

    @Test
    fun aStreamWithoutAudioGetsAHeaderAfterOneSecondOrAtTheEnd() {
        val short = run(info, key(0), delta(100_000))
        assertNull(assertIs<Mp4Event.Header>(short.first()).audio)
        assertEquals(2, short.videoTimes().size)
        // Audio that starts later has no track.
        val late = run(info, key(0), delta(1_000_000), aac())
        assertNull(assertIs<Mp4Event.Header>(late.first()).audio)
        assertEquals(emptyList(), late.audioTimes())
        assertEquals(emptyList(), run(info))
    }

    @Test
    fun aNewVideoFormatStartsANewFile() {
        val other = hex("0000000167640028ac")
        val events = run(info, key(0), aac(), delta(100_000), key(200_000, other + pps + slice), aac(), delta(300_000))
        assertEquals(2, events.count { it is Mp4Event.Header })
        val second = events.indexOfLast { it is Mp4Event.Header }
        assertContentEquals(other, (events[second] as Mp4Event.Header).video.parameterSets[0])
        assertEquals(listOf(0L, 100_000), events.drop(second).videoTimes())
        assertEquals(listOf(0L), events.drop(second).audioTimes())
    }

    @Test
    fun timesAlwaysGrow() {
        val events = run(info, key(0), delta(0), delta(100_000), aac(), aac(), aac(), aac(), key(90_000_000), aac())
        val video = events.videoTimes()
        val audio = events.audioTimes()
        assertTrue(video.zipWithNext().all { (a, b) -> a < b }, "$video")
        assertTrue(audio.zipWithNext().all { (a, b) -> b - a >= 64_000 }, "$audio")
    }

    @Test
    fun damagedAudioIsDropped() {
        val short = MediaRecord.Aac(aac().data.copyOf(12))
        val events = run(info, key(0), short, MediaRecord.Aac(ByteArray(3)), aac())
        assertEquals(1, events.audioTimes().size)
    }
}
