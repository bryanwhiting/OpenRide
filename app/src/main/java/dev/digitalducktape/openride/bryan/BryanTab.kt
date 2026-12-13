package dev.digitalducktape.openride.bryan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.digitalducktape.openride.ui.designsystem.OrColors
import dev.digitalducktape.openride.ui.designsystem.OrSpacing
import dev.digitalducktape.openride.ui.designsystem.OrType
import dev.digitalducktape.openride.ui.designsystem.component.OrEyebrow
import dev.digitalducktape.openride.ui.designsystem.component.OrPrimaryButton
import dev.digitalducktape.openride.ui.designsystem.component.OrSecondaryButton
import dev.digitalducktape.openride.ui.designsystem.component.OrTile

/**
 * The Bryan tab: one tile per mod, laid out like Home under the shared top bar. Three tiles fit
 * across; the unused width stays empty until a mod fills it.
 */
@Composable
fun BryanTab(onOpenGhost: () -> Unit, onOpenTimeTrial: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(start = OrSpacing.ScreenGutter, end = OrSpacing.ScreenGutter, top = OrSpacing.sm, bottom = OrSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(OrSpacing.lg),
    ) {
        TimeTrialTile(onOpenTimeTrial = onOpenTimeTrial, modifier = Modifier.weight(1f).fillMaxHeight())
        GhostTile(onOpenGhost = onOpenGhost, modifier = Modifier.weight(1f).fillMaxHeight())
        Spacer(Modifier.weight(1f))
    }
}

/** Time trial: a fixed-length effort against your best at that length, with a leaderboard. */
@Composable
private fun TimeTrialTile(onOpenTimeTrial: () -> Unit, modifier: Modifier = Modifier) {
    OrTile(modifier = modifier, onClick = onOpenTimeTrial) {
        OrEyebrow(text = "⏱  Time trial", color = OrColors.Accent)
        Text(
            text = "Beat your best",
            style = OrType.Title,
            color = OrColors.OnBackground,
            modifier = Modifier.padding(top = OrSpacing.sm),
        )
        Text(
            text = "Pick 5 to 45 minutes, warm up, then race your best at that length. Every attempt goes on a leaderboard.",
            style = OrType.Body,
            color = OrColors.OnSurfaceMuted,
            modifier = Modifier.padding(top = OrSpacing.xs),
        )
        Spacer(modifier = Modifier.weight(1f).heightIn(min = OrSpacing.lg))
        OrPrimaryButton(
            text = "Set up a trial",
            onClick = onOpenTimeTrial,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Ghost ride: race one of your own past rides. Opens the picker; the ride starts from there. */
@Composable
private fun GhostTile(onOpenGhost: () -> Unit, modifier: Modifier = Modifier) {
    OrTile(modifier = modifier, onClick = onOpenGhost) {
        OrEyebrow(text = "👻  Ghost ride", color = OrColors.Accent)
        Text(
            text = "Race yourself",
            style = OrType.Title,
            color = OrColors.OnBackground,
            modifier = Modifier.padding(top = OrSpacing.sm),
        )
        Text(
            text = "Ride against a past ride's output over time and see what you're trending toward.",
            style = OrType.Body,
            color = OrColors.OnSurfaceMuted,
            modifier = Modifier.padding(top = OrSpacing.xs),
        )
        Spacer(modifier = Modifier.weight(1f).heightIn(min = OrSpacing.lg))
        OrSecondaryButton(
            text = "Pick a ghost",
            onClick = onOpenGhost,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
