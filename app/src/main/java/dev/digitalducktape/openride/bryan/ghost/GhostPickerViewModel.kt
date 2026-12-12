@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package dev.digitalducktape.openride.bryan.ghost

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.digitalducktape.openride.core.data.Ride
import dev.digitalducktape.openride.core.data.RideRepository
import dev.digitalducktape.openride.core.profile.ActiveProfileHolder
import dev.digitalducktape.openride.core.ride.RideSessionManager
import dev.digitalducktape.openride.core.telemetry.RideEntry
import dev.digitalducktape.openride.ui.common.TimeFormat
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One past ride the rider can race, display-ready. */
data class GhostCandidateRow(
    val rideId: Long,
    val dateLabel: String,
    val durationLabel: String,
    val outputLabel: String,
    val avgPowerLabel: String,
    /** "Latest", "Best output", both or neither. */
    val tags: List<String> = emptyList(),
)

/** @param rows `null` while the rides are still loading. */
data class GhostPickerUiState(val rows: List<GhostCandidateRow>? = null)

/** Pure mapping from saved rides to picker rows, newest first as given. */
object GhostCandidateMapper {
    private val dateFormatter = DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a")

    fun map(rides: List<Ride>, zoneId: ZoneId = ZoneId.systemDefault()): List<GhostCandidateRow> {
        val latestId = rides.maxByOrNull { it.startEpochMs }?.id
        val bestId = rides.maxByOrNull { it.outputKj }?.id
        return rides.map { ride ->
            GhostCandidateRow(
                rideId = ride.id,
                dateLabel = dateFormatter.format(Instant.ofEpochMilli(ride.startEpochMs).atZone(zoneId)),
                durationLabel = TimeFormat.elapsed(ride.durationSec),
                outputLabel = "%.1f kJ".format(ride.outputKj),
                avgPowerLabel = "${ride.avgPower} W avg",
                tags = buildList {
                    if (ride.id == latestId) add("Latest")
                    if (ride.id == bestId) add("Best output")
                },
            )
        }
    }
}

/**
 * Ghost ride picker: the active rider's past rides that can be replayed, and starting a ride
 * against one of them. A ghost ride is an ordinary recorded ride with a ghost shown beside it,
 * so it starts through [RideSessionManager] like a Quick Start.
 */
class GhostPickerViewModel(
    private val activeProfileHolder: ActiveProfileHolder,
    rideRepository: RideRepository,
    private val rideSessionManager: RideSessionManager,
    private val routeLoaded: () -> Boolean,
) : ViewModel() {
    val uiState: StateFlow<GhostPickerUiState> = activeProfileHolder.activeProfileId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else rideRepository.observeHistory(id) }
        .map { rides -> GhostPickerUiState(rows = GhostCandidateMapper.map(rides.filter(::canBeGhost))) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GhostPickerUiState())

    /**
     * Whether a ride was recorded on the bike second by second, and so can be replayed. A ride
     * imported from a workout-history file is a summary only and is stored with no peak power;
     * that is how it is told apart here without a new database query. A ride that slips through
     * with no samples is reported on the ride screen ([GhostLoad.Missing]).
     */
    private fun canBeGhost(ride: Ride): Boolean = ride.maxPower > 0 && ride.durationSec > 0

    /** Starts a ride for the active rider; `false` (nothing started) if no rider is active. */
    fun startRide(): Boolean {
        val profileId = activeProfileHolder.activeProfileId.value ?: return false
        rideSessionManager.start(profileId, entry = RideEntry.HOME_QUICK_START, route = routeLoaded())
        return true
    }
}
