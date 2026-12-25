package org.reolinklocal.app

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Stop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import androidx.compose.foundation.background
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
    var isFull by rememberSaveable { mutableStateOf(false) }
    val zoom = remember { ZoomState() }
    val snapshots = remember { Snapshots() }
    val messages = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // The last known shape stays while the stream starts again, so that the screen does not rotate back and forth.
    var isWideVideo by remember { mutableStateOf(true) }
    LaunchedEffect(snapshots.size) { snapshots.size?.let { isWideVideo = it.width > it.height } }
    var isSaving by remember { mutableStateOf(false) }
    val recorder = remember(camera.id) { LiveRecorder(context, camera.name) }
    recorder.result?.let { result ->
        LaunchedEffect(result) {
            val text = when (result) {
                LiveRecorder.Result.SAVED -> R.string.record_saved
                LiveRecorder.Result.EMPTY -> R.string.record_empty
                LiveRecorder.Result.FAILED -> R.string.record_failed
            }
            // The message outlives this effect, which ends with the next line.
            scope.launch {
                messages.currentSnackbarData?.dismiss()
                messages.showSnackbar(context.getString(text))
            }
            recorder.dismiss()
        }
    }
    KeepScreenOn(true)
    FullScreen(isFull, landscape = isWideVideo)
    BackHandler(isFull) { isFull = false }
    Scaffold(
        snackbarHost = { SnackbarHost(messages) },
        topBar = {
            if (!isFull) TopAppBar(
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
            // The video stays the first child in both modes: its surface must not move to another parent.
            Box(
                Modifier.weight(1f, fill = isFull).background(if (isFull) Color.Black else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                // No sound of the camera during talk: the phone must not play back what the user says.
                LiveVideo(camera, quality, inList = false, hasSound = hasSound && !isTalking, zoom = zoom, snapshots = snapshots, recorder = recorder)
                AlarmBadges(camera, Modifier.align(Alignment.TopStart))
                recorder.startedAt?.let { RecordingTime(it, Modifier.align(Alignment.TopCenter).padding(8.dp)) }
                Row(Modifier.align(Alignment.BottomEnd).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    PictureButton(Icons.Default.PhotoCamera, R.string.snapshot, enabled = snapshots.size != null && !isSaving) {
                        // One picture at a time: a frame of a large camera needs much memory.
                        isSaving = true
                        scope.launch {
                            val saved = try {
                                snapshots.save(context, pictureName(camera.name))
                            } finally {
                                isSaving = false
                            }
                            messages.currentSnackbarData?.dismiss()
                            messages.showSnackbar(context.getString(if (saved) R.string.snapshot_saved else R.string.snapshot_failed))
                        }
                    }
                    if (recorder.startedAt == null) {
                        PictureButton(Icons.Default.FiberManualRecord, R.string.record, enabled = snapshots.size != null) {
                            recorder.start()
                        }
                    } else {
                        PictureButton(Icons.Default.Stop, R.string.record_stop, tint = Color.Red) {
                            // The end of the file is written to the storage, so this does not run on the main thread.
                            scope.launch(Dispatchers.IO) { recorder.stop() }
                        }
                    }
                    if (isFull) {
                        PictureButton(Icons.Default.FullscreenExit, R.string.full_screen_exit) { isFull = false }
                    } else {
                        PictureButton(Icons.Default.Fullscreen, R.string.full_screen) { isFull = true }
                    }
                }
            }
            // In full screen the controls stay in the composition, so they keep their state, but they are not shown.
            Column(Modifier.hiddenIf(isFull), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (item in StreamQuality.entries) {
                    FilterChip(item == quality, onClick = { quality = item }, label = { Text(stringResource(item.label)) })
                }
                FilterChip(hasSound, onClick = { hasSound = !hasSound }, label = { Text(stringResource(R.string.sound)) })
                LightChip(camera)
            }
            TalkButton(camera, Modifier.padding(bottom = 8.dp), onTalk = { isTalking = it })
            LensControls(camera)
            PanTiltPad(camera, Modifier.padding(vertical = 8.dp))
            }
        }
    }
}

/** With [hidden], the content takes no space, is not drawn and gets no touches. */
private fun Modifier.hiddenIf(hidden: Boolean): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    if (hidden) layout(0, 0) {} else layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** A button on top of the video. */
@Composable
private fun PictureButton(
    icon: ImageVector,
    @StringRes label: Int,
    enabled: Boolean = true,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    FilledIconButton(
        onClick,
        enabled = enabled,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = Color.Black.copy(alpha = 0.5f),
            contentColor = tint,
            disabledContainerColor = Color.Black.copy(alpha = 0.3f),
            disabledContentColor = Color.White.copy(alpha = 0.4f),
        ),
    ) {
        Icon(icon, stringResource(label))
    }
}

/** The length of the running recording, with a red dot. */
@Composable
private fun RecordingTime(startedAt: Long, modifier: Modifier) {
    var seconds by remember(startedAt) { mutableStateOf(0L) }
    LaunchedEffect(startedAt) {
        while (true) {
            seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
            delay(500)
        }
    }
    Row(
        modifier.background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(Icons.Default.FiberManualRecord, null, Modifier.size(12.dp), tint = Color.Red)
        Text("%d:%02d".format(seconds / 60, seconds % 60), color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

private val PICTURE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss")

fun pictureName(camera: String, time: LocalDateTime = LocalDateTime.now()): String {
    val safe = camera.map { if (it.isLetterOrDigit() || it in " -_") it else '_' }.joinToString("").trim()
    return "${safe.take(60)} ${time.format(PICTURE_TIME)}".trim()
}

/** Hides the system bars while [isOn]. With [landscape], the screen also turns to the wide side. */
@Composable
fun FullScreen(isOn: Boolean, landscape: Boolean) {
    val activity = LocalContext.current as? Activity ?: return
    if (isOn) {
        DisposableEffect(Unit) {
            val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
            onDispose { bars.show(WindowInsetsCompat.Type.systemBars()) }
        }
    }
    if (isOn && landscape) {
        DisposableEffect(Unit) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            onDispose { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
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
            if (camera != null) DevicePanel(camera)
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
