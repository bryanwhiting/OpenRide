package dev.digitalducktape.openride.bryan.ghost

import dev.digitalducktape.openride.core.data.Ride
import dev.digitalducktape.openride.core.data.RideSample
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GhostTrackTest {
    private fun ride(id: Long = 7) = Ride(
        id = id, profileId = 1, startEpochMs = 1_000, durationSec = 0, avgCadence = 0, maxCadence = 0,
        avgPower = 0, maxPower = 0, avgResistance = 0, outputKj = 0.0, calories = null,
    )

    private fun sample(tSec: Int, power: Int) = RideSample(rideId = 7, tSec = tSec, cadence = 80, resistance = 40, power = power)

    /** 100 W for 10 s, then 200 W for 10 s: 3000 J in 20 s. */
    private val ghost = GhostTrack(7, 1_000, IntArray(20) { if (it < 10) 100 else 200 })

    @Test
    fun `from returns null for a ride with no samples`() {
        assertNull(GhostTrack.from(ride(), emptyList()))
    }

    @Test
    fun `from places samples by their second and fills gaps with zero`() {
        val track = GhostTrack.from(ride(), listOf(sample(0, 100), sample(1, 110), sample(3, 130)))!!

        assertEquals(4, track.durationSec)
        assertArrayEquals(intArrayOf(100, 110, 0, 130), track.powerSeries())
        assertEquals(340L, track.totalJoules)
        assertEquals(7L, track.rideId)
    }

    @Test
    fun `joulesAt accumulates and clamps to the ride`() {
        assertEquals(0L, ghost.joulesAt(0))
        assertEquals(500L, ghost.joulesAt(5))
        assertEquals(1_200L, ghost.joulesAt(11))
        assertEquals(3_000L, ghost.joulesAt(20))
        assertEquals(3_000L, ghost.joulesAt(500))
        assertEquals(0L, ghost.joulesAt(-3))
    }

    @Test
    fun `powerAt is null once the ghost has finished`() {
        assertEquals(100, ghost.powerAt(0))
        assertEquals(200, ghost.powerAt(19))
        assertNull(ghost.powerAt(20))
    }

    @Test
    fun `secondsToReach interpolates within a second`() {
        assertEquals(0.0, ghost.secondsToReach(0)!!, 1e-9)
        assertEquals(5.0, ghost.secondsToReach(500)!!, 1e-9)
        assertEquals(5.5, ghost.secondsToReach(550)!!, 1e-9)
        assertEquals(10.5, ghost.secondsToReach(1_100)!!, 1e-9)
        assertEquals(20.0, ghost.secondsToReach(3_000)!!, 1e-9)
        assertNull(ghost.secondsToReach(3_001))
    }

    @Test
    fun `secondsToReach skips seconds where the ghost made no power`() {
        val coasting = GhostTrack(1, 0, intArrayOf(100, 0, 0, 100))
        // 100 J is reached at the end of second 0, before the coasting stretch.
        assertEquals(1.0, coasting.secondsToReach(100)!!, 1e-9)
        assertEquals(3.5, coasting.secondsToReach(150)!!, 1e-9)
    }

    @Test
    fun `standing is ahead when the rider out-powers the ghost`() {
        // 150 W for 10 s = 1500 J; the ghost had 1000 J at 10 s and reached 1500 J at 12.5 s.
        val standing = GhostMath.standing(ghost, List(10) { 150 })

        assertEquals(10, standing.elapsedSec)
        assertEquals(1.5, standing.myKj, 1e-9)
        assertEquals(1.0, standing.ghostKj, 1e-9)
        assertEquals(0.5, standing.deltaKj, 1e-9)
        assertTrue(standing.ahead)
        assertEquals(2.5, standing.gapSec!!, 1e-9)
        assertEquals(200, standing.ghostPowerNow)
        assertFalse(standing.ghostFinished)
        // Trend: 150 W held for the ghost's remaining 10 s adds 1500 J, for 3000 J: level at the finish.
        assertEquals(150, standing.trendWatts)
        assertEquals(3.0, standing.projectedKj, 1e-9)
        assertEquals(0.0, standing.projectedDeltaKj, 1e-9)
    }

    @Test
    fun `standing is behind with a negative time gap`() {
        // 50 W for 10 s = 500 J, which the ghost had after 5 s.
        val standing = GhostMath.standing(ghost, List(10) { 50 })

        assertFalse(standing.ahead)
        assertEquals(-0.5, standing.deltaKj, 1e-9)
        assertEquals(-5.0, standing.gapSec!!, 1e-9)
        assertFalse(standing.projectedAhead)
    }

    @Test
    fun `trend reads only the last minute`() {
        val long = GhostTrack(1, 0, IntArray(600) { 100 })
        val standing = GhostMath.standing(long, List(60) { 100 } + List(60) { 200 })

        assertEquals(200, standing.trendWatts)
        // 18 kJ so far, plus 200 W for the remaining 480 s.
        assertEquals(18.0 + 96.0, standing.projectedKj, 1e-9)
    }

    @Test
    fun `past the ghost's finish the comparison freezes at its finish time`() {
        // 200 W throughout: 4000 J at the ghost's 20 s finish, and still riding at 30 s.
        val standing = GhostMath.standing(ghost, List(30) { 200 })

        assertTrue(standing.ghostFinished)
        assertNull(standing.ghostPowerNow)
        assertEquals(3.0, standing.ghostKj, 1e-9)
        assertEquals(4.0, standing.projectedKj, 1e-9)
        assertEquals(1.0, standing.projectedDeltaKj, 1e-9)
        // The rider is past the ghost's whole-ride total, so there is no time gap.
        assertNull(standing.gapSec)
    }

    @Test
    fun `standing before the first second is all zeros`() {
        val standing = GhostMath.standing(ghost, emptyList())

        assertEquals(0, standing.elapsedSec)
        assertEquals(0.0, standing.deltaKj, 1e-9)
        assertEquals(0, standing.trendWatts)
        assertEquals(0.0, standing.gapSec!!, 1e-9)
    }

    @Test
    fun `smooth is a trailing average that shortens at the start`() {
        val smoothed = GhostMath.smooth(intArrayOf(100, 200, 300, 400), window = 2)

        assertArrayEquals(floatArrayOf(100f, 150f, 250f, 350f), smoothed, 1e-4f)
    }
}
