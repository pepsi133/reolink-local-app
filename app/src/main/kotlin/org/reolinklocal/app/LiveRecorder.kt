package org.reolinklocal.app

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.reolinklocal.bc.Mp4Event
import java.time.LocalDateTime

/**
 * Saves the live video that the user watches as an MP4 file in `Movies/Local Cameras`, with the sound of the camera.
 *
 * The file has the quality that is on the screen. It starts at the next key frame after [start]. It ends at [stop],
 * and also when the stream ends: after a change of the quality, a network error, or when the screen goes away.
 */
class LiveRecorder(context: Context, private val cameraName: String) {
    private val context = context.applicationContext

    /** The time of [start] on the clock of [SystemClock.elapsedRealtime], or null while nothing records. */
    var startedAt by mutableStateOf<Long?>(null)
        private set

    /** The result of the last recording, until [dismiss]. */
    var result by mutableStateOf<Result?>(null)
        private set

    enum class Result { SAVED, EMPTY, FAILED }

    private var header: Mp4Event.Header? = null
    private var file: VideoFile? = null
    private var descriptor: ParcelFileDescriptor? = null
    private var writer: Mp4Writer? = null
    private var firstMicros = 0L

    /** True if the stream sent sound since its header. */
    private var hasSound = false

    @Synchronized
    fun start() {
        if (startedAt != null) return
        result = null
        startedAt = SystemClock.elapsedRealtime()
    }

    /** Finishes the file. This can take a moment, so do not call it on the main thread. */
    @Synchronized
    fun stop() {
        if (startedAt == null) return
        val open = writer
        result = try {
            when {
                open == null -> Result.EMPTY
                else -> {
                    open.finish()
                    descriptor?.close()
                    file?.publish()
                    Result.SAVED
                }
            }
        } catch (_: Exception) {
            discard()
            Result.FAILED
        }
        writer = null
        descriptor = null
        file = null
        startedAt = null
    }

    fun dismiss() {
        result = null
    }

    /** Each event of the live stream goes here, in the order of the stream. */
    @Synchronized
    fun feed(event: Mp4Event) {
        when (event) {
            is Mp4Event.Header -> {
                // A new stream can have another format, and one file has only one. A recording that waits for its
                // first key frame continues to wait.
                if (writer != null) stop()
                header = event
                hasSound = false
            }
            is Mp4Event.Video -> {
                if (startedAt == null) return
                if (writer == null && event.isKeyFrame) open(event.timeMicros)
                write { it.write(Mp4Event.Video(event.timeMicros - firstMicros, event.isKeyFrame, event.data)) }
            }
            is Mp4Event.Audio -> {
                hasSound = true
                if (writer != null && event.timeMicros >= firstMicros) {
                    write { it.write(Mp4Event.Audio(event.timeMicros - firstMicros, event.data)) }
                }
            }
        }
    }

    /** The stream ended. A new stream starts with a new header. */
    @Synchronized
    fun end() {
        stop()
        header = null
    }

    private fun open(micros: Long) {
        val format = header ?: return
        try {
            val created = VideoFile.create(context, pictureName(cameraName), LocalDateTime.now()).also { file = it }
            val opened = created.open().also { descriptor = it }
            // A sound track without sound can make the file unusable, so the file gets one only if sound arrives.
            writer = Mp4Writer(opened.fileDescriptor, Mp4Event.Header(format.video, format.audio.takeIf { hasSound }))
            firstMicros = micros
        } catch (_: Exception) {
            fail()
        }
    }

    private fun write(action: (Mp4Writer) -> Unit) {
        try {
            writer?.let(action)
        } catch (_: Exception) {
            fail()
        }
    }

    private fun fail() {
        discard()
        writer = null
        descriptor = null
        file = null
        startedAt = null
        result = Result.FAILED
    }

    private fun discard() {
        writer?.release()
        try {
            descriptor?.close()
        } catch (_: Exception) {
            // The file goes away in the next line.
        }
        try {
            file?.delete()
        } catch (_: Exception) {
            // The system removes a file that was never published.
        }
    }
}
