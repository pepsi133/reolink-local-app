package org.reolinklocal.app

import org.reolinklocal.bc.Recording
import org.reolinklocal.bc.StreamQuality
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RecordingTimesTest {
    private val day = LocalDate.of(2024, 5, 6)

    private fun at(minute: Int, second: Int = 0): LocalDateTime = day.atTime(10, minute, second)

    private fun recording(start: LocalDateTime, end: LocalDateTime) =
        Recording(0, "id-$start", "name", StreamQuality.SUB, start, end, 1, setOf("md"))

    private val list = listOf(recording(at(1), at(2)), recording(at(10), at(11)), recording(at(20), at(21)))

    private var now = 1_000_000_000_000L

    private fun clock(from: LocalDateTime) = PlaybackClock(from) { now }
    private fun fastClock(from: LocalDateTime) = PlaybackClock(from, speed = 4) { now }

    /** The camera puts its local time into a field that looks like UTC. */
    private fun LocalDateTime.asCameraClock(): Instant = toInstant(ZoneOffset.UTC)

    @Test
    fun aFastPlaybackShowsTheFramesSoonerAndHasNoSound() {
        val clock = fastClock(at(1))
        assertEquals(now, clock.showAt(0))
        // Four seconds of the recording pass in one second.
        assertEquals(now + 1_000_000_000, clock.showAt(4_000_000))
        assertEquals(at(1).plusSeconds(4), clock.timeOf(4_000_000))
        assertNull(clock.soundAt(4_000_000))
    }

    @Test
    fun findsTheRecordingOfATimeOrTheNextOne() {
        assertEquals(0, list.indexFrom(at(0)))
        assertEquals(0, list.indexFrom(at(1, 30)))
        assertEquals(1, list.indexFrom(at(2)))
        assertEquals(1, list.indexFrom(at(5)))
        assertNull(list.indexFrom(at(21)))
    }

    @Test
    fun jumpsInsideARecording() {
        assertEquals(at(10, 40), list.jump(at(10, 30), 10))
        assertEquals(at(10, 20), list.jump(at(10, 30), -10))
    }

    @Test
    fun aJumpBackCrossesTheGapToTheRecordingBefore() {
        assertEquals(at(1, 50), list.jump(at(10, 5), -10))
        // At the first recording there is nothing before.
        assertEquals(at(1), list.jump(at(1, 5), -10))
        assertEquals(at(20, 50), list.jump(at(21), -10))
    }

    @Test
    fun aShortRecordingLimitsTheJumpBack() {
        val short = listOf(recording(at(1), at(1, 4)), recording(at(10), at(11)))
        assertEquals(at(1), short.jump(at(10, 2), -10))
    }

    @Test
    fun showsFramesAtTheirTimeAndHidesTheOnesBeforeTheSeek() {
        val clock = clock(at(10, 5))
        clock.onFrame(0, at(10, 3).asCameraClock())
        assertNull(clock.showAt(0))
        assertNull(clock.showAt(1_900_000))
        assertEquals(now, clock.showAt(2_000_000))
        assertEquals(now + 40_000_000, clock.showAt(2_040_000))
        assertEquals(at(10, 5), clock.timeOf(2_000_000))
    }

    @Test
    fun acceptsACameraClockInUtc() {
        val clock = clock(at(10, 5))
        clock.onFrame(0, at(10, 4).minusHours(2).asCameraClock())
        assertEquals(at(10, 6), clock.timeOf(2_000_000))
        val east = clock(at(10, 5))
        east.onFrame(0, at(10, 6).minusHours(5).minusMinutes(45).asCameraClock())
        assertEquals(at(10, 6), east.timeOf(0))
    }

    @Test
    fun worksWithoutACameraClock() {
        val clock = clock(at(10, 5))
        clock.onFrame(0, null)
        assertEquals(at(10, 7), clock.timeOf(2_000_000))
        assertEquals(now, clock.showAt(0))
    }

    @Test
    fun ignoresRoundingButFollowsAGap() {
        val clock = clock(at(10))
        clock.onFrame(0, at(10).asCameraClock())
        clock.onFrame(3_944_000, at(10, 3).asCameraClock())
        assertEquals(at(10, 4), clock.timeOf(4_000_000))
        // This key frame shows that the first one was cut by almost a second.
        clock.onFrame(6_050_000, at(10, 7).asCameraClock())
        assertEquals(at(10, 7), clock.timeOf(6_050_000))
        clock.onFrame(8_000_000, at(10, 30).asCameraClock())
        assertEquals(at(10, 30), clock.timeOf(8_000_000))
    }

    @Test
    fun waitsAfterLateFramesAndContinuesFromThere() {
        val clock = clock(at(10))
        clock.onFrame(0, at(10).asCameraClock())
        val start = now
        assertEquals(start, clock.showAt(0))
        now += 3_000_000_000
        val late = clock.showAt(1_000_000)
        assertEquals(now + 500_000_000, late)
        assertEquals(late!! + 1_000_000_000, clock.showAt(2_000_000))
    }

    @Test
    fun aRangeKeepsItsOtherEndIfPossible() {
        val range = TimeRange(at(1), at(2))
        assertEquals(TimeRange(at(1, 20), at(2)), list.withStart(range, at(1, 20)))
        assertEquals(TimeRange(at(1), at(10, 30)), list.withEnd(range, at(10, 30)))
        // The new start is after the old end, and the other way around.
        assertEquals(TimeRange(at(10, 5), at(11)), list.withStart(range, at(10, 5)))
        assertEquals(TimeRange(at(1), at(1, 30)), list.withEnd(TimeRange(at(10), at(11)), at(1, 30)))
        assertEquals(range, list.withStart(range, at(30)))
    }

    @Test
    fun aRangeCountsOnlyRecordedTime() {
        val sized = list.map { Recording(0, it.id, it.name, it.quality, it.start, it.end, 6_000, it.triggers) }
        val content = sized.contentOf(TimeRange(at(1, 30), at(15)))
        assertEquals(90, content.seconds)
        assertEquals(9_000, content.estimatedBytes)
        assertEquals(TimeRange(at(1, 30), at(11)), content.span)
        assertNull(sized.contentOf(TimeRange(at(3), at(4))).span)
    }

    @Test
    fun fileNamesHaveNoSpecialCharacters() {
        assertEquals("Front_door 1 2024-05-06 10-01-00", Downloads.fileName("Front/door 1", TimeRange(at(1), at(2))))
    }

    @Test
    fun timelineHelpers() {
        assertEquals(36_060f, at(1).secondsOf(day))
        assertEquals(0f, day.minusDays(1).atTime(23, 59).secondsOf(day))
        assertEquals(86_400f, day.plusDays(1).atTime(0, 1).secondsOf(day))
        assertEquals(1_800, labelStep(secondsPerPixel = 10f, minPixels = 150f))
        assertEquals(43_200, labelStep(secondsPerPixel = 1_000f, minPixels = 150f))
    }
}
