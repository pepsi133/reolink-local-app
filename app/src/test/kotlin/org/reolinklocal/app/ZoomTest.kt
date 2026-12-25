package org.reolinklocal.app

import kotlin.test.Test
import kotlin.test.assertEquals

class ZoomTest {
    private val width = 1000f
    private val height = 500f

    @Test
    fun thePointBelowTheFingersStaysThere() {
        // Fingers at 200 px right of the centre. That point of the picture is at 200 before and after.
        val zoom = Zoom().moved(200f, 100f, 0f, 0f, 2f, width, height)
        assertEquals(Zoom(2f, -200f, -100f), zoom)
        val again = zoom.moved(200f, 100f, 0f, 0f, 2f, width, height)
        assertEquals(Zoom(4f, -600f, -300f), again)
    }

    @Test
    fun thePictureAlwaysCoversTheBox() {
        assertEquals(Zoom(2f, 500f, 250f), Zoom(2f).moved(0f, 0f, 9000f, 9000f, 1f, width, height))
        assertEquals(Zoom(), Zoom(2f, 500f, 250f).moved(0f, 0f, 0f, 0f, 0.1f, width, height))
        assertEquals(Zoom(3f, 300f, 150f), Zoom(3f, 1000f, 500f).limited(300f, 150f))
    }

    @Test
    fun theScaleHasALimit() {
        assertEquals(Zoom.MAX_SCALE, Zoom().moved(0f, 0f, 0f, 0f, 100f, width, height).scale)
    }
}
