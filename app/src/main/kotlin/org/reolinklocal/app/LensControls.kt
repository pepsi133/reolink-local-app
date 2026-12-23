package org.reolinklocal.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.reolinklocal.bc.BcClient
import org.reolinklocal.bc.BcException
import org.reolinklocal.bc.LensRange
import org.reolinklocal.bc.LensState
import kotlin.math.roundToInt

/** Zoom and focus of a camera with a motorized lens. Other cameras show nothing here. */
@Composable
fun LensControls(camera: Camera, modifier: Modifier = Modifier) {
    val connection = (LocalContext.current.applicationContext as LocalApp).connections.of(camera)
    var lens by remember(connection) { mutableStateOf<LensState?>(null) }
    var moves by remember(connection) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(connection, moves) {
        // After a move, the camera focuses by itself for some seconds. Read again to show where the lens stopped.
        repeat(if (moves == 0) 1 else READS_AFTER_MOVE) {
            if (moves != 0) delay(READ_INTERVAL)
            try {
                lens = connection.use { it.lens() }
            } catch (_: BcException) {
                // No motorized lens, or no connection. The live picture shows the state of the connection.
            }
        }
    }
    fun move(action: suspend (BcClient) -> Unit) {
        scope.launch {
            try {
                connection.use { action(it) }
            } catch (_: BcException) {
                // The next read shows the real position.
            }
            moves++
        }
    }

    val state = lens ?: return
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        state.zoom?.let { range -> LensSlider(R.string.zoom, range, step = 1) { position -> move { it.moveZoom(position) } } }
        state.focus?.let { range ->
            val step = ((range.max - range.min) / FOCUS_STEPS).coerceAtLeast(1)
            LensSlider(R.string.focus, range, step) { position -> move { it.moveFocus(position) } }
        }
    }
}

/** The lens moves when the user lets go of the slider, because each move takes the camera some seconds. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LensSlider(label: Int, range: LensRange, step: Int, onMove: (Int) -> Unit) {
    val state = remember(range.position, range.min, range.max) {
        SliderState(range.position.toFloat(), steps = 0, range.min.toFloat()..range.max.toFloat())
    }
    fun stepTo(change: Int) {
        val position = (state.value.roundToInt() + change).coerceIn(range.min, range.max)
        state.value = position.toFloat()
        onMove(position)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.width(56.dp))
        TextButton({ stepTo(-step) }) { Text("−") }
        Slider(
            state,
            { state.value = it },
            Modifier.weight(1f),
            onValueChangeFinished = { onMove(state.value.roundToInt()) },
        )
        TextButton({ stepTo(step) }) { Text("+") }
    }
}

private const val READS_AFTER_MOVE = 6
private const val READ_INTERVAL = 2_000L
private const val FOCUS_STEPS = 100
