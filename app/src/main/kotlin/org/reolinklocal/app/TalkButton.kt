package org.reolinklocal.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.reolinklocal.bc.BcClient
import org.reolinklocal.bc.BcException
import org.reolinklocal.bc.BcLoginException
import java.io.IOException

/**
 * Hold it to talk through the speaker of the camera. A camera without a speaker shows nothing here.
 *
 * The microphone records only while the user holds the button. [onTalk] tells if the user holds it, so that the
 * screen can turn off the sound of the camera for that time.
 */
@Composable
fun TalkButton(camera: Camera, modifier: Modifier = Modifier, onTalk: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val connection = (context.applicationContext as LocalApp).connections.of(camera)
    var canTalk by remember(connection) { mutableStateOf(false) }
    var isHeld by remember(connection) { mutableStateOf(false) }
    /** True from the press until the camera got the last sound. This is longer than the press. */
    var isTalking by remember(connection) { mutableStateOf(false) }
    /** Not null after a failure, until the next press. */
    var problem by remember(connection) { mutableStateOf<Int?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        problem = if (granted) null else R.string.talk_no_permission
    }

    LaunchedEffect(connection) {
        // The first try can fail while the live picture still connects.
        val retry = RetryDelay()
        repeat(ABILITY_TRIES) {
            try {
                canTalk = connection.use { it.canTalk() }
                return@LaunchedEffect
            } catch (_: BcLoginException) {
                return@LaunchedEffect
            } catch (_: BcException) {
                retry.await()
            }
        }
    }
    LaunchedEffect(connection, isTalking) {
        if (!isTalking) return@LaunchedEffect
        try {
            // The flow reads the state itself. It must stop also when this screen does not draw.
            connection.use { it.talk(microphone { isHeld }) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The camera refused the talk, the connection broke, or the microphone is in use.
            currentCoroutineContext().ensureActive()
            problem = R.string.talk_failed
        } finally {
            isTalking = false
        }
    }
    // A press during the end of the last talk starts a new talk when that one is done.
    LaunchedEffect(isHeld, isTalking) {
        if (isHeld && !isTalking && problem == null) isTalking = true
    }
    LaunchedEffect(isHeld) { onTalk(isHeld) }
    DisposableEffect(Unit) { onDispose { onTalk(false) } }
    // The pointer events stop when the app goes to the background. The microphone must stop too.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { isHeld = false }
    if (!canTalk) return

    val colors = MaterialTheme.colorScheme
    val text = problem ?: when {
        isHeld -> R.string.talking
        isTalking -> R.string.talk_ends
        else -> R.string.talk
    }
    val isActive = isHeld && problem == null
    Text(
        stringResource(text),
        modifier
            .clip(RoundedCornerShape(24.dp))
            .background(if (isActive) colors.primary else colors.secondaryContainer)
            .semantics { role = Role.Button }
            .pointerInput(connection) {
                detectTapGestures(onPress = {
                    val granted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        permission.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        problem = null
                        isHeld = true
                        try {
                            tryAwaitRelease()
                        } finally {
                            isHeld = false
                        }
                    }
                })
            }
            .padding(horizontal = 24.dp, vertical = 12.dp),
        color = if (isActive) colors.onPrimary else colors.onSecondaryContainer,
    )
}

/**
 * The sound of the microphone in the format of [BcClient.talk], while [isOn] is true.
 *
 * The caller must have the permission to record.
 */
@SuppressLint("MissingPermission")
private fun microphone(isOn: () -> Boolean): Flow<ShortArray> = flow {
    // After a short tap, the microphone does not open at all.
    if (!isOn()) return@flow
    val rate = BcClient.TALK_RATE
    val smallest = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    // This source removes the echo of the phone speaker, which can play the sound of the camera at the same time.
    val recorder = AudioRecord(
        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        rate,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
        maxOf(smallest, BUFFERED_RECORDS * BcClient.TALK_SAMPLES * 2),
    )
    try {
        if (recorder.state != AudioRecord.STATE_INITIALIZED) throw IOException("The microphone is not available")
        recorder.startRecording()
        while (isOn()) {
            val block = ShortArray(BcClient.TALK_SAMPLES)
            var filled = 0
            while (filled < block.size) {
                val count = recorder.read(block, filled, block.size - filled)
                if (count <= 0) throw IOException("The microphone stopped with code $count")
                filled += count
            }
            emit(block)
        }
    } finally {
        recorder.release()
    }
}.flowOn(Dispatchers.IO).buffer(WAITING_RECORDS, BufferOverflow.DROP_OLDEST)

private const val BUFFERED_RECORDS = 4

/** On a slow network, old sound is dropped. The camera must not play it seconds late. */
private const val WAITING_RECORDS = 2
internal const val ABILITY_TRIES = 5
