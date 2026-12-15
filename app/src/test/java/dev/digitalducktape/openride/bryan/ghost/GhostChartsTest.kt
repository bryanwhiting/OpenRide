package dev.digitalducktape.openride.bryan.ghost

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class GhostChartsTest {
    @Test
    fun `cumulativeKj is the running total of the power`() {
        assertArrayEquals(floatArrayOf(0.1f, 0.3f, 0.3f, 0.8f), GhostMath.cumulativeKj(intArrayOf(100, 200, 0, 500)), 1e-6f)
        assertEquals(0, GhostMath.cumulativeKj(intArrayOf()).size)
    }

    @Test
    fun `cumulativeKj ends on the ghost's total`() {
        val power = IntArray(600) { 150 + it % 7 }
        val ghost = GhostTrack(rideId = 1, startEpochMs = 0, powerBySec = power)
        assertEquals(ghost.totalKj.toFloat(), GhostMath.cumulativeKj(power).last(), 1e-3f)
    }

    @Test
    fun `powerNow averages the last ten seconds`() {
        assertEquals(0, GhostChartLabels.powerNow(emptyList()))
        assertEquals(150, GhostChartLabels.powerNow(listOf(100, 200)))
        assertEquals(200, GhostChartLabels.powerNow(List(30) { 50 } + List(10) { 200 }))
    }

    @Test
    fun `cumulative headline counts toward the target when there is one`() {
        assertEquals("45.2 kJ", GhostChartLabels.cumulative(45.24, null))
        assertEquals("45.2 / 100 kJ", GhostChartLabels.cumulative(45.24, 100.0))
    }

    @Test
    fun `the pace is the target's when one is set and the ghost's average otherwise`() {
        val ghost = GhostTrack(rideId = 1, startEpochMs = 0, powerBySec = IntArray(600) { 200 })
        assertEquals(GhostPace(250, 150.0, 600, "Target"), GhostPace.of(ghost, 250, 150.0, 600))
        assertEquals(GhostPace(200, 120.0, 600, "Ghost avg"), GhostPace.of(ghost, null, null, 0))
        assertEquals(null, GhostPace.of(null, null, null, 0))
        assertEquals(null, GhostPace.of(GhostTrack(1, 0, IntArray(60)), null, null, 0))
    }

    @Test
    fun `output axis labels keep a decimal only on small scales`() {
        assertEquals("61 kJ", GhostChartLabels.axisKj(61.4f))
        assertEquals("2.5 kJ", GhostChartLabels.axisKj(2.5f))
    }
}
