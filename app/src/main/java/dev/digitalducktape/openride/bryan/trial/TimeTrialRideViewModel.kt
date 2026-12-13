package dev.digitalducktape.openride.bryan.trial

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.digitalducktape.openride.bryan.ghost.GhostMath
import dev.digitalducktape.openride.bryan.ghost.GhostStanding
import dev.digitalducktape.openride.bryan.ghost.GhostTrack
import dev.digitalducktape.openride.core.data.Ride
import dev.digitalducktape.openride.core.ride.RideSessionManager
import dev.digitalducktape.openride.core.sensor.BikeDataSource
import dev.digitalducktape.openride.ui.ride.InRideUiState
import dev.digitalducktape.openride.ui.ride.LiveRideFeed
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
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
    private val nowEpochMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val durationSec = durationMin * 60

    /** The ride second the timed effort starts at: the warm-up's length, or sooner if it is skipped. */
    private val effortStartSec = MutableStateFlow(warmupMin * 60)
    private val series = ArrayList<Int>()
    private val ridePower = MutableStateFlow<List<Int>>(emptyList())
    private val best = MutableStateFlow<TrialResult?>(null)
    private val outcome = MutableStateFlow<TrialOutcome?>(null)
    private var recorded = false

    init {
        rideSessionManager.autoPauseAllowed = false
        viewModelScope.launch {
            best.value = TimeTrialMath.board(store.load(), profileId, durationMin).firstOrNull()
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
        repeat(missed) { series.add(value.coerceAtLeast(0)) }
        ridePower.value = series.toList()

        val start = effortStartSec.value
        if (!recorded && series.size >= start + durationSec) {
            recorded = true
            rideSessionManager.autoPauseAllowed = true
            val result = TrialResult(
                profileId = profileId,
                durationMin = durationMin,
                warmupMin = warmupMin,
                finishedEpochMs = nowEpochMs(),
                power = series.subList(start, start + durationSec).toList(),
            )
            viewModelScope.launch { outcome.value = TimeTrialMath.outcome(result, store.add(result)) }
        }
    }

    val uiState: Flow<TimeTrialRideUiState> = combine(
        feed.uiState,
        effortStartSec,
        ridePower,
        best,
        outcome,
    ) { ride, start, power, best, outcome ->
        val effort = TimeTrialMath.effortPower(power, start, durationSec)
        val phase = TimeTrialMath.phaseAt(power.size, start, durationSec)
        val ghost = best?.toGhost()
        TimeTrialRideUiState(
            durationMin = durationMin,
            ride = ride,
            phase = phase,
            best = best,
            bestGhost = ghost,
            effortPower = effort,
            standing = if (ghost != null && phase is TrialPhase.Effort) GhostMath.standing(ghost, effort) else null,
            projection = TimeTrialMath.projection(effort, durationSec),
            target = if (targetJoules > 0) TimeTrialMath.targetStanding(effort, durationSec, targetJoules) else null,
            outcome = outcome,
        )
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

    override fun onCleared() {
        rideSessionManager.autoPauseAllowed = true
    }
}
