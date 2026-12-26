package dev.digitalducktape.openride.bryan.trial

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A boost on offer: hold an average of [watts] for [holdSec] seconds to claim it.
 *
 * @param startSec the effort second the offer appeared at; the hold starts [BoostChallenges.LEAD_SEC] later.
 * @param leadLeftSec seconds until the hold starts; 0 once it is running.
 * @param heldSec seconds of the hold ridden so far.
 * @param avgWatts the rider's average over the hold so far; 0 before it starts.
 */
data class BoostChallenge(
    val startSec: Int,
    val watts: Int,
    val holdSec: Int,
    val leadLeftSec: Int,
    val heldSec: Int,
    val avgWatts: Int,
) {
    val holding: Boolean get() = leadLeftSec == 0
    val secondsLeft: Int get() = holdSec - heldSec
    val onTrack: Boolean get() = avgWatts >= watts
}

/** How the last finished boost went. */
data class BoostResult(val claimed: Boolean, val watts: Int, val holdSec: Int, val avgWatts: Int, val atSec: Int)

/** Where the boosts stand at one second of the effort. */
data class BoostRun(
    val active: BoostChallenge? = null,
    val claimed: Int = 0,
    val offered: Int = 0,
    val last: BoostResult? = null,
) {
    val medal: Medal? get() = Medal.forBoosts(claimed)
}

/** What a trial's claimed boosts add up to. */
enum class Medal(val label: String, val icon: String, val boosts: Int) {
    BRONZE("Bronze", "🥉", 2),
    SILVER("Silver", "🥈", 4),
    GOLD("Gold", "🥇", 6),
    ;

    companion object {
        fun forBoosts(claimed: Int): Medal? = entries.lastOrNull { claimed >= it.boosts }

        /** The next medal up from [claimed] boosts, or `null` at gold. */
        fun next(claimed: Int): Medal? = entries.firstOrNull { claimed < it.boosts }
    }
}

/**
 * Boosts: when the rider's power drops off the pace they were holding, the trial offers a short,
 * hard hold ("hit 325 W for 30 s"). Average the watts over the hold and the boost is claimed;
 * enough of them in one trial earn a medal.
 *
 * Plain Kotlin, replayed from the effort's power each second, so a boost is the same however
 * often the screen asks and it can be unit-tested without a bike.
 */
object BoostChallenges {
    /** Nothing is offered before the rider has settled into the effort. */
    const val MIN_START_SEC = 60

    /** Seconds between the offer and the start of the hold, to read it and wind up. */
    const val LEAD_SEC = 3

    /** The recent stretch whose power is checked for a drop. */
    const val RECENT_SEC = 10

    /** The stretch before it, which says what the rider had been holding. */
    const val BASE_SEC = 60

    /** A drop is the recent stretch falling to this share of the one before it. */
    const val FADE_RATIO = 0.93

    /** The hold asks for this much more than what the rider had been holding. */
    const val LIFT_RATIO = 1.08

    /** The hold never asks for more than this much over what the rider had been holding. */
    const val MAX_LIFT_RATIO = 1.25

    /** With a pace to beat, the hold asks for at least this much over it. */
    const val PACE_LIFT_RATIO = 1.05

    /** Seconds after one boost ends before another can be offered. */
    const val COOLDOWN_SEC = 45

    /** A boost must end this long before the trial does: the finish is its own fight. */
    const val FINISH_CLEAR_SEC = 20

    /** Holds get longer through a trial: the first, the second, then every one after. */
    val HoldsSec: List<Int> = listOf(10, 20, 30)

    fun holdFor(offeredBefore: Int): Int = HoldsSec[min(offeredBefore, HoldsSec.lastIndex)]

    /**
     * The boosts as they stand after [effortPower] (one entry per second of the effort).
     *
     * @param paceWatts the average the trial is chasing (the target's, or the best attempt's);
     *   `null` for a first attempt.
     */
    fun run(effortPower: List<Int>, durationSec: Int, paceWatts: Int?): BoostRun {
        val n = min(effortPower.size, durationSec)
        val prefix = LongArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + effortPower[i].coerceAtLeast(0)
        fun mean(from: Int, to: Int): Double = if (to <= from) 0.0 else (prefix[to] - prefix[from]).toDouble() / (to - from)

        var claimed = 0
        var offered = 0
        var last: BoostResult? = null
        var nextAllowed = MIN_START_SEC
        // The open challenge: its offer second, watts and hold length.
        var start = -1
        var watts = 0
        var hold = 0

        for (t in 1..n) {
            if (start >= 0) {
                val holdFrom = start + LEAD_SEC
                if (t >= holdFrom + hold) {
                    val avg = mean(holdFrom, holdFrom + hold).roundToInt()
                    val won = avg >= watts
                    if (won) claimed++
                    last = BoostResult(claimed = won, watts = watts, holdSec = hold, avgWatts = avg, atSec = t)
                    start = -1
                    nextAllowed = t + COOLDOWN_SEC
                }
                continue
            }
            if (t < nextAllowed || t < RECENT_SEC + BASE_SEC) continue
            val nextHold = holdFor(offered)
            if (durationSec - t < LEAD_SEC + nextHold + FINISH_CLEAR_SEC) continue
            val recent = mean(t - RECENT_SEC, t)
            val base = mean(t - RECENT_SEC - BASE_SEC, t - RECENT_SEC)
            if (base <= 0.0 || recent > base * FADE_RATIO) continue
            start = t
            hold = nextHold
            watts = targetWatts(base, paceWatts)
            offered++
        }

        val active = if (start < 0) null else {
            val holdFrom = start + LEAD_SEC
            val held = (n - holdFrom).coerceIn(0, hold)
            BoostChallenge(
                startSec = start,
                watts = watts,
                holdSec = hold,
                leadLeftSec = (holdFrom - n).coerceAtLeast(0),
                heldSec = held,
                avgWatts = if (held == 0) 0 else mean(holdFrom, holdFrom + held).roundToInt(),
            )
        }
        return BoostRun(active = active, claimed = claimed, offered = offered, last = last)
    }

    /**
     * The watts a boost asks for: a lift over what the rider had been holding ([baseWatts]), at
     * least a little over the pace when there is one, never out of reach, rounded up to a 5.
     */
    fun targetWatts(baseWatts: Double, paceWatts: Int?): Int {
        val lifted = baseWatts * LIFT_RATIO
        val overPace = (paceWatts ?: 0) * PACE_LIFT_RATIO
        val asked = min(max(lifted, overPace), baseWatts * MAX_LIFT_RATIO)
        return ((asked + 4.999).toInt() / 5) * 5
    }
}

/** The boosts' wording, kept apart from the composables so it can be unit-tested. */
object BoostLabels {
    fun headline(challenge: BoostChallenge): String =
        if (challenge.holding) "HOLD ${challenge.watts} W" else "YOU CAN DO MORE"

    fun detail(challenge: BoostChallenge): String = if (challenge.holding) {
        "${challenge.secondsLeft} s left · averaging ${challenge.avgWatts} W"
    } else {
        "Hit ${challenge.watts} W for the next ${challenge.holdSec} s to claim a boost. Starts in ${challenge.leadLeftSec}."
    }

    fun flare(result: BoostResult, claimedTotal: Int, atSec: Int): TrialFlare = if (result.claimed) {
        val medal = Medal.forBoosts(claimedTotal)?.takeIf { it.boosts == claimedTotal }
        TrialFlare(
            title = if (medal != null) "${medal.label.uppercase()} MEDAL!" else "BOOST CLAIMED!",
            subtitle = "${result.avgWatts} W for ${result.holdSec} s · ${tally(claimedTotal)}",
            tone = CueTone.BOOST,
            atSec = atSec,
            boost = true,
        )
    } else {
        TrialFlare(
            title = "BOOST MISSED",
            subtitle = "${result.avgWatts} W, needed ${result.watts} W. The next one is yours.",
            tone = CueTone.PUSH,
            atSec = atSec,
            boost = true,
        )
    }

    /** "3 boosts · 1 more for silver". */
    fun tally(claimed: Int): String {
        val count = if (claimed == 1) "1 boost" else "$claimed boosts"
        val next = Medal.next(claimed) ?: return "$count · gold"
        return "$count · ${next.boosts - claimed} more for ${next.label.lowercase()}"
    }

    /** A finished attempt's boosts for the leaderboard, or `null` when it claimed none. */
    fun board(claimed: Int): String? = when {
        claimed <= 0 -> null
        else -> listOfNotNull(Medal.forBoosts(claimed)?.icon, if (claimed == 1) "1 boost" else "$claimed boosts").joinToString(" ")
    }

    /** Every medal a rider holds, across all lengths: "🥇 2 · 🥈 1 · 🥉 4 · 37 boosts claimed". */
    fun cabinet(results: List<TrialResult>): String {
        val boosts = results.sumOf { it.boostsClaimed }
        if (boosts == 0) return "No boosts yet. When your power drops mid-trial one is offered: hold the watts to claim it."
        val medals = Medal.entries.reversed().mapNotNull { medal ->
            val count = results.count { Medal.forBoosts(it.boostsClaimed) == medal }
            if (count == 0) null else "${medal.icon} $count"
        }
        val claimed = if (boosts == 1) "1 boost claimed" else "$boosts boosts claimed"
        return (medals + claimed).joinToString(" · ")
    }
}
