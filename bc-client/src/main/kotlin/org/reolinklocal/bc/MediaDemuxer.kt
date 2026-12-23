package org.reolinklocal.bc

import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime

public enum class VideoCodec { H264, H265 }

/** One item of a live, playback or download stream. */
public sealed interface MediaRecord {
    /** First record of a stream. A size of 0 means that the camera does not tell. */
    public class StreamInfo(
        public val width: Int,
        public val height: Int,
        public val framesPerSecond: Int,
        /** Start of the recording in camera local time. */
        public val start: LocalDateTime?,
        public val end: LocalDateTime?,
    ) : MediaRecord

    public class Video(
        public val codec: VideoCodec,
        public val isKeyFrame: Boolean,
        /** Camera uptime clock. Only the difference between two frames has a meaning. */
        public val timestampMicros: Long,
        /**
         * Clock of the camera in full seconds, with key frames only. An RLC-822A puts its local time here as if it
         * were UTC. Other sources describe real UTC, so do not depend on the time zone.
         */
        public val cameraClock: Instant?,
        /** NAL units with Annex B start codes. A key frame starts with the parameter sets. */
        public val data: ByteArray,
    ) : MediaRecord

    /** One AAC frame with its ADTS header. The camera sends no timestamp for audio. */
    public class Aac(public val data: ByteArray) : MediaRecord

    /** One IMA ADPCM block, with its 4-byte block header. */
    public class Adpcm(public val data: ByteArray) : MediaRecord
}

/**
 * Splits the media byte stream into records. A record can start and end anywhere in a message.
 *
 * One instance serves one stream. It is not thread safe.
 */
internal class MediaDemuxer {
    private var buffer = ByteArray(64 * 1024)
    private var start = 0
    private var end = 0

    /** Codec of the last key frame, from its content. */
    private var detectedCodec: VideoCodec? = null

    /** Bytes that did not belong to a known record. It stays 0 on a healthy stream. */
    var skippedBytes: Long = 0
        private set

    fun feed(data: ByteArray): List<MediaRecord> {
        append(data)
        val records = mutableListOf<MediaRecord>()
        while (true) {
            when (val step = next()) {
                Step.NeedMore -> return records
                Step.Skip -> {
                    start++
                    skippedBytes++
                }
                is Step.Record -> {
                    // The padding can arrive in a later message, so wait for the whole record.
                    if (end - start < step.size) return records
                    records += step.read(view(step.size))
                    start += step.size
                }
            }
        }
    }

    private sealed interface Step {
        data object NeedMore : Step
        data object Skip : Step
        class Record(val size: Int, val read: (ByteBuffer) -> MediaRecord) : Step
    }

    private fun next(): Step {
        if (end - start < MAGIC_SIZE) return Step.NeedMore
        val tag = String(buffer, start, MAGIC_SIZE, Charsets.ISO_8859_1)
        return when {
            tag == "1001" || tag == "1002" -> withHeader(8) { header ->
                val size = header.getInt(4)
                if (size in INFO_SIZE..MAX_INFO_SIZE) Step.Record(size, ::readInfo) else Step.Skip
            }
            // The first character is the channel. NVRs use characters above '9' too.
            tag.endsWith("0dc") -> video(isKeyFrame = true)
            tag.endsWith("1dc") -> video(isKeyFrame = false)
            tag.endsWith("5wb") -> audio(MediaRecord::Aac)
            tag.endsWith("1wb") -> audio(MediaRecord::Adpcm)
            else -> Step.Skip
        }
    }

    private fun video(isKeyFrame: Boolean): Step = withHeader(VIDEO_HEADER) { header ->
        val label = when (String(buffer, start + 4, 4, Charsets.ISO_8859_1)) {
            "H264" -> VideoCodec.H264
            "H265" -> VideoCodec.H265
            else -> return@withHeader Step.Skip
        }
        val size = header.getInt(8)
        val extra = header.getInt(12)
        if (size !in 0..MAX_FRAME_SIZE || extra !in 0..MAX_INFO_SIZE) return@withHeader Step.Skip
        Step.Record(VIDEO_HEADER + extra + padded(size)) { record ->
            val data = record.bytes(VIDEO_HEADER + extra, size)
            if (isKeyFrame) detectedCodec = detectCodec(data)
            MediaRecord.Video(
                codec = detectedCodec ?: label,
                isKeyFrame = isKeyFrame,
                timestampMicros = record.getLong(16),
                cameraClock = if (isKeyFrame && extra >= 4) {
                    Instant.ofEpochSecond(Integer.toUnsignedLong(record.getInt(VIDEO_HEADER)))
                } else {
                    null
                },
                data = data,
            )
        }
    }

    private fun audio(create: (ByteArray) -> MediaRecord): Step = withHeader(AUDIO_HEADER) { header ->
        val size = header.getShort(4).toInt() and 0xffff
        val repeated = header.getShort(6).toInt() and 0xffff
        if (size != repeated) return@withHeader Step.Skip
        Step.Record(AUDIO_HEADER + padded(size)) { record -> create(record.bytes(AUDIO_HEADER, size)) }
    }

    private fun readInfo(record: ByteBuffer) = MediaRecord.StreamInfo(
        width = record.getInt(8),
        height = record.getInt(12),
        framesPerSecond = record.get(17).toInt() and 0xff,
        start = record.time(18),
        end = record.time(24),
    )

    private inline fun withHeader(size: Int, block: (ByteBuffer) -> Step): Step =
        if (end - start < size) Step.NeedMore else block(view(size))

    private fun view(size: Int): ByteBuffer =
        ByteBuffer.wrap(buffer, start, size).slice().order(ByteOrder.LITTLE_ENDIAN)

    private fun append(data: ByteArray) {
        if (end + data.size > buffer.size) {
            val used = end - start
            val target = if (used + data.size > buffer.size) {
                ByteArray(maxOf(buffer.size * 2, used + data.size))
            } else {
                buffer
            }
            buffer.copyInto(target, 0, start, end)
            buffer = target
            start = 0
            end = used
        }
        data.copyInto(buffer, end)
        end += data.size
    }

    private companion object {
        const val MAGIC_SIZE = 4
        const val INFO_SIZE = 32
        const val VIDEO_HEADER = 24
        const val AUDIO_HEADER = 8
        const val MAX_INFO_SIZE = 1024
        const val MAX_FRAME_SIZE = 16 * 1024 * 1024

        /** The payload is padded to a multiple of 8. */
        fun padded(size: Int): Int = (size + 7) and 7.inv()

        fun ByteBuffer.bytes(offset: Int, size: Int): ByteArray {
            val source = duplicate()
            // The cast keeps the call valid on Android versions where ByteBuffer has no own position().
            (source as Buffer).position(offset)
            return ByteArray(size).also { source.get(it) }
        }

        /**
         * Reads the codec from the first NAL unit of a key frame. The label in the record is not reliable:
         * an RLC-822A labels its H.265 recordings as H264. The result is null if the data is not clear.
         */
        fun detectCodec(keyFrame: ByteArray): VideoCodec? {
            var zeros = 0
            while (zeros < keyFrame.size && keyFrame[zeros].toInt() == 0) zeros++
            if (zeros < 2 || zeros + 2 >= keyFrame.size || keyFrame[zeros].toInt() != 1) return null
            val first = keyFrame[zeros + 1].toInt() and 0xff
            val second = keyFrame[zeros + 2].toInt() and 0xff
            return when {
                // H.265: VPS, SPS, PPS or access unit delimiter, in layer 0 with temporal ID 0.
                first ushr 1 in 32..35 && first and 1 == 0 && second == 1 -> VideoCodec.H265
                // H.264: SPS, PPS, SEI or access unit delimiter.
                first and 0x9f in setOf(6, 7, 8, 9) -> VideoCodec.H264
                else -> null
            }
        }

        /** Six bytes: year since 1900, month, day, hour, minute, second. */
        fun ByteBuffer.time(offset: Int): LocalDateTime? = try {
            LocalDateTime.of(
                1900 + (get(offset).toInt() and 0xff),
                get(offset + 1).toInt(),
                get(offset + 2).toInt(),
                get(offset + 3).toInt(),
                get(offset + 4).toInt(),
                get(offset + 5).toInt(),
            )
        } catch (_: DateTimeException) {
            null
        }
    }
}
