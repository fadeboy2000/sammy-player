package com.mina.sammyplayer

import com.mina.sammyplayer.ui.FrameRate
import com.mina.sammyplayer.ui.FrameRate.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameRateTest {
    private fun m(id: Int, hz: Float, w: Int = 1920, h: Int = 1080) = Mode(id, w, h, hz)
    private val tv = listOf(m(1, 60f), m(2, 59.94f), m(3, 50f), m(4, 25f), m(5, 24f), m(6, 23.976f), m(7, 23.976f, 3840, 2160))
    private fun pick(fps: Float, cur: Int = 1, modes: List<Mode> = tv) = FrameRate.pick(fps, modes.first { it.id == cur }, modes)?.id

    @Test fun film() {
        assertEquals(6, pick(24000f / 1001))
        assertEquals(5, pick(24f))
        assertEquals(3, pick(25f))
        assertEquals(2, pick(30000f / 1001))
        assertNull(pick(30f))
        assertNull(pick(60f))
    }

    @Test fun closeEnough() {
        assertEquals(5, pick(24000f / 1001, modes = tv.filter { it.id != 6 && it.id != 7 }))   // only 24.000 Hz there
        assertNull(pick(24000f / 1001, modes = listOf(m(1, 60f), m(3, 50f))))                   // a 50/60 Hz TV
        assertNull(pick(30000f / 1001, modes = listOf(m(1, 60f), m(3, 50f))))                   // 60 Hz is near enough
        assertNull(pick(24f, modes = listOf(m(1, 120f), m(5, 24f))))                            // 120 Hz fits 24 already
    }

    @Test fun unknown() { assertNull(pick(0f)); assertNull(pick(1000f)) }
}
