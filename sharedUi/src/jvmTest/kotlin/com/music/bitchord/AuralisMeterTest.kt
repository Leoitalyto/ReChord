package com.music.bitchord

import com.music.bitchord.ui.player.AuralisMeter
import com.music.bitchord.ui.player.AuralisMeterState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuralisMeterTest {

    @Test
    fun everySpectrumBandBelongsToOneBar() {
        val edges = AuralisMeter.barEdges
        assertEquals(0, edges.first())
        assertEquals(AuralisMeter.SPECTRUM_BANDS, edges.last())
        for (i in 1 until edges.size) assertTrue("bar $i is empty: ${edges.toList()}", edges[i] > edges[i - 1])
    }

    @Test
    fun aBassBandLiftsOnlyTheFirstBar() {
        val spectrum = FloatArray(AuralisMeter.SPECTRUM_BANDS)
        spectrum[AuralisMeter.bandPosition(60f).toInt()] = 1f
        val out = FloatArray(AuralisMeter.BARS)
        AuralisMeter.sevenBands(spectrum, out)
        assertTrue(out[0] > 0.6f)
        for (i in 1 until AuralisMeter.BARS) assertEquals(0f, out[i], 0f)
    }

    @Test
    fun trebleLiftsTheLastBar() {
        val spectrum = FloatArray(AuralisMeter.SPECTRUM_BANDS)
        spectrum[AuralisMeter.SPECTRUM_BANDS - 1] = 1f
        val out = FloatArray(AuralisMeter.BARS)
        AuralisMeter.sevenBands(spectrum, out)
        assertTrue(out[AuralisMeter.BARS - 1] > 0.6f)
        assertEquals(0f, out[0], 0f)
    }

    @Test
    fun silenceFallsToRestAndStays() {
        val state = AuralisMeterState()
        val loud = FloatArray(AuralisMeter.BARS) { 0.9f }
        repeat(30) { AuralisMeter.step(state, loud, 0.016f, calm = false) }
        assertTrue(state.bars.all { it > 0.8f })
        assertTrue(state.tubeLeft > 0.5f && state.tubeRight > 0.5f && state.signal > 0.5f)
        var previous = state.bars[0]
        repeat(400) {
            AuralisMeter.step(state, null, 0.016f, calm = false)
            assertTrue(state.bars[0] <= previous)
            previous = state.bars[0]
        }
        assertTrue(state.idle)
    }

    @Test
    fun peakHoldsThenFalls() {
        val state = AuralisMeterState()
        repeat(20) { AuralisMeter.step(state, FloatArray(AuralisMeter.BARS) { 1f }, 0.016f, calm = false) }
        repeat(10) { AuralisMeter.step(state, null, 0.016f, calm = false) }
        assertTrue("peak should hold for a moment", state.peaks[0] > 0.95f)
        repeat(120) { AuralisMeter.step(state, null, 0.016f, calm = false) }
        assertTrue("peak should fall after holding", state.peaks[0] < 0.5f)
    }

    @Test
    fun calmMovesSlower() {
        val quick = AuralisMeterState()
        val calm = AuralisMeterState()
        val target = FloatArray(AuralisMeter.BARS) { 1f }
        AuralisMeter.step(quick, target, 0.05f, calm = false)
        AuralisMeter.step(calm, target, 0.05f, calm = true)
        assertTrue(calm.bars[0] < quick.bars[0])
    }

    @Test
    fun standInStaysInRange() {
        val out = FloatArray(AuralisMeter.BARS)
        var t = 0f
        repeat(500) {
            AuralisMeter.standIn(t, out)
            out.forEach { assertTrue(it in 0.05f..0.9f) }
            t += 0.05f
        }
    }

    @Test
    fun segmentsFollowLevel() {
        assertEquals(0, AuralisMeter.litSegments(0f, 24))
        assertEquals(24, AuralisMeter.litSegments(1f, 24))
        assertEquals(12, AuralisMeter.litSegments(0.5f, 24))
    }
}
