package dev.digitalducktape.openride.bryan.trial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostChallengeTest {
    private val duration = 600

    /** 300 W for [steadySec], then [after] for each second that follows (index 0 = first second after). */
    private fun ride(steadySec: Int, after: (Int) -> Int, total: Int): List<Int> =
        List(total) { t -> if (t < steadySec) 300 else after(t - steadySec) }

    @Test fun `steady riding is never offered a boost`() {
        val run = BoostChallenges.run(List(duration) { 300 }, duration, paceWatts = 290)
        assertNull(run.active)
        assertEquals(0, run.offered)
        assertEquals(0, run.claimed)
    }

    @Test fun `a drop off the pace offers a boost a little over what was being held`() {
        // 300 W for two minutes, then 250 W: five seconds in, the last ten average under 93% of
        // the minute before them.
        val power = ride(120, { 250 }, total = 125)
        val boost = present(BoostChallenges.run(power, duration, paceWatts = null).active)
        assertEquals(325, boost.watts) // 300 x 1.08 = 324, rounded up to a 5
        assertEquals(10, boost.holdSec)
        assertEquals(125, boost.startSec)
        assertFalse(boost.holding)
        assertEquals(BoostChallenges.LEAD_SEC, boost.leadLeftSec)
    }

    @Test fun `nothing is offered in the first minute`() {
        val power = List(50) { 300 } + List(15) { 200 }
        assertEquals(0, BoostChallenges.run(power, duration, paceWatts = null).offered)
    }

    @Test fun `holding the average through the hold claims the boost`() {
        val offerAt = offerSecond()
        val holdFrom = offerAt + BoostChallenges.LEAD_SEC
        // Uneven on purpose: it is the average over the hold that counts.
        val power = ride(120, { i -> if (120 + i < holdFrom) 250 else if (i % 2 == 0) 360 else 300 }, total = holdFrom + 10)
        val run = BoostChallenges.run(power, duration, paceWatts = null)
        assertNull(run.active)
        assertEquals(1, run.claimed)
        assertEquals(1, run.offered)
        assertTrue(run.last!!.claimed)
        assertEquals(330, run.last!!.avgWatts)
    }

    @Test fun `falling short of the average misses it`() {
        val offerAt = offerSecond()
        val holdFrom = offerAt + BoostChallenges.LEAD_SEC
        val power = ride(120, { i -> if (120 + i < holdFrom) 250 else 310 }, total = holdFrom + 10)
        val run = BoostChallenges.run(power, duration, paceWatts = null)
        assertEquals(0, run.claimed)
        assertEquals(1, run.offered)
        assertFalse(run.last!!.claimed)
    }

    @Test fun `the hold shows its progress second by second`() {
        val offerAt = offerSecond()
        val holdFrom = offerAt + BoostChallenges.LEAD_SEC
        val power = ride(120, { i -> if (120 + i < holdFrom) 250 else 340 }, total = holdFrom + 4)
        val boost = present(BoostChallenges.run(power, duration, paceWatts = null).active)
        assertTrue(boost.holding)
        assertEquals(4, boost.heldSec)
        assertEquals(6, boost.secondsLeft)
        assertEquals(340, boost.avgWatts)
        assertTrue(boost.onTrack)
    }

    @Test fun `holds get longer and are spaced by the cooldown`() {
        // Fade, claim, ride steady, fade again: the second hold is 20 s and waits out the cooldown.
        val first = offerSecond()
        val firstEnd = first + BoostChallenges.LEAD_SEC + 10
        val power = ArrayList(ride(120, { i -> if (120 + i < first + BoostChallenges.LEAD_SEC) 250 else 340 }, total = firstEnd))
        repeat(90) { power.add(300) }
        repeat(12) { power.add(240) }
        val run = BoostChallenges.run(power, duration, paceWatts = null)
        assertEquals(1, run.claimed)
        assertEquals(2, run.offered)
        val second = present(run.active)
        assertEquals(20, second.holdSec)
        assertTrue(second.startSec >= firstEnd + BoostChallenges.COOLDOWN_SEC)
    }

    @Test fun `no boost is offered that would run into the finish`() {
        val short = 150
        val power = ride(120, { 250 }, total = 130)
        // 20 s left: not room for the lead, a 10 s hold and the clear finish.
        assertEquals(0, BoostChallenges.run(power, short, paceWatts = null).offered)
    }

    @Test fun `the ask is at least a little over the pace, but never out of reach`() {
        assertEquals(325, BoostChallenges.targetWatts(300.0, paceWatts = null))
        assertEquals(340, BoostChallenges.targetWatts(300.0, paceWatts = 320)) // 320 x 1.05 = 336
        assertEquals(375, BoostChallenges.targetWatts(300.0, paceWatts = 500)) // capped at 300 x 1.25
    }

    @Test fun `medals come at two, four and six boosts`() {
        assertNull(Medal.forBoosts(1))
        assertEquals(Medal.BRONZE, Medal.forBoosts(2))
        assertEquals(Medal.BRONZE, Medal.forBoosts(3))
        assertEquals(Medal.SILVER, Medal.forBoosts(4))
        assertEquals(Medal.GOLD, Medal.forBoosts(9))
        assertEquals(Medal.SILVER, Medal.next(2))
        assertNull(Medal.next(6))
    }

    @Test fun `the wording says what to do and what was earned`() {
        val offered = BoostChallenge(startSec = 130, watts = 325, holdSec = 30, leadLeftSec = 3, heldSec = 0, avgWatts = 0)
        assertEquals("YOU CAN DO MORE", BoostLabels.headline(offered))
        assertEquals("Hit 325 W for the next 30 s to claim a boost. Starts in 3.", BoostLabels.detail(offered))
        val holding = offered.copy(leadLeftSec = 0, heldSec = 12, avgWatts = 331)
        assertEquals("HOLD 325 W", BoostLabels.headline(holding))
        assertEquals("18 s left · averaging 331 W", BoostLabels.detail(holding))

        assertEquals("1 boost · 1 more for bronze", BoostLabels.tally(1))
        assertEquals("6 boosts · gold", BoostLabels.tally(6))

        val won = BoostResult(claimed = true, watts = 325, holdSec = 30, avgWatts = 331, atSec = 200)
        assertEquals("BOOST CLAIMED!", BoostLabels.flare(won, claimedTotal = 1, atSec = 200).title)
        assertEquals("BRONZE MEDAL!", BoostLabels.flare(won, claimedTotal = 2, atSec = 200).title)
        assertEquals("BOOST CLAIMED!", BoostLabels.flare(won, claimedTotal = 3, atSec = 200).title)
        assertTrue(BoostLabels.flare(won, 1, 200).boost)
        assertEquals("BOOST MISSED", BoostLabels.flare(won.copy(claimed = false, avgWatts = 300), 0, 200).title)
    }

    @Test fun `the cabinet counts medals across attempts`() {
        fun attempt(boosts: Int) = TrialResult(1, 20, 2, 0L, listOf(200), boostsClaimed = boosts, boostsOffered = boosts)
        assertTrue(BoostLabels.cabinet(listOf(attempt(0))).startsWith("No boosts yet"))
        assertEquals("🥇 1 · 🥉 2 · 12 boosts claimed", BoostLabels.cabinet(listOf(attempt(6), attempt(2), attempt(3), attempt(1))))
        assertEquals("🥉 2 boosts", BoostLabels.board(2))
        assertEquals("1 boost", BoostLabels.board(1))
        assertNull(BoostLabels.board(0))
    }

    private fun <T : Any> present(value: T?): T = value ?: throw AssertionError("expected a value, got null")

    /** The effort second the fade in [ride] (300 W for 120 s, then 250 W) first offers a boost at. */
    private fun offerSecond(): Int =
        present(BoostChallenges.run(ride(120, { 250 }, total = 126), duration, paceWatts = null).active).startSec
}
