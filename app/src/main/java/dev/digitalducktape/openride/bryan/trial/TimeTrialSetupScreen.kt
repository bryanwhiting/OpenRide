package dev.digitalducktape.openride.bryan.trial

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.digitalducktape.openride.bryan.BryanPrefs
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.digitalducktape.openride.ui.designsystem.OrColors
import dev.digitalducktape.openride.ui.designsystem.OrSpacing
import dev.digitalducktape.openride.ui.designsystem.OrType
import dev.digitalducktape.openride.ui.designsystem.component.OrChip
import dev.digitalducktape.openride.ui.designsystem.component.OrEyebrow
import dev.digitalducktape.openride.ui.designsystem.component.OrListRow
import dev.digitalducktape.openride.ui.designsystem.component.OrPrimaryButton
import dev.digitalducktape.openride.ui.designsystem.component.OrScreenHeader
import dev.digitalducktape.openride.ui.designsystem.component.OrSecondaryButton
import dev.digitalducktape.openride.ui.designsystem.component.OrTile

/** Time-trial setup, connected to its view model. */
@Composable
fun TimeTrialSetupRoute(
    viewModel: TimeTrialSetupViewModel,
    onStartTrial: (durationMin: Int, warmupMin: Int, targetJoules: Long, rideOrDie: Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val prefs = BryanPrefs.get(LocalContext.current)
    val coachOn by prefs.coachOn.collectAsStateWithLifecycle()
    TimeTrialSetupScreen(
        uiState = uiState,
        onPickDuration = viewModel::pickDuration,
        onPickWarmup = viewModel::pickWarmup,
        onPickTarget = viewModel::pickTarget,
        onNudgeCustom = viewModel::nudgeCustom,
        onPickRideOrDie = viewModel::pickRideOrDie,
        onStart = {
            if (viewModel.startRide()) onStartTrial(uiState.durationMin, uiState.warmupMin, uiState.targetJoules ?: 0L, uiState.rideOrDie)
        },
        onBack = onBack,
        modifier = modifier,
        coachOn = coachOn,
        onPickCoach = prefs::setCoachOn,
    )
}

/**
 * Left: the length and warm-up pickers and Start. Right: the leaderboard for the picked length,
 * so choosing a length is also how the boards are browsed.
 */
@Composable
fun TimeTrialSetupScreen(
    uiState: TimeTrialSetupUiState,
    onPickDuration: (Int) -> Unit,
    onPickWarmup: (Int) -> Unit,
    onPickTarget: (TargetChoice) -> Unit,
    onNudgeCustom: (Int) -> Unit,
    onStart: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onPickRideOrDie: (Boolean) -> Unit = {},
    coachOn: Boolean = true,
    onPickCoach: (Boolean) -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(OrColors.Background)
            .padding(horizontal = OrSpacing.ScreenGutter),
    ) {
        OrScreenHeader(title = "Time trial", onBack = onBack)
        Row(
            modifier = Modifier.fillMaxSize().padding(bottom = OrSpacing.lg),
            horizontalArrangement = Arrangement.spacedBy(OrSpacing.lg),
        ) {
            OrTile(modifier = Modifier.weight(1f).fillMaxHeight()) {
                OrEyebrow("Length (minutes)")
                ChipRow(
                    options = TimeTrialOptions.DurationsMin,
                    selected = uiState.durationMin,
                    onPick = onPickDuration,
                )
                OrEyebrow("Warm-up (minutes)", modifier = Modifier.padding(top = OrSpacing.md))
                ChipRow(
                    options = TimeTrialOptions.WarmupsMin,
                    selected = uiState.warmupMin,
                    onPick = onPickWarmup,
                )
                OrEyebrow("Target output", modifier = Modifier.padding(top = OrSpacing.md))
                Row(
                    modifier = Modifier.padding(top = OrSpacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(OrSpacing.sm),
                ) {
                    TargetChoice.entries.filter { it in uiState.availableTargets }.forEach { choice ->
                        OrChip(
                            text = choice.label,
                            selected = choice == uiState.targetChoice,
                            onClick = { onPickTarget(choice) },
                        )
                    }
                }
                if (uiState.targetChoice == TargetChoice.CUSTOM) {
                    Row(
                        modifier = Modifier.padding(top = OrSpacing.sm),
                        horizontalArrangement = Arrangement.spacedBy(OrSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OrSecondaryButton(text = "−50", onClick = { onNudgeCustom(-50) })
                        OrSecondaryButton(text = "−5", onClick = { onNudgeCustom(-5) })
                        Text(
                            text = "${uiState.customKj} kJ",
                            style = OrType.Title,
                            color = OrColors.OnBackground,
                            modifier = Modifier.padding(horizontal = OrSpacing.sm),
                        )
                        OrSecondaryButton(text = "+5", onClick = { onNudgeCustom(5) })
                        OrSecondaryButton(text = "+50", onClick = { onNudgeCustom(50) })
                    }
                }
                Text(
                    text = uiState.targetCaption,
                    style = OrType.Caption,
                    color = OrColors.OnSurfaceMuted,
                    modifier = Modifier.padding(top = OrSpacing.sm),
                )
                OrEyebrow("Mode and coach", modifier = Modifier.padding(top = OrSpacing.md))
                Row(
                    modifier = Modifier.padding(top = OrSpacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(OrSpacing.sm),
                ) {
                    OrChip(text = "Standard", selected = !uiState.rideOrDie, onClick = { onPickRideOrDie(false) })
                    if (uiState.rideOrDieAvailable) {
                        OrChip(text = "Ride or Die", selected = uiState.rideOrDie, onClick = { onPickRideOrDie(true) })
                    }
                    Spacer(Modifier.width(OrSpacing.lg))
                    OrChip(text = "Coach on", selected = coachOn, onClick = { onPickCoach(true) })
                    OrChip(text = "Coach off", selected = !coachOn, onClick = { onPickCoach(false) })
                }
                Text(
                    text = TimeTrialSetupLabels.modeCaption(uiState),
                    style = OrType.Caption,
                    color = if (uiState.rideOrDie) TrialPalette.Push else OrColors.OnSurfaceMuted,
                    modifier = Modifier.padding(top = OrSpacing.sm),
                )
                Spacer(Modifier.weight(1f).padding(top = OrSpacing.sm))
                OrPrimaryButton(
                    text = if (uiState.rideOrDie) "Start ${uiState.durationMin}-minute Ride or Die" else "Start ${uiState.durationMin}-minute trial",
                    onClick = onStart,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                OrEyebrow("Medals")
                Text(
                    text = uiState.medalsCaption,
                    style = OrType.Body,
                    color = OrColors.OnBackground,
                    modifier = Modifier.padding(top = OrSpacing.xs, bottom = OrSpacing.md),
                )
                OrEyebrow("${uiState.durationMin}-minute leaderboard", color = OrColors.Accent)
                Board(uiState.board, modifier = Modifier.padding(top = OrSpacing.sm))
            }
        }
    }
}

/** The setup screen's wording for the mode picker. */
object TimeTrialSetupLabels {
    fun modeCaption(uiState: TimeTrialSetupUiState): String {
        val pct = (RideOrDie.BEHIND_FRACTION * 100).toInt()
        val pace = if (uiState.targetJoules != null) "the target's pace" else "your best"
        return when {
            !uiState.rideOrDieAvailable -> "Ride or Die unlocks once you have a best or a target at this length."
            uiState.rideOrDie -> "Fall $pct% behind $pace and you get ${RideOrDie.GRACE_SEC} s to recover, or the trial dies."
            else -> "Ride or Die: fall $pct% behind and stay there ${RideOrDie.GRACE_SEC} s, and the trial dies."
        }
    }
}

@Composable
private fun ChipRow(options: List<Int>, selected: Int, onPick: (Int) -> Unit) {
    Row(
        modifier = Modifier.padding(top = OrSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(OrSpacing.sm),
    ) {
        options.forEach { option ->
            OrChip(text = "$option", selected = option == selected, onClick = { onPick(option) })
        }
    }
}

@Composable
private fun Board(rows: List<TrialBoardRow>?, modifier: Modifier = Modifier) {
    when {
        rows == null -> Text("Loading…", style = OrType.Body, color = OrColors.OnSurfaceMuted, modifier = modifier)
        rows.isEmpty() -> Text(
            text = "No attempts at this length yet. Your first one sets the mark to beat.",
            style = OrType.Body,
            color = OrColors.OnSurfaceMuted,
            modifier = modifier,
        )
        else -> LazyColumn(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(OrSpacing.sm),
            contentPadding = PaddingValues(bottom = OrSpacing.sm),
        ) {
            items(rows, key = { it.rank }) { row -> BoardRow(row) }
        }
    }
}

@Composable
private fun BoardRow(row: TrialBoardRow) {
    OrListRow(
        trailing = {
            Text(text = row.avgPowerLabel, style = OrType.Subtitle, color = OrColors.OnBackground)
            Text(text = row.dateLabel, style = OrType.Caption, color = OrColors.OnSurfaceMuted)
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${row.rank}",
                style = OrType.Title,
                color = if (row.rank == 1) OrColors.Accent else OrColors.OnSurfaceMuted,
                modifier = Modifier.width(48.dp),
            )
            Text(text = row.outputLabel, style = OrType.Title, color = OrColors.OnBackground)
            row.boostsLabel?.let {
                Text(text = it, style = OrType.Body, color = TrialPalette.Boost, modifier = Modifier.padding(start = OrSpacing.md))
            }
        }
    }
}
