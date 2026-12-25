package org.reolinklocal.bc

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.ByteArrayOutputStream
import java.time.Instant

/** What an MP4 writer needs, in the order in which it needs it. */
public sealed interface Mp4Event {
    /**
     * Start of a file. It comes before the first sample. If the camera changes the video format inside
     * a range, a second header follows. The writer must then start a new file, and the times start at 0 again.
     */
    public class Header(public val video: VideoFormat, public val audio: AudioFormat?) : Mp4Event

    /** One video frame with Annex B start codes. */
    public class Video(
        public val timeMicros: Long,
        public val isKeyFrame: Boolean,
        public val data: ByteArray,
        /** See [MediaRecord.Video.cameraClock]. */
        public val cameraClock: Instant? = null,
    ) : Mp4Event

    /** One raw AAC frame, without the ADTS header. */
    public class Audio(public val timeMicros: Long, public val data: ByteArray) : Mp4Event
}

public class VideoFormat(
    public val codec: VideoCodec,
    public val width: Int,
    public val height: Int,
    /** H.264: SPS and PPS. H.265: VPS, SPS and PPS. Each one starts with a 4-byte start code. */
    public val parameterSets: List<ByteArray>,
)

public class AudioFormat(
    public val sampleRate: Int,
    public val channels: Int,
    /** The two bytes of the AAC AudioSpecificConfig. */
    public val specificConfig: ByteArray,
)

/**
 * Turns the records of a download or a playback into samples for an MP4 writer.
 *
 * - The file starts with the first key frame, at time 0.
 * - Time without recordings is cut out, so the file has no frozen picture. A step between two frames that is longer
 *   than [maxStepMicros] counts as such a time. A fast playback that sends only key frames needs a larger value.
 * - The camera sends no audio timestamps. The audio time is the number of AAC frames, and it is set to the
 *   video time again after each gap or audio loss.
 * - ADPCM audio is dropped, because an MP4 file cannot hold it.
 */
public fun Flow<MediaRecord>.toMp4Samples(maxStepMicros: Long = 2_000_000): Flow<Mp4Event> = flow {
    val builder = Mp4SampleBuilder(maxStepMicros)
    collect { record -> builder.add(record).forEach { emit(it) } }
    builder.finish().forEach { emit(it) }
}

internal class Mp4SampleBuilder(private val maxStep: Long = MAX_STEP) {
    private var info: MediaRecord.StreamInfo? = null
    private var format: VideoFormat? = null

    /** Samples that wait for the header. The header waits until it is clear if the stream has audio. */
    private val waiting = mutableListOf<Mp4Event>()
    private var headerSent = false
    private var audioFormat: AudioFormat? = null

    private var lastTimestamp = 0L
    private var frameInterval = DEFAULT_FRAME_INTERVAL
    private var videoTime = 0L
    private var needsKeyFrame = true

    /** AAC frames since [audioStart]. A count does not collect rounding errors. */
    private var audioFrames = 0L
    private var audioStart: Long? = null
    private var audioEnd = 0L

    fun add(record: MediaRecord): List<Mp4Event> = when (record) {
        is MediaRecord.StreamInfo -> {
            info = record
            emptyList()
        }
        is MediaRecord.Video -> video(record)
        is MediaRecord.Aac -> audio(record.data)
        is MediaRecord.Adpcm -> emptyList()
    }

    fun finish(): List<Mp4Event> = if (headerSent || format == null) emptyList() else sendHeader()

    private fun video(frame: MediaRecord.Video): List<Mp4Event> {
        val before = mutableListOf<Mp4Event>()
        val step = frame.timestampMicros - lastTimestamp
        // A step back is a restart of the camera clock.
        val isGap = format != null && (step < 0 || step > maxStep)
        if (isGap) {
            needsKeyFrame = true
            audioStart = null
        }
        if (frame.isKeyFrame) {
            val sets = parameterSets(frame.codec, frame.data)
            val old = format
            if (old == null && sets.isEmpty()) return emptyList()
            val changed = old != null && sets.isNotEmpty() &&
                (old.codec != frame.codec || !sameSets(old.parameterSets, sets))
            if (changed) {
                before += finish()
                restart()
            }
            if (old == null || changed) {
                format = VideoFormat(frame.codec, info?.width ?: 0, info?.height ?: 0, sets)
            } else {
                advance(step, isGap || needsKeyFrame)
            }
            needsKeyFrame = false
        } else {
            // Without its key frame, a frame is not decodable. Keep the old timestamp: the time is lost too.
            if (needsKeyFrame) return emptyList()
            advance(step, isGap = false)
        }
        lastTimestamp = frame.timestampMicros
        return before + pass(Mp4Event.Video(videoTime, frame.isKeyFrame, frame.data, frame.cameraClock))
    }

    private fun advance(step: Long, isGap: Boolean) {
        if (isGap) {
            // Audio can be a little longer than the video before the gap. It must not overlap.
            videoTime = maxOf(videoTime + frameInterval, audioEnd)
        } else {
            // Two frames of one track cannot have the same time.
            val used = step.coerceAtLeast(MIN_STEP)
            videoTime += used
            frameInterval = used
        }
    }

    private fun audio(data: ByteArray): List<Mp4Event> {
        // Audio before the first key frame, or in a gap, has no picture.
        if (format == null || needsKeyFrame) return emptyList()
        val frame = AdtsFrame.parse(data) ?: return emptyList()
        val known = audioFormat
        if (known == null) {
            if (headerSent) return emptyList()
            audioFormat = frame.format
        } else if (known.sampleRate != frame.format.sampleRate || known.channels != frame.format.channels) {
            return emptyList()
        }
        var start = audioStart
        var time = if (start == null) 0 else start + duration(audioFrames, frame.format)
        if (start == null || videoTime - time > MAX_AUDIO_LAG) {
            time = maxOf(videoTime, audioEnd)
            start = time
            audioFrames = 0
        }
        audioStart = start
        audioFrames++
        audioEnd = start + duration(audioFrames, frame.format)
        return pass(Mp4Event.Audio(time, frame.payload))
    }

    private fun duration(frames: Long, format: AudioFormat) = frames * SAMPLES_PER_FRAME * 1_000_000 / format.sampleRate

    private fun pass(sample: Mp4Event): List<Mp4Event> {
        if (headerSent) return listOf(sample)
        waiting += sample
        return if (audioFormat != null || videoTime >= AUDIO_WAIT) sendHeader() else emptyList()
    }

    private fun sendHeader(): List<Mp4Event> {
        headerSent = true
        val events = listOf(Mp4Event.Header(checkNotNull(format), audioFormat)) + waiting
        waiting.clear()
        return events
    }

    private fun restart() {
        headerSent = false
        audioFormat = null
        frameInterval = DEFAULT_FRAME_INTERVAL
        videoTime = 0
        audioStart = null
        audioFrames = 0
        audioEnd = 0
    }

    private class AdtsFrame(val format: AudioFormat, val payload: ByteArray) {
        companion object {
            private val SAMPLE_RATES = intArrayOf(
                96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000, 22_050, 16_000, 12_000, 11_025, 8_000, 7_350,
            )

            /** The result is null if [data] is not exactly one ADTS frame. */
            fun parse(data: ByteArray): AdtsFrame? {
                fun byte(index: Int) = data[index].toInt() and 0xff
                if (data.size < 7 || byte(0) != 0xff || byte(1) and 0xf6 != 0xf0) return null
                val headerSize = if (byte(1) and 1 == 1) 7 else 9
                val length = (byte(3) and 3 shl 11) or (byte(4) shl 3) or (byte(5) ushr 5)
                if (length != data.size || length <= headerSize) return null
                val objectType = (byte(2) ushr 6) + 1
                val rateIndex = byte(2) ushr 2 and 0xf
                val channels = (byte(2) and 1 shl 2) or (byte(3) ushr 6)
                if (rateIndex >= SAMPLE_RATES.size || channels == 0) return null
                val config = (objectType shl 11) or (rateIndex shl 7) or (channels shl 3)
                return AdtsFrame(
                    AudioFormat(
                        SAMPLE_RATES[rateIndex],
                        // The value 7 means 8 channels.
                        if (channels == 7) 8 else channels,
                        byteArrayOf((config ushr 8).toByte(), config.toByte()),
                    ),
                    data.copyOfRange(headerSize, length),
                )
            }
        }
    }

    internal companion object {
        private const val DEFAULT_FRAME_INTERVAL = 66_667L
        private const val MIN_STEP = 1_000L

        /** A longer pause between two frames is a gap between recordings. */
        const val MAX_STEP = 2_000_000L

        /** The audio can be this much behind the video before its time is set again. */
        private const val MAX_AUDIO_LAG = 500_000L

        /** After this much video without audio, the file gets no audio track. */
        private const val AUDIO_WAIT = 1_000_000L
        private const val SAMPLES_PER_FRAME = 1024

        private fun sameSets(a: List<ByteArray>, b: List<ByteArray>) =
            a.size == b.size && a.indices.all { a[it].contentEquals(b[it]) }

        /** Reads the parameter sets at the start of a key frame. The list is empty if one is missing. */
        fun parameterSets(codec: VideoCodec, keyFrame: ByteArray): List<ByteArray> {
            val wanted = if (codec == VideoCodec.H264) listOf(7, 8) else listOf(32, 33, 34)
            val found = mutableListOf<Pair<Int, ByteArray>>()
            var start = nextStartCode(keyFrame, 0)
            while (start + 3 < keyFrame.size) {
                val header = keyFrame[start + 3].toInt() and 0xff
                val type = if (codec == VideoCodec.H264) header and 0x1f else header ushr 1 and 0x3f
                // The picture follows the parameter sets. It is large, so do not search in it.
                if (if (codec == VideoCodec.H264) type in 1..5 else type < 32) break
                val next = nextStartCode(keyFrame, start + 3)
                if (type in wanted) {
                    var end = next
                    // Zeros before a start code belong to the start code.
                    while (end > start + 4 && keyFrame[end - 1].toInt() == 0) end--
                    val unit = ByteArrayOutputStream()
                    unit.write(0)
                    unit.write(keyFrame, start, end - start)
                    found += type to unit.toByteArray()
                }
                start = next
            }
            if (!found.map { it.first }.containsAll(wanted)) return emptyList()
            return found.sortedBy { it.first }.map { it.second }
        }

        /** Index of the next 00 00 01, or the size of [data]. */
        private fun nextStartCode(data: ByteArray, from: Int): Int {
            for (i in from..data.size - 3) {
                if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) return i
            }
            return data.size
        }
    }
}
