package dev.digitalducktape.openride.bryan.trial

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.digitalducktape.openride.bryan.ghost.GhostCharts
import dev.digitalducktape.openride.bryan.ghost.GhostLine
import dev.digitalducktape.openride.bryan.ghost.LegendDot
import dev.digitalducktape.openride.bryan.ghost.Notice
import dev.digitalducktape.openride.bryan.ghost.StandingReadout
import dev.digitalducktape.openride.bryan.ghost.toneFor
import dev.digitalducktape.openride.ui.common.TimeFormat
import dev.digitalducktape.openride.ui.designsystem.OrColors
import dev.digitalducktape.openride.ui.designsystem.OrSpacing
import dev.digitalducktape.openride.ui.designsystem.OrType
import dev.digitalducktape.openride.ui.designsystem.component.OrAccentButton
import dev.digitalducktape.openride.ui.designsystem.component.OrConfirmDialog
import dev.digitalducktape.openride.ui.designsystem.component.OrEyebrow
import dev.digitalducktape.openride.ui.designsystem.component.OrSecondaryButton
import dev.digitalducktape.openride.ui.ride.RideMetricsBar
import dev.digitalducktape.openride.ui.ride.ShowSummaryWhenFinished
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A time trial in progress. The big clock counts down: first the warm-up, then the timed effort.
 * During the effort the left side shows the rider against their best at this length (and against
 * the target's steady path, if one was set); the charts show the best attempt's power, the
 * rider's own line and the target's level line, beside the cumulative output of all three.
 * Once the effort is over the result and its place
 * on the board stay up while the ride carries on as a cool-down.
 */
@Composable
fun TimeTrialRideScreen(
    viewModel: TimeTrialRideViewModel,
    durationMin: Int,
    onRideEnded: (rideId: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsState(initial = TimeTrialRideUiState(durationMin = durationMin))
    val scope = rememberCoroutineScope()
    var showEndConfirmation by remember { mutableStateOf(false) }
    ShowSummaryWhenFinished(uiState.ride.sessionState, onRideEnded)

    TimeTrialRideContent(
        uiState = uiState,
        onTogglePause = { if (uiState.ride.isPaused) viewModel.resume() else viewModel.pause() },
        onSkipWarmup = viewModel::skipWarmup,
        onEndRide = { showEndConfirmation = true },
        modifier = modifier,
    )

    if (showEndConfirmation) {
        val midEffort = uiState.phase is TrialPhase.Effort
        OrConfirmDialog(
            title = if (midEffort) "End the trial early?" else "End ride?",
            text = if (midEffort) {
                "The ride is saved, but this attempt will not go on the leaderboard."
            } else {
                "This will stop and save your ride."
            },
            confirmText = "End ride",
            destructive = false,
            onConfirm = {
                showEndConfirmation = false
                scope.launch { viewModel.endRide() }
            },
            onDismiss = { showEndConfirmation = false },
        )
    }
}

/** The screen without its view model. */
@Composable
fun TimeTrialRideContent(
    uiState: TimeTrialRideUiState,
    onTogglePause: () -> Unit,
    onSkipWarmup: () -> Unit,
    onEndRide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ride = uiState.ride
    val phase = uiState.phase
    Column(modifier = modifier.fillMaxSize().background(OrColors.Background)) {
        if (!ride.sensorsAvailable) {
            Notice("Sensors not detected. Check the bike's connection")
        }
        if (ride.autoPaused) {
            Notice("Auto-paused. Pedal to resume")
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = OrSpacing.ScreenGutter, vertical = OrSpacing.md),
            horizontalArrangement = Arrangement.spacedBy(OrSpacing.xl),
        ) {
            Column(modifier = Modifier.weight(2f).fillMaxHeight()) {
                Text(
                    text = TrialLabels.clock(phase, ride.elapsedSec),
                    style = OrType.MetricTimerCompact,
                    // The last ten seconds of the warm-up count in, in the rider's colour.
                    color = if (phase is TrialPhase.Warmup && phase.remainingSec <= 10) OrColors.Accent else OrColors.OnBackground,
                )
                OrEyebrow(TrialLabels.clockCaption(phase, uiState.durationMin))
                Spacer(Modifier.weight(1f))
                when (phase) {
                    is TrialPhase.Warmup -> WarmupPanel(uiState, onSkipWarmup)
                    is TrialPhase.Effort -> EffortPanel(uiState)
                    TrialPhase.Done -> DonePanel(uiState)
                }
                Spacer(Modifier.weight(1f))
            }

            Column(modifier = Modifier.weight(4f).fillMaxHeight()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(OrSpacing.md),
                ) {
                    LegendDot(OrColors.Accent, "You")
                    if (uiState.bestGhost != null) LegendDot(GhostLine, "Your best")
                    if (uiState.target != null) {
                        LegendDot(OrColors.Info, "Target")
                    } else if (uiState.bestGhost != null) {
                        LegendDot(OrColors.Info, "Best's average pace")
                    }
                    Spacer(Modifier.weight(1f))
                    // No pausing the clock mid-effort; a trial is one continuous effort.
                    if (phase !is TrialPhase.Effort) {
                        OrSecondaryButton(text = if (ride.isPaused) "Resume" else "Pause", onClick = onTogglePause)
                    }
                    OrAccentButton(text = "End ride", onClick = onEndRide)
                    TrialClock(phase, uiState.durationMin)
                }
                GhostCharts(
                    ghost = uiState.bestGhost,
                    myPower = uiState.effortPower,
                    minSpanSec = uiState.durationMin * 60,
                    targetWatts = uiState.target?.targetWatts,
                    targetKj = uiState.target?.targetKj,
                    targetSpanSec = uiState.durationMin * 60,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(top = OrSpacing.md),
                )
            }
        }

        RideMetricsBar(uiState = ride, translucent = false)
    }
}

/**
 * The time of day in the screen's top-right corner, with the time the timed effort will end
 * under it. It ticks by itself, so the finish time keeps moving back while the ride is paused.
 */
@Composable
private fun TrialClock(phase: TrialPhase, durationMin: Int) {
    val nowMs by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val zone = ZoneId.systemDefault()
    Column(horizontalAlignment = Alignment.End) {
        Text(text = TrialLabels.timeOfDay(nowMs, zone), style = OrType.Subtitle, color = OrColors.OnBackground)
        TrialLabels.endsAt(phase, durationMin, nowMs, zone)?.let {
            Text(text = it, style = OrType.Caption, color = OrColors.OnSurfaceMuted)
        }
    }
}

@Composable
private fun WarmupPanel(uiState: TimeTrialRideUiState, onSkipWarmup: () -> Unit) {
    Column {
        Text(
            text = "Warm up. The ${uiState.durationMin}-minute clock starts at zero.",
            style = OrType.Subtitle,
            color = OrColors.OnBackground,
        )
        Text(
            text = TrialLabels.toBeat(uiState.best, uiState.target),
            style = OrType.Body,
            color = OrColors.OnSurfaceMuted,
            modifier = Modifier.padding(top = OrSpacing.sm),
        )
        OrSecondaryButton(
            text = "Start now",
            onClick = onSkipWarmup,
            modifier = Modifier.padding(top = OrSpacing.md),
        )
    }
}

@Composable
private fun EffortPanel(uiState: TimeTrialRideUiState) {
    Column {
        val standing = uiState.standing
        if (standing != null) {
            StandingReadout(standing)
        } else {
            // A first attempt: nothing to race, so show the output and where it is heading.
            OrEyebrow("Output so far")
            Text(
                text = "%.1f kJ".format(uiState.projection.liveKj),
                style = OrType.MetricPrimary,
                color = OrColors.OnBackground,
            )
            OrEyebrow("Trending")
            Text(
                text = "%.0f kJ at ${uiState.projection.trendWatts} W".format(uiState.projection.projectedKj),
                style = OrType.Subtitle,
                color = OrColors.OnBackground,
            )
        }
        uiState.target?.let { target ->
            Spacer(Modifier.height(OrSpacing.sm))
            Text(
                text = TrialLabels.targetLine(target),
                style = OrType.Body,
                color = toneFor(target.onPace),
            )
        }
    }
}

@Composable
private fun DonePanel(uiState: TimeTrialRideUiState) {
    val outcome = uiState.outcome
    if (outcome == null) {
        Text("Saving your result…", style = OrType.Subtitle, color = OrColors.OnSurfaceMuted)
        return
    }
    Column {
        OrEyebrow("${uiState.durationMin}-minute result")
        Text(
            text = "%.1f kJ".format(outcome.result.outputKj),
            style = OrType.MetricPrimary,
            color = if (outcome.newBest) OrColors.Success else OrColors.OnBackground,
        )
        Text(
            text = TrialLabels.placing(outcome),
            style = OrType.Subtitle,
            color = OrColors.OnBackground,
        )
        Text(
            text = TrialLabels.resultDetail(outcome, uiState.target),
            style = OrType.Body,
            color = OrColors.OnSurfaceMuted,
            modifier = Modifier.padding(top = OrSpacing.sm),
        )
    }
}

/** The screen's wording, kept apart from the composables so it can be unit-tested. */
object TrialLabels {
    /** The big clock: time left in the warm-up or the effort, then the ride's own elapsed time. */
    fun clock(phase: TrialPhase, rideElapsedSec: Int): String = when (phase) {
        is TrialPhase.Warmup -> TimeFormat.elapsed(phase.remainingSec)
        is TrialPhase.Effort -> TimeFormat.elapsed(phase.remainingSec)
        TrialPhase.Done -> TimeFormat.elapsed(rideElapsedSec)
    }

    fun clockCaption(phase: TrialPhase, durationMin: Int): String = when (phase) {
        is TrialPhase.Warmup -> "Warm-up · $durationMin min trial next"
        is TrialPhase.Effort -> "Remaining · $durationMin min trial"
        TrialPhase.Done -> "Cool-down · trial done"
    }

    private val timeOfDayFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

    fun timeOfDay(epochMs: Long, zone: ZoneId): String = timeOfDayFormatter.format(Instant.ofEpochMilli(epochMs).atZone(zone))

    /**
     * When the timed effort will be over, as a time of day: what is left of the warm-up plus the
     * whole effort, or what is left of the effort. `null` once it is done.
     */
    fun endsAt(phase: TrialPhase, durationMin: Int, nowMs: Long, zone: ZoneId): String? {
        val leftSec = when (phase) {
            is TrialPhase.Warmup -> phase.remainingSec + durationMin * 60
            is TrialPhase.Effort -> phase.remainingSec
            TrialPhase.Done -> return null
        }
        return "Trial ends ${timeOfDay(nowMs + leftSec * 1000L, zone)}"
    }

    /** What the rider is up against, shown during the warm-up. */
    fun toBeat(best: TrialResult?, target: TargetStanding?): String {
        val bestPart = if (best == null) {
            "First attempt at this length: it sets the mark."
        } else {
            "Your best: %.1f kJ at ${best.avgWatts} W.".format(best.outputKj)
        }
        val targetPart = target?.let { " Target: %.1f kJ at ${it.targetWatts} W.".format(it.targetKj) }.orEmpty()
        return bestPart + targetPart
    }

    /** The rider against the target's steady path. */
    fun targetLine(target: TargetStanding): String {
        val pace = "%+.1f kJ".format(target.paceDeltaKj)
        val need = if (target.neededWatts == 0) "target reached" else "need ${target.neededWatts} W"
        return "Target %.0f kJ: $pace on pace · $need".format(target.targetKj)
    }

    fun placing(outcome: TrialOutcome): String = when {
        outcome.attempts == 1 -> "First mark on the board"
        outcome.newBest -> "New best! #1 of ${outcome.attempts}"
        else -> "#${outcome.rank} of ${outcome.attempts}"
    }

    /** Average power, the gap to the previous best and whether the target was met. */
    fun resultDetail(outcome: TrialOutcome, target: TargetStanding?): String {
        val parts = mutableListOf("${outcome.result.avgWatts} W average")
        outcome.previousBest?.let { parts += "%+.1f kJ vs your best".format(outcome.result.outputKj - it.outputKj) }
        target?.let { parts += if (outcome.result.outputKj >= it.targetKj) "target met" else "%.1f kJ short of target".format(it.targetKj - outcome.result.outputKj) }
        return parts.joinToString(" · ")
    }
}
