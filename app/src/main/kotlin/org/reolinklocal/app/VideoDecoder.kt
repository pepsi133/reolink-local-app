package org.reolinklocal.app

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import kotlinx.coroutines.channels.Channel
import org.reolinklocal.bc.Mp4Event
import org.reolinklocal.bc.VideoCodec
import org.reolinklocal.bc.VideoFormat
import java.nio.ByteBuffer

/** Decodes video to a surface and shows each frame at once. */
class VideoDecoder(private val surface: Surface, private val onFrameShown: () -> Unit) {
    private val thread = HandlerThread("video-decoder").apply { start() }
    private val handler = Handler(thread.looper)
    private var codec: MediaCodec? = null
    private var inputs = Channel<Int>(Channel.UNLIMITED)
    private var released = false

    /** Starts a decoder for [format]. A second call replaces the first decoder. */
    @Synchronized
    fun start(format: VideoFormat) {
        if (released) return
        stopCodec()
        val mime = when (format.codec) {
            VideoCodec.H264 -> MediaFormat.MIMETYPE_VIDEO_AVC
            VideoCodec.H265 -> MediaFormat.MIMETYPE_VIDEO_HEVC
        }
        val media = MediaFormat.createVideoFormat(mime, format.width, format.height)
        // Android wants all H.265 parameter sets in one buffer, but one buffer each for H.264.
        if (format.codec == VideoCodec.H265) {
            media.setByteBuffer("csd-0", ByteBuffer.wrap(format.parameterSets.reduce(ByteArray::plus)))
        } else {
            format.parameterSets.forEachIndexed { index, set -> media.setByteBuffer("csd-$index", ByteBuffer.wrap(set)) }
        }
        media.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(format.width * format.height / 2, MIN_INPUT_SIZE))
        media.setInteger(MediaFormat.KEY_PRIORITY, 0)

        val ready = Channel<Int>(Channel.UNLIMITED)
        val created = MediaCodec.createDecoderByType(mime)
        codec = created
        inputs = ready
        created.setCallback(
            object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
                    ready.trySend(index)
                }

                override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                    try {
                        codec.releaseOutputBuffer(index, info.size > 0)
                        onFrameShown()
                    } catch (_: IllegalStateException) {
                        // The decoder was stopped after this callback was queued.
                    }
                }

                override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                    ready.close(e)
                }

                override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
            },
            handler,
        )
        created.configure(media, surface, null, 0)
        created.start()
    }

    suspend fun feed(sample: Mp4Event.Video) {
        val index = inputs.receive()
        synchronized(this) {
            val codec = codec ?: return
            val buffer = checkNotNull(codec.getInputBuffer(index))
            check(sample.data.size <= buffer.capacity()) { "The frame is larger than the input buffer" }
            buffer.clear()
            buffer.put(sample.data)
            val flags = if (sample.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            codec.queueInputBuffer(index, 0, sample.data.size, sample.timeMicros, flags)
        }
    }

    /** Safe to call from any thread, and more than once. The surface is unused when this returns. */
    @Synchronized
    fun release() {
        released = true
        stopCodec()
        thread.quitSafely()
    }

    private fun stopCodec() {
        codec?.release()
        codec = null
        inputs.close()
    }

    private companion object {
        const val MIN_INPUT_SIZE = 1024 * 1024
    }
}
