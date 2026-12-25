package org.reolinklocal.app

import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.reolinklocal.bc.BcException
import org.reolinklocal.bc.BcLoginException
import org.reolinklocal.bc.BcStatusException
import org.reolinklocal.bc.Spotlight

/**
 * The switch of the white light of a camera. A camera without such a light shows nothing here.
 *
 * The chip follows the reports of the camera, so it also shows a switch by the camera itself or by another app. The
 * camera reports its state at the start or only when the light changes. Without a report, the chip shows what this screen did last. It then
 * starts as off, and goes off when the time of the camera for the light ends.
 */
@Composable
fun LightChip(camera: Camera) {
    val connection = (LocalContext.current.applicationContext as LocalApp).connections.of(camera)
    var light by remember(connection) { mutableStateOf<Spotlight?>(null) }
    var isOn by remember(connection) { mutableStateOf(false) }
    /** True while the last report of the camera said that the light is on. Only then its "off" is sure to come. */
    var cameraSaysOn by remember(connection) { mutableStateOf(false) }
    var isBusy by remember(connection) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(connection) {
        try {
            light = connection.use { it.spotlight() }
        } catch (_: BcException) {
            // No connection. The live picture shows the state of the connection.
        }
    }
    val secondsOn = light?.secondsOn ?: return
    LaunchedEffect(connection) {
        // Only while the screen shows. A hidden app must not keep the session open.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val retry = RetryDelay()
            while (true) {
                try {
                    connection.use { client ->
                        client.lightStates().collect {
                            retry.reset()
                            cameraSaysOn = it
                            isOn = it
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: BcLoginException) {
                    // The live picture shows the refusal and waits for the user. Never repeat a login here.
                    return@repeatOnLifecycle
                } catch (_: BcStatusException) {
                    // The camera does not send its state.
                    return@repeatOnLifecycle
                } catch (_: Exception) {
                    // No connection. The live picture shows that, and connects again.
                    currentCoroutineContext().ensureActive()
                } finally {
                    cameraSaysOn = false
                }
                retry.await()
            }
        }
    }
    LaunchedEffect(isOn, cameraSaysOn) {
        // The camera switches the light off by itself after this time. If it reported "on", wait for its "off".
        if (isOn && !cameraSaysOn) {
            delay(secondsOn * 1_000L)
            isOn = false
        }
    }
    FilterChip(
        isOn,
        enabled = !isBusy,
        onClick = {
            val next = !isOn
            isBusy = true
            scope.launch {
                try {
                    connection.use { it.setSpotlight(next) }
                    isOn = next
                    if (!next) cameraSaysOn = false
                } catch (_: BcException) {
                    // The camera refused, or the connection broke. The chip keeps its state.
                } finally {
                    isBusy = false
                }
            }
        },
        label = { Text(stringResource(R.string.light)) },
    )
}
