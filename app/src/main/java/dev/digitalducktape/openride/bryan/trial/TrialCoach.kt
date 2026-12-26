package dev.digitalducktape.openride.bryan.trial

import dev.digitalducktape.openride.bryan.ghost.GhostMath
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The mood of a coaching cue, which sets its colour and how loudly it is drawn. */
enum class CueTone {
    /** Warm-up or a first attempt: nothing to chase yet. */
    READY,

    /** Ahead and pulling away. */
    BOOST,

    /** Doing enough: hold it. */
    HOLD,

    /** Not enough: speed up. */
    PUSH,

    /** The last minute. */
    FINAL,
}

/** What the coach says right now: a shout, the numbers behind it, and how to match the ghost. */
data class CoachCue(
    val headline: String,
    val detail: String,
    val tone: CueTone,
    /** A concrete change to make, from the ghost's own resistance and cadence; `null` if none. */
    val matchHint: String? = null,
)

/** A surge in the ghost's ride coming up shortly. */
data class GhostSurge(val inSec: Int, val watts: Int, val resistance: Int?)

/**
 * Everything the coach works out each second, shared by the dashboard and the tunnel.
 *
 * @param avgWatts the rider's average over the effort so far.
 * @param powerNow the rider's power, smoothed like the charts' line.
 * @param neededWatts the steady power that reaches the target (or beats the ghost) from here.
 * @param paceWatts the level the average has to stay above: the target's, or the ghost's average.
 * @param gapSec seconds ahead of the ghost (or the target's pacer); negative when behind.
 * @param gapKj output ahead of the ghost (or the target's path); negative when behind.
 * @param gradePercent how hard the ghost's next stretch is against its own average, as a hill.
 * @param boostLevel 0–3, for an unbroken run at or above [neededWatts]: 10 s, 30 s, 60 s.
 * @param boostSec how long that run has lasted.
 */
data class CoachState(
    val cue: CoachCue,
    val avgWatts: Int,
    val powerNow: Int,
    val neededWatts: Int?,
    val paceWatts: Int?,
    val ghostPowerNow: Int?,
    val ghostResistanceNow: Int?,
    val ghostCadenceNow: Int?,
    val surge: GhostSurge?,
    val gapSec: Double?,
    val gapKj: Double?,
    val gradePercent: Float,
    val boostLevel: Int,
    val boostSec: Int,
    val progress: Float,
    val remainingSec: Int,
    /** Who the rider is racing in the tunnel: "Ghost" or "Pacer"; `null` for a first attempt. */
    val rivalName: String?,
) {
    /** The average is at or above the line it has to stay above (true when there is no line). */
    val avgOnPace: Boolean get() = paceWatts == null || avgWatts >= paceWatts

    val ahead: Boolean get() = (gapKj ?: 0.0) >= 0.0

    companion object {
        val Idle = CoachState(
            cue = CoachCue("GET READY", "Warm up and find your rhythm.", CueTone.READY),
            avgWatts = 0, powerNow = 0, neededWatts = null, paceWatts = null,
            ghostPowerNow = null, ghostResistanceNow = null, ghostCadenceNow = null, surge = null,
            gapSec = null, gapKj = null, gradePercent = 0f, boostLevel = 0, boostSec = 0,
            progress = 0f, remainingSec = 0, rivalName = null,
        )
    }
}

/**
 * The time-trial coach: plain Kotlin, worked out fresh from the effort each second, so it can be
 * unit-tested without a bike. It races the rider's best attempt at this length (the ghost) and,
 * when one was set, the target's steady path, and says what to do about it.
 */
object TrialCoach {
    /** How far ahead the coach looks for a ghost surge. */
    const val LOOKAHEAD_SEC = 15

    /** A surge is the ghost's next stretch beating its current power by this share. */
    const val SURGE_RATIO = 1.12

    /** The window the hill is read from: the ghost's next stretch. */
    const val GRADE_WINDOW_SEC = 20

    /** Resistance this far under the ghost's is worth calling out. */
    const val RESISTANCE_SLACK = 3

    /** Cadence this far under the ghost's is worth calling out. */
    const val CADENCE_SLACK = 5

    fun state(
        effortPower: List<Int>,
        durationSec: Int,
        best: TrialResult?,
        target: TargetStanding?,
        resistanceNow: Int,
        cadenceNow: Int,
    ): CoachState {
        val done = effortPower.size
        val remaining = (durationSec - done).coerceAtLeast(0)
        val joules = effortPower.sumOf { it.toLong() }
        val avg = if (done == 0) 0 else (joules / done).toInt()
        val powerNow = smoothedTail(effortPower)

        val ghost = best?.takeIf { it.power.isNotEmpty() }
        val ghostSmoothed = ghost?.smoothedPower
        val ghostNow = ghostSmoothed?.getOrNull(done)?.roundToInt()
        val ghostAvg = ghost?.avgWatts

        // The line to beat: the target when there is one, else one joule past the ghost's total.
        val neededWatts: Int? = when {
            target != null -> target.neededWatts
            ghost != null -> neededFor(ghost.joules + 1, joules, remaining)
            else -> null
        }
        val paceWatts: Int? = target?.targetWatts ?: ghostAvg

        val gapKj: Double? = when {
            target != null -> target.paceDeltaKj
            ghost != null -> (joules - ghostJoulesAt(ghost, done)) / 1000.0
            else -> null
        }
        val gapSec: Double? = when {
            target != null && target.targetWatts > 0 -> target.paceDeltaKj * 1000.0 / target.targetWatts
            ghost != null -> ghost.toGhost().secondsToReach(joules)?.let { it - done }
                ?: ((joules - ghost.joules) / max(1, ghost.avgWatts).toDouble())
            else -> null
        }

        val surge = ghostSmoothed?.let { surgeAhead(ghost, it, done) }
        val grade = ghostSmoothed?.let { gradeAt(it, done, ghostAvg ?: 0) } ?: 0f
        val boostSec = neededWatts?.let { boostRun(effortPower, max(it, 1)) } ?: 0
        val boostLevel = when {
            boostSec >= 60 -> 3
            boostSec >= 30 -> 2
            boostSec >= 10 -> 1
            else -> 0
        }

        val ghostRes = ghost?.resistanceAt(done.coerceAtMost(ghost.power.lastIndex))
        val ghostCad = ghost?.cadenceAt(done.coerceAtMost(ghost.power.lastIndex))
        val behindNeed = neededWatts != null && powerNow < neededWatts
        val hint = if (behindNeed) matchHint(resistanceNow, cadenceNow, ghostRes, ghostCad) else null

        val cue = cue(
            done = done,
            remaining = remaining,
            powerNow = powerNow,
            avg = avg,
            neededWatts = neededWatts,
            gapKj = gapKj,
            boostLevel = boostLevel,
            surge = surge,
            projectedKj = (joules + powerNow.toLong() * remaining) / 1000.0,
            rival = if (target != null) "target" else "ghost",
        ).copy(matchHint = hint)

        return CoachState(
            cue = cue,
            avgWatts = avg,
            powerNow = powerNow,
            neededWatts = neededWatts,
            paceWatts = paceWatts,
            ghostPowerNow = ghostNow,
            ghostResistanceNow = ghostRes,
            ghostCadenceNow = ghostCad,
            surge = surge,
            gapSec = gapSec,
            gapKj = gapKj,
            gradePercent = grade,
            boostLevel = boostLevel,
            boostSec = boostSec,
            progress = if (durationSec == 0) 0f else (done.toFloat() / durationSec).coerceIn(0f, 1f),
            remainingSec = remaining,
            rivalName = when {
                target != null -> "Pacer"
                ghost != null -> "Ghost"
                else -> null
            },
        )
    }

    private fun cue(
        done: Int,
        remaining: Int,
        powerNow: Int,
        avg: Int,
        neededWatts: Int?,
        gapKj: Double?,
        boostLevel: Int,
        surge: GhostSurge?,
        projectedKj: Double,
        rival: String,
    ): CoachCue {
        if (done < 5) return CoachCue("GO GO GO", "Settle in fast. The clock is running.", CueTone.READY)

        if (neededWatts == null) {
            // A first attempt: there is no one to chase, so sell the mark it is setting.
            return if (remaining <= 60) {
                CoachCue("FINAL MINUTE", "Empty the tank. Every watt sets the mark.", CueTone.FINAL)
            } else {
                CoachCue("SET THE MARK", "$powerNow W now heads for %.0f kJ. Average $avg W.".format(projectedKj), CueTone.READY)
            }
        }

        val behind = (gapKj ?: 0.0) < 0.0
        val short = neededWatts - powerNow
        if (remaining <= 60) {
            return if (behind) {
                CoachCue("ALL OUT NOW", "Need $neededWatts W to catch the $rival. You're at $powerNow W.", CueTone.FINAL)
            } else {
                CoachCue("BRING IT HOME", "Ahead by %.1f kJ. Hold $neededWatts W and it's yours.".format(gapKj ?: 0.0), CueTone.FINAL)
            }
        }

        if (surge != null && !behind) {
            val res = surge.resistance?.let { " at resistance $it" }.orEmpty()
            return CoachCue("GHOST ATTACKS IN ${surge.inSec}s", "It jumps to ${surge.watts} W$res. Cover it.", CueTone.PUSH)
        }

        return when {
            behind && short > 0 -> CoachCue("SPEED UP", "Need $neededWatts W, you're at $powerNow W. Find +$short W.", CueTone.PUSH)
            behind -> CoachCue("CLOSING IN", "$powerNow W is reeling the $rival in. Keep it there.", CueTone.HOLD)
            short <= 0 && boostLevel > 0 -> CoachCue("BOOST ×$boostLevel", "Pulling away at $powerNow W. %+.1f kJ.".format(gapKj ?: 0.0), CueTone.BOOST)
            short <= 0 -> CoachCue("ON PACE", "Ahead by %.1f kJ. Hold $neededWatts W or more.".format(gapKj ?: 0.0), CueTone.HOLD)
            else -> CoachCue("DON'T FADE", "Down to $powerNow W. Hold $neededWatts W to stay ahead.", CueTone.PUSH)
        }
    }

    /** The steady watts that add [goalJoules] − [haveJoules] in [remainingSec]; 0 once there. */
    fun neededFor(goalJoules: Long, haveJoules: Long, remainingSec: Int): Int = when {
        haveJoules >= goalJoules -> 0
        remainingSec <= 0 -> 0
        else -> ((goalJoules - haveJoules + remainingSec - 1) / remainingSec).toInt()
    }

    /** The rider's power over the charts' smoothing window. */
    fun smoothedTail(power: List<Int>): Int {
        if (power.isEmpty()) return 0
        val n = min(GhostMath.SMOOTHING_WINDOW_SEC, power.size)
        var sum = 0L
        for (i in power.size - n until power.size) sum += power[i]
        return (sum / n).toInt()
    }

    /** How many of the last seconds in a row were at or above [watts]. */
    fun boostRun(power: List<Int>, watts: Int): Int {
        var run = 0
        for (i in power.indices.reversed()) {
            if (power[i] >= watts) run++ else break
        }
        return run
    }

    private fun ghostJoulesAt(ghost: TrialResult, sec: Int): Long {
        var sum = 0L
        for (i in 0 until min(sec, ghost.power.size)) sum += ghost.power[i]
        return sum
    }

    /** The first second in the next [LOOKAHEAD_SEC] where the ghost climbs well above where it is. */
    fun surgeAhead(ghost: TrialResult, smoothed: FloatArray, now: Int): GhostSurge? {
        val current = smoothed.getOrNull(now) ?: return null
        if (current <= 0f) return null
        val limit = min(smoothed.size - 1, now + LOOKAHEAD_SEC)
        for (t in now + 1..limit) {
            if (smoothed[t] >= current * SURGE_RATIO && smoothed[t] >= ghost.avgWatts * 1.05) {
                // Report the top of the climb, not its first step.
                var peakT = t
                while (peakT + 1 <= min(smoothed.size - 1, t + 10) && smoothed[peakT + 1] > smoothed[peakT]) peakT++
                return GhostSurge(inSec = t - now, watts = smoothed[peakT].roundToInt(), resistance = ghost.resistanceAt(peakT))
            }
        }
        return null
    }

    /** The ghost's next stretch against its own average, as a road grade: harder is uphill. */
    fun gradeAt(smoothed: FloatArray, now: Int, ghostAvg: Int): Float {
        if (ghostAvg <= 0 || now >= smoothed.size) return 0f
        val end = min(smoothed.size, now + GRADE_WINDOW_SEC)
        var sum = 0f
        for (t in now until end) sum += smoothed[t]
        val ratio = sum / (end - now) / ghostAvg - 1f
        return (ratio * 40f).coerceIn(-6f, 12f)
    }

    /** The change to make to ride like the ghost did here: more resistance first, then cadence. */
    fun matchHint(resistanceNow: Int, cadenceNow: Int, ghostResistance: Int?, ghostCadence: Int?): String? = when {
        ghostResistance != null && resistanceNow < ghostResistance - RESISTANCE_SLACK ->
            "Resistance +${ghostResistance - resistanceNow} → $ghostResistance like your ghost"
        ghostCadence != null && cadenceNow < ghostCadence - CADENCE_SLACK ->
            "Cadence +${ghostCadence - cadenceNow} → $ghostCadence rpm like your ghost"
        else -> null
    }
}

/** A moment worth celebrating (or warning about), flashed over the screen for a few seconds. */
data class TrialFlare(val title: String, val subtitle: String, val tone: CueTone, val atSec: Int)

/**
 * Spots the moments that earn a flare, by comparing each second's [CoachState] with the last:
 * passing the ghost or losing to it, a higher boost level, quarter marks, the last minute and the
 * last ten seconds. It remembers only what it needs to fire each flare once.
 */
class FlareDetector {
    private var last: CoachState? = null
    private val firedMarks = mutableSetOf<String>()

    /** Who leads, once a margin past [LEAD_HYSTERESIS_KJ] settles it; `null` until then. */
    private var leading: Boolean? = null
    private var lastLeadChangeSec = -LEAD_COOLDOWN_SEC

    fun next(state: CoachState, durationSec: Int): TrialFlare? {
        val prev = last
        last = state
        // Who leads is tracked from the very first second, so the first change of lead counts.
        val gap = state.gapKj
        val before = leading
        if (gap != null) {
            leading = when {
                gap >= LEAD_HYSTERESIS_KJ -> true
                gap <= -LEAD_HYSTERESIS_KJ -> false
                else -> leading
            }
        }
        if (prev == null || durationSec <= 0) return null
        val sec = durationSec - state.remainingSec

        val rival = state.rivalName
        if (gap != null && rival != null) {
            val now = leading
            if (before != null && now != null && now != before && sec - lastLeadChangeSec >= LEAD_COOLDOWN_SEC) {
                lastLeadChangeSec = sec
                return if (now) {
                    TrialFlare("PASSED THE ${rival.uppercase()}!", "You're in front. Now stay there.", CueTone.BOOST, sec)
                } else {
                    TrialFlare("${rival.uppercase()} TOOK THE LEAD", "Answer it. Speed up now.", CueTone.PUSH, sec)
                }
            }
        }

        if (state.boostLevel > prev.boostLevel) {
            return TrialFlare("BOOST ×${state.boostLevel}", "${state.boostSec}s straight above ${state.neededWatts ?: 0} W", CueTone.BOOST, sec)
        }

        val marks = listOf(
            Triple("q1", state.progress >= 0.25f, "25% DONE"),
            Triple("half", state.progress >= 0.5f, "HALFWAY"),
            Triple("q3", state.progress >= 0.75f, "75% DONE"),
            Triple("min", state.remainingSec in 1..60 && durationSec > 120, "FINAL MINUTE"),
            Triple("ten", state.remainingSec in 1..10, "10 SECONDS"),
        )
        for ((key, reached, title) in marks) {
            if (reached && firedMarks.add(key)) {
                val sub = when {
                    state.gapKj == null -> "Average ${state.avgWatts} W"
                    state.ahead -> "%+.1f kJ ahead · avg ${state.avgWatts} W".format(state.gapKj)
                    else -> "%.1f kJ behind · need ${state.neededWatts ?: 0} W".format(-state.gapKj)
                }
                val tone = if (key == "min" || key == "ten") CueTone.FINAL else if (state.ahead) CueTone.BOOST else CueTone.PUSH
                return TrialFlare(title, sub, tone, sec)
            }
        }
        return null
    }

    companion object {
        /** A lead change must clear this margin, so a dead heat does not flicker. */
        const val LEAD_HYSTERESIS_KJ = 0.05

        /** Lead-change flares are at least this far apart. */
        const val LEAD_COOLDOWN_SEC = 20
    }
}
