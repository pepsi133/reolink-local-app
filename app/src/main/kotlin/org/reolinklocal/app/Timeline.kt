package org.reolinklocal.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import org.reolinklocal.bc.Recording
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.ceil

const val DAY_SECONDS = 86_400f

/** Seconds from the start of [day]. A recording can start before it or end after it. */
fun LocalDateTime.secondsOf(day: LocalDate): Float =
    Duration.between(day.atStartOfDay(), this).seconds.toFloat().coerceIn(0f, DAY_SECONDS)

/** The smallest step between two time labels that leaves enough room for the text. */
fun labelStep(secondsPerPixel: Float, minPixels: Float): Int =
    LABEL_STEPS.firstOrNull { it / secondsPerPixel >= minPixels } ?: LABEL_STEPS.last()

private val LABEL_STEPS = listOf(60, 300, 600, 1_800, 3_600, 7_200, 10_800, 21_600, 43_200)
private const val MIN_SPAN = 600f
private const val DIMMED = 0.2f
private const val FIRST_SPAN = 3 * 3_600f

/**
 * One day with its recordings. The selected time is always in the middle.
 *
 * Drag it to move in time, tap it to go to a place, and use two fingers to change the scale.
 * [onDrag] gets the time during the movement, and null at its end. [onSeek] gets the final time.
 */
@Composable
fun Timeline(
    day: LocalDate,
    recordings: List<Recording>,
    position: LocalDateTime?,
    selection: TimeRange?,
    filter: Set<Trigger>,
    onDrag: (LocalDateTime?) -> Unit,
    onSeek: (LocalDateTime) -> Unit,
    modifier: Modifier = Modifier,
) {
    var span by remember { mutableFloatStateOf(FIRST_SPAN) }
    var dragged by remember { mutableFloatStateOf(Float.NaN) }
    val center = if (dragged.isNaN()) position?.secondsOf(day) ?: (DAY_SECONDS / 2) else dragged
    val currentCenter by rememberUpdatedState(center)
    val currentDrag by rememberUpdatedState(onDrag)
    val currentSeek by rememberUpdatedState(onSeek)
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val colors = MaterialTheme.colorScheme
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val description = stringResource(R.string.timeline)

    fun time(seconds: Float) = day.atStartOfDay().plusSeconds(seconds.toLong().coerceAtMost(DAY_SECONDS.toLong() - 1))

    Canvas(
        modifier.semantics { contentDescription = description }.pointerInput(day) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val start = currentCenter
                var value = start
                var moved = 0f
                var isDrag = false
                var scaled = false
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.none { it.pressed }) break
                        val zoom = event.calculateZoom()
                        if (event.changes.count { it.pressed } > 1) scaled = true
                        span = (span / zoom).coerceIn(MIN_SPAN, DAY_SECONDS)
                        val pan = event.calculatePan().x
                        moved += pan
                        if (!isDrag && abs(moved) > touchSlop) isDrag = true
                        if (isDrag) {
                            value = (value - pan * span / size.width).coerceIn(0f, DAY_SECONDS - 1)
                            dragged = value
                            currentDrag(time(value))
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                    if (isDrag) {
                        currentSeek(time(value))
                    } else if (!scaled) {
                        val tapped = start + (down.position.x - size.width / 2f) * span / size.width
                        if (tapped in 0f..<DAY_SECONDS) currentSeek(time(tapped))
                    }
                } finally {
                    dragged = Float.NaN
                    currentDrag(null)
                }
            }
        },
    ) {
        val perPixel = span / size.width
        val left = center - span / 2
        fun x(seconds: Float) = (seconds - left) / perPixel
        val barTop = 22.dp.toPx()

        val dayLeft = x(0f).coerceAtLeast(0f)
        val dayRight = x(DAY_SECONDS).coerceAtMost(size.width)
        drawRect(colors.surfaceVariant, Offset(dayLeft, barTop), Size(dayRight - dayLeft, size.height - barTop))
        for (recording in recordings) {
            val from = x(recording.start.secondsOf(day))
            val to = x(recording.end.secondsOf(day))
            if (to < 0 || from > size.width) continue
            // Short recordings stay visible when the scale is small.
            val width = maxOf(to - from, 1.dp.toPx())
            val alpha = if (recording.matches(filter)) 1f else DIMMED
            // One stripe for each trigger, the most important one on top.
            val stripes = triggersOf(recording.triggers).map { it.color }.ifEmpty { listOf(colors.primary) }
            val stripeHeight = (size.height - barTop) / stripes.size
            stripes.forEachIndexed { index, color ->
                drawRect(color.copy(alpha = alpha), Offset(from, barTop + index * stripeHeight), Size(width, stripeHeight))
            }
        }
        if (selection != null) {
            val from = x(selection.start.secondsOf(day))
            val width = maxOf(x(selection.end.secondsOf(day)) - from, 2.dp.toPx())
            drawRect(colors.tertiary.copy(alpha = 0.6f), Offset(from, barTop), Size(width, size.height - barTop))
        }

        val step = labelStep(perPixel, 56.dp.toPx())
        var tick = (ceil(left.coerceAtLeast(0f) / step) * step).toInt()
        while (tick <= DAY_SECONDS && tick <= left + span) {
            val text = measurer.measure("%02d:%02d".format(tick / 3600, tick / 60 % 60), labelStyle)
            drawText(text, topLeft = Offset(x(tick.toFloat()) - text.size.width / 2f, 0f))
            drawLine(colors.outline, Offset(x(tick.toFloat()), barTop - 4.dp.toPx()), Offset(x(tick.toFloat()), barTop))
            tick += step
        }
        drawLine(colors.error, Offset(size.width / 2, barTop - 4.dp.toPx()), Offset(size.width / 2, size.height), 2.dp.toPx())
    }
}
