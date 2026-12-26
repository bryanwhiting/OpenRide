package dev.digitalducktape.openride.bryan.ghost

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import dev.digitalducktape.openride.ui.designsystem.component.OrEyebrow
import kotlin.math.max

/**
 * The two charts every Bryan ride shows side by side: power over time on the left (with the
 * target's steady watts, if there is one) and the output it adds up to on the right, where the
 * ghost is a rising line to stay above and the target is a straight line from zero to its total.
 * Each has its headline number over it: the watts to hold, and the kJ so far.
 *
 * @param targetKj the output to reach by [targetSpanSec] seconds, or `null` for no target.
 */
@Composable
internal fun GhostCharts(
    ghost: GhostTrack?,
    myPower: List<Int>,
    modifier: Modifier = Modifier,
    minSpanSec: Int = 0,
    targetWatts: Int? = null,
    targetKj: Double? = null,
    targetSpanSec: Int = 0,
) {
    val myKj = remember(myPower) { myPower.sumOf { it.toLong() } / 1000.0 }
    val pace = remember(ghost, targetWatts, targetKj, targetSpanSec) { GhostPace.of(ghost, targetWatts, targetKj, targetSpanSec) }
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(OrSpacing.lg)) {
        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            ChartHeadline(
                label = if (targetWatts != null) "Target power" else "Power",
                value = "${targetWatts ?: GhostChartLabels.powerNow(myPower)} W",
                color = if (targetWatts != null) OrColors.Info else OrColors.OnBackground,
            )
            GhostChart(
                ghost = ghost,
                myPower = myPower,
                minSpanSec = minSpanSec,
                targetWatts = pace?.watts,
                paceLabel = pace?.label ?: "Target",
                avgWatts = if (myPower.isEmpty()) null else (myPower.sumOf { it.toLong() } / myPower.size).toInt(),
                modifier = Modifier.weight(1f).fillMaxWidth().padding(top = OrSpacing.sm),
            )
        }
        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            ChartHeadline(
                label = "Cumulative output",
                value = GhostChartLabels.cumulative(myKj, targetKj),
                color = OrColors.OnBackground,
            )
            CumulativeChart(
                ghost = ghost,
                myPower = myPower,
                minSpanSec = minSpanSec,
                targetKj = pace?.kj,
                targetSpanSec = pace?.spanSec ?: 0,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(top = OrSpacing.sm),
            )
        }
    }
}

@Composable
private fun ChartHeadline(label: String, value: String, color: Color) {
    Column {
        OrEyebrow(label)
        Text(text = value, style = OrType.MetricSecondary, color = color)
    }
}

/**
 * The steady pace both charts draw: a level line at [watts] on the power chart and a straight
 * line from zero to [kj] at [spanSec] on the output chart. It is the target's pace when a target
 * is set, and otherwise the ghost's own average, so there is always a line to ride to.
 */
data class GhostPace(val watts: Int, val kj: Double, val spanSec: Int, val label: String) {
    companion object {
        fun of(ghost: GhostTrack?, targetWatts: Int?, targetKj: Double?, targetSpanSec: Int): GhostPace? = when {
            targetWatts != null && targetKj != null && targetKj > 0.0 && targetSpanSec > 0 ->
                GhostPace(targetWatts, targetKj, targetSpanSec, "Target")
            ghost != null && ghost.durationSec > 0 && ghost.totalJoules > 0 ->
                GhostPace((ghost.totalJoules / ghost.durationSec).toInt(), ghost.totalKj, ghost.durationSec, "Ghost avg")
            else -> null
        }
    }
}

/** The charts' wording, kept apart from the composables so it can be unit-tested. */
object GhostChartLabels {
    /** The rider's power right now, smoothed the way the line is. */
    fun powerNow(myPower: List<Int>): Int {
        if (myPower.isEmpty()) return 0
        val window = myPower.takeLast(GhostMath.SMOOTHING_WINDOW_SEC)
        return window.sum() / window.size
    }

    /** An output-axis label: whole kJ, or one decimal on a short ride's small scale. */
    fun axisKj(value: Float): String = if (value >= 10f) "%.0f kJ".format(value) else "%.1f kJ".format(value)

    /** Output so far, and the target it is counting toward when there is one. */
    fun cumulative(myKj: Double, targetKj: Double?): String =
        if (targetKj == null) "%.1f kJ".format(myKj) else "%.1f / %.0f kJ".format(myKj, targetKj)
}

/**
 * Output over time. The ghost's running total is a muted filled line, the rider's own total is
 * drawn over it in their accent, and the pace is a dashed straight line from zero to its total:
 * above the line is ahead of the steady pace, below it is behind. The time axis matches
 * [GhostChart]'s, so the two read across; the output axis is this chart's own, fitted to the
 * highest total so the pace line runs corner to corner.
 */
@Composable
internal fun CumulativeChart(
    ghost: GhostTrack?,
    myPower: List<Int>,
    modifier: Modifier = Modifier,
    minSpanSec: Int = 0,
    targetKj: Double? = null,
    targetSpanSec: Int = 0,
    /** Off for a small chart, where the kJ labels would crowd the lines. */
    showValueAxis: Boolean = true,
) {
    val ghostLine = remember(ghost) { ghost?.let { GhostMath.cumulativeKj(it.powerSeries()) } ?: FloatArray(0) }
    val myLine = remember(myPower) { GhostMath.cumulativeKj(myPower.toIntArray()) }
    val spanSec = max(max(max(ghostLine.size, myLine.size), minSpanSec), 1)
    val hasTarget = targetKj != null && targetKj > 0.0 && targetSpanSec > 0
    val peak = max(max(ghostLine.lastOrNull() ?: 0f, myLine.lastOrNull() ?: 0f), if (hasTarget) targetKj!!.toFloat() else 0f)
    val maxValue = max(peak, 1f)

    val myColor = OrColors.Accent
    val ghostColor = GhostLine
    val targetColor = OrColors.Info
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

        // Entry i is the output after second i; plot it at the end of that second.
        fun xFor(index: Int) = width * (index + 1).toFloat() / spanSec.toFloat()
        fun yFor(value: Float) = plotHeight - plotHeight * (value / maxValue).coerceIn(0f, 1f)

        for (step in 0..4) {
            val value = maxValue * step / 4
            val y = yFor(value)
            drawLine(color = gridColor, start = Offset(0f, y), end = Offset(width, y), strokeWidth = 1f)
            if (step > 0 && showValueAxis) {
                val label = GhostChartLabels.axisKj(value)
                // On the left: the lines climb to the right, so the right edge is where they end.
                drawContext.canvas.nativeCanvas.drawText(label, 4.dp.toPx(), y - 4.dp.toPx(), labelPaint)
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
            moveTo(0f, yFor(0f))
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

        if (hasTarget) {
            drawLine(
                color = targetColor,
                start = Offset(0f, yFor(0f)),
                end = Offset(width * targetSpanSec.toFloat() / spanSec.toFloat(), yFor(targetKj!!.toFloat())),
                strokeWidth = 2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 8.dp.toPx())),
            )
        }

        if (myLine.isNotEmpty()) {
            val nowX = xFor(myLine.lastIndex)
            drawLine(
                color = markerColor.copy(alpha = 0.45f),
                start = Offset(nowX, 0f),
                end = Offset(nowX, plotHeight),
                strokeWidth = 1.dp.toPx(),
            )
            drawPath(path = linePath(myLine), color = myColor, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
            drawCircle(color = myColor, radius = 6.dp.toPx(), center = Offset(nowX, yFor(myLine.last())))
        }
    }
}
