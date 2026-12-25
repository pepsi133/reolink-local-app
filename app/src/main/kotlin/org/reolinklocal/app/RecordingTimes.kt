package org.reolinklocal.app

import org.reolinklocal.bc.Recording
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Index of the recording that contains [time], or of the first one after it. Null if there is none. */
fun List<Recording>.indexFrom(time: LocalDateTime): Int? = indexOfFirst { it.end > time }.takeIf { it >= 0 }

/** The time [seconds] away from [time]. A jump back out of a recording goes to the end of the recording before it. */
fun List<Recording>.jump(time: LocalDateTime, seconds: Long): LocalDateTime {
    val target = time.plusSeconds(seconds)
    if (seconds >= 0 || any { it.start <= target && target < it.end }) return target
    val before = lastOrNull { it.end <= target } ?: return firstOrNull()?.start ?: target
    return maxOf(before.start, before.end.plusSeconds(seconds))
}

data class TimeRange(val start: LocalDateTime, val end: LocalDateTime) {
    val seconds: Long get() = Duration.between(start, end).seconds

    /** Null if the two ranges have no common time. */
    fun overlap(other: TimeRange): TimeRange? =
        TimeRange(maxOf(start, other.start), minOf(end, other.end)).takeIf { it.start < it.end }
}

val Recording.range: TimeRange get() = TimeRange(start, end)

/** The range with a new start. If the old end is not after it, the range goes to the end of the recording. */
fun List<Recording>.withStart(range: TimeRange, start: LocalDateTime): TimeRange {
    if (range.end > start) return range.copy(start = start)
    val recording = indexFrom(start)?.let { this[it] } ?: return range
    return TimeRange(maxOf(start, recording.start), recording.end)
}

/** The range with a new end. If the old start is not before it, the range begins with the recording. */
fun List<Recording>.withEnd(range: TimeRange, end: LocalDateTime): TimeRange {
    if (range.start < end) return range.copy(end = end)
    val recording = lastOrNull { it.start < end } ?: return range
    return TimeRange(recording.start, minOf(end, recording.end))
}

/** The recorded video in a range. */
class RangeContent(val seconds: Long, val estimatedBytes: Long, /** From the first to the last video. */ val span: TimeRange?)

fun List<Recording>.contentOf(range: TimeRange): RangeContent {
    var seconds = 0L
    var bytes = 0.0
    var span: TimeRange? = null
    for (recording in this) {
        val part = recording.range.overlap(range) ?: continue
        seconds += part.seconds
        bytes += recording.sizeBytes.toDouble() * part.seconds / recording.range.seconds
        span = TimeRange(span?.start ?: part.start, maxOf(span?.end ?: part.end, part.end))
    }
    return RangeContent(seconds, bytes.toLong(), span)
}

/**
 * Tells when to show each frame of one playback, and which camera time it has.
 *
 * Frames before [from] are not shown, because the camera starts at a key frame near the wanted time.
 * If the frames come too late, the clock waits for them and continues from there.
 */
class PlaybackClock(
    private val from: LocalDateTime,
    /** How many seconds of the recording pass in one second. */
    private val speed: Int = 1,
    private val now: () -> Long = System::nanoTime,
) {
    /** Camera time of the frame at 0. */
    private var origin: LocalDateTime? = null

    /** Time on the phone for the frame at 0. */
    private var base: Long? = null

    /** The camera clock can be local time or UTC. The seek time tells which. */
    private var zoneOffset: Duration? = null

    /** Call this for each frame before it goes to the decoder. */
    @Synchronized
    fun onFrame(micros: Long, cameraClock: Instant?) {
        val old = origin
        if (cameraClock == null) {
            if (old == null) origin = from
            return
        }
        val clock = LocalDateTime.ofInstant(cameraClock, ZoneOffset.UTC)
        val offset = zoneOffset ?: nearestZoneOffset(Duration.between(clock, from)).also { zoneOffset = it }
        val found = clock.plus(offset).minusNanos(micros * 1000)
        // The camera cuts its clock to full seconds, so the latest result is the most exact one.
        // A large difference is a gap in the recording.
        if (old == null || found > old || Duration.between(found, old) > MAX_DRIFT) origin = found
    }

    @Synchronized
    fun timeOf(micros: Long): LocalDateTime = (origin ?: from).plusNanos(micros * 1000)

    /** When to show the frame, or null if it is before the wanted time. */
    @Synchronized
    fun showAt(micros: Long): Long? {
        if (timeOf(micros) < from) return null
        val current = now()
        val known = base
        val due = if (known == null) current else known + micros * 1000 / speed
        if (known != null && due >= current - MAX_LATE) return due
        // The first frame, or a late one. A short wait collects some frames, so that the next ones are in time.
        val start = if (known == null) current else current + REFILL
        base = start - micros * 1000 / speed
        return start
    }

    /** When to play the sound of this time, or null if no picture is shown yet. The sound follows the picture. */
    @Synchronized
    fun soundAt(micros: Long): Long? {
        // A fast playback has no sound.
        if (speed != 1 || timeOf(micros) < from) return null
        return base?.let { it + micros * 1000 }
    }

    private companion object {
        val MAX_DRIFT: Duration = Duration.ofSeconds(2)
        const val MAX_LATE = 100_000_000L
        const val REFILL = 500_000_000L
        const val QUARTER_HOUR = 900.0

        /** All time zones are a multiple of 15 minutes. */
        fun nearestZoneOffset(difference: Duration): Duration =
            Duration.ofSeconds(Math.round(difference.seconds / QUARTER_HOUR) * QUARTER_HOUR.toLong())
    }
}
