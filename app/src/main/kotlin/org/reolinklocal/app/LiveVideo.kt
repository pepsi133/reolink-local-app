package org.reolinklocal.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.reolinklocal.bc.BcException
import org.reolinklocal.bc.Mp4Event
import org.reolinklocal.bc.StreamQuality
import org.reolinklocal.bc.VideoFormat
import org.reolinklocal.bc.toMp4Samples
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** What a [LiveVideo] shows. A new value restarts the stream. */
private data class Source(val connection: CameraConnection, val quality: StreamQuality, val attempt: Int)

/** Live video of one camera, with its state on top. */
@Composable
fun LiveVideo(
    camera: Camera,
    quality: StreamQuality,
    inList: Boolean,
    modifier: Modifier = Modifier,
    hasSound: Boolean = false,
    zoom: ZoomState? = null,
    snapshots: Snapshots? = null,
    recorder: LiveRecorder? = null,
) {
    val connection = (LocalContext.current.applicationContext as LocalApp).connections.of(camera)
    var state by remember { mutableStateOf<VideoState>(VideoState.Note(R.string.connecting)) }
    var ratio by remember { mutableFloatStateOf(16f / 9) }
    var attempt by remember { mutableIntStateOf(0) }
    val source by rememberUpdatedState(Source(connection, quality, attempt))
    val sound by rememberUpdatedState(hasSound)

    VideoSurface(state, ratio, inList, onRetry = { attempt++ }, modifier, zoom, snapshots) { output ->
        var lastAttempt = source.attempt
        snapshotFlow { source }.collectLatest { current ->
            if (current.attempt != lastAttempt) current.connection.allowLogin()
            lastAttempt = current.attempt
            playLive(
                current.connection,
                current.quality,
                output,
                hasSound = { sound },
                onRatio = { ratio = it },
                onState = { state = it },
                onSize = { snapshots?.size = it },
                recorder,
            )
        }
    }
}

/** Null if the camera does not tell the size. */
val VideoFormat.ratio: Float? get() = if (width > 0 && height > 0) width.toFloat() / height else null

/** Plays until it is cancelled. After a network error, it connects again. */
private suspend fun playLive(
    connection: CameraConnection,
    quality: StreamQuality,
    output: VideoOutput,
    hasSound: () -> Boolean,
    onRatio: (Float) -> Unit,
    onState: (VideoState) -> Unit,
    /** The size of the video that is visible, or null when no frame is visible. */
    onSize: (IntSize?) -> Unit,
    recorder: LiveRecorder?,
) = withContext(Dispatchers.Default) {
    val retry = RetryDelay()
    while (true) {
        val failure = try {
            onState(VideoState.Note(R.string.connecting))
            onSize(null)
            val shown = AtomicBoolean(false)
            val size = AtomicReference<IntSize?>(null)
            val decoder = output.newDecoder {
                if (shown.compareAndSet(false, true)) {
                    retry.reset()
                    onState(VideoState.Showing)
                    onSize(size.get())
                }
            }
            val audio = AudioOutput(hasSound)
            try {
                val queue = LiveQueue()
                coroutineScope {
                    val decoding = launch {
                        while (true) {
                            when (val event = queue.next()) {
                                is Mp4Event.Header -> {
                                    event.video.ratio?.let(onRatio)
                                    size.set(event.video.run { if (width > 0 && height > 0) IntSize(width, height) else null })
                                    if (shown.get()) onSize(size.get())
                                    decoder.start(event.video)
                                }
                                is Mp4Event.Video -> decoder.feed(event)
                                is Mp4Event.Audio -> Unit
                            }
                        }
                    }
                    connection.use { client ->
                        client.live(quality).toMp4Samples().collect {
                            recorder?.feed(it)
                            // The sound does not wait in the queue of the video.
                            when (it) {
                                is Mp4Event.Audio -> audio.feed(it)
                                is Mp4Event.Header -> {
                                    audio.start(it.audio)
                                    queue.add(it)
                                }
                                is Mp4Event.Video -> queue.add(it)
                            }
                        }
                    }
                    decoding.cancel()
                }
            } finally {
                recorder?.end()
                audio.release()
                decoder.release()
            }
            VideoState.Failed(R.string.error_unreachable, retries = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: BcException) {
            cameraFailure(e, refusal = R.string.error_quality)
        } catch (_: Exception) {
            // The decoder also fails when its surface goes away. Then this coroutine is cancelled.
            currentCoroutineContext().ensureActive()
            VideoState.Failed(R.string.error_decoder, retries = true)
        }
        onState(failure)
        if (!failure.retries) return@withContext
        retry.await()
    }
}
