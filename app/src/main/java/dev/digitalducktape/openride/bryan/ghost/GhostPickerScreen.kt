package dev.digitalducktape.openride.bryan.ghost

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.digitalducktape.openride.ui.designsystem.OrColors
import dev.digitalducktape.openride.ui.designsystem.OrSpacing
import dev.digitalducktape.openride.ui.designsystem.OrType
import dev.digitalducktape.openride.ui.designsystem.component.OrEmptyState
import dev.digitalducktape.openride.ui.designsystem.component.OrListRow
import dev.digitalducktape.openride.ui.designsystem.component.OrLoading
import dev.digitalducktape.openride.ui.designsystem.component.OrScreenHeader

/** Ghost ride picker, connected to its view model. Tapping a ride starts a ride against it. */
@Composable
fun GhostPickerRoute(
    viewModel: GhostPickerViewModel,
    onStartGhostRide: (ghostRideId: Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    GhostPickerScreen(
        uiState = uiState,
        onPick = { rideId -> if (viewModel.startRide()) onStartGhostRide(rideId) },
        onBack = onBack,
        modifier = modifier,
    )
}

/** The rider's past rides, newest first; each row is one ghost to race. */
@Composable
fun GhostPickerScreen(
    uiState: GhostPickerUiState,
    onPick: (rideId: Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(OrColors.Background)
            .padding(horizontal = OrSpacing.ScreenGutter),
    ) {
        OrScreenHeader(title = "Ghost ride", onBack = onBack)
        Text(
            text = "Pick a past ride to race. Tapping one starts your ride.",
            style = OrType.Body,
            color = OrColors.OnSurfaceMuted,
            modifier = Modifier.padding(bottom = OrSpacing.md),
        )
        val rows = uiState.rows
        when {
            rows == null -> OrLoading()
            rows.isEmpty() -> OrEmptyState(
                message = "No rides to race yet. Finish a ride on this bike first; imported rides have no second-by-second data.",
            )
            else -> LazyColumn(
                verticalArrangement = Arrangement.spacedBy(OrSpacing.sm),
                contentPadding = PaddingValues(bottom = OrSpacing.lg),
            ) {
                items(rows, key = { it.rideId }) { row ->
                    GhostCandidate(row = row, onClick = { onPick(row.rideId) })
                }
            }
        }
    }
}

@Composable
private fun GhostCandidate(row: GhostCandidateRow, onClick: () -> Unit) {
    OrListRow(
        onClick = onClick,
        trailing = {
            Text(text = row.outputLabel, style = OrType.Subtitle, color = OrColors.OnBackground)
            Text(text = row.avgPowerLabel, style = OrType.Caption, color = OrColors.OnSurfaceMuted)
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(OrSpacing.sm)) {
            Text(text = row.dateLabel, style = OrType.Subtitle, color = OrColors.OnBackground)
            row.tags.forEach { tag ->
                Text(
                    text = tag.uppercase(),
                    style = OrType.Badge,
                    color = OrColors.OnAccent,
                    modifier = Modifier
                        .background(OrColors.Accent, RoundedCornerShape(50))
                        .padding(horizontal = OrSpacing.sm, vertical = OrSpacing.xs / 2),
                )
            }
        }
        Text(text = row.durationLabel, style = OrType.Caption, color = OrColors.OnSurfaceMuted)
    }
}
