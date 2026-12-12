package dev.digitalducktape.openride.bryan.ghost

import dev.digitalducktape.openride.core.data.Ride
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset

class GhostLabelsTest {
    private fun standing(
        gapSec: Double? = 0.0,
        myKj: Double = 10.0,
        ghostKj: Double = 10.0,
        projectedKj: Double = 100.0,
        ghostTotalKj: Double = 100.0,
        ghostFinished: Boolean = false,
        ghostPowerNow: Int? = 150,
    ) = GhostStanding(
        elapsedSec = 60, myKj = myKj, ghostKj = ghostKj, gapSec = gapSec, ghostPowerNow = ghostPowerNow,
        trendWatts = 160, projectedKj = projectedKj, ghostTotalKj = ghostTotalKj, ghostFinished = ghostFinished,
    )

    @Test
    fun `signedKj always carries its sign`() {
        assertEquals("+12.4 kJ", GhostLabels.signedKj(12.44))
        assertEquals("-3.0 kJ", GhostLabels.signedKj(-3.0))
    }

    @Test
    fun `gap reads as time ahead or behind`() {
        assertEquals("18 s ahead", GhostLabels.gap(standing(gapSec = 18.2)))
        assertEquals("45 s behind", GhostLabels.gap(standing(gapSec = -45.0)))
        assertEquals("2 min 5 s ahead", GhostLabels.gap(standing(gapSec = 125.0)))
        assertEquals("Level with your ghost", GhostLabels.gap(standing(gapSec = 0.3)))
    }

    @Test
    fun `gap has words for the cases time cannot express`() {
        assertEquals("Past your ghost's whole ride", GhostLabels.gap(standing(gapSec = null)))
        assertEquals(
            "You beat your ghost",
            GhostLabels.gap(standing(ghostFinished = true, projectedKj = 110.0)),
        )
        assertEquals(
            "Your ghost won this one",
            GhostLabels.gap(standing(ghostFinished = true, projectedKj = 90.0)),
        )
    }

    @Test
    fun `ghostLine shows the ghost's total, the projected difference and its power now`() {
        assertEquals(
            "Ghost finished with 100 kJ (+14) · now 150 W",
            GhostLabels.ghostLine(standing(projectedKj = 114.0)),
        )
        assertEquals(
            "Ghost finished with 100 kJ",
            GhostLabels.ghostLine(standing(ghostFinished = true, ghostPowerNow = null)),
        )
    }

    @Test
    fun `candidate rows tag the latest ride and the best output`() {
        fun ride(id: Long, startEpochMs: Long, kj: Double) = Ride(
            id = id, profileId = 1, startEpochMs = startEpochMs, durationSec = 1_800, avgCadence = 80,
            maxCadence = 100, avgPower = 150, maxPower = 300, avgResistance = 40, outputKj = kj, calories = null,
        )
        val rows = GhostCandidateMapper.map(
            listOf(ride(3, 3_000_000, 250.0), ride(2, 2_000_000, 310.5), ride(1, 1_000_000, 200.0)),
            ZoneOffset.UTC,
        )

        assertEquals(listOf(listOf("Latest"), listOf("Best output"), emptyList()), rows.map { it.tags })
        assertEquals("310.5 kJ", rows[1].outputLabel)
        assertEquals("150 W avg", rows[1].avgPowerLabel)
        assertEquals("30:00", rows[1].durationLabel)
        assertEquals("Thu, Jan 1 · 12:33 AM", rows[1].dateLabel)
    }
}
