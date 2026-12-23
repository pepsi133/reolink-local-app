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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.reolinklocal.bc.BcException
import org.reolinklocal.bc.Spotlight

/**
 * The switch of the white light of a camera. A camera without such a light shows nothing here.
 *
 * The camera does not tell if the light is on, so the chip shows what this screen did last. It starts as off, and
 * goes off when the time of the camera for the light ends.
 */
@Composable
fun LightChip(camera: Camera) {
    val connection = (LocalContext.current.applicationContext as LocalApp).connections.of(camera)
    var light by remember(connection) { mutableStateOf<Spotlight?>(null) }
    var isOn by remember(connection) { mutableStateOf(false) }
    var isBusy by remember(connection) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(connection) {
        try {
            light = connection.use { it.spotlight() }
        } catch (_: BcException) {
            // No connection. The live picture shows the state of the connection.
        }
    }
    val secondsOn = light?.secondsOn ?: return
    LaunchedEffect(isOn) {
        // The camera switches the light off by itself after this time.
        if (isOn) {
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
