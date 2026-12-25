package org.reolinklocal.app

import android.view.Surface
import androidx.annotation.StringRes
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.reolinklocal.bc.BcException
import org.reolinklocal.bc.BcLoginException
import org.reolinklocal.bc.BcStatusException

sealed interface VideoState {
    /** Nothing to say: the picture is visible. */
    data object Showing : VideoState

    class Note(@StringRes val message: Int) : VideoState

    class Failed(@StringRes val message: Int, val code: Int? = null, val retries: Boolean) : VideoState
}

/** The place where the video goes. Only one decoder can use it at a time. */
class VideoOutput(private val surface: Surface) {
    private var decoder: VideoDecoder? = null

    @Synchronized
    fun newDecoder(showAt: (Long) -> Long? = { 0 }, onFrameShown: (Long) -> Unit): VideoDecoder {
        decoder?.release()
        return VideoDecoder(surface, showAt, onFrameShown).also { decoder = it }
    }

    @Synchronized
    fun release() {
        decoder?.release()
    }
}

/**
 * A video with its state on top. [play] runs while the screen is visible, and is cancelled when it is not.
 *
 * The surface stays the same until this composable goes away. Android 11 does not always create a second one, so
 * [play] must handle a change of the source by itself.
 *
 * [inList] selects a surface that scrolls and clips correctly. It uses more power than the normal one.
 */
@Composable
fun VideoSurface(
    state: VideoState,
    ratio: Float,
    inList: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    zoom: ZoomState? = null,
    snapshots: Snapshots? = null,
    play: suspend (VideoOutput) -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val gestures = if (zoom == null) Modifier else Modifier.clipToBounds().zoomGestures(zoom)
    val picture = if (zoom == null) Modifier.fillMaxSize() else Modifier.fillMaxSize().zoomed(zoom)
    Box(modifier.aspectRatio(ratio).background(Color.Black).then(gestures), contentAlignment = Alignment.Center) {
        val onInit: AndroidExternalSurfaceScope.() -> Unit = {
            onSurface { surface, _, _ ->
                val output = VideoOutput(surface)
                snapshots?.surface = surface
                // The system frees the surface right after this callback, so the decoder must stop inside it.
                surface.onDestroyed {
                    snapshots?.surface = null
                    output.release()
                }
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { play(output) }
            }
        }
        if (inList) {
            AndroidEmbeddedExternalSurface(picture, onInit = onInit)
        } else {
            AndroidExternalSurface(picture, onInit = onInit)
        }
        StateText(state, onRetry)
    }
}

@Composable
private fun StateText(state: VideoState, onRetry: () -> Unit) {
    val text = when (state) {
        VideoState.Showing -> return
        is VideoState.Note -> stringResource(state.message)
        is VideoState.Failed ->
            if (state.code == null) stringResource(state.message) else stringResource(state.message, state.code)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text,
            Modifier.background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 12.dp, vertical = 4.dp),
            color = Color.White,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
        if (state is VideoState.Failed && !state.retries) {
            TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
    }
}

/** What the user sees for an error of the camera. [refusal] is the text for a request that the camera refused. */
fun cameraFailure(e: BcException, @StringRes refusal: Int): VideoState.Failed = when (e) {
    is BcLoginException -> when (e.reason) {
        BcLoginException.Reason.BAD_CREDENTIALS -> VideoState.Failed(R.string.error_password, retries = false)
        BcLoginException.Reason.TOO_MANY_USERS -> VideoState.Failed(R.string.error_too_many, retries = true)
        else -> VideoState.Failed(R.string.error_login, e.status, retries = false)
    }
    is BcStatusException -> VideoState.Failed(refusal, e.status, retries = false)
    else -> VideoState.Failed(R.string.error_unreachable, retries = true)
}

/** Wait times between two tries to connect. */
class RetryDelay {
    private var next = FIRST

    fun reset() {
        next = FIRST
    }

    suspend fun await() {
        delay(next)
        next = (next * 2).coerceAtMost(MAX)
    }

    private companion object {
        const val FIRST = 1_000L
        const val MAX = 30_000L
    }
}
