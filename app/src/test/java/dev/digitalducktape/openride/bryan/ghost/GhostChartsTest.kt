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
}
