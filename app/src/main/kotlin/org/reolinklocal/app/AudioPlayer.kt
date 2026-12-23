package org.reolinklocal.app

import android.media.AudioAttributes
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import org.reolinklocal.bc.AudioFormat
import org.reolinklocal.bc.Mp4Event
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread
import android.media.AudioFormat as PcmFormat

/**
 * The sound of one stream, on the speaker of the phone. It plays only while [isOn] is true.
 *
 * [dueAt] gives the time to play a sample, on the clock of [System.nanoTime], or null to drop it. Live sound has no
 * such time: it plays when it arrives.
 */
class AudioOutput(private val isOn: () -> Boolean, private val dueAt: ((Long) -> Long?)? = null) {
    private var format: AudioFormat? = null
    private var player: AudioPlayer? = null

    /** Call this for each header of the stream. A null [newFormat] means that the stream has no sound. */
    @Synchronized
    fun start(newFormat: AudioFormat?) {
        release()
        format = newFormat
    }

    @Synchronized
    fun feed(sample: Mp4Event.Audio) {
        val known = format ?: return
        if (!isOn()) return release()
        val current = player ?: AudioPlayer(known, dueAt).also { player = it }
        current.feed(sample)
    }

    @Synchronized
    fun release() {
        player?.release()
        player = null
    }
}

/** Decodes AAC and plays it. All work is on its own thread, so a slow sound output never delays the video. */
class AudioPlayer(private val format: AudioFormat, private val dueAt: ((Long) -> Long?)?) {
    private val samples = LinkedBlockingQueue<Mp4Event.Audio>()

    @Volatile
    private var isReleased = false
    private val worker = thread(name = "audio-player") {
        try {
            play()
        } catch (_: InterruptedException) {
            // release() ends the thread.
        } catch (_: Exception) {
            // A phone that cannot play this sound still shows the video.
        }
    }

    fun feed(sample: Mp4Event.Audio) {
        samples += sample
    }

    fun release() {
        isReleased = true
        worker.interrupt()
    }

    private fun play() {
        val media = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, format.sampleRate, format.channels)
        media.setByteBuffer("csd-0", ByteBuffer.wrap(format.specificConfig))
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var track: AudioTrack? = null
        try {
            codec.configure(media, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            while (!isReleased) {
                val sample = samples.take()
                if (dueAt == null) {
                    // Live: if the phone plays slower than the camera sends, continue with the newest sound.
                    if (samples.size > MAX_LIVE_BACKLOG) samples.clear()
                } else {
                    val due = dueAt.invoke(sample.timeMicros) ?: continue
                    val wait = (due - System.nanoTime()) / 1_000_000 - TRACK_LEAD
                    if (wait < -MAX_LATE) continue
                    if (wait > 0) Thread.sleep(wait)
                }
                val input = codec.dequeueInputBuffer(CODEC_WAIT)
                if (input >= 0) {
                    val buffer = checkNotNull(codec.getInputBuffer(input))
                    buffer.clear()
                    buffer.put(sample.data)
                    codec.queueInputBuffer(input, 0, sample.data.size, sample.timeMicros, 0)
                }
                while (true) {
                    val output = codec.dequeueOutputBuffer(info, CODEC_WAIT)
                    if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        // The decoder knows the real format. It can differ from the stream header.
                        track?.release()
                        track = newTrack(codec.outputFormat).also { it.play() }
                        continue
                    }
                    if (output < 0) break
                    val pcm = codec.getOutputBuffer(output)
                    if (pcm != null && info.size > 0) track?.write(pcm, info.size, AudioTrack.WRITE_BLOCKING)
                    codec.releaseOutputBuffer(output, false)
                }
            }
        } finally {
            codec.release()
            track?.release()
        }
    }

    private fun newTrack(decoded: MediaFormat): AudioTrack {
        val rate = decoded.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val isStereo = decoded.getInteger(MediaFormat.KEY_CHANNEL_COUNT) >= 2
        val channels = if (isStereo) PcmFormat.CHANNEL_OUT_STEREO else PcmFormat.CHANNEL_OUT_MONO
        val smallest = AudioTrack.getMinBufferSize(rate, channels, PcmFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setAudioFormat(
                PcmFormat.Builder()
                    .setEncoding(PcmFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(channels)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(smallest, rate * (if (isStereo) 4 else 2) / 5))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private companion object {
        /** About one second of sound. */
        const val MAX_LIVE_BACKLOG = 16

        /** Microseconds. */
        const val CODEC_WAIT = 5_000L

        /** Milliseconds. The sound output needs the samples a little before their time. */
        const val TRACK_LEAD = 60L
        const val MAX_LATE = 300L
    }
}
