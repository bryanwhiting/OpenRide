package dev.digitalducktape.openride.bryan.trial

import kotlin.math.ceil

/**
 * Where a Ride or Die trial stands right now.
 *
 * @param deficitPct how far the rider's output is behind the pace's output at this second, as a
 *   percentage of the pace's (negative when ahead). `null` before the judge is armed.
 * @param dangerSec how long the rider has been past the line without a break; 0 when safe.
 * @param secondsLeft seconds left to recover before the trial dies; `null` when safe.
 * @param recoverWatts the average power over the seconds left that gets back inside the line.
 * @param shortKj how much output the rider is short of the line right now; 0 when inside it.
 * @param diedAtSec the effort second the trial died at; `null` while it is alive.
 */
data class RideOrDieStatus(
    val deficitPct: Double?,
    val dangerSec: Int,
    val secondsLeft: Int?,
    val recoverWatts: Int?,
    val diedAtSec: Int?,
    val shortKj: Double = 0.0,
) {
    /** What to tell the rider to do: a power while one is humanly holdable, else the output to find. */
    val rescue: String get() = rescueSentence.uppercase().replace("KJ", "kJ")

    /** [rescue] in sentence case, for the coach's line. */
    val rescueSentence: String
        get() = recoverWatts?.takeIf { it <= MAX_SHOWN_WATTS }?.let { "Hold $it W" } ?: "Find %.1f kJ".format(shortKj)

    val inDanger: Boolean get() = secondsLeft != null && diedAtSec == null
    val dead: Boolean get() = diedAtSec != null

    companion object {
        /** Above this a "hold N W" stops meaning anything; the countdown asks for output instead. */
        const val MAX_SHOWN_WATTS = 999

        val Safe = RideOrDieStatus(deficitPct = null, dangerSec = 0, secondsLeft = null, recoverWatts = null, diedAtSec = null)
    }
}

/**
 * Ride or Die: fall more than [BEHIND_FRACTION] behind the pace (the target's steady path if one
 * is set, else the best attempt) and a [GRACE_SEC] countdown starts. Get back inside the line
 * and it resets; let it run out and the trial dies.
 *
 * "Behind" is measured on output so far, the same race the ghost is run on, so one soft second
 * does not count against the rider, only a real slide. The first [ARM_AFTER_SEC] are never judged:
 * a few watts' difference off the line is a big fraction of very little output.
 *
 * Worked out from the whole effort each time, so it needs no state and replays the same way.
 */
object RideOrDie {
    const val BEHIND_FRACTION = 0.10
    const val GRACE_SEC = 30
    const val ARM_AFTER_SEC = 30

    /**
     * The pace's output in joules after each second, `[0]` = 0 and `[t]` = after `t` seconds, for
     * `t` up to [durationSec]; `null` when there is nothing to pace against.
     */
    fun paceJoules(best: TrialResult?, targetJoules: Long, durationSec: Int): LongArray? {
        if (durationSec <= 0) return null
        val out = LongArray(durationSec + 1)
        when {
            targetJoules > 0 -> for (t in 1..durationSec) out[t] = targetJoules * t / durationSec
            best != null && best.power.isNotEmpty() -> {
                // A best shorter than this effort (it should not be) holds its last second.
                for (t in 1..durationSec) out[t] = out[t - 1] + best.power[minOf(t - 1, best.power.lastIndex)]
            }
            else -> return null
        }
        return out
    }

    /** Where the rider stands after [effortPower]'s seconds against [pace] (see [paceJoules]). */
    fun judge(effortPower: List<Int>, pace: LongArray?): RideOrDieStatus {
        if (pace == null) return RideOrDieStatus.Safe
        var mine = 0L
        var runStart = -1
        var deficit: Double? = null
        val done = minOf(effortPower.size, pace.size - 1)
        for (t in 1..done) {
            mine += effortPower[t - 1].coerceAtLeast(0)
            if (t <= ARM_AFTER_SEC || pace[t] <= 0) {
                runStart = -1
                continue
            }
            deficit = (pace[t] - mine) * 100.0 / pace[t]
            val behind = mine < pace[t] * (1 - BEHIND_FRACTION)
            if (!behind) {
                runStart = -1
            } else {
                if (runStart < 0) runStart = t
                if (t - runStart + 1 > GRACE_SEC) {
                    return RideOrDieStatus(deficit, t - runStart, 0, null, diedAtSec = t)
                }
            }
        }
        if (runStart < 0) return RideOrDieStatus(deficit, 0, null, null, null)
        val dangerSec = done - runStart + 1
        val left = GRACE_SEC - dangerSec
        // What gets the output back to the line by the time the countdown ends.
        val end = minOf(done + left.coerceAtLeast(1), pace.size - 1)
        val lineThen = pace[end] * (1 - BEHIND_FRACTION)
        val recover = if (end > done) ceil((lineThen - mine) / (end - done)).toInt().coerceAtLeast(0) else null
        val short = (pace[done] * (1 - BEHIND_FRACTION) - mine).coerceAtLeast(0.0) / 1000.0
        return RideOrDieStatus(deficit, dangerSec, left, recover, null, short)
    }

    /** The coach's line while the countdown runs. */
    fun cue(status: RideOrDieStatus): CoachCue = CoachCue(
        headline = "RIDE OR DIE · ${status.secondsLeft}s",
        detail = "%.0f%% behind. %s to survive.".format(status.deficitPct ?: 0.0, status.rescueSentence),
        tone = CueTone.FINAL,
    )
}
