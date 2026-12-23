package org.reolinklocal.app

import androidx.compose.foundation.AndroidEmbeddedExternalSurface
import androidx.compose.foundation.AndroidExternalSurface
import androidx.compose.foundation.AndroidExternalSurfaceScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import org.reolinklocal.bc.BcException
import org.reolinklocal.bc.BcLoginException
import org.reolinklocal.bc.BcStatusException
import org.reolinklocal.bc.Mp4Event
import org.reolinklocal.bc.StreamQuality
import org.reolinklocal.bc.toMp4Samples

sealed interface LiveState {
    data object Connecting : LiveState
    data object Playing : LiveState
    class Failed(val message: Int, val code: Int? = null, val retries: Boolean) : LiveState
}

/** What a [LiveVideo] shows. A new value restarts the stream. */
private data class Source(val connection: CameraConnection, val quality: StreamQuality, val attempt: Int)

/**
 * Live video of one camera, with its state on top.
 *
 * [inList] selects a surface that scrolls and clips correctly. It uses more power than the normal one.
 */
@Composable
fun LiveVideo(camera: Camera, quality: StreamQuality, inList: Boolean, modifier: Modifier = Modifier) {
    val connection = (LocalContext.current.applicationContext as LocalApp).connections.of(camera)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var state by remember { mutableStateOf<LiveState>(LiveState.Connecting) }
    var ratio by remember { mutableFloatStateOf(16f / 9) }
    var attempt by remember { mutableIntStateOf(0) }
    val source by rememberUpdatedState(Source(connection, quality, attempt))

    Box(modifier.aspectRatio(ratio).background(Color.Black), contentAlignment = Alignment.Center) {
        // The surface stays the same when the source changes. Android 11 does not always create a second one.
        val onInit: AndroidExternalSurfaceScope.() -> Unit = {
            onSurface { surface, _, _ ->
                var decoder: VideoDecoder? = null
                // The system frees the surface right after this callback, so the decoder must stop inside it.
                surface.onDestroyed { decoder?.release() }
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    var lastAttempt = source.attempt
                    snapshotFlow { source }.collectLatest { current ->
                        if (current.attempt != lastAttempt) current.connection.allowLogin()
                        lastAttempt = current.attempt
                        playLive(
                            current.connection,
                            current.quality,
                            newDecoder = { onFrame -> VideoDecoder(surface, onFrame).also { decoder = it } },
                            onRatio = { ratio = it },
                            onState = { state = it },
                        )
                    }
                }
            }
        }
        if (inList) {
            AndroidEmbeddedExternalSurface(Modifier.fillMaxSize(), onInit = onInit)
        } else {
            AndroidExternalSurface(Modifier.fillMaxSize(), onInit = onInit)
        }
        LiveStateText(state, onRetry = { attempt++ })
    }
}

@Composable
private fun LiveStateText(state: LiveState, onRetry: () -> Unit) {
    val text = when (state) {
        LiveState.Playing -> return
        LiveState.Connecting -> stringResource(R.string.connecting)
        is LiveState.Failed ->
            if (state.code == null) stringResource(state.message) else stringResource(state.message, state.code)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text,
            Modifier.padding(horizontal = 12.dp),
            color = Color.White,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
        if (state is LiveState.Failed && !state.retries) {
            TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
    }
}

/** Plays until it is cancelled. After a network error, it connects again. */
private suspend fun playLive(
    connection: CameraConnection,
    quality: StreamQuality,
    newDecoder: (onFrame: () -> Unit) -> VideoDecoder,
    onRatio: (Float) -> Unit,
    onState: (LiveState) -> Unit,
) = withContext(Dispatchers.Default) {
    var wait = FIRST_WAIT
    while (true) {
        val failure = try {
            onState(LiveState.Connecting)
            var shown = false
            val decoder = newDecoder {
                if (!shown) {
                    shown = true
                    wait = FIRST_WAIT
                    onState(LiveState.Playing)
                }
            }
            try {
                connection.use { client ->
                    client.live(quality).toMp4Samples().collect { event ->
                        when (event) {
                            is Mp4Event.Header -> {
                                if (event.video.width > 0 && event.video.height > 0) {
                                    onRatio(event.video.width.toFloat() / event.video.height)
                                }
                                decoder.start(event.video)
                            }
                            is Mp4Event.Video -> decoder.feed(event)
                            is Mp4Event.Audio -> Unit
                        }
                    }
                }
            } finally {
                decoder.release()
            }
            LiveState.Failed(R.string.error_unreachable, retries = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: BcLoginException) {
            when (e.reason) {
                BcLoginException.Reason.BAD_CREDENTIALS -> LiveState.Failed(R.string.error_password, retries = false)
                BcLoginException.Reason.TOO_MANY_USERS -> LiveState.Failed(R.string.error_too_many, retries = true)
                else -> LiveState.Failed(R.string.error_login, e.status, retries = false)
            }
        } catch (e: BcStatusException) {
            LiveState.Failed(R.string.error_quality, e.status, retries = false)
        } catch (_: BcException) {
            LiveState.Failed(R.string.error_unreachable, retries = true)
        } catch (_: Exception) {
            // The decoder also fails when its surface goes away. Then this coroutine is cancelled.
            currentCoroutineContext().ensureActive()
            LiveState.Failed(R.string.error_decoder, retries = true)
        }
        onState(failure)
        if (!failure.retries) return@withContext
        delay(wait)
        wait = (wait * 2).coerceAtMost(MAX_WAIT)
    }
}

private const val FIRST_WAIT = 1_000L
private const val MAX_WAIT = 30_000L
