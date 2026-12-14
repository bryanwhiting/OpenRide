package dev.digitalducktape.openride.bryan.ghost

import dev.digitalducktape.openride.core.data.Ride
import dev.digitalducktape.openride.core.data.RideSample
import kotlin.math.max
import kotlin.math.min

/**
 * A past ride replayed as a "ghost": its per-second power, and the running output that power
 * adds up to. Plain Kotlin with no Android or Room dependency, so the maths is unit-testable.
 *
 * Second `t` of the ride (0-based) carries [powerAt]`(t)` watts; one watt held for one second is
 * one joule, so the output after `n` seconds is the sum of the first `n` readings.
 */
class GhostTrack(
    val rideId: Long,
    val startEpochMs: Long,
    powerBySec: IntArray,
) {
    private val power: IntArray = powerBySec.copyOf()

    /** `cumJoules[n]` = joules produced in the first `n` seconds; one longer than [power]. */
    private val cumJoules: LongArray = LongArray(power.size + 1).also { cum ->
        for (i in power.indices) cum[i + 1] = cum[i] + power[i]
    }

    val durationSec: Int get() = power.size

    val totalJoules: Long get() = cumJoules[power.size]

    val totalKj: Double get() = totalJoules / 1000.0

    /** The ghost's power during second [tSec], or `null` once the ghost has finished. */
    fun powerAt(tSec: Int): Int? = power.getOrNull(tSec)

    /** Joules the ghost had produced after [elapsedSec] seconds; its total once it has finished. */
    fun joulesAt(elapsedSec: Int): Long = cumJoules[elapsedSec.coerceIn(0, power.size)]

    /**
     * How many seconds the ghost needed to produce [joules], interpolated within the second it
     * crossed that mark. `null` if the ghost never produced that much.
     */
    fun secondsToReach(joules: Long): Double? {
        if (joules <= 0) return 0.0
        if (joules > totalJoules) return null
        // First n with cumJoules[n] >= joules (cumJoules never decreases).
        var lo = 1
        var hi = power.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (cumJoules[mid] >= joules) hi = mid else lo = mid + 1
        }
        val before = cumJoules[lo - 1]
        val step = cumJoules[lo] - before
        return (lo - 1) + (joules - before).toDouble() / step
    }

    /** The whole power series, a copy. */
    fun powerSeries(): IntArray = power.copyOf()

    companion object {
        /**
         * Builds the ghost from a saved ride's samples. Samples are keyed by their second; a
         * second with no sample counts as zero watts. `null` if the ride has no samples (an
         * imported ride is a summary only).
         */
        fun from(ride: Ride, samples: List<RideSample>): GhostTrack? {
            if (samples.isEmpty()) return null
            val lastSec = samples.maxOf { it.tSec }
            if (lastSec < 0) return null
            val power = IntArray(lastSec + 1)
            for (sample in samples) {
                if (sample.tSec >= 0) power[sample.tSec] = max(0, sample.power)
            }
            return GhostTrack(ride.id, ride.startEpochMs, power)
        }
    }
}

/**
 * Where the rider stands against the ghost at one moment.
 *
 * @param elapsedSec seconds ridden so far (active time, pauses excluded, as the ghost's was).
 * @param myKj the rider's output so far.
 * @param ghostKj the ghost's output at the same elapsed time (its total once it has finished).
 * @param gapSec how far ahead in time the rider is: the ghost needed this many more seconds to
 *   reach the rider's current output. Negative when behind; `null` once the rider has passed
 *   the ghost's whole-ride total, where a time gap no longer means anything.
 * @param ghostPowerNow the ghost's power at this second, `null` once it has finished.
 * @param trendWatts the rider's average power over the last [GhostMath.TREND_WINDOW_SEC] seconds.
 * @param projectedKj the output the rider reaches at the ghost's finish time by holding
 *   [trendWatts]; once the ghost has finished, the rider's actual output at that time.
 * @param ghostTotalKj the ghost's whole-ride output.
 * @param ghostFinished the rider has ridden at least as long as the ghost did.
 */
data class GhostStanding(
    val elapsedSec: Int,
    val myKj: Double,
    val ghostKj: Double,
    val gapSec: Double?,
    val ghostPowerNow: Int?,
    val trendWatts: Int,
    val projectedKj: Double,
    val ghostTotalKj: Double,
    val ghostFinished: Boolean,
) {
    /** Output ahead of the ghost right now; negative when behind. */
    val deltaKj: Double get() = myKj - ghostKj

    /** Output ahead of the ghost at its finish time, on the current trend; negative when behind. */
    val projectedDeltaKj: Double get() = projectedKj - ghostTotalKj

    val ahead: Boolean get() = deltaKj >= 0.0

    val projectedAhead: Boolean get() = projectedDeltaKj >= 0.0
}

object GhostMath {
    /** The stretch of recent riding the trend is read from. */
    const val TREND_WINDOW_SEC = 60

    /** The moving-average window that makes a per-second power line readable. */
    const val SMOOTHING_WINDOW_SEC = 10

    /**
     * The rider's standing against [ghost], given the rider's power for each second ridden so
     * far ([myPower], one entry per elapsed second).
     */
    fun standing(ghost: GhostTrack, myPower: List<Int>): GhostStanding {
        val elapsed = myPower.size
        var myJoules = 0L
        var joulesAtGhostEnd = 0L
        for (i in 0 until elapsed) {
            myJoules += myPower[i]
            if (i < ghost.durationSec) joulesAtGhostEnd = myJoules
        }
        val finished = elapsed >= ghost.durationSec

        val window = min(TREND_WINDOW_SEC, elapsed)
        val trendWatts = if (window == 0) 0 else myPower.subList(elapsed - window, elapsed).sum() / window

        val projectedJoules = if (finished) {
            joulesAtGhostEnd
        } else {
            myJoules + trendWatts.toLong() * (ghost.durationSec - elapsed)
        }

        return GhostStanding(
            elapsedSec = elapsed,
            myKj = myJoules / 1000.0,
            ghostKj = ghost.joulesAt(elapsed) / 1000.0,
            gapSec = ghost.secondsToReach(myJoules)?.let { it - elapsed },
            ghostPowerNow = ghost.powerAt(elapsed),
            trendWatts = trendWatts,
            projectedKj = projectedJoules / 1000.0,
            ghostTotalKj = ghost.totalKj,
            ghostFinished = finished,
        )
    }

    /** The running output in kJ: entry `i` is everything produced through second `i`. */
    fun cumulativeKj(power: IntArray): FloatArray {
        val out = FloatArray(power.size)
        var joules = 0L
        for (i in power.indices) {
            joules += power[i]
            out[i] = joules / 1000f
        }
        return out
    }

    /**
     * Trailing moving average over [window] seconds (fewer at the start). The live line and the
     * ghost's line use the same one, so they lag by the same amount and stay comparable.
     */
    fun smooth(values: IntArray, window: Int = SMOOTHING_WINDOW_SEC): FloatArray {
        val out = FloatArray(values.size)
        var sum = 0L
        for (i in values.indices) {
            sum += values[i]
            if (i >= window) sum -= values[i - window]
            out[i] = sum.toFloat() / min(i + 1, window)
        }
        return out
    }
}
