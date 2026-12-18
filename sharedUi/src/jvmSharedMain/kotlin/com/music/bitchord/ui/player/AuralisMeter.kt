package com.music.bitchord.ui.player

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/**
 * What the Auralis machine shows from the music, kept apart from drawing so
 * it can be unit tested: seven meter bars on the equaliser's seven bands, the
 * two tubes (bass on the left, treble on the right), the two lamps beside the
 * knobs and the SIGNAL INTEGRITY marker.
 *
 * Fed by the live spectrum the player already measures after the equaliser
 * (24 bands, 45 Hz to 14 kHz, 0..1), so moving an equaliser slider moves the
 * bar of that band. When no spectrum arrives while playing (bit-perfect or
 * offloaded output never passes through the app's audio chain) a gentle
 * stand-in motion keeps the machine alive instead of frozen.
 */
internal class AuralisMeterState {
    val bars = FloatArray(AuralisMeter.BARS)
    val peaks = FloatArray(AuralisMeter.BARS)
    val peakHold = FloatArray(AuralisMeter.BARS)
    var tubeLeft = 0f
    var tubeRight = 0f
    var lampLeft = 0f
    var lampRight = 0f
    var signal = 0f
    /** Seconds of stand-in motion, so it carries on smoothly. */
    var clock = 0f

    val idle: Boolean
        get() = bars.all { it == 0f } && peaks.all { it == 0f } &&
            tubeLeft == 0f && tubeRight == 0f && signal == 0f
}

internal object AuralisMeter {
    const val BARS = 7
    const val SPECTRUM_BANDS = 24
    private const val MIN_HZ = 45f
    private const val MAX_HZ = 14_000f

    /** The equaliser's seven band centres (EqLayout.LEGACY_7_BANDS_HZ). */
    val BAR_HZ = floatArrayOf(60f, 150f, 400f, 1_000f, 2_500f, 6_000f, 14_000f)

    /** Peak dots wait this long before falling. */
    private const val PEAK_HOLD_S = 0.6f
    private const val PEAK_FALL_PER_S = 1.1f

    /** Fractional index into the 24-band spectrum for [hz]. */
    fun bandPosition(hz: Float): Float {
        val clamped = hz.coerceIn(MIN_HZ, MAX_HZ)
        return (ln(clamped / MIN_HZ) / ln(MAX_HZ / MIN_HZ)) * SPECTRUM_BANDS
    }

    /**
     * The first spectrum band each bar reads, then one past the last: borders
     * half-way (in octaves) between neighbouring centres, so every band of the
     * spectrum belongs to exactly one bar.
     */
    val barEdges: IntArray = IntArray(BARS + 1) { i ->
        when (i) {
            0 -> 0
            BARS -> SPECTRUM_BANDS
            else -> {
                val border = (BAR_HZ[i - 1] * BAR_HZ[i]).toDouble().pow(0.5).toFloat()
                bandPosition(border).toInt().coerceIn(1, SPECTRUM_BANDS - 1)
            }
        }
    }.also { edges ->
        for (i in 1..BARS) if (edges[i] <= edges[i - 1]) edges[i] = (edges[i - 1] + 1).coerceAtMost(SPECTRUM_BANDS)
    }

    /** Groups [spectrum] (24 bands, 0..1) into the seven bars, into [out]. Uses the loudest band of each group. */
    fun sevenBands(spectrum: FloatArray, out: FloatArray) {
        for (bar in 0 until BARS) {
            var peak = 0f
            var sum = 0f
            var n = 0
            for (band in barEdges[bar] until barEdges[bar + 1]) {
                val v = spectrum.getOrElse(band) { 0f }.coerceIn(0f, 1f)
                if (v > peak) peak = v
                sum += v
                n++
            }
            val mean = if (n > 0) sum / n else 0f
            // Mostly the loudest band, so a narrow sound still lifts its bar.
            out[bar] = (peak * 0.7f + mean * 0.3f).coerceIn(0f, 1f)
        }
    }

    /** A smooth, music-like stand-in for the seven bars at [t] seconds. */
    fun standIn(t: Float, out: FloatArray) {
        for (bar in 0 until BARS) {
            val k = bar + 1
            val slow = sin(t * (0.9f + 0.17f * k) + k * 1.3f)
            val fast = sin(t * (3.1f + 0.41f * k) + k * 0.7f)
            val beat = 0.5f + 0.5f * sin(t * 6.28f * 1.9f).coerceAtLeast(0f)
            val tilt = 1f - bar * 0.06f
            out[bar] = ((0.42f + 0.18f * slow + 0.1f * fast) * tilt + 0.12f * beat).coerceIn(0.05f, 0.9f)
        }
    }

    /**
     * Moves [state] one frame toward [targets] (null: nothing to show, all
     * fall to rest). [dt] in seconds; [calm] slows every movement down.
     */
    fun step(state: AuralisMeterState, targets: FloatArray?, dt: Float, calm: Boolean) {
        val d = dt.coerceIn(0f, 0.1f)
        val attack = 1f - exp(-d * if (calm) 7f else 30f)
        val decay = 1f - exp(-d * if (calm) 3f else 9f)
        var sum = 0f
        for (i in 0 until BARS) {
            val target = targets?.get(i)?.coerceIn(0f, 1f) ?: 0f
            val cur = state.bars[i]
            var next = cur + (target - cur) * if (target > cur) attack else decay
            if (next < 0.004f) next = 0f
            state.bars[i] = next
            sum += next
            if (next >= state.peaks[i]) {
                state.peaks[i] = next
                state.peakHold[i] = PEAK_HOLD_S
            } else if (state.peakHold[i] > 0f) {
                state.peakHold[i] = (state.peakHold[i] - d).coerceAtLeast(0f)
            } else {
                state.peaks[i] = (state.peaks[i] - PEAK_FALL_PER_S * d).coerceAtLeast(next)
                if (state.peaks[i] < 0.004f) state.peaks[i] = 0f
            }
        }
        val bass = (state.bars[0] + state.bars[1] + state.bars[2]) / 3f
        val treble = (state.bars[4] + state.bars[5] + state.bars[6]) / 3f
        val tubeRate = 1f - exp(-d * if (calm) 2.5f else 7f)
        state.tubeLeft = settle(state.tubeLeft + (bass - state.tubeLeft) * tubeRate)
        state.tubeRight = settle(state.tubeRight + (treble - state.tubeRight) * tubeRate)
        val lampRate = 1f - exp(-d * if (calm) 4f else 16f)
        state.lampLeft = settle(state.lampLeft + (bass - state.lampLeft) * lampRate)
        state.lampRight = settle(state.lampRight + (treble - state.lampRight) * lampRate)
        val signalRate = 1f - exp(-d * if (calm) 2f else 6f)
        state.signal = settle(state.signal + (sum / BARS - state.signal) * signalRate)
    }

    private fun settle(v: Float): Float = if (v < 0.003f) 0f else v.coerceAtMost(1f)

    /** How many of [segments] are lit for a bar at [level] (0..1). */
    fun litSegments(level: Float, segments: Int): Int =
        (level.coerceIn(0f, 1f) * segments + 0.25f).toInt().coerceIn(0, segments)
}
