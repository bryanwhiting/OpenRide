package dev.digitalducktape.openride.bryan.trial

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.digitalducktape.openride.core.profile.ActiveProfileHolder
import dev.digitalducktape.openride.core.ride.RideSessionManager
import dev.digitalducktape.openride.core.telemetry.RideEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One line of a leaderboard, display-ready. */
data class TrialBoardRow(
    val rank: Int,
    val outputLabel: String,
    val avgPowerLabel: String,
    val dateLabel: String,
    /** The attempt's medal and claimed boosts, or `null` when it claimed none. */
    val boostsLabel: String? = null,
)

/**
 * The setup screen: the chosen length and warm-up, and the leaderboard for that length.
 *
 * @param board the active rider's attempts at [durationMin], best first; `null` while loading.
 * @param attemptsByDuration how many attempts each length has, for the length chips.
 */
data class TimeTrialSetupUiState(
    val durationMin: Int = TimeTrialOptions.DEFAULT_DURATION_MIN,
    val warmupMin: Int = TimeTrialOptions.DEFAULT_WARMUP_MIN,
    val board: List<TrialBoardRow>? = null,
    val attemptsByDuration: Map<Int, Int> = emptyMap(),
    val targetChoice: TargetChoice = TargetChoice.NONE,
    val customKj: Int = DEFAULT_CUSTOM_KJ,
    /** The choices that have something to go on at this length (a best, or one in the last month). */
    val availableTargets: Set<TargetChoice> = setOf(TargetChoice.NONE, TargetChoice.CUSTOM),
    /** The target the current choice works out to, in joules; `null` for no target. */
    val targetJoules: Long? = null,
    /** What the target is and where it comes from, in words. */
    val targetCaption: String = "No target. Just beat your best.",
    /** Ride or Die picked, and whether it can be: it needs a best or a target to judge against. */
    val rideOrDie: Boolean = false,
    val rideOrDieAvailable: Boolean = false,
    /** The rider's medals and claimed boosts across every length. */
    val medalsCaption: String = "",
    /** The best at this length to the nearest 5 kJ, which the custom target starts from. */
    val bestKj: Int? = null,
) {
    companion object {
        const val DEFAULT_CUSTOM_KJ = 100
    }
}

/** The target picker's inputs, bundled so the screen state's combine stays within five flows. */
private data class TargetPick(val choice: TargetChoice, val customKj: Int)

private data class Picks(val duration: Int, val warmup: Int, val target: TargetPick, val rideOrDie: Boolean)

/** The target picker's wording. */
object TargetLabels {
    fun caption(choice: TargetChoice, joules: Long?, durationMin: Int, best: TrialResult?, monthBest: TrialResult?): String {
        if (joules == null) return "No target. Just beat your best."
        val kj = "%.1f kJ".format(joules / 1000.0)
        val watts = "${joules / (durationMin * 60)} W"
        val source = when (choice) {
            TargetChoice.BEST -> "your best"
            TargetChoice.MONTH_90 -> "90%% of your best in the last 30 days (%.1f kJ)".format(monthBest?.outputKj ?: 0.0)
            TargetChoice.MONTH_80 -> "80%% of your best in the last 30 days (%.1f kJ)".format(monthBest?.outputKj ?: 0.0)
            else -> "your own number"
        }
        return "Target $kj, $source. That is $watts held throughout."
    }
}

/** Pure mapping from recorded attempts to leaderboard rows. */
object TrialBoardMapper {
    private val dateFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy")

    fun rows(board: List<TrialResult>, zoneId: ZoneId = ZoneId.systemDefault()): List<TrialBoardRow> =
        board.mapIndexed { index, result ->
            TrialBoardRow(
                rank = index + 1,
                outputLabel = "%.1f kJ".format(result.outputKj),
                avgPowerLabel = "${result.avgWatts} W avg",
                dateLabel = dateFormatter.format(Instant.ofEpochMilli(result.finishedEpochMs).atZone(zoneId)),
                boostsLabel = BoostLabels.board(result.boostsClaimed),
            )
        }
}

/**
 * Time-trial setup: pick a length and a warm-up, see that length's leaderboard, start. The trial
 * is an ordinary recorded ride with a timed effort inside it, so it starts through
 * [RideSessionManager] like a Quick Start.
 */
class TimeTrialSetupViewModel(
    private val activeProfileHolder: ActiveProfileHolder,
    store: TimeTrialStore,
    private val rideSessionManager: RideSessionManager,
    private val routeLoaded: () -> Boolean,
    private val nowEpochMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val durationMin = MutableStateFlow(TimeTrialOptions.DEFAULT_DURATION_MIN)
    private val warmupMin = MutableStateFlow(TimeTrialOptions.DEFAULT_WARMUP_MIN)
    private val loaded = MutableStateFlow(false)
    private val target = MutableStateFlow(TargetPick(TargetChoice.NONE, TimeTrialSetupUiState.DEFAULT_CUSTOM_KJ))
    private val rideOrDie = MutableStateFlow(false)
    private val picks = combine(durationMin, warmupMin, target, rideOrDie) { duration, warmup, target, rod ->
        Picks(duration, warmup, target, rod)
    }

    init {
        viewModelScope.launch {
            store.load()
            loaded.value = true
        }
    }

    val uiState: StateFlow<TimeTrialSetupUiState> = combine(
        picks,
        store.results,
        activeProfileHolder.activeProfileId,
        loaded,
    ) { (duration, warmup, target, rod), results, profileId, loaded ->
        val mine = results.filter { it.profileId == profileId }
        val board = if (profileId == null) emptyList() else TimeTrialMath.board(mine, profileId, duration)
        val best = board.firstOrNull()
        val monthBest = if (profileId == null) null else {
            TimeTrialMath.bestSince(mine, profileId, duration, nowEpochMs() - TimeTrialMath.MONTH_MS)
        }
        val available = buildSet {
            add(TargetChoice.NONE)
            if (best != null) add(TargetChoice.BEST)
            if (monthBest != null) {
                add(TargetChoice.MONTH_90)
                add(TargetChoice.MONTH_80)
            }
            add(TargetChoice.CUSTOM)
        }
        // A choice that this length cannot support (no attempts yet) falls back to no target.
        val choice = target.choice.takeIf { it in available } ?: TargetChoice.NONE
        val joules = TimeTrialMath.targetJoules(choice, best, monthBest, target.customKj)
        TimeTrialSetupUiState(
            durationMin = duration,
            warmupMin = warmup,
            board = if (!loaded || profileId == null) null else TrialBoardMapper.rows(board),
            attemptsByDuration = mine.groupingBy { it.durationMin }.eachCount(),
            targetChoice = choice,
            customKj = target.customKj,
            availableTargets = available,
            targetJoules = joules,
            targetCaption = TargetLabels.caption(choice, joules, duration, best, monthBest),
            rideOrDie = rod && (best != null || joules != null),
            rideOrDieAvailable = best != null || joules != null,
            medalsCaption = BoostLabels.cabinet(mine),
            // To the nearest 5, so the 5 and 50 kJ steps land on round numbers.
            bestKj = best?.let { ((it.joules + 2_500) / 5_000 * 5).toInt() },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TimeTrialSetupUiState())

    fun pickDuration(minutes: Int) {
        durationMin.value = minutes
    }

    fun pickWarmup(minutes: Int) {
        warmupMin.value = minutes
    }

    /** Switches Ride or Die on or off. */
    fun pickRideOrDie(on: Boolean) {
        rideOrDie.value = on
    }

    private var customTouched = false

    /**
     * Picks how the target is set. The first time Custom is picked it starts from the best at
     * this length, so the number to change is already close.
     */
    fun pickTarget(choice: TargetChoice) {
        val seed = if (choice == TargetChoice.CUSTOM && !customTouched) uiState.value.bestKj else null
        target.value = target.value.copy(choice = choice, customKj = seed ?: target.value.customKj)
    }

    /** Moves the custom target by [deltaKj], never below 1 kJ. */
    fun nudgeCustom(deltaKj: Int) {
        customTouched = true
        val current = target.value
        target.value = current.copy(choice = TargetChoice.CUSTOM, customKj = (current.customKj + deltaKj).coerceIn(1, 5_000))
    }

    /** Starts the ride for the active rider; `false` (nothing started) if no rider is active. */
    fun startRide(): Boolean {
        val profileId = activeProfileHolder.activeProfileId.value ?: return false
        rideSessionManager.start(profileId, entry = RideEntry.HOME_QUICK_START, route = routeLoaded())
        return true
    }
}
