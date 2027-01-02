package com.mina.sammyplayer.ui

import kotlin.math.abs
import kotlin.math.roundToInt

/** Chooses a TV refresh rate that shows every frame of a video for the same length of time. */
object FrameRate {
    data class Mode(val id: Int, val width: Int, val height: Int, val hz: Float)

    /**
     * The mode for a video of [fps] frames a second, with the size of the [current] one; null when the current one
     * fits already or none does. 23.976 and 24 (59.94 and 60) count as the same only when the exact one is missing.
     * Of the modes that fit equally well the fastest up to 60 Hz wins, so menus stay smooth (25 fps: 50 Hz over 25 Hz).
     */
    fun pick(fps: Float, current: Mode, modes: List<Mode>): Mode? {
        if (fps < 10f || fps > 125f) return null
        val same = (modes + current).distinctBy { it.id }.filter { it.width == current.width && it.height == current.height }
        for (tolerance in floatArrayOf(0.0004f, 0.002f)) {
            val fit = same.filter { error(fps, it.hz) <= tolerance }
            if (fit.any { it.id == current.id }) return null
            (fit.filter { it.hz < 61f }.maxByOrNull { it.hz } ?: fit.minByOrNull { it.hz })?.let { return it }
        }
        return null
    }

    fun fits(fps: Float, hz: Float) = fps > 0f && error(fps, hz) <= 0.002f

    /** How far [hz] is from a whole multiple of [fps], as a fraction. */
    private fun error(fps: Float, hz: Float): Float {
        val n = (hz / fps).roundToInt()
        return if (n < 1) 1f else abs(hz / (fps * n) - 1f)
    }
}
