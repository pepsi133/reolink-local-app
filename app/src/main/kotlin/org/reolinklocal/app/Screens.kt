package org.reolinklocal.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.reolinklocal.bc.BcClient
import org.reolinklocal.bc.StreamQuality

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GridScreen(cameras: List<Camera>, onOpen: (Camera) -> Unit, onAdd: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.cameras)) },
                actions = { TextButton(onAdd) { Text(stringResource(R.string.add_camera)) } },
            )
        },
    ) { padding ->
        if (cameras.isEmpty()) {
            Text(stringResource(R.string.no_cameras), Modifier.padding(padding).padding(24.dp))
        }
        LazyVerticalGrid(
            GridCells.Adaptive(170.dp),
            Modifier.padding(padding).fillMaxSize().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(cameras, key = { it.id }) { camera ->
                Card(Modifier.clickable { onOpen(camera) }) {
                    LiveVideo(camera, StreamQuality.SUB, inList = true, Modifier.fillMaxWidth())
                    Text(camera.name, Modifier.padding(8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveScreen(camera: Camera, onPlayback: () -> Unit, onEdit: () -> Unit, onBack: () -> Unit) {
    var quality by rememberSaveable { mutableStateOf(StreamQuality.SUB) }
    KeepScreenOn(true)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(camera.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { TextButton(onBack) { Text(stringResource(R.string.back)) } },
                actions = {
                    TextButton(onPlayback) { Text(stringResource(R.string.recordings)) }
                    TextButton(onEdit) { Text(stringResource(R.string.edit)) }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            LiveVideo(camera, quality, inList = false, Modifier.weight(1f, fill = false))
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (item in StreamQuality.entries) {
                    FilterChip(item == quality, onClick = { quality = item }, label = { Text(stringResource(item.label)) })
                }
            }
        }
    }
}

@Composable
fun KeepScreenOn(isOn: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, isOn) {
        view.keepScreenOn = isOn
        onDispose { view.keepScreenOn = false }
    }
}

val StreamQuality.label: Int
    get() = when (this) {
        StreamQuality.MAIN -> R.string.quality_main
        StreamQuality.EXTERN -> R.string.quality_extern
        StreamQuality.SUB -> R.string.quality_sub
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(camera: Camera?, onSave: (Camera) -> Unit, onDelete: (Camera) -> Unit, onBack: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(camera?.name.orEmpty()) }
    var host by rememberSaveable { mutableStateOf(camera?.host.orEmpty()) }
    var port by rememberSaveable { mutableStateOf((camera?.port ?: BcClient.DEFAULT_PORT).toString()) }
    var user by rememberSaveable { mutableStateOf(camera?.user.orEmpty()) }
    // Not saveable: the system would write the password to its own storage.
    val password = remember { TextFieldState(camera?.password.orEmpty()) }
    var asksDelete by remember { mutableStateOf(false) }
    val portNumber = port.toIntOrNull()?.takeIf { it in 1..65535 }
    val isComplete = host.isNotBlank() && user.isNotEmpty() && portNumber != null
    val save = {
        if (portNumber != null) {
            val address = host.trim()
            val title = name.trim().ifEmpty { address }
            val secret = password.text.toString()
            onSave(
                if (camera == null) {
                    Camera(name = title, host = address, port = portNumber, user = user, password = secret)
                } else {
                    Camera(camera.id, title, address, portNumber, user, secret)
                },
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (camera == null) R.string.add_camera else R.string.edit_camera)) },
                navigationIcon = { TextButton(onBack) { Text(stringResource(R.string.back)) } },
                // In the bar, because the keyboard hides the end of the form.
                actions = { TextButton(save, enabled = isComplete) { Text(stringResource(R.string.save)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Field(name, { name = it }, R.string.name)
            Field(host, { host = it }, R.string.host, KeyboardType.Uri)
            Field(port, { port = it }, R.string.port, KeyboardType.Number)
            Field(user, { user = it }, R.string.user, KeyboardType.Ascii)
            OutlinedSecureTextField(password, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.password)) })
            if (camera != null) TextButton({ asksDelete = true }) { Text(stringResource(R.string.delete)) }
        }
    }
    if (asksDelete && camera != null) {
        AlertDialog(
            onDismissRequest = { asksDelete = false },
            text = { Text(stringResource(R.string.delete_question)) },
            confirmButton = { TextButton({ onDelete(camera) }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ asksDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: Int, type: KeyboardType = KeyboardType.Text) {
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false, imeAction = ImeAction.Next),
    )
}
