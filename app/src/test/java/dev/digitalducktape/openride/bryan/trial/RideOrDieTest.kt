package dev.digitalducktape.openride.bryan.trial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideOrDieTest {
    private val duration = 600

    private fun best(watts: Int = 200) = TrialResult(
        profileId = 1, durationMin = 10, warmupMin = 2, finishedEpochMs = 0, power = List(duration) { watts },
    )

    private val ghostPace = RideOrDie.paceJoules(best(), targetJoules = 0, durationSec = duration)

    @Test
    fun `no pace means nothing to judge`() {
        assertNull(RideOrDie.paceJoules(null, 0, duration))
        assertEquals(RideOrDieStatus.Safe, RideOrDie.judge(List(100) { 0 }, null))
    }

    @Test
    fun `a target paces on its straight line and wins over the best`() {
        val pace = RideOrDie.paceJoules(best(100), targetJoules = 120_000, durationSec = duration)!!
        assertEquals(60_000L, pace[300])
        assertEquals(120_000L, pace[600])
    }

    @Test
    fun `the first seconds are never judged`() {
        val status = RideOrDie.judge(List(RideOrDie.ARM_AFTER_SEC) { 0 }, ghostPace)
        assertFalse(status.inDanger)
        assertNull(status.deficitPct)
    }

    @Test
    fun `riding on pace is safe`() {
        val status = RideOrDie.judge(List(200) { 200 }, ghostPace)
        assertFalse(status.inDanger)
        assertFalse(status.dead)
        assertEquals(0.0, status.deficitPct!!, 0.001)
    }

    @Test
    fun `nine percent behind is inside the line`() {
        assertFalse(RideOrDie.judge(List(300) { 182 }, ghostPace).inDanger)
    }

    @Test
    fun `falling more than ten percent behind starts the countdown`() {
        // 100 s on pace, then a collapse: output dips past 90% of the ghost's a few seconds in.
        val power = List(100) { 200 } + List(15) { 0 }
        val status = RideOrDie.judge(power, ghostPace)
        assertTrue(status.inDanger)
        assertTrue(status.deficitPct!! > 10.0)
        assertEquals(RideOrDie.GRACE_SEC - status.dangerSec, status.secondsLeft)
        assertNotNull(status.recoverWatts)
        assertTrue(status.recoverWatts!! > 200)
    }

    @Test
    fun `thirty seconds past the line kills the trial`() {
        val power = List(100) { 200 } + List(200) { 100 }
        val status = RideOrDie.judge(power, ghostPace)
        assertTrue(status.dead)
        val died = status.diedAtSec!!
        // The trial died exactly one grace period after it first crossed the line.
        val crossed = (31..power.size).first { t -> power.take(t).sum() < ghostPace!![t] * 0.9 }
        assertEquals(crossed + RideOrDie.GRACE_SEC, died)
        // And judging only up to that moment says the same, so the screen and the kill agree.
        assertEquals(died, RideOrDie.judge(power.take(died), ghostPace).diedAtSec)
        assertFalse(RideOrDie.judge(power.take(died - 1), ghostPace).dead)
    }

    @Test
    fun `getting back inside the line resets the countdown`() {
        val slump = List(100) { 200 } + List(25) { 60 }
        val inDanger = RideOrDie.judge(slump, ghostPace)
        assertTrue(inDanger.inDanger)
        // Hold what the countdown asked for, and the rider is safe again before it runs out.
        val recovered = slump + List(inDanger.secondsLeft!!) { inDanger.recoverWatts!! }
        val after = RideOrDie.judge(recovered, ghostPace)
        assertFalse(after.dead)
        assertFalse(after.inDanger)
        // A fresh slide later gets the full grace again.
        val again = recovered + List(400) { 50 }
        val second = RideOrDie.judge(again, ghostPace)
        assertTrue(second.dead)
        assertTrue(second.diedAtSec!! > recovered.size + RideOrDie.GRACE_SEC - 1)
    }
}
