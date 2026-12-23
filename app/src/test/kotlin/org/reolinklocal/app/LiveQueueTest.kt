package org.reolinklocal.app

import kotlinx.coroutines.runBlocking
import org.reolinklocal.bc.Mp4Event
import kotlin.test.Test
import kotlin.test.assertEquals

class LiveQueueTest {
    private val queue = LiveQueue()

    private fun add(millis: Long, isKeyFrame: Boolean = false) =
        queue.add(Mp4Event.Video(millis * 1000, isKeyFrame, ByteArray(0), null))

    private fun next() = runBlocking { (queue.next() as Mp4Event.Video).timeMicros / 1000 }

    @Test
    fun aSlowDecoderContinuesAtTheNewestKeyFrame() {
        add(0, isKeyFrame = true)
        for (time in 100L..1900L step 100) add(time)
        assertEquals(0, next())
        assertEquals(100, next())
        add(2000, isKeyFrame = true)
        add(2100)
        assertEquals(2000, next())
        assertEquals(2100, next())
    }

    @Test
    fun aShortDelayDropsNothing() {
        add(0, isKeyFrame = true)
        add(900)
        add(1000, isKeyFrame = true)
        assertEquals(listOf(0L, 900L, 1000L), List(3) { next() })
    }

    @Test
    fun withoutAKeyFrameNothingIsDropped() {
        for (time in 0L..5000L step 1000) add(time)
        assertEquals(0, next())
        assertEquals(1000, next())
    }
}
