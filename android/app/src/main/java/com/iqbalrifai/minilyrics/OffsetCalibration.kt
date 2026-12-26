package com.iqbalrifai.minilyrics

/**
 * Lyric offset calibration logic, kept pure so it is unit-testable.
 *
 * Semantics (unchanged from the original global offset): a positive
 * offset shifts the lyric position forward, so lyrics are shown
 * earlier; a negative offset shows them later.
 */
object OffsetCalibration {
    const val MIN_MS = -2000L
    const val MAX_MS = 2000L
    const val NUDGE_MS = 50L
    /** Slider granularity: fine enough to calibrate, not 1 ms noise. */
    const val SLIDER_STEP_MS = 10L

    fun clamp(ms: Long): Long = ms.coerceIn(MIN_MS, MAX_MS)

    /** Per-player offset wins; the legacy global offset is the fallback. */
    fun resolve(playerOffsetMs: Long?, globalOffsetMs: Long): Long =
        clamp(playerOffsetMs ?: globalOffsetMs)

    /** The one place a playback position becomes a lyric position. */
    fun apply(positionMs: Long, offsetMs: Long): Long =
        positionMs + clamp(offsetMs)

    fun nudge(currentMs: Long, deltaMs: Long): Long =
        clamp(currentMs + deltaMs)

    /** SharedPreferences key for a player's offset, null if unusable. */
    fun playerKey(packageName: String?): String? {
        val pkg = packageName?.trim().orEmpty()
        return if (pkg.isEmpty()) null else "offset_ms_player_$pkg"
    }

    /** Slider progress (0..MAX-MIN) for an offset value. */
    fun sliderProgress(offsetMs: Long): Int =
        (clamp(offsetMs) - MIN_MS).toInt()

    /** Offset for a slider progress, snapped to [SLIDER_STEP_MS]. */
    fun offsetForSlider(progress: Int): Long {
        val raw = MIN_MS + progress.coerceIn(0, (MAX_MS - MIN_MS).toInt())
        val snapped = Math.round(raw.toDouble() / SLIDER_STEP_MS) * SLIDER_STEP_MS
        return clamp(snapped)
    }
}
