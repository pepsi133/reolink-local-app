package org.reolinklocal.bc

import java.time.Instant
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediaDemuxerTest {
    private val key = ByteArray(1003) { (it * 7).toByte() }
    private val delta = ByteArray(16) { it.toByte() }
    private val aac = ByteArray(517) { (it * 3).toByte() }
    private val stream = MediaBytes.info() +
        MediaBytes.video(key = true, micros = 0x30_ef69_bef8, data = key) +
        MediaBytes.audio(aac) +
        MediaBytes.video(key = false, micros = 0x30_ef6a_c4a0, data = delta) +
        MediaBytes.audio(byteArrayOf(1, 2, 3, 4), tag = "01wb")

    private fun check(records: List<MediaRecord>) {
        assertEquals(5, records.size)
        val info = assertIs<MediaRecord.StreamInfo>(records[0])
        assertEquals(listOf(640, 360, 15), listOf(info.width, info.height, info.framesPerSecond))
        assertEquals(LocalDateTime.of(2026, 12, 22, 11, 32, 41), info.start)
        assertEquals(LocalDateTime.of(2026, 12, 22, 11, 34, 44), info.end)
        val first = assertIs<MediaRecord.Video>(records[1])
        assertTrue(first.isKeyFrame)
        assertEquals(VideoCodec.H264, first.codec)
        assertEquals(0x30_ef69_bef8, first.timestampMicros)
        assertEquals(Instant.ofEpochSecond(1_700_000_000), first.cameraClock)
        assertContentEquals(key, first.data)
        assertContentEquals(aac, assertIs<MediaRecord.Aac>(records[2]).data)
        val second = assertIs<MediaRecord.Video>(records[3])
        assertEquals(false, second.isKeyFrame)
        assertNull(second.cameraClock)
        assertContentEquals(delta, second.data)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), assertIs<MediaRecord.Adpcm>(records[4]).data)
    }

    @Test
    fun readsAWholeStreamAtOnce() = check(MediaDemuxer().feed(stream))

    @Test
    fun recordsCanBeSplitAnywhere() {
        for (size in listOf(1, 7, 100, 1024)) {
            val demuxer = MediaDemuxer()
            check(stream.asList().chunked(size).flatMap { demuxer.feed(it.toByteArray()) })
            assertEquals(0, demuxer.skippedBytes)
        }
    }

    @Test
    fun findsTheNextRecordAfterGarbage() {
        val demuxer = MediaDemuxer()
        val garbage = "xx00dcNOPE1002".toByteArray() + ByteArray(20) { -1 }
        check(demuxer.feed(garbage + stream))
        assertEquals(garbage.size.toLong(), demuxer.skippedBytes)
    }

    @Test
    fun theVideoDataDecidesTheCodecAndNotTheLabel() {
        fun codecs(label: String, start: String): List<VideoCodec> {
            val bytes = MediaBytes.video(key = true, micros = 1, data = hex(start) + ByteArray(20), codec = label) +
                MediaBytes.video(key = false, micros = 2, data = hex("000000010201d0"), codec = label)
            return MediaDemuxer().feed(bytes).map { (it as MediaRecord.Video).codec }
        }
        val h264 = listOf(VideoCodec.H264, VideoCodec.H264)
        val h265 = listOf(VideoCodec.H265, VideoCodec.H265)
        assertEquals(h265, codecs("H264", "0000000140010c01"), "VPS")
        assertEquals(h265, codecs("H264", "00000001460150"), "H.265 access unit delimiter")
        assertEquals(h264, codecs("H265", "0000000167640033"), "SPS")
        assertEquals(h264, codecs("H265", "00000109f0"), "H.264 access unit delimiter")
        assertEquals(h265, codecs("H265", "ffffffffff"), "unknown data keeps the label")
    }

    @Test
    fun aFrameLargerThanTheBufferWorks() {
        val big = ByteArray(700_001) { it.toByte() }
        val demuxer = MediaDemuxer()
        val bytes = MediaBytes.video(key = true, micros = 1, data = big, codec = "H265")
        val records = bytes.asList().chunked(4000).flatMap { demuxer.feed(it.toByteArray()) }
        val frame = assertIs<MediaRecord.Video>(records.single())
        assertEquals(VideoCodec.H265, frame.codec)
        assertContentEquals(big, frame.data)
    }
}
