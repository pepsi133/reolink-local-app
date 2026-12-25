package org.reolinklocal.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import org.reolinklocal.bc.BcClient
import org.reolinklocal.bc.BcException
import org.reolinklocal.bc.BcStatusException
import org.reolinklocal.bc.Mp4Event
import org.reolinklocal.bc.Recording
import org.reolinklocal.bc.StreamQuality
import org.reolinklocal.bc.toMp4Samples
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * Playback of the recordings of one camera, one day at a time.
 *
 * The functions for the user only change the request. [run] does the work, one request after the other: it stops the
 * old playback before it sends anything else, because all replies wait behind the video of a running playback.
 */
class Playback(private val connection: CameraConnection) {
    private data class Request(val plays: Boolean = true, val serial: Int = 0, val allowsLogin: Boolean = false)

    private var request by mutableStateOf(Request())

    /** Null until the newest day with recordings is known. */
    var day by mutableStateOf<LocalDate?>(null)
        private set
    var quality by mutableStateOf(StreamQuality.SUB)
        private set

    /** Oldest first. Null while they are not known. */
    var recordings by mutableStateOf<List<Recording>?>(null)
        private set

    /** Camera time of the picture, in full seconds. */
    var position by mutableStateOf<LocalDateTime?>(null)
        private set
    var state by mutableStateOf<VideoState>(VideoState.Note(R.string.loading_recordings))
        private set
    var ratio by mutableFloatStateOf(16f / 9)
        private set

    /** How many seconds of the recording pass in one second. One of [BcClient.PLAY_SPEEDS]. Only 1 has sound. */
    var speed by mutableStateOf(1)
        private set

    /** The sound of the recording, on the phone. */
    var hasSound by mutableStateOf(false)

    /** True after the last recording of the day. */
    private var isAtEnd by mutableStateOf(false)
    val plays: Boolean get() = request.plays && !isAtEnd

    private val months = mutableStateMapOf<YearMonth, Set<LocalDate>>()

    /** Null while the days are not known. */
    fun daysOf(month: YearMonth): Set<LocalDate>? = months[month]

    fun open(newDay: LocalDate) = change {
        day = newDay
        recordings = null
        position = null
        it.copy(plays = true)
    }

    fun select(newQuality: StreamQuality) = change {
        // The two qualities have different files, with slightly different times.
        if (newQuality != quality) recordings = null
        quality = newQuality
        it
    }

    /** The playback continues from the same time with the new speed. */
    fun select(newSpeed: Int) = change {
        speed = newSpeed
        it
    }

    fun seek(time: LocalDateTime) = change {
        position = time
        it.copy(plays = true)
    }

    fun jump(seconds: Long) {
        val time = position ?: return
        seek(recordings.orEmpty().jump(time, seconds))
    }

    /** At the end of the day, this plays the last recording again. */
    fun play() = change {
        if (isAtEnd) position = recordings?.lastOrNull()?.start
        it.copy(plays = true)
    }

    fun pause() = change { it.copy(plays = false) }

    fun retry() = change { it.copy(plays = true, allowsLogin = true) }

    @Synchronized
    private fun change(block: (Request) -> Request) {
        request = block(request.copy(allowsLogin = false)).copy(serial = request.serial + 1)
        isAtEnd = false
    }

    @Synchronized
    private fun end(serial: Int) {
        if (request.serial != serial) return
        isAtEnd = true
        state = VideoState.Note(R.string.end_of_recordings)
    }

    /** A late frame of an old request must not overwrite the time that the user selected. */
    @Synchronized
    private fun moveTo(time: LocalDateTime, serial: Int) {
        if (request.serial == serial) position = time.truncatedTo(ChronoUnit.SECONDS)
    }

    /** Reads the days with recordings. Do not call it during a playback. */
    suspend fun loadMonth(month: YearMonth) {
        if (month in months) return
        try {
            months[month] = connection.use { it.recordingDays(month) }
        } catch (_: BcException) {
            // The calendar then allows all days.
            months[month] = (1..month.lengthOfMonth()).mapTo(mutableSetOf()) { month.atDay(it) }
        }
    }

    /** Follows the requests until it is cancelled. */
    suspend fun run(output: VideoOutput) = withContext(Dispatchers.Default) {
        snapshotFlow { request }.collectLatest { current ->
            if (current.allowsLogin) connection.allowLogin()
            follow(current, output)
        }
    }

    private suspend fun follow(current: Request, output: VideoOutput) {
        val retry = RetryDelay()
        var listIsFresh = false
        while (true) {
            val failure = try {
                connection.use { client ->
                    if (recordings == null) {
                        state = VideoState.Note(R.string.loading_recordings)
                        load(client)
                        listIsFresh = true
                    }
                    if (current.plays) {
                        playFrom(client, current.serial, output, onShown = {
                            retry.reset()
                            listIsFresh = false
                        })
                    } else {
                        state = if (recordings.isNullOrEmpty()) VideoState.Note(R.string.no_recordings) else VideoState.Showing
                    }
                }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: BcStatusException) {
                // The newest recording gets a new name when it grows. A new list has the new name.
                if (!listIsFresh) {
                    recordings = null
                    continue
                }
                cameraFailure(e, refusal = R.string.error_playback)
            } catch (e: BcException) {
                cameraFailure(e, refusal = R.string.error_playback)
            } catch (_: Exception) {
                // The decoder also fails when its surface goes away. Then this coroutine is cancelled.
                currentCoroutineContext().ensureActive()
                VideoState.Failed(R.string.error_decoder, retries = true)
            }
            state = failure
            if (!failure.retries) return
            retry.await()
        }
    }

    private suspend fun load(client: BcClient) {
        val wanted = day ?: newestDay(client).also { day = it }
        val found = client.recordings(wanted, quality)
        recordings = found
        if (position == null) position = found.lastOrNull()?.start
    }

    private suspend fun newestDay(client: BcClient): LocalDate {
        val today = LocalDate.now()
        val thisMonth = YearMonth.from(today)
        // The clock of the camera can be one day ahead, so begin with the next month on the last day of a month.
        val newest = YearMonth.from(today.plusDays(1))
        for (back in 0L..MAX_MONTHS) {
            val month = newest.minusMonths(back)
            val days = client.recordingDays(month)
            if (month != thisMonth) months[month] = days
            days.maxOrNull()?.let { return it }
        }
        return today
    }

    /** Plays from [position] to the end of the day, without the time between the recordings. */
    private suspend fun playFrom(client: BcClient, serial: Int, output: VideoOutput, onShown: () -> Unit) {
        val wanted = position
        if (wanted == null) {
            state = VideoState.Note(R.string.no_recordings)
            return
        }
        var from: LocalDateTime = wanted
        while (true) {
            val list = recordings.orEmpty()
            val first = list.indexFrom(from) ?: break
            for (recording in list.drop(first)) {
                playOne(client, recording, maxOf(from, recording.start), serial, output, onShown)
            }
            from = list.last().end
            // The camera can have more video now. A recording that is too short to show would only repeat its end.
            val fresh = client.recordings(checkNotNull(day), quality)
            if (fresh.none { it.end > from.plusSeconds(MIN_REST) }) break
            recordings = fresh
        }
        end(serial)
    }

    private suspend fun playOne(
        client: BcClient,
        recording: Recording,
        from: LocalDateTime,
        serial: Int,
        output: VideoOutput,
        onShown: () -> Unit,
    ) {
        state = VideoState.Note(R.string.starting)
        moveTo(from, serial)
        val speed = speed
        val clock = PlaybackClock(from, speed)
        val decoder = output.newDecoder(clock::showAt) { micros ->
            if (state !is VideoState.Showing) {
                onShown()
                state = VideoState.Showing
            }
            moveTo(clock.timeOf(micros), serial)
        }
        val audio = AudioOutput(isOn = { hasSound && speed == 1 }, clock::soundAt)
        // The camera starts at the nearest key frame. Ask for an earlier time, so that this frame is not too late.
        // Close to the end it sends no key frame at all.
        val lead = if (quality == StreamQuality.MAIN) 1L else 2L
        val wanted = minOf(from.minusSeconds(lead), recording.end.minusSeconds(MIN_REST))
        try {
            var started = false
            // A fast playback can send only the key frames, some seconds apart. That is not a gap in the recording.
            val maxStep = if (speed == 1) NORMAL_STEP else FAST_STEP
            client.play(recording, maxOf(wanted, recording.start), speed).toMp4Samples(maxStep).collect { event ->
                when (event) {
                    is Mp4Event.Header -> {
                        // A second header means that the video format changed.
                        if (started) decoder.finish()
                        started = true
                        event.video.ratio?.let { ratio = it }
                        decoder.start(event.video)
                        audio.start(event.audio)
                    }
                    is Mp4Event.Video -> {
                        clock.onFrame(event.timeMicros, event.cameraClock)
                        decoder.feed(event)
                    }
                    is Mp4Event.Audio -> audio.feed(event)
                }
            }
            if (started) decoder.finish()
        } finally {
            audio.release()
            decoder.release()
        }
    }

    private companion object {
        /** How far back to look for the newest recording. */
        const val MAX_MONTHS = 3L

        /** One key frame interval, and some reserve. */
        const val MIN_REST = 5L

        const val NORMAL_STEP = 2_000_000L
        const val FAST_STEP = 30_000_000L
    }
}
