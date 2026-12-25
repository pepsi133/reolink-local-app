package org.reolinklocal.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import org.reolinklocal.bc.BcClient
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import org.reolinklocal.bc.Recording
import org.reolinklocal.bc.StreamQuality
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val JUMP_SECONDS = 10L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaybackScreen(camera: Camera, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as LocalApp
    val connection = app.connections.of(camera)
    val playback = remember(connection) { Playback(connection) }
    val context = LocalContext.current
    val thumbnails = remember(camera) { Thumbnails(context.applicationContext, app.connections.separate(camera)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(thumbnails) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { thumbnails.run() } }
    var dragTime by remember { mutableStateOf<LocalDateTime?>(null) }
    /** Not null while the user selects a range for a download. */
    var range by remember(playback.day) { mutableStateOf<TimeRange?>(null) }
    var showsCalendar by remember { mutableStateOf(false) }
    /** The list and the timeline show only recordings with one of these triggers. Empty: all recordings. */
    var filter by remember(playback.day) { mutableStateOf(emptySet<Trigger>()) }
    val day = playback.day
    val recordings = playback.recordings.orEmpty()
    val present = remember(recordings) { Trigger.entries.filter { trigger -> recordings.any { trigger.wire in it.triggers } } }
    // A trigger that the list does not have cannot filter it. Its chip is not there, so the user cannot turn it off.
    val active = if (present.size < 2) emptySet() else filter intersect present.toSet()
    KeepScreenOn(playback.plays && playback.state is VideoState.Showing)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(camera.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { TextButton(onBack) { Text(stringResource(R.string.back)) } },
                actions = {
                    TextButton({ showsCalendar = true }, enabled = day != null) {
                        Text(day?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)).orEmpty())
                    }
                },
            )
        },
    ) { padding ->
        VideoAndPanel(
            Modifier.padding(padding),
            video = {
                VideoSurface(playback.state, playback.ratio, inList = false, playback::retry, play = playback::run)
            },
            panel = {
                Column {
                    Controls(playback, dragTime ?: playback.position, onDownload = {
                        range = playback.position?.let { time ->
                            playback.recordings?.run { indexFrom(time)?.let { this[it] } ?: lastOrNull() }?.range
                        }
                    })
                    if (day != null) {
                        Timeline(
                            day,
                            playback.recordings.orEmpty(),
                            playback.position,
                            range,
                            active,
                            onDrag = { dragTime = it },
                            onSeek = playback::seek,
                            Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 8.dp),
                        )
                    }
                    DownloadStatus(app.downloads)
                    range?.let { selected ->
                        DownloadPanel(camera, playback, app.downloads, selected, { range = it }, onClose = { range = null })
                    } ?: run {
                        TriggerFilter(present, active, onChange = { filter = it })
                        val shown = remember(recordings, active) { recordings.filter { it.matches(active) } }
                        Recordings(shown, playback.position, thumbnails, onSelect = { playback.seek(it.start) })
                    }
                }
            },
        )
    }
    if (showsCalendar && day != null) {
        CalendarDialog(playback, day, onClose = { showsCalendar = false })
    }
}

/**
 * The panel is below the video, or next to it on a wide screen. This is one layout for both, because the video
 * surface must not move to another parent when the phone rotates.
 */
@Composable
private fun VideoAndPanel(modifier: Modifier, video: @Composable () -> Unit, panel: @Composable () -> Unit) {
    Layout(listOf(video, panel), modifier) { (videos, panels), constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val isWide = width > height
        val placedVideo = videos.first().measure(
            Constraints(maxWidth = if (isWide) width * 3 / 5 else width, maxHeight = if (isWide) height else height / 2),
        )
        val panelWidth = if (isWide) width - placedVideo.width else width
        val panelHeight = if (isWide) height else height - placedVideo.height
        val placedPanel = panels.first().measure(Constraints.fixed(panelWidth, panelHeight))
        layout(width, height) {
            if (isWide) {
                placedVideo.place(0, (height - placedVideo.height) / 2)
                placedPanel.place(placedVideo.width, 0)
            } else {
                placedVideo.place((width - placedVideo.width) / 2, 0)
                placedPanel.place(0, placedVideo.height)
            }
        }
    }
}

@Composable
private fun Controls(playback: Playback, time: LocalDateTime?, onDownload: () -> Unit) {
    val isReady = playback.position != null
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton({ playback.jump(-JUMP_SECONDS) }, enabled = isReady) { Text(stringResource(R.string.jump_back)) }
        TextButton({ if (playback.plays) playback.pause() else playback.play() }, enabled = isReady) {
            Text(stringResource(if (playback.plays) R.string.pause else R.string.play))
        }
        TextButton({ playback.jump(JUMP_SECONDS) }, enabled = isReady) { Text(stringResource(R.string.jump_forward)) }
        Text(time?.format(CLOCK) ?: "--:--:--", Modifier.padding(end = 8.dp), style = MaterialTheme.typography.titleMedium)
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The cameras do not record the third quality.
        for (item in listOf(StreamQuality.MAIN, StreamQuality.SUB)) {
            FilterChip(
                item == playback.quality,
                onClick = { playback.select(item) },
                label = { Text(stringResource(item.label)) },
            )
        }
        FilterChip(
            playback.hasSound,
            onClick = { playback.hasSound = !playback.hasSound },
            label = { Text(stringResource(R.string.sound)) },
        )
        // One tap selects the next speed. Only the normal speed has sound.
        val speeds = BcClient.PLAY_SPEEDS
        FilterChip(
            playback.speed != 1,
            onClick = { playback.select(speeds[(speeds.indexOf(playback.speed) + 1) % speeds.size]) },
            label = { Text(stringResource(R.string.speed, playback.speed)) },
        )
        Spacer(Modifier.weight(1f))
        TextButton(onDownload, enabled = isReady) { Text(stringResource(R.string.download)) }
    }
}

@Composable
private fun Recordings(
    recordings: List<Recording>,
    position: LocalDateTime?,
    thumbnails: Thumbnails,
    onSelect: (Recording) -> Unit,
) {
    val current = position?.let { recordings.indexFrom(it) }?.let { recordings[it] }?.takeIf { it.start <= position }
    val listState = rememberLazyListState()
    LaunchedEffect(current?.id) {
        if (current != null) listState.animateScrollToItem(recordings.lastIndex - recordings.indexOf(current))
    }
    LazyColumn(Modifier.fillMaxWidth(), listState) {
        items(recordings.asReversed(), key = { it.id }) { recording ->
            val length = Duration.between(recording.start, recording.end).seconds
            ListItem(
                leadingContent = {
                    val picture = thumbnails[recording.start]
                    LaunchedEffect(recording.start, picture == null) { if (picture == null) thumbnails.want(recording.start) }
                    val frame = Modifier.width(96.dp).aspectRatio(16f / 9).clip(RoundedCornerShape(4.dp))
                    if (picture == null) {
                        Box(frame.background(MaterialTheme.colorScheme.surfaceVariant))
                    } else {
                        Image(picture, null, frame, contentScale = ContentScale.Crop)
                    }
                },
                supportingContent = {
                    val known = triggersOf(recording.triggers)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TriggerIcons(known)
                        val names = known.map { stringResource(it.label) } + unknownTriggers(recording.triggers)
                        Text(names.joinToString(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                trailingContent = { Text("%d:%02d".format(length / 60, length % 60)) },
                colors = ListItemDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.run { if (recording === current) secondaryContainer else surface },
                ),
                modifier = Modifier.clickable { onSelect(recording) },
            ) { Text(recording.start.format(CLOCK)) }
        }
    }
}

/** One chip for each trigger that the recordings of the day have. The chips are also the legend of the timeline. */
@Composable
private fun TriggerFilter(present: List<Trigger>, filter: Set<Trigger>, onChange: (Set<Trigger>) -> Unit) {
    if (present.size < 2) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (trigger in present) {
            FilterChip(
                trigger in filter,
                onClick = { onChange(if (trigger in filter) filter - trigger else filter + trigger) },
                label = { Text(stringResource(trigger.label)) },
                leadingIcon = { Icon(trigger.icon, null, Modifier.size(18.dp), tint = trigger.color) },
            )
        }
    }
}

/** True if the recording has one of the triggers of [filter]. An empty filter accepts all recordings. */
fun Recording.matches(filter: Set<Trigger>): Boolean = filter.isEmpty() || filter.any { it.wire in triggers }

/** The playback stops while the calendar is open, because the calendar needs replies from the camera. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarDialog(playback: Playback, day: LocalDate, onClose: () -> Unit) {
    val wasPlaying = remember { playback.plays }
    var month by remember { mutableStateOf(YearMonth.from(day)) }
    val days = playback.daysOf(month)
    val selectable = remember(days) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = days?.contains(dateOf(utcTimeMillis)) == true
        }
    }
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        selectableDates = selectable,
    )
    month = YearMonth.from(dateOf(picker.displayedMonthMillis))
    LaunchedEffect(Unit) { playback.pause() }
    LaunchedEffect(month) { playback.loadMonth(month) }
    val cancel = {
        onClose()
        if (wasPlaying) playback.play()
    }
    DatePickerDialog(
        onDismissRequest = cancel,
        confirmButton = {
            val selected = picker.selectedDateMillis?.let(::dateOf)
            TextButton(
                {
                    onClose()
                    selected?.let(playback::open)
                },
                enabled = selected != null,
            ) { Text(stringResource(R.string.show_day)) }
        },
        dismissButton = { TextButton(cancel) { Text(stringResource(R.string.cancel)) } },
    ) {
        DatePicker(picker, title = null, headline = null, showModeToggle = false)
    }
}

private fun dateOf(utcMillis: Long): LocalDate = Instant.ofEpochMilli(utcMillis).atOffset(ZoneOffset.UTC).toLocalDate()
