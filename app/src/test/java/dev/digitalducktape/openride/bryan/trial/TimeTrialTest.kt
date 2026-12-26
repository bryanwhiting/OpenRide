package dev.digitalducktape.openride.bryan.trial

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TimeTrialTest {
    @get:Rule val folder = TemporaryFolder()

    /** A 5-minute attempt at a steady [watts], finished at [at]. */
    private fun attempt(watts: Int, at: Long = 1_000, profileId: Long = 1, durationMin: Int = 5) = TrialResult(
        profileId = profileId, durationMin = durationMin, warmupMin = 2, finishedEpochMs = at,
        power = List(durationMin * 60) { watts },
    )

    @Test
    fun `a result totals its power`() {
        val result = attempt(200)

        assertEquals(60_000L, result.joules)
        assertEquals(60.0, result.outputKj, 1e-9)
        assertEquals(200, result.avgWatts)
        assertEquals(300, result.toGhost().durationSec)
    }

    @Test
    fun `phase moves from warm-up to effort to done`() {
        assertEquals(TrialPhase.Warmup(120), TimeTrialMath.phaseAt(0, effortStartSec = 120, durationSec = 300))
        assertEquals(TrialPhase.Warmup(1), TimeTrialMath.phaseAt(119, 120, 300))
        assertEquals(TrialPhase.Effort(doneSec = 0, remainingSec = 300), TimeTrialMath.phaseAt(120, 120, 300))
        assertEquals(TrialPhase.Effort(doneSec = 299, remainingSec = 1), TimeTrialMath.phaseAt(419, 120, 300))
        assertEquals(TrialPhase.Done, TimeTrialMath.phaseAt(420, 120, 300))
    }

    @Test
    fun `effortPower is the timed window of the ride`() {
        val ride = List(10) { it }

        assertEquals(emptyList<Int>(), TimeTrialMath.effortPower(ride.take(3), effortStartSec = 4, durationSec = 3))
        assertEquals(listOf(4, 5), TimeTrialMath.effortPower(ride.take(6), 4, 3))
        assertEquals(listOf(4, 5, 6), TimeTrialMath.effortPower(ride, 4, 3))
    }

    @Test
    fun `board is one rider's attempts at one length, best first`() {
        val results = listOf(
            attempt(150, at = 1), attempt(200, at = 2), attempt(200, at = 3),
            attempt(400, at = 4, profileId = 2), attempt(400, at = 5, durationMin = 10),
        )

        val board = TimeTrialMath.board(results, profileId = 1, durationMin = 5)

        // The tie at 200 W goes to the earlier attempt.
        assertEquals(listOf(2L, 3L, 1L), board.map { it.finishedEpochMs })
    }

    @Test
    fun `outcome places an attempt among the earlier ones`() {
        val earlier = listOf(attempt(150, at = 1), attempt(200, at = 2))

        val best = TimeTrialMath.outcome(attempt(210, at = 3), earlier)
        assertEquals(1, best.rank)
        assertEquals(3, best.attempts)
        assertTrue(best.newBest)
        assertEquals(2L, best.previousBest?.finishedEpochMs)

        val middle = TimeTrialMath.outcome(attempt(180, at = 3), earlier)
        assertEquals(2, middle.rank)
        assertFalse(middle.newBest)

        // Matching the best does not take first place from it.
        assertEquals(2, TimeTrialMath.outcome(attempt(200, at = 3), earlier).rank)

        val first = TimeTrialMath.outcome(attempt(100), emptyList())
        assertEquals(1, first.rank)
        assertEquals(1, first.attempts)
        assertNull(first.previousBest)
    }

    @Test
    fun `projection holds the last minute's power to the end`() {
        // 100 W for a minute, then 200 W for a minute, of a 5-minute effort.
        val projection = TimeTrialMath.projection(List(60) { 100 } + List(60) { 200 }, durationSec = 300)

        assertEquals(18.0, projection.liveKj, 1e-9)
        assertEquals(200, projection.trendWatts)
        assertEquals(18.0 + 36.0, projection.projectedKj, 1e-9)
    }

    @Test
    fun `bestSince ignores attempts before the cut-off`() {
        val results = listOf(attempt(300, at = 100), attempt(200, at = 500), attempt(180, at = 600))

        assertEquals(500L, TimeTrialMath.bestSince(results, 1, 5, sinceEpochMs = 400)?.finishedEpochMs)
        assertNull(TimeTrialMath.bestSince(results, 1, 5, sinceEpochMs = 700))
    }

    @Test
    fun `targetJoules works each choice out`() {
        val best = attempt(300)
        val monthBest = attempt(200)

        assertNull(TimeTrialMath.targetJoules(TargetChoice.NONE, best, monthBest, 100))
        assertEquals(90_000L, TimeTrialMath.targetJoules(TargetChoice.BEST, best, monthBest, 100))
        assertEquals(54_000L, TimeTrialMath.targetJoules(TargetChoice.MONTH_90, best, monthBest, 100))
        assertEquals(48_000L, TimeTrialMath.targetJoules(TargetChoice.MONTH_80, best, monthBest, 100))
        assertEquals(100_000L, TimeTrialMath.targetJoules(TargetChoice.CUSTOM, best, monthBest, 100))
        assertNull(TimeTrialMath.targetJoules(TargetChoice.MONTH_90, best, null, 100))
        assertNull(TimeTrialMath.targetJoules(TargetChoice.BEST, null, null, 100))
    }

    @Test
    fun `targetStanding measures against the straight path`() {
        // Target 60 kJ in 5 minutes is 200 W throughout. After 100 s at 170 W the rider has 17 kJ
        // where the path has 20 kJ, and needs 43 kJ from the last 200 s: 215 W.
        val behind = TimeTrialMath.targetStanding(List(100) { 170 }, durationSec = 300, targetJoules = 60_000)

        assertEquals(60.0, behind.targetKj, 1e-9)
        assertEquals(200, behind.targetWatts)
        assertEquals(-3.0, behind.paceDeltaKj, 1e-9)
        assertFalse(behind.onPace)
        assertEquals(215, behind.neededWatts)

        val ahead = TimeTrialMath.targetStanding(List(100) { 230 }, 300, 60_000)
        assertEquals(3.0, ahead.paceDeltaKj, 1e-9)
        assertTrue(ahead.onPace)
        assertEquals(185, ahead.neededWatts)

        assertEquals(0, TimeTrialMath.targetStanding(List(300) { 250 }, 300, 60_000).neededWatts)
    }

    @Test
    fun `labels read naturally`() {
        val target = TimeTrialMath.targetStanding(List(100) { 170 }, 300, 60_000)
        assertEquals("Target 60 kJ: -3.0 kJ on pace · need 215 W", TrialLabels.targetLine(target))

        assertEquals("02:00", TrialLabels.clock(TrialPhase.Warmup(120), 0))
        assertEquals("Remaining · 20 min trial", TrialLabels.clockCaption(TrialPhase.Effort(0, 1200), 20))

        val earlier = listOf(attempt(200, at = 1))
        assertEquals("New best! #1 of 2", TrialLabels.placing(TimeTrialMath.outcome(attempt(210, at = 2), earlier)))
        assertEquals("#2 of 2", TrialLabels.placing(TimeTrialMath.outcome(attempt(190, at = 2), earlier)))
        assertEquals("First mark on the board", TrialLabels.placing(TimeTrialMath.outcome(attempt(190), emptyList())))
        assertEquals(
            "190 W average · -3.0 kJ vs your best · 3.0 kJ short of target",
            TrialLabels.resultDetail(TimeTrialMath.outcome(attempt(190, at = 2), earlier), target),
        )
        assertEquals(
            "Target 60.0 kJ, 90% of your best in the last 30 days (66.7 kJ). That is 200 W held throughout.",
            TargetLabels.caption(TargetChoice.MONTH_90, 60_000, 5, null, attempt(222).copy(power = List(300) { 222 } + listOf(100))),
        )
    }

    @Test
    fun `the store keeps attempts across instances`() = runBlocking {
        val file = File(folder.root, "bryan/time_trials.json")

        val first = TimeTrialStore(file, Dispatchers.Unconfined)
        assertEquals(emptyList<TrialResult>(), first.load())
        assertEquals(emptyList<TrialResult>(), first.add(attempt(200, at = 1)))
        assertEquals(1, first.add(attempt(210, at = 2)).size)

        val second = TimeTrialStore(file, Dispatchers.Unconfined)
        assertEquals(listOf(attempt(200, at = 1), attempt(210, at = 2)), second.load())
        assertEquals(2, second.results.value.size)
    }

    @Test
    fun `an unreadable track record is set aside, not overwritten`() = runBlocking {
        val file = File(folder.root, "time_trials.json").apply { writeText("{not json") }

        val store = TimeTrialStore(file, Dispatchers.Unconfined)

        assertEquals(emptyList<TrialResult>(), store.load())
        val aside = folder.root.listFiles().orEmpty().single { it.name.startsWith("time_trials.json.unreadable") }
        assertEquals("{not json", aside.readText())
        store.add(attempt(200))
        assertEquals(1, TimeTrialStore(file, Dispatchers.Unconfined).load().size)
    }

    @Test
    fun `the finish time of day counts the rest of the warm-up and the whole effort`() {
        val zone = java.time.ZoneOffset.UTC
        val sevenAm = 7 * 3_600_000L
        assertEquals("7:00 AM", TrialLabels.timeOfDay(sevenAm, zone))
        assertEquals("Trial ends 7:22 AM", TrialLabels.endsAt(TrialPhase.Warmup(remainingSec = 120), 20, sevenAm, zone))
        assertEquals("Trial ends 7:05 AM", TrialLabels.endsAt(TrialPhase.Effort(doneSec = 900, remainingSec = 300), 20, sevenAm, zone))
        assertEquals("Trial ends 12:01 PM", TrialLabels.endsAt(TrialPhase.Effort(doneSec = 0, remainingSec = 60), 1, 12 * 3_600_000L, zone))
        assertEquals(null, TrialLabels.endsAt(TrialPhase.Done, 20, sevenAm, zone))
    }
}
