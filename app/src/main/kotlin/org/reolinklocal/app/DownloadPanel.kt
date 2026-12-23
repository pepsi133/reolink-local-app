package org.reolinklocal.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

/** The MP4 writer of Android uses 32-bit positions in the file. Keep some distance to that limit. */
private const val MAX_BYTES = 3_500_000_000L

/** Android 13 asks before it shows a notification, and Android 9 asks before it saves a file. */
private val PERMISSION = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> Manifest.permission.POST_NOTIFICATIONS
    Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> Manifest.permission.WRITE_EXTERNAL_STORAGE
    else -> null
}

/** Selects the time range of a download. The user moves the playback, and then takes over its time. */
@Composable
fun DownloadPanel(
    camera: Camera,
    playback: Playback,
    downloads: Downloads,
    range: TimeRange,
    onRange: (TimeRange) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val recordings = playback.recordings.orEmpty()
    val content = recordings.contentOf(range)
    val state by downloads.state.collectAsState()
    val start = {
        content.span?.let { downloads.start(camera, range, it, playback.quality) }
        onClose()
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Without the notification, the download works too.
        if (granted || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) start()
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Bound(R.string.selection_from, range.start, R.string.start_here, playback.position) {
            onRange(recordings.withStart(range, it))
        }
        Bound(R.string.selection_to, range.end, R.string.end_here, playback.position) {
            onRange(recordings.withEnd(range, it))
        }
        val length = "%d:%02d".format(content.seconds / 60, content.seconds % 60)
        val size = Formatter.formatShortFileSize(context, content.estimatedBytes)
        Text(
            when {
                content.span == null -> stringResource(R.string.range_empty)
                content.estimatedBytes > MAX_BYTES -> stringResource(R.string.range_too_long, size)
                else -> stringResource(R.string.range_content, length, size, stringResource(playback.quality.label))
            },
            Modifier.padding(vertical = 8.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val isMissing = PERMISSION != null &&
                        context.checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED
                    if (isMissing) request.launch(checkNotNull(PERMISSION)) else start()
                },
                enabled = content.span != null && content.estimatedBytes <= MAX_BYTES && state !is DownloadState.Running,
            ) { Text(stringResource(R.string.download)) }
            TextButton(onClose) { Text(stringResource(R.string.cancel)) }
        }
    }
}

@Composable
private fun Bound(label: Int, time: LocalDateTime, action: Int, position: LocalDateTime?, onSet: (LocalDateTime) -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(stringResource(label, time.format(CLOCK)), style = MaterialTheme.typography.titleMedium)
        TextButton({ position?.let(onSet) }, enabled = position != null) { Text(stringResource(action)) }
    }
}

/** The running or the last download. It shows nothing if there is none. */
@Composable
fun DownloadStatus(downloads: Downloads) {
    val state = downloads.state.collectAsState().value ?: return
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(state.title, style = MaterialTheme.typography.labelLarge)
            val text = when (state) {
                is DownloadState.Running -> stringResource(R.string.download_running, state.percent)
                is DownloadState.Saved -> stringResource(R.string.download_saved)
                is DownloadState.Failed ->
                    if (state.code == null) stringResource(state.message) else stringResource(state.message, state.code)
            }
            Text(text, style = MaterialTheme.typography.bodySmall)
            if (state is DownloadState.Running) LinearProgressIndicator({ state.percent / 100f }, Modifier.fillMaxWidth())
        }
        when (state) {
            is DownloadState.Running -> TextButton(downloads::cancel) { Text(stringResource(R.string.cancel)) }
            is DownloadState.Saved -> TextButton({
                val view = Intent(Intent.ACTION_VIEW).setDataAndType(state.files.first(), "video/mp4")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                try {
                    context.startActivity(view)
                } catch (_: ActivityNotFoundException) {
                    // The phone has no video player. The file is saved, so there is nothing to do.
                }
            }) { Text(stringResource(R.string.open)) }
            is DownloadState.Failed -> Unit
        }
        if (state !is DownloadState.Running) {
            TextButton(downloads::dismiss) { Text(stringResource(R.string.close)) }
        }
    }
}
