package dev.digitalducktape.openride.bryan.trial

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.digitalducktape.openride.ui.common.TimeFormat
import dev.digitalducktape.openride.ui.designsystem.OrColors
import dev.digitalducktape.openride.ui.designsystem.OrType

/** Ride or Die's own red: harder than the coach's orange, so danger never reads as a nudge. */
internal val DieRed = Color(0xFFFF2D3C)

/**
 * The header badge for a Ride or Die trial: the cushion to the line while safe, the countdown in
 * danger, and the verdict once it is over.
 */
@Composable
internal fun RideOrDieBadge(status: RideOrDieStatus?, phase: TrialPhase, modifier: Modifier = Modifier) {
    val pct = (RideOrDie.BEHIND_FRACTION * 100).toInt()
    val (text, color) = when {
        status?.dead == true -> "💀 RIDE OR DIE · DEAD" to DieRed
        status?.inDanger == true -> "💀 RIDE OR DIE · ${status.secondsLeft}s" to DieRed
        phase is TrialPhase.Effort && status?.deficitPct != null ->
            "💀 RIDE OR DIE · %.0f%% CUSHION".format(pct - status.deficitPct) to TrialPalette.Boost
        phase == TrialPhase.Done -> "💀 RIDE OR DIE · SURVIVED" to TrialPalette.Boost
        else -> "💀 RIDE OR DIE · $pct% / ${RideOrDie.GRACE_SEC}s" to OrColors.OnSurfaceMuted
    }
    Text(
        text = text,
        style = RaceEyebrow,
        color = color,
        modifier = modifier
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(50))
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 3.dp),
    )
}

/**
 * The countdown while the rider is past the line: a draining ring around the seconds left, and
 * the power that saves the trial. Shown over both pages.
 */
@Composable
internal fun RideOrDieCountdown(status: RideOrDieStatus, modifier: Modifier = Modifier) {
    val left = status.secondsLeft ?: return
    Row(
        modifier = modifier
            .pulsing(1.06f, if (left <= 10) 260 else 480)
            .border(2.dp, DieRed, RoundedCornerShape(28.dp))
            .background(Color(0xFF16060A), RoundedCornerShape(28.dp))
            .padding(horizontal = 22.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Box(modifier = Modifier.size(84.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(84.dp)) {
                val stroke = 8.dp.toPx()
                val inset = Offset(stroke / 2, stroke / 2)
                val arc = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
                drawArc(DieRed.copy(alpha = 0.2f), 0f, 360f, false, inset, arc, style = Stroke(stroke))
                drawArc(DieRed, -90f, 360f * left / RideOrDie.GRACE_SEC, false, inset, arc, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            Text(
                text = "$left",
                style = OrType.MetricSecondary.copy(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black, fontSize = 38.sp),
                color = Color.White,
            )
        }
        Column {
            Text(text = "RIDE OR DIE", style = RaceEyebrow, color = DieRed)
            Text(
                text = status.rescue,
                style = RaceShout,
                color = Color.White,
            )
            Text(
                text = "%.0f%% behind · back within %d%% or the trial dies".format(
                    status.deficitPct ?: 0.0,
                    (RideOrDie.BEHIND_FRACTION * 100).toInt(),
                ),
                style = OrType.Body,
                color = OrColors.OnSurfaceMuted,
            )
        }
    }
}

/** The dashboard's left panel once a Ride or Die trial has died. */
@Composable
internal fun DeadPanel(uiState: TimeTrialRideUiState, modifier: Modifier = Modifier) {
    val diedAt = uiState.rideOrDie?.diedAtSec ?: uiState.effortPower.size
    val joules = uiState.effortPower.sumOf { it.toLong() }
    val kj = joules / 1000.0
    val avg = if (uiState.effortPower.isEmpty()) 0 else joules / uiState.effortPower.size
    RacePanel(modifier = modifier, glow = DieRed) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = "RIDE OR DIE · ${uiState.durationMin}-MINUTE", style = RaceEyebrow, color = DieRed)
            Text(
                text = "TRIAL DEAD",
                style = OrType.MetricPrimary.copy(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black),
                color = DieRed,
            )
            Text(text = "at ${TimeFormat.elapsed(diedAt)} of ${uiState.durationMin}:00", style = RaceShout, color = OrColors.OnBackground)
            Text(
                text = "%.1f kJ at $avg W average. More than %d%% behind for %d s straight. Not on the board; the ride is still recording, so spin it out.".format(
                    kj,
                    (RideOrDie.BEHIND_FRACTION * 100).toInt(),
                    RideOrDie.GRACE_SEC,
                ),
                style = OrType.Body,
                color = OrColors.OnSurfaceMuted,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}
