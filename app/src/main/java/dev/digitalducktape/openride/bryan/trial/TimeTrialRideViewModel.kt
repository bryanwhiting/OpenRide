package dev.digitalducktape.openride.bryan.trial

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.digitalducktape.openride.bryan.ghost.GhostMath
import dev.digitalducktape.openride.bryan.ghost.GhostStanding
import dev.digitalducktape.openride.bryan.ghost.GhostTrack
import dev.digitalducktape.openride.core.data.Ride
import dev.digitalducktape.openride.core.data.RideRepository
import dev.digitalducktape.openride.core.ride.RideSessionManager
import dev.digitalducktape.openride.core.sensor.BikeDataSource
import dev.digitalducktape.openride.ui.ride.InRideUiState
import dev.digitalducktape.openride.ui.ride.LiveRideFeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Everything the time-trial ride screen renders.
 *
 * @param ride the live ride, as the plain in-ride screen sees it.
 * @param best the rider's best earlier attempt at this length, the ghost to beat; `null` for a
 *   first attempt (or while the track record is still loading).
 * @param effortPower the rider's power for each second of the timed effort so far.
 * @param standing the rider against [best] during the effort.
 * @param projection the effort's output and trend, used when there is no ghost.
 * @param outcome set once the effort is over and recorded.
 */
data class TimeTrialRideUiState(
    val durationMin: Int,
    val ride: InRideUiState = InRideUiState(),
    val phase: TrialPhase = TrialPhase.Warmup(0),
    val best: TrialResult? = null,
    val bestGhost: GhostTrack? = null,
    val effortPower: List<Int> = emptyList(),
    val standing: GhostStanding? = null,
    val projection: TrialProjection = TrialProjection(0.0, 0, 0.0),
    /** The rider against the target's straight-line path; `null` when no target was set. */
    val target: TargetStanding? = null,
    val outcome: TrialOutcome? = null,
    /** What the coach says, and the numbers it works from, during the effort. */
    val coach: CoachState = CoachState.Idle,
    /** The latest moment worth a flare; it stays set, and the screen shows it for a few seconds. */
    val flare: TrialFlare? = null,
    /** The rider's resistance and cadence for each second of the effort, beside [effortPower]. */
    val effortResistance: List<Int> = emptyList(),
    val effortCadence: List<Int> = emptyList(),
    /** Whether this trial is Ride or Die: fall too far behind for too long and it dies. */
    val rideOrDieMode: Boolean = false,
    /** Ride or Die's standing; `null` when the mode is off or there is no pace to judge against. */
    val rideOrDie: RideOrDieStatus? = null,
    /** The boost on offer, and how many this trial has claimed. */
    val boosts: BoostRun = BoostRun(),
)

/**
 * A time trial: a warm-up, then a timed effort whose output goes on the track record, inside an
 * ordinary recorded ride. Everything is counted in the ride's elapsed seconds.
 *
 * The freewheel auto-pause is switched off until the effort is over, so that coasting cannot stop
 * the clock; it is switched back on for the cool-down.
 */
class TimeTrialRideViewModel(
    private val rideSessionManager: RideSessionManager,
    private val bikeDataSource: BikeDataSource,
    private val store: TimeTrialStore,
    private val profileId: Long,
    private val durationMin: Int,
    private val warmupMin: Int,
    /** The target output in joules, or 0 for none. */
    private val targetJoules: Long,
    private val feed: LiveRideFeed,
    /** Where an older best attempt's resistance and cadence are recovered from; `null` skips that. */
    private val rideRepository: RideRepository? = null,
    /** Ride or Die: the trial dies if the rider stays too far behind the pace (see [RideOrDie]). */
    private val rideOrDie: Boolean = false,
    private val nowEpochMs: () -> Long = System::currentTimeMillis,
    /** Where the screen state is worked out, off the main thread. */
    private val compute: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    init {
        require(durationMin > 0) { "A time trial needs a length, got $durationMin min" }
        require(warmupMin >= 0) { "A warm-up cannot be negative, got $warmupMin min" }
    }

    private val durationSec = durationMin * 60

    /** The ride second the timed effort starts at: the warm-up's length, or sooner if it is skipped. */
    private val effortStartSec = MutableStateFlow(warmupMin * 60)
    private val series = ArrayList<Int>()
    private val resistanceSeries = ArrayList<Int>()
    private val cadenceSeries = ArrayList<Int>()
    private val ridePower = MutableStateFlow<List<Int>>(emptyList())
    private val rideDetail = MutableStateFlow(Pair<List<Int>, List<Int>>(emptyList(), emptyList()))
    private val flares = FlareDetector()
    private var lastFlare: TrialFlare? = null
    private val best = MutableStateFlow<TrialResult?>(null)
    private val outcome = MutableStateFlow<TrialOutcome?>(null)
    /** The effort second a Ride or Die trial died at; `null` while it lives (or the mode is off). */
    private val diedAtSec = MutableStateFlow<Int?>(null)
    private var recorded = false
    private var wasInDanger = false
    private var lastBoostResult: BoostResult? = null

    /** The average the trial is chasing, which a boost asks a little more than. */
    private fun paceWatts(best: TrialResult?): Int? =
        if (targetJoules > 0) (targetJoules / durationSec).toInt() else best?.avgWatts
    // Read by record() on the main thread and by the screen state on [compute].
    @Volatile private var paceFor: Pair<TrialResult?, LongArray?>? = null

    /** The pace Ride or Die judges against, worked out once per best. */
    private fun pace(best: TrialResult?): LongArray? {
        paceFor?.let { (forBest, pace) -> if (forBest === best) return pace }
        return RideOrDie.paceJoules(best, targetJoules, durationSec).also { paceFor = best to it }
    }

    init {
        rideSessionManager.autoPauseAllowed = false
        viewModelScope.launch {
            val found = TimeTrialMath.board(store.load(), profileId, durationMin).firstOrNull()
            best.value = found
            if (found != null && !found.hasDetail) backfill(found)?.let { best.value = it }
        }
        viewModelScope.launch {
            rideSessionManager.elapsedSec.collect { elapsed -> record(elapsed) }
        }
    }

    /**
     * Brings [series] up to [elapsed] entries (see the ghost ride's view model for the rule),
     * then records the attempt the moment the timed effort is complete.
     */
    private fun record(elapsed: Int) {
        val have = series.size
        if (elapsed <= have) return
        val missed = elapsed - have
        val value = if (missed > 1) {
            rideSessionManager.liveAggregates.value.avgPower
        } else {
            bikeDataSource.metrics.value.powerWatts
        }
        val metrics = bikeDataSource.metrics.value
        repeat(missed) {
            series.add(value.coerceAtLeast(0))
            resistanceSeries.add(metrics.resistancePercent.coerceAtLeast(0))
            cadenceSeries.add(metrics.cadenceRpm.coerceAtLeast(0))
        }
        rideDetail.value = resistanceSeries.toList() to cadenceSeries.toList()
        ridePower.value = series.toList()

        val start = effortStartSec.value
        if (rideOrDie && !recorded && series.size > start) {
            val effort = TimeTrialMath.effortPower(series, start, durationSec)
            RideOrDie.judge(effort, pace(best.value)).diedAtSec?.let { died ->
                // The trial is dead: nothing goes on the board, and the ride becomes a cool-down.
                recorded = true
                rideSessionManager.autoPauseAllowed = true
                diedAtSec.value = died
                return
            }
        }
        if (!recorded && series.size >= start + durationSec) {
            recorded = true
            rideSessionManager.autoPauseAllowed = true
            val boosts = BoostChallenges.run(series.subList(start, start + durationSec), durationSec, paceWatts(best.value))
            val result = TrialResult(
                boostsClaimed = boosts.claimed,
                boostsOffered = boosts.offered,
                profileId = profileId,
                durationMin = durationMin,
                warmupMin = warmupMin,
                finishedEpochMs = nowEpochMs(),
                power = series.subList(start, start + durationSec).toList(),
                resistance = resistanceSeries.subList(start, start + durationSec).toList(),
                cadence = cadenceSeries.subList(start, start + durationSec).toList(),
            )
            viewModelScope.launch {
                // A failed write (disk full, say) must not crash the ride or lose the result on screen.
                outcome.value = try {
                    TimeTrialMath.outcome(result, store.add(result))
                } catch (e: IOException) {
                    TimeTrialMath.outcome(result, store.results.value).copy(saved = false)
                }
            }
        }
    }

    private val ending = combine(outcome, diedAtSec) { outcome, died -> outcome to died }

    private val inputs = combine(effortStartSec, ridePower, rideDetail, best, ending) { start, power, detail, best, ending ->
        TrialInputs(start, power, detail.first, detail.second, best, ending.first, ending.second)
    }

    val uiState: Flow<TimeTrialRideUiState> = combine(feed.uiState, inputs) { ride, inputs ->
        val (start, power, resistance, cadence, best, outcome, died) = inputs
        // A dead Ride or Die trial ends where it died.
        val effortSec = died ?: durationSec
        val effort = TimeTrialMath.effortPower(power, start, effortSec)
        val phase = if (died != null) TrialPhase.Done else TimeTrialMath.phaseAt(power.size, start, durationSec)
        val rod = if (rideOrDie) pace(best)?.let { RideOrDie.judge(effort, it) } else null
        val ghost = best?.toGhost()
        val target = if (targetJoules > 0) TimeTrialMath.targetStanding(effort, durationSec, targetJoules) else null
        val boosts = if (effort.isEmpty()) BoostRun() else BoostChallenges.run(effort, durationSec, paceWatts(best))
        val coach = when (phase) {
            is TrialPhase.Effort -> TrialCoach.state(
                effortPower = effort,
                durationSec = durationSec,
                best = best,
                target = target,
                resistanceNow = ride.metrics.resistancePercent,
                cadenceNow = ride.metrics.cadenceRpm,
            ).let { state ->
                flares.next(state, durationSec)?.let { lastFlare = it }
                val danger = rod?.inDanger == true
                if (danger != wasInDanger) {
                    lastFlare = if (danger) {
                        TrialFlare("DANGER ZONE", "${RideOrDie.GRACE_SEC} s to get back within ${(RideOrDie.BEHIND_FRACTION * 100).toInt()}%", CueTone.FINAL, phase.doneSec)
                    } else {
                        TrialFlare("SURVIVED", "Back inside the line. Stay there.", CueTone.BOOST, phase.doneSec)
                    }
                    wasInDanger = danger
                }
                if (danger) state.copy(cue = RideOrDie.cue(rod!!)) else state
            }
            is TrialPhase.Warmup -> CoachState.Idle.copy(
                cue = TrialLabels.warmupCue(phase, best, target),
                paceWatts = target?.targetWatts ?: best?.avgWatts,
                rivalName = if (target != null) "Pacer" else if (best != null) "Ghost" else null,
                remainingSec = durationSec,
            )
            TrialPhase.Done -> CoachState.Idle.copy(
                cue = if (died != null) {
                    CoachCue("TRIAL DEAD", "Fell behind and stayed there. Spin it out.", CueTone.PUSH)
                } else {
                    CoachCue("TRIAL DONE", "Spin it out. Great work.", CueTone.READY)
                },
                // The result's numbers stay up through the cool-down.
                avgWatts = if (effort.isEmpty()) 0 else effort.sum() / effort.size,
                paceWatts = target?.targetWatts ?: best?.avgWatts,
            )
        }
        // After the coach's own flares, so a boost's result is never talked over.
        if (phase is TrialPhase.Effort) {
            boosts.last?.takeIf { it != lastBoostResult }?.let {
                lastBoostResult = it
                lastFlare = BoostLabels.flare(it, boosts.claimed, phase.doneSec)
            }
        }
        TimeTrialRideUiState(
            durationMin = durationMin,
            ride = ride,
            phase = phase,
            best = best,
            bestGhost = ghost,
            effortPower = effort,
            standing = if (ghost != null && phase is TrialPhase.Effort) GhostMath.standing(ghost, effort) else null,
            projection = TimeTrialMath.projection(effort, durationSec),
            target = target,
            outcome = outcome,
            coach = coach,
            flare = lastFlare,
            effortResistance = TimeTrialMath.effortPower(resistance, start, effortSec),
            effortCadence = TimeTrialMath.effortPower(cadence, start, effortSec),
            rideOrDieMode = rideOrDie,
            rideOrDie = rod,
            boosts = boosts,
        )
    }.flowOn(compute)

    /**
     * Fills in an older attempt's resistance and cadence from the ride it was part of, and saves
     * it so this happens once. The ride is the one that started before the attempt finished and
     * whose samples contain its power; `null` when it is gone or nothing matches.
     */
    private suspend fun backfill(result: TrialResult): TrialResult? {
        val repository = rideRepository ?: return null
        return try {
            withContext(compute) { findDetail(repository, result) }?.also { store.replace(result, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Recovery is a nicety: the race runs on power alone without it.
            null
        }
    }

    /** The search behind [backfill]; heavy (it slides the effort along whole rides), so off the main thread. */
    private suspend fun findDetail(repository: RideRepository, result: TrialResult): TrialResult? {
        val rides = repository.observeHistory(profileId).first()
            .filter { it.startEpochMs <= result.finishedEpochMs && it.startEpochMs >= result.finishedEpochMs - BACKFILL_LOOKBACK_MS }
            .sortedByDescending { it.startEpochMs }
        for (ride in rides) {
            val samples = repository.getSamples(ride.id)
            if (samples.isEmpty()) continue
            val last = samples.maxOf { it.tSec }
            // A corrupt sample time would size the arrays below; no real ride is this long.
            if (last < 0 || last > MAX_RIDE_SEC) continue
            val power = IntArray(last + 1)
            val res = IntArray(last + 1)
            val cad = IntArray(last + 1)
            for (sample in samples) {
                if (sample.tSec < 0) continue
                power[sample.tSec] = sample.power.coerceAtLeast(0)
                res[sample.tSec] = sample.resistance.coerceAtLeast(0)
                cad[sample.tSec] = sample.cadence.coerceAtLeast(0)
            }
            return TrialBackfill.fill(result, power, res, cad) ?: continue
        }
        return null
    }

    /** Ends the warm-up now: the timed effort starts with the next second. */
    fun skipWarmup() {
        val elapsed = series.size
        if (elapsed < effortStartSec.value) effortStartSec.value = elapsed
    }

    fun pause() = feed.pause()

    fun resume() = feed.resume()

    /** Stops and saves the ride; the summary follows from the session reaching Finished. */
    suspend fun endRide(): Ride? = feed.endRide()

    private companion object {
        /** How long before an attempt finished its ride can have started. */
        const val BACKFILL_LOOKBACK_MS = 4L * 60 * 60 * 1000

        /** Longer than any real ride; a sample past this is corrupt. */
        const val MAX_RIDE_SEC = 6 * 60 * 60
    }

    override fun onCleared() {
        rideSessionManager.autoPauseAllowed = true
    }
}

private data class TrialInputs(
    val start: Int,
    val power: List<Int>,
    val resistance: List<Int>,
    val cadence: List<Int>,
    val best: TrialResult?,
    val outcome: TrialOutcome?,
    val diedAtSec: Int?,
)
