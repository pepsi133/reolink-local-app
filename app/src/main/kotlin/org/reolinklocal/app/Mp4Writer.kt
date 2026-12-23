package org.reolinklocal.app

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import org.reolinklocal.bc.Mp4Event
import java.io.FileDescriptor
import java.nio.ByteBuffer

/**
 * The same frame with a 4-byte start code before each NAL unit.
 *
 * The camera sends 3-byte start codes between the slices of a 4K frame. The MP4 writer of Android always removes
 * 4 bytes, so each slice would lose its last byte.
 */
fun withLongStartCodes(frame: ByteArray): ByteArray {
    // Positions of all 00 00 01 that have no zero before them. These bytes cannot be in the video data itself.
    val short = mutableListOf<Int>()
    var i = 0
    while (i + 2 < frame.size) {
        when {
            frame[i + 2] > 1 || frame[i + 2] < 0 -> i += 3
            frame[i].toInt() == 0 && frame[i + 1].toInt() == 0 && frame[i + 2].toInt() == 1 -> {
                if (i == 0 || frame[i - 1].toInt() != 0) short += i
                i += 3
            }
            else -> i++
        }
    }
    if (short.isEmpty()) return frame
    val result = ByteArray(frame.size + short.size)
    var from = 0
    short.forEachIndexed { count, position ->
        // The new zero is already there, because a new array contains only zeros.
        frame.copyInto(result, from + count, from, position)
        from = position
    }
    frame.copyInto(result, from + short.size, from)
    return result
}

/** Writes one MP4 file. The caller closes the file after [finish] or [release]. */
class Mp4Writer(file: FileDescriptor, header: Mp4Event.Header) {
    private val muxer = MediaMuxer(file, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val videoTrack: Int
    private val audioTrack: Int?
    private val info = MediaCodec.BufferInfo()

    init {
        try {
            videoTrack = muxer.addTrack(header.video.toMediaFormat())
            audioTrack = header.audio?.let { audio ->
                val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, audio.sampleRate, audio.channels)
                format.setByteBuffer("csd-0", ByteBuffer.wrap(audio.specificConfig))
                muxer.addTrack(format)
            }
            muxer.start()
        } catch (e: RuntimeException) {
            muxer.release()
            throw e
        }
    }

    fun write(sample: Mp4Event.Video) =
        write(videoTrack, withLongStartCodes(sample.data), sample.timeMicros, if (sample.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)

    fun write(sample: Mp4Event.Audio) {
        if (audioTrack != null) write(audioTrack, sample.data, sample.timeMicros, MediaCodec.BUFFER_FLAG_KEY_FRAME)
    }

    private fun write(track: Int, data: ByteArray, timeMicros: Long, flags: Int) {
        info.set(0, data.size, timeMicros, flags)
        muxer.writeSampleData(track, ByteBuffer.wrap(data), info)
    }

    /** Writes the index of the file. Without it, no player can open the file. */
    fun finish() {
        muxer.stop()
        muxer.release()
    }

    /** Gives up. The file is not usable. */
    fun release() {
        try {
            muxer.release()
        } catch (_: IllegalStateException) {
            // The muxer tried to finish an incomplete file.
        }
    }
}
