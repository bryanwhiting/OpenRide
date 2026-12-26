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
 * [resistance] and [cadence] run alongside it, second for second, so the coach can say what
 * the ghost was doing at any moment. Attempts recorded before they were kept have them empty
 * until [TrialBackfill] recovers them from the saved ride.
 */
@Serializable
data class TrialResult(
    val profileId: Long,
    val durationMin: Int,
    val warmupMin: Int,
    val finishedEpochMs: Long,
    val power: List<Int>,
    val resistance: List<Int> = emptyList(),
    val cadence: List<Int> = emptyList(),
    /** Boosts claimed and offered in this attempt (see [BoostChallenges]); 0 for older attempts. */
    val boostsClaimed: Int = 0,
    val boostsOffered: Int = 0,
) {
    /** Resistance and cadence are known for every second of the effort. */
    val hasDetail: Boolean get() = resistance.size == power.size && cadence.size == power.size && power.isNotEmpty()

    /** The resistance the attempt was riding at second [tSec], or `null` when it is not known. */
    fun resistanceAt(tSec: Int): Int? = if (hasDetail) resistance.getOrNull(tSec) else null

    /** The cadence the attempt was riding at second [tSec], or `null` when it is not known. */
    fun cadenceAt(tSec: Int): Int? = if (hasDetail) cadence.getOrNull(tSec) else null

    // Worked out once per attempt: the live screen asks for these several times a second, and a
    // stable ghost lets the charts' remember() keep their smoothed lines between frames.
    val joules: Long by lazy { power.sumOf { it.toLong() } }

    val outputKj: Double get() = joules / 1000.0

    val avgWatts: Int get() = if (power.isEmpty()) 0 else (joules / power.size).toInt()

    /** [power] smoothed the way the charts and the coach read it. */
    val smoothedPower: FloatArray by lazy { GhostMath.smooth(power.toIntArray()) }

    private val ghost: GhostTrack by lazy { GhostTrack(rideId = 0, startEpochMs = finishedEpochMs, powerBySec = power.toIntArray()) }

    /** This attempt as a ghost to ride against; the same instance every time. */
    fun toGhost(): GhostTrack = ghost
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
    /** `false` when the attempt could not be written to the track record. */
    val saved: Boolean = true,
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

/**
 * Recovers an old attempt's resistance and cadence from the ride it was part of. A trial only
 * kept its power, but the ride's samples hold all three, so the effort is found inside the ride
 * by sliding its power along the ride's and taking the best fit.
 */
object TrialBackfill {
    /** How closely the effort must match the ride, as mean watts off per second. */
    const val MAX_MEAN_ERROR_W = 12.0

    /** How much of the effort the fit is judged on; enough to be unique, short enough to be quick. */
    private const val PROBE_SEC = 180

    /**
     * The ride second the effort starts at inside [ridePower], or `null` when nothing fits within
     * [MAX_MEAN_ERROR_W].
     */
    fun align(effortPower: List<Int>, ridePower: IntArray): Int? {
        if (effortPower.isEmpty() || ridePower.size < effortPower.size) return null
        val probe = min(PROBE_SEC, effortPower.size)
        var bestOffset = -1
        var bestError = Long.MAX_VALUE
        for (offset in 0..(ridePower.size - effortPower.size)) {
            var error = 0L
            for (i in 0 until probe) {
                error += kotlin.math.abs(ridePower[offset + i] - effortPower[i])
                if (error >= bestError) break
            }
            if (error < bestError) {
                bestError = error
                bestOffset = offset
            }
        }
        return bestOffset.takeIf { it >= 0 && bestError.toDouble() / probe <= MAX_MEAN_ERROR_W }
    }

    /**
     * [result] with resistance and cadence filled in from a ride's per-second series, or `null`
     * when the effort cannot be found in it.
     */
    fun fill(result: TrialResult, ridePower: IntArray, rideResistance: IntArray, rideCadence: IntArray): TrialResult? {
        val start = align(result.power, ridePower) ?: return null
        val end = start + result.power.size
        return result.copy(
            resistance = rideResistance.copyOfRange(start, end).toList(),
            cadence = rideCadence.copyOfRange(start, end).toList(),
        )
    }
}
