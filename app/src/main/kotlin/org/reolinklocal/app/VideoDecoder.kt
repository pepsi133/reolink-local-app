package org.reolinklocal.app

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import org.reolinklocal.bc.Mp4Event
import org.reolinklocal.bc.VideoCodec
import org.reolinklocal.bc.VideoFormat
import java.nio.ByteBuffer

/** The format for a decoder or an MP4 file. */
fun VideoFormat.toMediaFormat(): MediaFormat {
    val mime = when (codec) {
        VideoCodec.H264 -> MediaFormat.MIMETYPE_VIDEO_AVC
        VideoCodec.H265 -> MediaFormat.MIMETYPE_VIDEO_HEVC
    }
    return MediaFormat.createVideoFormat(mime, width, height).also { media ->
        // Android wants all H.265 parameter sets in one buffer, but one buffer each for H.264.
        if (codec == VideoCodec.H265) {
            media.setByteBuffer("csd-0", ByteBuffer.wrap(parameterSets.reduce(ByteArray::plus)))
        } else {
            parameterSets.forEachIndexed { index, set -> media.setByteBuffer("csd-$index", ByteBuffer.wrap(set)) }
        }
    }
}

/**
 * Decodes video to a surface.
 *
 * [showAt] gives the time to show a frame, on the clock of [System.nanoTime]. A time in the past means now, and null
 * means that the frame is not shown. Frames that wait for their time slow down [feed].
 * Both functions get the time of the frame in microseconds, and run on the thread of the decoder.
 */
class VideoDecoder(
    private val surface: Surface,
    private val showAt: (Long) -> Long?,
    private val onFrameShown: (Long) -> Unit,
) {
    private val thread = HandlerThread("video-decoder").apply { start() }
    private val handler = Handler(thread.looper)
    private var codec: MediaCodec? = null
    private var inputs = Channel<Int>(Channel.UNLIMITED)
    private var released = false

    /** Completes when the last frame before the end mark was shown. */
    private var ended = CompletableDeferred<Unit>()

    /** Starts a decoder for [format]. A second call replaces the first decoder. */
    @Synchronized
    fun start(format: VideoFormat) {
        if (released) return
        stopCodec()
        val media = format.toMediaFormat()
        media.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(format.width * format.height / 2, MIN_INPUT_SIZE))
        media.setInteger(MediaFormat.KEY_PRIORITY, 0)

        val ready = Channel<Int>(Channel.UNLIMITED)
        val created = MediaCodec.createDecoderByType(checkNotNull(media.getString(MediaFormat.KEY_MIME)))
        codec = created
        inputs = ready
        val end = CompletableDeferred<Unit>()
        ended = end
        var lastDue = 0L
        created.setCallback(
            object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
                    ready.trySend(index)
                }

                override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                    val time = info.presentationTimeUs
                    val due = if (info.size > 0) showAt(time) else null
                    if (due == null) {
                        ifRunning { codec.releaseOutputBuffer(index, false) }
                    } else {
                        lastDue = due
                        at(due - DISPLAY_LEAD) {
                            // The display shows the frame at the exact time. It ignores a time in the past.
                            if (due <= System.nanoTime()) codec.releaseOutputBuffer(index, true)
                            else codec.releaseOutputBuffer(index, due)
                            onFrameShown(time)
                        }
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) at(lastDue) { end.complete(Unit) }
                }

                override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                    ready.close(e)
                    end.completeExceptionally(e)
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

    /** Waits until all frames are shown. After that, only [start] and [release] are allowed. */
    suspend fun finish() {
        val index = inputs.receive()
        synchronized(this) {
            val codec = codec ?: return
            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
        ended.await()
    }

    /** Runs [action] on the decoder thread at [nanos], or at once if this time is in the past. */
    private fun at(nanos: Long, action: () -> Unit) {
        val wait = (nanos - System.nanoTime()) / 1_000_000
        if (wait <= 0) ifRunning(action) else handler.postDelayed({ ifRunning(action) }, wait)
    }

    private fun ifRunning(action: () -> Unit) {
        try {
            action()
        } catch (_: IllegalStateException) {
            // The decoder was stopped after this action was queued.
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
        ended.cancel()
    }

    private companion object {
        const val MIN_INPUT_SIZE = 1024 * 1024

        /** The display needs a frame a little before its time. */
        const val DISPLAY_LEAD = 20_000_000L
    }
}
