package org.reolinklocal.app

import org.reolinklocal.bc.BcClient
import org.reolinklocal.bc.PtzPreset
import kotlin.test.Test
import kotlin.test.assertEquals

class PanTiltPadTest {
    @Test
    fun theFirstFreePlaceIsTheLowestIdFromOne() {
        assertEquals(1, freePlace(emptyList()))
        assertEquals(2, freePlace(listOf(PtzPreset(0, "a"), PtzPreset(1, "b"), PtzPreset(3, "c"))))
    }

    @Test
    fun aFullCameraHasNoFreePlace() {
        assertEquals(null, freePlace((1 until BcClient.PTZ_PRESET_PLACES).map { PtzPreset(it, "p$it") }))
    }
}
