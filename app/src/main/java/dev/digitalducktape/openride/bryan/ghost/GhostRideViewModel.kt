package dev.digitalducktape.openride.bryan.ghost

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.digitalducktape.openride.core.data.Ride
import dev.digitalducktape.openride.core.data.RideRepository
import dev.digitalducktape.openride.core.ride.RideSessionManager
import dev.digitalducktape.openride.core.sensor.BikeDataSource
import dev.digitalducktape.openride.ui.ride.InRideUiState
import dev.digitalducktape.openride.ui.ride.LiveRideFeed
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The ghost's side of the screen. */
sealed interface GhostLoad {
    data object Loading : GhostLoad

    /** The chosen ride is gone or has no per-second data; the ride carries on without a ghost. */
    data object Missing : GhostLoad

    data class Ready(val track: GhostTrack) : GhostLoad
}

/**
 * Everything the ghost ride screen renders.
 *
 * @param ride the live ride, exactly as the plain in-ride screen sees it.
 * @param myPower the rider's power for each second ridden so far.
 * @param standing the rider against the ghost, once the ghost has loaded.
 */
data class GhostRideUiState(
    val ride: InRideUiState = InRideUiState(),
    val ghost: GhostLoad = GhostLoad.Loading,
    val myPower: List<Int> = emptyList(),
    val standing: GhostStanding? = null,
)

/**
 * A ride against a past ride. The ride itself is the ordinary recorded session (so it lands in
 * History like any other); this only adds the ghost beside it.
 *
 * The rider's own per-second power is collected here rather than read out of
 * [RideSessionManager], so the ghost mode needs nothing new from the ride recorder. It follows
 * the session's elapsed seconds, which stop while the ride is paused, as the ghost's did.
 */
class GhostRideViewModel(
    private val rideSessionManager: RideSessionManager,
    private val bikeDataSource: BikeDataSource,
    rideRepository: RideRepository,
    ghostRideId: Long,
    private val feed: LiveRideFeed,
) : ViewModel() {
    private val ghost = MutableStateFlow<GhostLoad>(GhostLoad.Loading)
    private val series = ArrayList<Int>()
    private val myPower = MutableStateFlow<List<Int>>(emptyList())

    init {
        viewModelScope.launch {
            val ride = rideRepository.getRide(ghostRideId)
            val track = ride?.let { GhostTrack.from(it, rideRepository.getSamples(ghostRideId)) }
            ghost.value = if (track == null) GhostLoad.Missing else GhostLoad.Ready(track)
        }
        viewModelScope.launch {
            rideSessionManager.elapsedSec.collect { elapsed -> record(elapsed) }
        }
    }

    /**
     * Brings [series] up to [elapsed] entries. Normally that is one new second holding the
     * bike's current power. Seconds this view model did not see (it opened on a ride already
     * under way) are filled with the ride's average so far, which keeps the output total right.
     * A lower [elapsed] is the session resetting after the ride; the series is kept as it was.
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
        myPower.value = series.toList()
    }

    val uiState: Flow<GhostRideUiState> = combine(feed.uiState, ghost, myPower) { ride, ghost, power ->
        GhostRideUiState(
            ride = ride,
            ghost = ghost,
            myPower = power,
            standing = (ghost as? GhostLoad.Ready)?.let { GhostMath.standing(it.track, power) },
        )
    }

    fun pause() = feed.pause()

    fun resume() = feed.resume()

    /** Stops and saves the ride; the summary follows from the session reaching Finished. */
    suspend fun endRide(): Ride? = feed.endRide()
}
