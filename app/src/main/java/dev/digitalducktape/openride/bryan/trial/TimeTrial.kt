package dev.digitalducktape.openride.bryan.trial

import dev.digitalducktape.openride.bryan.ghost.GhostMath
import dev.digitalducktape.openride.bryan.ghost.GhostTrack
import kotlinx.serialization.Serializable
import kotlin.math.min

/** The lengths a time trial can be, and the warm-ups that can come before it. */
object TimeTrialOptions {
    val DurationsMin: List<Int> = listOf(5, 10, 15, 20, 25, 30, 45)
    val WarmupsMin: List<Int> = listOf(2, 5)
    const val DEFAULT_DURATION_MIN = 20
    const val DEFAULT_WARMUP_MIN = 2
}

/**
 * One finished time trial: the track record's unit. [power] is the rider's watts for each
 * second of the timed effort (warm-up excluded), kept so any attempt can be replayed as a ghost.
 */
@Serializable
data class TrialResult(
    val profileId: Long,
    val durationMin: Int,
    val warmupMin: Int,
    val finishedEpochMs: Long,
    val power: List<Int>,
) {
    val joules: Long get() = power.sumOf { it.toLong() }

    val outputKj: Double get() = joules / 1000.0

    val avgWatts: Int get() = if (power.isEmpty()) 0 else (joules / power.size).toInt()

    /** This attempt as a ghost to ride against. */
    fun toGhost(): GhostTrack = GhostTrack(rideId = 0, startEpochMs = finishedEpochMs, powerBySec = power.toIntArray())
}

/** How the rider sets an output target for a trial. */
enum class TargetChoice(val label: String) {
    NONE("None"),
    BEST("My best"),
    MONTH_90("90%"),
    MONTH_80("80%"),
    CUSTOM("Custom"),
}

/**
 * Where the rider is against a target output, on the straight-line path to it: the target is
 * reached exactly by holding one steady power for the whole effort.
 *
 * @param paceDeltaKj output ahead of that path right now; negative when behind it.
 * @param neededWatts the steady power that reaches the target from here; 0 once it is reached.
 */
data class TargetStanding(
    val targetKj: Double,
    val targetWatts: Int,
    val paceDeltaKj: Double,
    val neededWatts: Int,
) {
    val onPace: Boolean get() = paceDeltaKj >= 0.0
}

/** Where a ride is in its time trial, from the ride's elapsed seconds. */
sealed interface TrialPhase {
    /** Warming up; the timed effort starts in [remainingSec]. */
    data class Warmup(val remainingSec: Int) : TrialPhase

    /** In the timed effort: [doneSec] seconds in, [remainingSec] to go. */
    data class Effort(val doneSec: Int, val remainingSec: Int) : TrialPhase

    /** The timed effort is over; the ride carries on as a cool-down. */
    data object Done : TrialPhase
}

/** How a just-finished attempt placed on its board. */
data class TrialOutcome(
    val result: TrialResult,
    /** 1 = the rider's best at this length. */
    val rank: Int,
    /** Attempts at this length, this one included. */
    val attempts: Int,
    /** The best before this attempt, `null` for a first attempt. */
    val previousBest: TrialResult?,
) {
    val newBest: Boolean get() = rank == 1
}

/** The live effort when there is no ghost to compare with: output so far and where it is heading. */
data class TrialProjection(val liveKj: Double, val trendWatts: Int, val projectedKj: Double)

object TimeTrialMath {
    fun phaseAt(elapsedSec: Int, effortStartSec: Int, durationSec: Int): TrialPhase = when {
        elapsedSec < effortStartSec -> TrialPhase.Warmup(effortStartSec - elapsedSec)
        elapsedSec < effortStartSec + durationSec ->
            TrialPhase.Effort(doneSec = elapsedSec - effortStartSec, remainingSec = effortStartSec + durationSec - elapsedSec)
        else -> TrialPhase.Done
    }

    /** The timed effort's seconds out of the whole ride's [ridePower] (one entry per ride second). */
    fun effortPower(ridePower: List<Int>, effortStartSec: Int, durationSec: Int): List<Int> {
        if (ridePower.size <= effortStartSec) return emptyList()
        return ridePower.subList(effortStartSec, min(ridePower.size, effortStartSec + durationSec))
    }

    /** A rider's attempts at one length, best output first; ties go to the earlier attempt. */
    fun board(results: List<TrialResult>, profileId: Long, durationMin: Int): List<TrialResult> =
        results
            .filter { it.profileId == profileId && it.durationMin == durationMin }
            .sortedWith(compareByDescending<TrialResult> { it.joules }.thenBy { it.finishedEpochMs })

    /** Places [result] among [earlier] attempts (any rider, any length; they are filtered here). */
    fun outcome(result: TrialResult, earlier: List<TrialResult>): TrialOutcome {
        val before = board(earlier, result.profileId, result.durationMin)
        return TrialOutcome(
            result = result,
            rank = before.count { it.joules >= result.joules } + 1,
            attempts = before.size + 1,
            previousBest = before.firstOrNull(),
        )
    }

    /** The window "best of the last month" looks back over. */
    const val MONTH_MS: Long = 30L * 24 * 60 * 60 * 1000

    /** The rider's best at this length among attempts finished at or after [sinceEpochMs]. */
    fun bestSince(results: List<TrialResult>, profileId: Long, durationMin: Int, sinceEpochMs: Long): TrialResult? =
        board(results.filter { it.finishedEpochMs >= sinceEpochMs }, profileId, durationMin).firstOrNull()

    /**
     * The target output a [choice] stands for, in joules, or `null` when it has nothing to go on
     * (no target, or no attempt to take a share of).
     */
    fun targetJoules(choice: TargetChoice, best: TrialResult?, monthBest: TrialResult?, customKj: Int): Long? = when (choice) {
        TargetChoice.NONE -> null
        TargetChoice.BEST -> best?.joules
        TargetChoice.MONTH_90 -> monthBest?.let { it.joules * 9 / 10 }
        TargetChoice.MONTH_80 -> monthBest?.let { it.joules * 8 / 10 }
        TargetChoice.CUSTOM -> customKj.takeIf { it > 0 }?.let { it * 1000L }
    }

    /** The rider against the straight-line path to [targetJoules], [effortPower] seconds into the effort. */
    fun targetStanding(effortPower: List<Int>, durationSec: Int, targetJoules: Long): TargetStanding {
        val done = min(effortPower.size, durationSec)
        val joules = effortPower.sumOf { it.toLong() }
        val pathJoules = targetJoules * done / durationSec
        val remaining = durationSec - done
        val needed = when {
            joules >= targetJoules -> 0
            remaining <= 0 -> 0
            else -> ((targetJoules - joules + remaining - 1) / remaining).toInt()
        }
        return TargetStanding(
            targetKj = targetJoules / 1000.0,
            targetWatts = (targetJoules / durationSec).toInt(),
            paceDeltaKj = (joules - pathJoules) / 1000.0,
            neededWatts = needed,
        )
    }

    /** Output so far, the last minute's power, and the total reached by holding it to the end. */
    fun projection(effortPower: List<Int>, durationSec: Int): TrialProjection {
        val done = effortPower.size
        val joules = effortPower.sumOf { it.toLong() }
        val window = min(GhostMath.TREND_WINDOW_SEC, done)
        val trend = if (window == 0) 0 else effortPower.subList(done - window, done).sum() / window
        val projected = joules + trend.toLong() * (durationSec - done).coerceAtLeast(0)
        return TrialProjection(liveKj = joules / 1000.0, trendWatts = trend, projectedKj = projected / 1000.0)
    }
}
