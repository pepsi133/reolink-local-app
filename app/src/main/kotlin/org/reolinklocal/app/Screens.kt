package org.reolinklocal.app

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.reolinklocal.bc.BcClient
import org.reolinklocal.bc.BcException
import org.reolinklocal.bc.BcLoginException
import org.reolinklocal.bc.ShareLink
import org.reolinklocal.bc.StreamQuality

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GridScreen(cameras: List<Camera>, onOpen: (Camera) -> Unit, onAdd: () -> Unit, onAddSeveral: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.cameras)) },
                actions = {
                    TextButton(onAddSeveral) { Text(stringResource(R.string.add_several)) }
                    TextButton(onAdd) { Text(stringResource(R.string.add_camera)) }
                },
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
                    Box {
                        LiveVideo(camera, StreamQuality.SUB, inList = true, Modifier.fillMaxWidth())
                        AlarmBadges(camera, Modifier.align(Alignment.TopStart))
                    }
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
    var hasSound by rememberSaveable { mutableStateOf(false) }
    var isTalking by remember { mutableStateOf(false) }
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
            Box(Modifier.weight(1f, fill = false)) {
                // No sound of the camera during talk: the phone must not play back what the user says.
                LiveVideo(camera, quality, inList = false, hasSound = hasSound && !isTalking)
                AlarmBadges(camera, Modifier.align(Alignment.TopStart))
            }
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (item in StreamQuality.entries) {
                    FilterChip(item == quality, onClick = { quality = item }, label = { Text(stringResource(item.label)) })
                }
                FilterChip(hasSound, onClick = { hasSound = !hasSound }, label = { Text(stringResource(R.string.sound)) })
                LightChip(camera)
            }
            TalkButton(camera, Modifier.padding(bottom = 8.dp), onTalk = { isTalking = it })
            LensControls(camera)
        }
    }
}

/** The screen can go off again when no part of the app wants to keep it on. */
@Composable
fun KeepScreenOn(isOn: Boolean) {
    if (isOn) Spacer(Modifier.keepScreenOn())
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
    val account = camera?.takeIf { !it.isShared }
    var user by rememberSaveable { mutableStateOf(account?.user.orEmpty()) }
    // Not saveable: the system would write the secrets to its own storage.
    val password = remember { TextFieldState(account?.password.orEmpty()) }
    var link by remember { mutableStateOf("") }
    val linkKey = remember { TextFieldState() }
    var usesLink by rememberSaveable { mutableStateOf(camera?.isShared == true) }
    var isRedeeming by remember { mutableStateOf(false) }
    var linkError by remember { mutableStateOf<VideoState.Failed?>(null) }
    val scope = rememberCoroutineScope()
    var asksDelete by remember { mutableStateOf(false) }
    val portNumber = port.toIntOrNull()?.takeIf { it in 1..65535 }
    // Without a new link, a shared camera keeps its account.
    val keepsShare = camera?.isShared == true && link.isBlank()
    val hasLogin = if (usesLink) keepsShare || (link.isNotBlank() && linkKey.text.isNotEmpty()) else user.isNotEmpty()
    val isComplete = host.isNotBlank() && hasLogin && portNumber != null && !isRedeeming
    fun saveAs(loginName: String, secret: String, isShared: Boolean, deviceName: String = "") {
        val address = host.trim()
        val title = name.trim().ifEmpty { deviceName }.ifEmpty { address }
        onSave(Camera(camera?.id ?: newCameraId(), title, address, portNumber ?: return, loginName, secret, isShared))
    }
    suspend fun redeem(port: Int) {
        val content = ShareLink.open(link, linkKey.text.toString())
        if (content == null) {
            linkError = VideoState.Failed(R.string.error_link_key, retries = false)
            return
        }
        try {
            val shared = BcClient.redeem(host.trim(), content.authCode, Build.MODEL, port)
            saveAs(shared.user, shared.accessKey, isShared = true, content.deviceName)
        } catch (e: BcLoginException) {
            linkError = VideoState.Failed(R.string.error_link_refused, e.status, retries = false)
        } catch (_: BcException) {
            linkError = VideoState.Failed(R.string.error_link_connection, retries = false)
        }
    }
    val save: () -> Unit = {
        when {
            portNumber == null -> Unit
            !usesLink -> saveAs(user, password.text.toString(), isShared = false)
            camera != null && keepsShare -> saveAs(camera.user, camera.password, isShared = true)
            else -> scope.launch {
                isRedeeming = true
                linkError = null
                // The camera accepts a code once. If the user leaves the screen now, the account must not get lost.
                withContext(NonCancellable) { redeem(portNumber) }
                isRedeeming = false
            }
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!usesLink, { usesLink = false }, { Text(stringResource(R.string.login_account)) })
                FilterChip(usesLink, { usesLink = true }, { Text(stringResource(R.string.login_link)) })
            }
            if (usesLink) {
                Text(stringResource(if (camera?.isShared == true) R.string.link_replace_help else R.string.link_help))
                Field(link, { link = it }, R.string.share_link, KeyboardType.Uri)
                SecureField(linkKey, R.string.link_key)
                if (isRedeeming) Text(stringResource(R.string.connecting))
                linkError?.let { Text(stringResource(it.message, it.code ?: 0), color = MaterialTheme.colorScheme.error) }
            } else {
                Field(user, { user = it }, R.string.user, KeyboardType.Ascii)
                SecureField(password, R.string.password)
            }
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
private fun SecureField(state: TextFieldState, label: Int) =
    OutlinedSecureTextField(state, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) })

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
