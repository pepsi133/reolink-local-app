package org.reolinklocal.app

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.reolinklocal.bc.BcClient
import org.reolinklocal.bc.BcException
import org.reolinklocal.bc.BcLoginException
import org.reolinklocal.bc.PtzDirection
import org.reolinklocal.bc.PtzPreset
import java.util.concurrent.atomic.AtomicInteger

/**
 * Four buttons that turn a camera with a pan and tilt motor. Other cameras show nothing here.
 *
 * The camera turns while the user holds a button. A short tap gives a small step.
 */
@Composable
fun PanTiltPad(camera: Camera, modifier: Modifier = Modifier) {
    val connection = (LocalContext.current.applicationContext as LocalApp).connections.of(camera)
    var canTurn by remember(connection) { mutableStateOf(false) }
    // A flow and not a Compose state: the stop must go out also when this screen does not draw.
    val holder = remember(connection) { MutableStateFlow<PtzDirection?>(null) }
    val held by holder.collectAsState()
    val presses = remember(connection) { AtomicInteger() }
    var hasFailed by remember(connection) { mutableStateOf(false) }

    LaunchedEffect(connection) {
        // The first try can fail while the live picture still connects.
        val retry = RetryDelay()
        repeat(ABILITY_TRIES) {
            try {
                canTurn = connection.use { it.deviceInfo.hasPanTilt }
                return@LaunchedEffect
            } catch (_: BcLoginException) {
                return@LaunchedEffect
            } catch (_: BcException) {
                retry.await()
            }
        }
    }
    LaunchedEffect(connection) {
        // collectLatest waits for the stop of the last turn before it starts the next turn.
        holder.collectLatest { direction ->
            if (direction == null) return@collectLatest
            try {
                connection.use { it.turn(direction, TURN_SPEED) }
                // A lost release of the button must not turn the camera to the end of its range.
                delay(LONGEST_TURN)
                holder.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                hasFailed = true
            } finally {
                // The camera turns until it gets the stop. So the stop goes out also when this screen closes.
                withContext(NonCancellable) {
                    var isSent = false
                    var tries = 0
                    while (!isSent && tries++ < STOP_TRIES) {
                        isSent = withTimeoutOrNull(STOP_TIMEOUT) {
                            try {
                                connection.use { it.stopTurn() }
                                true
                            } catch (_: Exception) {
                                delay(STOP_RETRY)
                                false
                            }
                        } == true
                    }
                    if (!isSent) hasFailed = true
                }
            }
        }
    }
    // The pointer events stop when the app goes to the background. The camera must stop too.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { holder.value = null }
    if (!canTurn) return

    @Composable
    fun Arrow(direction: PtzDirection, label: Int, turns: Float) {
        val colors = MaterialTheme.colorScheme
        val isActive = held == direction
        val description = stringResource(label)
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(if (isActive) colors.primary else colors.secondaryContainer)
                .semantics {
                    role = Role.Button
                    contentDescription = description
                }
                .pointerInput(connection, direction) {
                    detectTapGestures(onPress = {
                        hasFailed = false
                        val press = presses.incrementAndGet()
                        holder.value = direction
                        val start = SystemClock.elapsedRealtime()
                        try {
                            tryAwaitRelease()
                            // A tap is shorter than the time that the command needs to reach the camera.
                            val rest = SHORTEST_TURN - (SystemClock.elapsedRealtime() - start)
                            if (rest > 0) delay(rest)
                        } finally {
                            // A newer press owns the turn now.
                            if (presses.get() == press) holder.value = null
                        }
                    })
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.KeyboardArrowUp,
                contentDescription = null,
                Modifier.rotate(turns),
                tint = if (isActive) colors.onPrimary else colors.onSecondaryContainer,
            )
        }
    }

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Arrow(PtzDirection.UP, R.string.turn_up, 0f)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Arrow(PtzDirection.LEFT, R.string.turn_left, 270f)
            Spacer(Modifier.size(56.dp))
            Arrow(PtzDirection.RIGHT, R.string.turn_right, 90f)
        }
        Arrow(PtzDirection.DOWN, R.string.turn_down, 180f)
        if (hasFailed) Text(stringResource(R.string.turn_failed), Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.error)
        SavedPositions(camera)
    }
}

/**
 * The positions that are saved in the camera: a tap turns the camera there. The user can save the present position
 * and delete a saved one. Both change the configuration of the camera, so the delete asks first.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SavedPositions(camera: Camera) {
    val connection = (LocalContext.current.applicationContext as LocalApp).connections.of(camera)
    /** Null until the camera gave its list. */
    var presets by remember(connection) { mutableStateOf<List<PtzPreset>?>(null) }
    var changes by remember(connection) { mutableIntStateOf(0) }
    var hasFailed by remember(connection) { mutableStateOf(false) }
    var isNaming by remember(connection) { mutableStateOf(false) }
    var toDelete by remember(connection) { mutableStateOf<PtzPreset?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(connection, changes) {
        // The first try can fail while the live picture still connects.
        val retry = RetryDelay()
        repeat(ABILITY_TRIES) {
            try {
                presets = connection.use { it.presets() }
                return@LaunchedEffect
            } catch (_: BcLoginException) {
                return@LaunchedEffect
            } catch (_: BcException) {
                // After a change, the old list stays until the camera answers.
                retry.await()
            }
        }
    }
    fun change(action: suspend (BcClient) -> Unit) {
        hasFailed = false
        scope.launch {
            try {
                connection.use { action(it) }
            } catch (_: BcException) {
                hasFailed = true
            }
            changes++
        }
    }

    FlowRow(
        Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        for (preset in presets.orEmpty()) {
            InputChip(
                selected = false,
                onClick = { change { it.goTo(preset) } },
                label = { Text(preset.name) },
                trailingIcon = {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button) { toDelete = preset },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Close, stringResource(R.string.position_delete, preset.name), Modifier.size(18.dp))
                    }
                },
            )
        }
        // Without the list of the camera, a new position could replace one that exists.
        if (presets != null) AssistChip({ isNaming = true }, label = { Text(stringResource(R.string.position_save)) })
    }
    if (hasFailed) Text(stringResource(R.string.position_failed), color = MaterialTheme.colorScheme.error)

    if (isNaming) {
        var name by remember { mutableStateOf("") }
        val isValid = name.isNotBlank() && presets.orEmpty().none { it.name == name.trim() }
        AlertDialog(
            onDismissRequest = { isNaming = false },
            title = { Text(stringResource(R.string.position_save)) },
            text = {
                OutlinedTextField(
                    name,
                    { name = it.take(BcClient.PTZ_PRESET_NAME_LENGTH).dropLastWhile(Char::isHighSurrogate) },
                    label = { Text(stringResource(R.string.position_name)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    {
                        val saved = name.trim()
                        isNaming = false
                        change { client ->
                            // Read the list again: this screen or another app can have changed it.
                            val now = client.presets()
                            presets = now
                            val id = freePlace(now)
                            if (id == null || now.any { it.name == saved }) hasFailed = true else client.savePreset(id, saved)
                        }
                    },
                    enabled = isValid,
                ) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton({ isNaming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    toDelete?.let { preset ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(stringResource(R.string.position_delete, preset.name)) },
            text = { Text(stringResource(R.string.position_delete_text)) },
            confirmButton = {
                TextButton({
                    toDelete = null
                    change { it.deletePreset(preset) }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton({ toDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** The first id that no saved position uses. The ids start at 1, because one tested camera took that. */
internal fun freePlace(presets: List<PtzPreset>): Int? =
    (1 until BcClient.PTZ_PRESET_PLACES).firstOrNull { id -> presets.none { it.id == id } }

/** From the range 1 to 64. A slow speed makes a small step possible. */
private const val TURN_SPEED = 16
private const val SHORTEST_TURN = 300L
private const val LONGEST_TURN = 20_000L
private const val STOP_TRIES = 3
private const val STOP_RETRY = 500L
/** For one try. It has room for a new connection and its login. */
private const val STOP_TIMEOUT = 6_000L
