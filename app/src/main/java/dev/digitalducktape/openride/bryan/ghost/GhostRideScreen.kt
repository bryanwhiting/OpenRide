package dev.digitalducktape.openride.bryan.ghost

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import dev.digitalducktape.openride.ui.common.TimeFormat
import dev.digitalducktape.openride.ui.designsystem.OrColors
import dev.digitalducktape.openride.ui.designsystem.OrSpacing
import dev.digitalducktape.openride.ui.designsystem.OrType
import dev.digitalducktape.openride.ui.designsystem.component.OrAccentButton
import dev.digitalducktape.openride.ui.designsystem.component.OrBanner
import dev.digitalducktape.openride.ui.designsystem.component.OrBannerTone
import dev.digitalducktape.openride.ui.designsystem.component.OrConfirmDialog
import dev.digitalducktape.openride.ui.designsystem.component.OrEyebrow
import dev.digitalducktape.openride.ui.designsystem.component.OrSecondaryButton
import dev.digitalducktape.openride.ui.ride.RideMetricsBar
import dev.digitalducktape.openride.ui.ride.ShowSummaryWhenFinished
import dev.digitalducktape.openride.ui.ride.niceCeiling
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A ride against a past ride (the "ghost"). Left: the timer and where the rider stands, in
 * output and in time, plus what they are trending toward. Right: the ghost's power over its
 * whole ride with the rider's own line drawn over it as they go, beside the output both add
 * up to. The shared [RideMetricsBar]
 * runs along the bottom, as on the plain in-ride screen.
 */
@Composable
fun GhostRideScreen(
    viewModel: GhostRideViewModel,
    onRideEnded: (rideId: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsState(initial = GhostRideUiState())
    val scope = rememberCoroutineScope()
    var showEndConfirmation by remember { mutableStateOf(false) }
    ShowSummaryWhenFinished(uiState.ride.sessionState, onRideEnded)

    GhostRideContent(
        uiState = uiState,
        onTogglePause = { if (uiState.ride.isPaused) viewModel.resume() else viewModel.pause() },
        onEndRide = { showEndConfirmation = true },
        modifier = modifier,
    )

    if (showEndConfirmation) {
        OrConfirmDialog(
            title = "End ride?",
            text = "This will stop and save your ride.",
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
fun GhostRideContent(
    uiState: GhostRideUiState,
    onTogglePause: () -> Unit,
    onEndRide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ride = uiState.ride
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
                    text = TimeFormat.elapsed(ride.elapsedSec),
                    style = OrType.MetricTimerCompact,
                    color = OrColors.OnBackground,
                )
                OrEyebrow(elapsedLabel(uiState.ghost))
                Spacer(Modifier.weight(1f))
                StandingPanel(uiState)
                Spacer(Modifier.weight(1f))
            }

            Column(modifier = Modifier.weight(4f).fillMaxHeight()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(OrSpacing.md),
                ) {
                    LegendDot(OrColors.Accent, "You")
                    LegendDot(GhostLine, "Ghost")
                    if (uiState.ghost is GhostLoad.Ready) LegendDot(OrColors.Info, "Ghost's average pace")
                    Spacer(Modifier.weight(1f))
                    OrSecondaryButton(text = if (ride.isPaused) "Resume" else "Pause", onClick = onTogglePause)
                    OrAccentButton(text = "End ride", onClick = onEndRide)
                }
                val track = (uiState.ghost as? GhostLoad.Ready)?.track
                GhostCharts(
                    ghost = track,
                    myPower = uiState.myPower,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(top = OrSpacing.md),
                )
            }
        }

        RideMetricsBar(uiState = ride, translucent = false)
    }
}

/** The ghost's line and legend colour: muted, so the rider's accent line reads on top of it. */
internal val GhostLine = OrColors.OnSurfaceMuted

/** The rider's average line: green at or above the pace, orange below it. */
internal val AvgAboveColor = androidx.compose.ui.graphics.Color(0xFF3DF5A0)
internal val AvgBelowColor = androidx.compose.ui.graphics.Color(0xFFFF5A36)

private val ghostDateFormatter = DateTimeFormatter.ofPattern("MMM d")

private fun elapsedLabel(ghost: GhostLoad): String = when (ghost) {
    is GhostLoad.Ready -> {
        val date = ghostDateFormatter.format(Instant.ofEpochMilli(ghost.track.startEpochMs).atZone(ZoneId.systemDefault()))
        "Elapsed · Ghost from $date, ${TimeFormat.elapsed(ghost.track.durationSec)}"
    }
    else -> "Elapsed"
}

@Composable
internal fun Notice(text: String) {
    OrBanner(
        text = text,
        tone = OrBannerTone.Warning,
        modifier = Modifier.padding(start = OrSpacing.ScreenGutter, end = OrSpacing.ScreenGutter, top = OrSpacing.md),
    )
}

@Composable
internal fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(OrSpacing.sm)) {
        Box(Modifier.size(OrSpacing.md).background(color, CircleShape))
        Text(text = label, style = OrType.Caption, color = OrColors.OnSurfaceMuted)
    }
}

/**
 * Where the rider stands: output ahead or behind (the headline), the same gap as time, and the
 * trend, i.e. the output they reach at the ghost's finish time by holding their last minute's
 * power. Green ahead, amber behind.
 */
@Composable
private fun StandingPanel(uiState: GhostRideUiState) {
    val standing = uiState.standing
    when {
        uiState.ghost == GhostLoad.Loading -> PanelMessage("Loading your ghost…")
        uiState.ghost == GhostLoad.Missing ->
            PanelMessage("That ride has no second-by-second data to race. This ride is still being recorded.")
        standing == null || standing.elapsedSec == 0 -> PanelMessage("Start pedalling. Your ghost is ready.")
        else -> StandingReadout(standing)
    }
}

@Composable
private fun PanelMessage(text: String) {
    Text(text = text, style = OrType.Subtitle, color = OrColors.OnSurfaceMuted)
}

@Composable
internal fun StandingReadout(standing: GhostStanding) {
    val tone = if (standing.ahead) OrColors.Success else OrColors.Warning
    Column {
        OrEyebrow(if (standing.ghostFinished) "Final vs ghost" else "Vs ghost")
        Text(
            text = GhostLabels.signedKj(if (standing.ghostFinished) standing.projectedDeltaKj else standing.deltaKj),
            style = OrType.MetricPrimary,
            color = if (standing.ghostFinished) toneFor(standing.projectedAhead) else tone,
        )
        Text(
            text = GhostLabels.gap(standing),
            style = OrType.Subtitle,
            color = OrColors.OnBackground,
        )
        Spacer(Modifier.height(OrSpacing.md))
        if (!standing.ghostFinished) {
            OrEyebrow("Trending")
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(OrSpacing.sm)) {
                Text(
                    text = "%.0f kJ".format(standing.projectedKj),
                    style = OrType.MetricSecondary,
                    color = toneFor(standing.projectedAhead),
                )
                Text(
                    text = "at ${standing.trendWatts} W",
                    style = OrType.Body,
                    color = OrColors.OnSurfaceMuted,
                    modifier = Modifier.padding(bottom = OrSpacing.xs),
                )
            }
        }
        Text(
            text = GhostLabels.ghostLine(standing),
            style = OrType.Body,
            color = OrColors.OnSurfaceMuted,
        )
    }
}

internal fun toneFor(ahead: Boolean): Color = if (ahead) OrColors.Success else OrColors.Warning

/** The screen's wording, kept apart from the composables so it can be unit-tested. */
object GhostLabels {
    fun signedKj(deltaKj: Double): String = "%+.1f kJ".format(deltaKj)

    /** The output gap restated as time, or what replaces it once time no longer applies. */
    fun gap(standing: GhostStanding): String {
        if (standing.ghostFinished) {
            return if (standing.projectedAhead) "You beat your ghost" else "Your ghost won this one"
        }
        val gap = standing.gapSec ?: return "Past your ghost's whole ride"
        val seconds = abs(gap).roundToInt()
        if (seconds == 0) return "Level with your ghost"
        val amount = if (seconds < 60) "$seconds s" else "${seconds / 60} min ${seconds % 60} s"
        return if (gap > 0) "$amount ahead" else "$amount behind"
    }

    /** The ghost's side of the comparison, under the trend. */
    fun ghostLine(standing: GhostStanding): String {
        val total = "%.0f kJ".format(standing.ghostTotalKj)
        if (standing.ghostFinished) return "Ghost finished with $total"
        val now = standing.ghostPowerNow?.let { " · now $it W" }.orEmpty()
        val delta = "%+.0f".format(standing.projectedDeltaKj)
        return "Ghost finished with $total ($delta)$now"
    }
}

/**
 * Power over time: the ghost's whole ride as a muted filled line, the rider's ride so far in
 * their accent on top, and a marker at the current second. Both lines carry the same
 * [GhostMath.smooth] moving average, since raw per-second power is too jagged to compare.
 * The time axis spans the ghost's ride, and stretches if the rider keeps going past it.
 */
@Composable
internal fun GhostChart(
    ghost: GhostTrack?,
    myPower: List<Int>,
    modifier: Modifier = Modifier,
    /** The time axis is at least this long, for a ride of known length with no ghost yet. */
    minSpanSec: Int = 0,
    /** A steady power to hold, drawn as a level dashed line: the straight path to a target output. */
    targetWatts: Int? = null,
    /** What that line is called on the chart. */
    paceLabel: String = "Target",
    /**
     * The rider's average over the ride so far, drawn as a level line in green when it is at or
     * above [targetWatts] and orange when below, with the band between the two shaded. `null`
     * hides it.
     */
    avgWatts: Int? = null,
) {
    val ghostLine = remember(ghost) { ghost?.let { GhostMath.smooth(it.powerSeries()) } ?: FloatArray(0) }
    val myLine = remember(myPower) { GhostMath.smooth(myPower.toIntArray()) }
    val spanSec = max(max(max(ghostLine.size, myLine.size), minSpanSec), 1)
    val peak = max(max(ghostLine.maxOrNull() ?: 0f, myLine.maxOrNull() ?: 0f), (targetWatts ?: 0).toFloat())
    val targetColor = OrColors.Info
    val maxValue = niceCeiling(peak.roundToInt())

    val myColor = OrColors.Accent
    val ghostColor = GhostLine
    val gridColor = OrColors.Divider
    val labelColor = OrColors.OnSurfaceMuted
    val markerColor = OrColors.OnBackground

    Canvas(modifier = modifier) {
        val labelPaint = android.graphics.Paint().apply {
            color = labelColor.toArgb()
            textSize = OrType.Caption.fontSize.toPx()
            isAntiAlias = true
        }
        val bottomInset = OrType.Caption.lineHeight.toPx()
        val width = size.width
        val plotHeight = size.height - bottomInset

        // Sample i covers second i; plot it at the end of that second.
        fun xFor(index: Int) = width * (index + 1).toFloat() / spanSec.toFloat()
        fun yFor(value: Float) = plotHeight - plotHeight * (value / maxValue).coerceIn(0f, 1f)

        for (step in 0..4) {
            val value = maxValue * step / 4
            val y = yFor(value.toFloat())
            drawLine(color = gridColor, start = Offset(0f, y), end = Offset(width, y), strokeWidth = 1f)
            if (step > 0) {
                val label = "$value W"
                drawContext.canvas.nativeCanvas.drawText(
                    label,
                    width - labelPaint.measureText(label) - 4.dp.toPx(),
                    y - 4.dp.toPx(),
                    labelPaint,
                )
            }
        }
        for (step in 0..4) {
            val label = TimeFormat.elapsed(spanSec * step / 4)
            val x = when (step) {
                0 -> 0f
                4 -> width - labelPaint.measureText(label)
                else -> width * step / 4 - labelPaint.measureText(label) / 2
            }
            drawContext.canvas.nativeCanvas.drawText(label, x, size.height, labelPaint)
        }

        fun linePath(values: FloatArray): Path = Path().apply {
            moveTo(0f, yFor(values[0]))
            for (i in values.indices) lineTo(xFor(i), yFor(values[i]))
        }

        if (ghostLine.isNotEmpty()) {
            val line = linePath(ghostLine)
            val fill = Path().apply {
                addPath(line)
                lineTo(xFor(ghostLine.lastIndex), plotHeight)
                lineTo(0f, plotHeight)
                close()
            }
            drawPath(path = fill, color = ghostColor.copy(alpha = 0.16f))
            drawPath(path = line, color = ghostColor, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        }

        if (targetWatts != null && targetWatts > 0) {
            val y = yFor(targetWatts.toFloat())
            drawLine(
                color = targetColor,
                start = Offset(0f, y),
                end = Offset(width, y),
                strokeWidth = 2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 8.dp.toPx())),
            )
            val targetPaint = android.graphics.Paint(labelPaint).apply { color = targetColor.toArgb() }
            // Below the line when the rider's average sits above it, so the two labels never meet.
            val avgAbove = avgWatts != null && avgWatts > targetWatts && myLine.isNotEmpty()
            val ty = if (avgAbove) y + labelPaint.textSize + 4.dp.toPx() else y - 6.dp.toPx()
            drawContext.canvas.nativeCanvas.drawText("$paceLabel $targetWatts W", 4.dp.toPx(), ty, targetPaint)
        }

        if (avgWatts != null && avgWatts > 0 && myLine.isNotEmpty()) {
            val onPace = targetWatts == null || targetWatts <= 0 || avgWatts >= targetWatts
            val avgColor = if (onPace) AvgAboveColor else AvgBelowColor
            val y = yFor(avgWatts.toFloat())
            if (targetWatts != null && targetWatts > 0) {
                // The band between the average and the pace: the margin, or the shortfall.
                val ty = yFor(targetWatts.toFloat())
                drawRect(
                    color = avgColor.copy(alpha = 0.14f),
                    topLeft = Offset(0f, minOf(y, ty)),
                    size = androidx.compose.ui.geometry.Size(width, kotlin.math.abs(ty - y)),
                )
            }
            drawLine(
                color = avgColor,
                start = Offset(0f, y),
                end = Offset(width, y),
                strokeWidth = 3.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx())),
            )
            val avgPaint = android.graphics.Paint(labelPaint).apply {
                color = avgColor.toArgb()
                isFakeBoldText = true
            }
            val label = "Your avg $avgWatts W"
            // Above the line when it is the higher of the two, below it when it is the lower.
            val higher = targetWatts == null || targetWatts <= 0 || avgWatts > targetWatts
            val ly = if (higher) y - 6.dp.toPx() else y + labelPaint.textSize + 4.dp.toPx()
            drawContext.canvas.nativeCanvas.drawText(label, 4.dp.toPx(), ly, avgPaint)
        }

        if (myLine.isNotEmpty()) {
            val nowX = xFor(myLine.lastIndex)
            drawLine(
                color = markerColor.copy(alpha = 0.45f),
                start = Offset(nowX, 0f),
                end = Offset(nowX, plotHeight),
                strokeWidth = 1.dp.toPx(),
            )
            drawPath(
                path = linePath(myLine),
                color = myColor,
                style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
            )
            drawCircle(color = myColor, radius = 6.dp.toPx(), center = Offset(nowX, yFor(myLine.last())))
        }
    }
}
