package dev.digitalducktape.openride.bryan.trial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrialCoachTest {
    private val duration = 600

    /** A steady ghost at [watts] with resistance 40 and cadence 90 throughout. */
    private fun ghost(watts: Int = 200, power: List<Int> = List(duration) { watts }) = TrialResult(
        profileId = 1, durationMin = 10, warmupMin = 2, finishedEpochMs = 0,
        power = power, resistance = List(power.size) { 40 }, cadence = List(power.size) { 90 },
    )

    @Test fun `behind and too slow says speed up with the watts to find`() {
        val state = TrialCoach.state(List(120) { 180 }, duration, ghost(), null, resistanceNow = 32, cadenceNow = 90)
        assertEquals(CueTone.PUSH, state.cue.tone)
        assertEquals("SPEED UP", state.cue.headline)
        assertTrue(state.gapKj!! < 0)
        // 120 000 J ghost-total + 1 minus 21 600 J done, over 480 s.
        assertEquals(TrialCoach.neededFor(120_001, 21_600, 480), state.neededWatts)
    }

    @Test fun `the match hint asks for the ghost's resistance first`() {
        val state = TrialCoach.state(List(120) { 180 }, duration, ghost(), null, resistanceNow = 32, cadenceNow = 80)
        assertEquals("Resistance +8 → 40 like your ghost", state.cue.matchHint)
    }

    @Test fun `the match hint falls back to cadence when resistance already matches`() {
        val state = TrialCoach.state(List(120) { 180 }, duration, ghost(), null, resistanceNow = 40, cadenceNow = 80)
        assertEquals("Cadence +10 → 90 rpm like your ghost", state.cue.matchHint)
    }

    @Test fun `no match hint for a ghost recorded without detail`() {
        val bare = ghost().copy(resistance = emptyList(), cadence = emptyList())
        val state = TrialCoach.state(List(120) { 180 }, duration, bare, null, resistanceNow = 20, cadenceNow = 60)
        assertNull(state.cue.matchHint)
        assertNull(state.ghostResistanceNow)
    }

    @Test fun `ahead and holding a run above the need boosts`() {
        val state = TrialCoach.state(List(120) { 240 }, duration, ghost(), null, resistanceNow = 40, cadenceNow = 90)
        assertEquals(CueTone.BOOST, state.cue.tone)
        assertEquals(3, state.boostLevel)
        assertTrue(state.avgOnPace)
        assertTrue(state.gapSec!! > 0)
    }

    @Test fun `the average is judged against the ghost's average as the pace`() {
        val state = TrialCoach.state(List(60) { 190 }, duration, ghost(200), null, resistanceNow = 40, cadenceNow = 90)
        assertEquals(200, state.paceWatts)
        assertEquals(190, state.avgWatts)
        assertTrue(!state.avgOnPace)
    }

    @Test fun `a target replaces the ghost as the pace and the rival`() {
        val effort = List(60) { 250 }
        val target = TimeTrialMath.targetStanding(effort, duration, 150_000)
        val state = TrialCoach.state(effort, duration, ghost(), target, resistanceNow = 40, cadenceNow = 90)
        assertEquals(250, state.paceWatts)
        assertEquals(target.neededWatts, state.neededWatts)
        assertEquals("Pacer", state.rivalName)
    }

    @Test fun `a first attempt has no rival and sells the mark`() {
        val state = TrialCoach.state(List(120) { 200 }, duration, null, null, resistanceNow = 40, cadenceNow = 90)
        assertNull(state.neededWatts)
        assertNull(state.rivalName)
        assertEquals("SET THE MARK", state.cue.headline)
    }

    @Test fun `the last minute is the final cue`() {
        val state = TrialCoach.state(List(560) { 200 }, duration, ghost(), null, resistanceNow = 40, cadenceNow = 90)
        assertEquals(CueTone.FINAL, state.cue.tone)
    }

    @Test fun `a ghost surge coming up tilts the road but is not shouted about`() {
        val power = List(duration) { t -> if (t in 130..170) 320 else 200 }
        val state = TrialCoach.state(List(120) { 215 }, duration, ghost(power = power), null, resistanceNow = 40, cadenceNow = 90)
        val surge = assertNotNull(state.surge).let { state.surge!! }
        assertTrue(surge.inSec in 1..TrialCoach.LOOKAHEAD_SEC)
        assertTrue(state.cue.headline, !state.cue.headline.contains("GHOST"))
        assertTrue(state.gradePercent > 0f)
    }

    @Test fun `boost run counts only the unbroken tail`() {
        assertEquals(3, TrialCoach.boostRun(listOf(300, 100, 300, 300, 300), 250))
        assertEquals(0, TrialCoach.boostRun(listOf(300, 300, 100), 250))
    }
}

class FlareDetectorTest {
    private val duration = 600

    private fun state(gapKj: Double, remaining: Int, boost: Int = 0, progress: Float = 1f - remaining / 600f) =
        CoachState.Idle.copy(gapKj = gapKj, remainingSec = remaining, boostLevel = boost, progress = progress, rivalName = "Ghost", neededWatts = 200)

    @Test fun `passing the ghost fires once, with hysteresis`() {
        val d = FlareDetector()
        assertNull(d.next(state(-0.2, 500), duration))
        assertNull(d.next(state(0.01, 499), duration)) // a dead heat is not a pass
        val pass = d.next(state(0.2, 498), duration)
        assertEquals("PASSED THE GHOST!", pass?.title)
        assertNull(d.next(state(0.3, 497), duration))
    }

    @Test fun `losing the lead fires a push flare`() {
        val d = FlareDetector()
        d.next(state(0.5, 500), duration)
        assertEquals(CueTone.PUSH, d.next(state(-0.2, 499), duration)?.tone)
    }

    @Test fun `quarter marks and the final minute fire once each`() {
        val d = FlareDetector()
        d.next(state(0.5, 451, progress = 0.24f), duration)
        assertEquals("25% DONE", d.next(state(0.5, 450, progress = 0.25f), duration)?.title)
        assertNull(d.next(state(0.5, 449, progress = 0.26f), duration))
        // Halfway and 75% were skipped past; each still fires once, in order, then the final minute.
        assertEquals("HALFWAY", d.next(state(0.5, 61, progress = 0.9f), duration)?.title)
        assertEquals("75% DONE", d.next(state(0.5, 60, progress = 0.9f), duration)?.title)
        assertEquals("FINAL MINUTE", d.next(state(0.5, 59, progress = 0.9f), duration)?.title)
        assertNull(d.next(state(0.5, 58, progress = 0.9f), duration))
    }

    @Test fun `a run above the needed power does not flare, boosts have their own`() {
        val d = FlareDetector()
        d.next(state(0.5, 500, boost = 0, progress = 0.1f), duration)
        assertNull(d.next(state(0.5, 499, boost = 1, progress = 0.1f), duration))
    }
}

class TrialBackfillTest {
    @Test fun `finds the effort inside its ride and copies resistance and cadence`() {
        val warmup = List(150) { 100 + it % 7 }
        val effortPower = List(300) { 200 + (it * 13) % 31 }
        val ridePower = (warmup + effortPower + List(60) { 90 }).toIntArray()
        val res = IntArray(ridePower.size) { it % 50 }
        val cad = IntArray(ridePower.size) { 60 + it % 40 }
        val result = TrialResult(1, 5, 2, 0, effortPower)
        val filled = TrialBackfill.fill(result, ridePower, res, cad)!!
        assertTrue(filled.hasDetail)
        assertEquals(res[150], filled.resistance[0])
        assertEquals(cad[449], filled.cadence[299])
    }

    @Test fun `tolerates small differences between the trial and the samples`() {
        val effortPower = List(200) { 220 + (it * 7) % 19 }
        val ridePower = (List(90) { 120 } + effortPower.map { it + 4 } + List(30) { 80 }).toIntArray()
        assertEquals(90, TrialBackfill.align(effortPower, ridePower))
    }

    @Test fun `no match when the ride is a different effort`() {
        val effortPower = List(200) { 250 }
        val ridePower = IntArray(400) { 120 }
        assertNull(TrialBackfill.align(effortPower, ridePower))
    }

    @Test fun `old records without detail still decode`() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val old = """{"profileId":1,"durationMin":5,"warmupMin":2,"finishedEpochMs":0,"power":[100,200]}"""
        val result = json.decodeFromString(TrialResult.serializer(), old)
        assertTrue(!result.hasDetail)
        assertNull(result.resistanceAt(0))
    }
}
