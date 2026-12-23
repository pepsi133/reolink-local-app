package org.reolinklocal.app

import kotlinx.coroutines.channels.Channel
import org.reolinklocal.bc.Mp4Event

/**
 * Live video between the camera and the decoder.
 *
 * Some phones decode the best quality slower than the camera sends it. Without this queue, the picture then gets
 * later and later. The queue drops old frames, but only when a key frame arrives, because the decoder needs it to
 * continue.
 */
class LiveQueue {
    private val events = ArrayDeque<Mp4Event>()
    private val filled = Channel<Unit>(Channel.CONFLATED)

    fun add(event: Mp4Event) {
        synchronized(events) {
            val oldest = events.firstNotNullOfOrNull { it as? Mp4Event.Video }
            val isLate = event is Mp4Event.Video && event.isKeyFrame && oldest != null &&
                event.timeMicros - oldest.timeMicros > MAX_DELAY
            if (isLate) events.removeAll { it is Mp4Event.Video }
            events += event
        }
        filled.trySend(Unit)
    }

    /** Waits for the next event. Only one coroutine can call this. */
    suspend fun next(): Mp4Event {
        while (true) {
            synchronized(events) { events.removeFirstOrNull() }?.let { return it }
            filled.receive()
        }
    }

    private companion object {
        const val MAX_DELAY = 1_000_000L
    }
}
