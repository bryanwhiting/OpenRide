package dev.digitalducktape.openride.bryan.trial

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.digitalducktape.openride.ui.common.TimeFormat
import dev.digitalducktape.openride.ui.designsystem.OrColors
import dev.digitalducktape.openride.ui.designsystem.OrSpacing
import dev.digitalducktape.openride.ui.designsystem.OrType
import kotlin.math.abs
import kotlin.math.max

/** The time trial's own palette on top of the app's: hotter, for racing. */
internal object TrialPalette {
    val Deep = Color(0xFF07090C)
    val Panel = Color(0xFF12161C)
    val PanelEdge = Color(0x22FFFFFF)
    val Boost = Color(0xFF3DF5A0)
    val Push = Color(0xFFFF5A36)
    val Hold = Color(0xFF6CC6FF)
    val Final = Color(0xFFFF3D9A)
    val Ghost = Color(0xFFB9C7FF)

    fun tone(tone: CueTone, accent: Color): Color = when (tone) {
        CueTone.READY -> accent
        CueTone.BOOST -> Boost
        CueTone.HOLD -> Hold
        CueTone.PUSH -> Push
        CueTone.FINAL -> Final
    }
}

/** Big italic numerals: the racing look. */
internal val RaceNumeral = OrType.MetricSecondary.copy(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black)
internal val RaceShout = OrType.Title.copy(fontSize = 34.sp, lineHeight = 38.sp, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black, letterSpacing = 0.5.sp)
internal val RaceEyebrow = OrType.Eyebrow.copy(letterSpacing = 2.4.sp)

/** A dark glass panel with a hairline edge. */
@Composable
internal fun RacePanel(
    modifier: Modifier = Modifier,
    glow: Color? = null,
    verticalPadding: androidx.compose.ui.unit.Dp = 12.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        (glow ?: TrialPalette.Panel).copy(alpha = if (glow != null) 0.22f else 1f),
                        TrialPalette.Panel,
                    ),
                ),
            )
            .border(1.dp, glow?.copy(alpha = 0.55f) ?: TrialPalette.PanelEdge, shape)
            .padding(horizontal = OrSpacing.md, vertical = verticalPadding),
        content = content,
    )
}

/**
 * The coach's shout: a colour-coded headline that pulses when it wants more, the numbers behind
 * it and, when the ghost rode this stretch differently, the exact change to make.
 */
@Composable
internal fun CoachCard(cue: CoachCue, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    val accent = OrColors.Accent
    val color = TrialPalette.tone(cue.tone, accent)
    val urgent = cue.tone == CueTone.PUSH || cue.tone == CueTone.FINAL
    RacePanel(modifier = modifier, glow = color) {
        Column {
            Text(text = "COACH", style = RaceEyebrow, color = color.copy(alpha = 0.85f))
            Text(
                text = cue.headline,
                style = RaceShout,
                color = color,
                maxLines = 1,
                modifier = if (urgent) Modifier.pulsing(1.045f, 420) else Modifier,
            )
            Text(text = cue.detail, style = OrType.Body, color = OrColors.OnBackground, maxLines = 2)
            cue.matchHint?.let {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(TrialPalette.Ghost.copy(alpha = 0.14f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(text = "👻  $it", style = OrType.Caption, color = TrialPalette.Ghost, maxLines = 1)
                }
            }
            trailing?.invoke()
        }
    }
}

/**
 * A boost on offer, in the coach's place: the watts to hold, how the hold is going and a bar
 * that fills as it runs. Green while the average is there, orange while it is short.
 */
@Composable
internal fun BoostCard(boost: BoostChallenge, claimed: Int, modifier: Modifier = Modifier) {
    val color = if (boost.holding && !boost.onTrack) TrialPalette.Push else TrialPalette.Boost
    RacePanel(modifier = modifier, glow = color) {
        Column {
            Text(text = "BOOST · ${BoostLabels.tally(claimed).uppercase()}", style = RaceEyebrow, color = color.copy(alpha = 0.85f), maxLines = 1)
            Text(
                text = BoostLabels.headline(boost),
                style = RaceShout,
                color = color,
                maxLines = 1,
                modifier = Modifier.pulsing(1.045f, 420),
            )
            Text(text = BoostLabels.detail(boost), style = OrType.Body, color = OrColors.OnBackground, maxLines = 2)
            Box(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.White.copy(alpha = 0.12f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(if (boost.holdSec == 0) 0f else boost.heldSec.toFloat() / boost.holdSec)
                        .fillMaxHeight()
                        .background(color),
                )
            }
        }
    }
}

/** The boosts claimed so far, beside the page dots. */
@Composable
internal fun BoostBadge(claimed: Int, modifier: Modifier = Modifier) {
    val color = TrialPalette.Boost
    Text(
        text = listOfNotNull(Medal.forBoosts(claimed)?.icon ?: "⚡", if (claimed == 1) "1 BOOST" else "$claimed BOOSTS").joinToString(" "),
        style = RaceEyebrow,
        color = color,
        modifier = modifier
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(50))
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 3.dp),
    )
}

/** One number in the duel grid: the rider's value big, the comparison under it. */
@Composable
internal fun DuelTile(
    label: String,
    value: String,
    versus: String?,
    color: Color,
    modifier: Modifier = Modifier,
) {
    RacePanel(modifier = modifier, verticalPadding = 8.dp) {
        Column(verticalArrangement = Arrangement.Center, modifier = Modifier.fillMaxSize()) {
            Text(text = label, style = RaceEyebrow, color = OrColors.OnSurfaceMuted, maxLines = 1)
            Text(text = value, style = RaceNumeral.copy(fontSize = 30.sp, lineHeight = 32.sp), color = color, maxLines = 1)
            if (versus != null) Text(text = versus, style = OrType.Caption, color = OrColors.OnSurfaceMuted, maxLines = 1)
        }
    }
}

/**
 * The race's progress bar: a glowing fill for the effort done, with the rider's lead or deficit
 * drawn as a marker running ahead of or behind it.
 */
@Composable
internal fun RaceProgress(progress: Float, gapSec: Double?, durationSec: Int, modifier: Modifier = Modifier) {
    val accent = OrColors.Accent
    Canvas(modifier = modifier.height(14.dp)) {
        val r = size.height / 2
        drawRoundRect(color = Color.White.copy(alpha = 0.08f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
        val w = size.width * progress.coerceIn(0f, 1f)
        if (w > 0f) {
            drawRoundRect(
                brush = Brush.horizontalGradient(listOf(accent.copy(alpha = 0.35f), accent)),
                size = size.copy(width = max(w, size.height)),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(r),
            )
            drawCircle(color = accent.copy(alpha = 0.35f), radius = r * 2.2f, center = Offset(w, r))
        }
        if (gapSec != null && durationSec > 0) {
            // The rival's position: behind the fill when the rider leads.
            val rivalX = (w - size.width * (gapSec / durationSec).toFloat()).coerceIn(0f, size.width)
            drawCircle(color = TrialPalette.Ghost, radius = r * 0.9f, center = Offset(rivalX, r))
        }
    }
}

/**
 * A flare: the big moments (passing the ghost, a boost, the final minute) burst over the screen
 * and fade. Shown for [FLARE_SHOW_SEC] seconds of the effort after [flare] fired.
 */
@Composable
internal fun FlareOverlay(flare: TrialFlare?, effortSec: Int, modifier: Modifier = Modifier) {
    if (flare == null || effortSec - flare.atSec !in 0 until FLARE_SHOW_SEC) return
    val color = TrialPalette.tone(flare.tone, OrColors.Accent)
    val pop = remember(flare) { Animatable(0.6f) }
    val fade = remember(flare) { Animatable(0f) }
    LaunchedEffect(flare) {
        fade.animateTo(1f, tween(140))
        pop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
    }
    LaunchedEffect(flare, effortSec) {
        if (effortSec - flare.atSec >= FLARE_SHOW_SEC - 1) fade.animateTo(0f, tween(900, easing = LinearEasing))
    }
    Box(modifier = modifier.fillMaxSize().alpha(fade.value), contentAlignment = Alignment.Center) {
        // The burst: rays out from behind the banner.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c = center
            val rays = 28
            for (i in 0 until rays) {
                val a = (i * 2 * Math.PI / rays).toFloat()
                val inner = size.minDimension * 0.18f * pop.value
                val outer = size.maxDimension * 0.6f * pop.value
                drawLine(
                    brush = Brush.linearGradient(
                        listOf(color.copy(alpha = 0.55f), Color.Transparent),
                        start = Offset(c.x + inner * kotlin.math.cos(a), c.y + inner * kotlin.math.sin(a)),
                        end = Offset(c.x + outer * kotlin.math.cos(a), c.y + outer * kotlin.math.sin(a)),
                    ),
                    start = Offset(c.x + inner * kotlin.math.cos(a), c.y + inner * kotlin.math.sin(a)),
                    end = Offset(c.x + outer * kotlin.math.cos(a), c.y + outer * kotlin.math.sin(a)),
                    strokeWidth = if (i % 2 == 0) 10.dp.toPx() else 4.dp.toPx(),
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .scale(pop.value)
                .clip(RoundedCornerShape(24.dp))
                .background(Brush.verticalGradient(listOf(color.copy(alpha = 0.95f), color.copy(alpha = 0.75f))))
                .border(2.dp, Color.White.copy(alpha = 0.6f), RoundedCornerShape(24.dp))
                .padding(horizontal = 40.dp, vertical = 18.dp),
        ) {
            Text(
                text = flare.title,
                style = RaceShout.copy(fontSize = 52.sp, lineHeight = 56.sp),
                color = TrialPalette.Deep,
                textAlign = TextAlign.Center,
            )
            Text(text = flare.subtitle, style = OrType.Subtitle, color = TrialPalette.Deep.copy(alpha = 0.8f), textAlign = TextAlign.Center)
        }
    }
}

internal const val FLARE_SHOW_SEC = 4

/**
 * A heartbeat scale, read in the draw layer so the pulse never recomposes what it wraps.
 * Only call it where the pulse is wanted: an idle infinite transition still asks for frames.
 */
@Composable
internal fun Modifier.pulsing(peak: Float, periodMs: Int): Modifier {
    val beat = rememberInfiniteTransition(label = "pulse")
    val scale = beat.animateFloat(
        initialValue = 1f,
        targetValue = peak,
        animationSpec = infiniteRepeatable(tween(periodMs, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "scale",
    )
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/**
 * A glow around the screen's edge in the cue's colour: it breathes when the coach wants more,
 * and stays steady while boosting. Nothing for a calm cue.
 */
@Composable
internal fun EdgeGlow(tone: CueTone, modifier: Modifier = Modifier) {
    if (tone == CueTone.READY || tone == CueTone.HOLD) return
    val color = TrialPalette.tone(tone, OrColors.Accent)
    val breathe = rememberInfiniteTransition(label = "edge")
    val a by breathe.animateFloat(
        initialValue = 0.25f,
        targetValue = if (tone == CueTone.BOOST) 0.4f else 0.75f,
        animationSpec = infiniteRepeatable(tween(if (tone == CueTone.FINAL) 380 else 700), RepeatMode.Reverse),
        label = "edgeAlpha",
    )
    Canvas(modifier = modifier.fillMaxSize()) {
        // Each band fills only its own strip: four full-screen blends a frame was most of the GPU's budget.
        val band = 36.dp.toPx()
        val c = color.copy(alpha = a)
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(c, Color.Transparent), startY = 0f, endY = band), size = Size(w, band))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, c), startY = h - band, endY = h), topLeft = Offset(0f, h - band), size = Size(w, band))
        drawRect(Brush.horizontalGradient(listOf(c, Color.Transparent), startX = 0f, endX = band), size = Size(band, h))
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, c), startX = w - band, endX = w), topLeft = Offset(w - band, 0f), size = Size(band, h))
    }
}

/** The page dots under the top bar, with what each page is. */
@Composable
internal fun PageDots(current: Int, labels: List<String>, modifier: Modifier = Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        labels.forEachIndexed { i, label ->
            val on = i == current
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (on) OrColors.Accent.copy(alpha = 0.18f) else Color.Transparent)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Box(
                    Modifier
                        .size(if (on) 10.dp else 8.dp)
                        .background(if (on) OrColors.Accent else OrColors.OnSurfaceMuted.copy(alpha = 0.5f), CircleShape),
                )
                Text(
                    text = label,
                    style = RaceEyebrow,
                    color = if (on) OrColors.Accent else OrColors.OnSurfaceMuted,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
    }
}

/**
 * Ahead or behind, second by second: the rider's output minus the rival's (the ghost's running
 * total, or the target's straight path), green above the line and orange below it.
 */
@Composable
internal fun GapChart(gapSeries: FloatArray, spanSec: Int, modifier: Modifier = Modifier) {
    val gridColor = OrColors.Divider
    val labelColor = OrColors.OnSurfaceMuted
    Canvas(modifier = modifier) {
        val labelPaint = android.graphics.Paint().apply {
            color = labelColor.toArgb()
            textSize = OrType.Caption.fontSize.toPx() * 0.85f
            isAntiAlias = true
        }
        val w = size.width
        val h = size.height
        val span = max(spanSec, max(gapSeries.size, 1))
        val peak = max(0.5f, gapSeries.maxOfOrNull { abs(it) } ?: 0.5f) * 1.15f
        val mid = h / 2
        fun x(i: Int) = w * (i + 1) / span.toFloat()
        fun y(v: Float) = mid - (v / peak) * (h / 2)
        drawLine(gridColor, Offset(0f, mid), Offset(w, mid), strokeWidth = 1.5f)
        drawContext.canvas.nativeCanvas.drawText("+%.1f".format(peak), 4.dp.toPx(), labelPaint.textSize, labelPaint)
        drawContext.canvas.nativeCanvas.drawText("−%.1f kJ".format(peak), 4.dp.toPx(), h - 4.dp.toPx(), labelPaint)
        if (gapSeries.isEmpty()) return@Canvas
        val line = Path().apply {
            moveTo(0f, mid)
            for (i in gapSeries.indices) lineTo(x(i), y(gapSeries[i]))
        }
        val area = Path().apply {
            addPath(line)
            lineTo(x(gapSeries.lastIndex), mid)
            close()
        }
        // Clip the one area twice: above the line in green, below it in orange.
        drawContext.canvas.save()
        drawContext.canvas.clipRect(0f, 0f, w, mid)
        drawPath(area, Brush.verticalGradient(listOf(TrialPalette.Boost.copy(alpha = 0.55f), TrialPalette.Boost.copy(alpha = 0.05f)), startY = 0f, endY = mid))
        drawPath(line, TrialPalette.Boost, style = Stroke(width = 2.5.dp.toPx()))
        drawContext.canvas.restore()
        drawContext.canvas.save()
        drawContext.canvas.clipRect(0f, mid, w, h)
        drawPath(area, Brush.verticalGradient(listOf(TrialPalette.Push.copy(alpha = 0.05f), TrialPalette.Push.copy(alpha = 0.55f)), startY = mid, endY = h))
        drawPath(line, TrialPalette.Push, style = Stroke(width = 2.5.dp.toPx()))
        drawContext.canvas.restore()
        val last = gapSeries.last()
        drawCircle(if (last >= 0) TrialPalette.Boost else TrialPalette.Push, 5.dp.toPx(), Offset(x(gapSeries.lastIndex), y(last)))
    }
}

/**
 * Resistance over the effort: the rider's own in their accent over the ghost's in its pale
 * blue, so a gap in power can be traced to a gap in gear.
 */
@Composable
internal fun ResistanceChart(mine: List<Int>, ghost: List<Int>, spanSec: Int, modifier: Modifier = Modifier) {
    // Smoothed once per new data, not on every draw.
    val mineSmooth = remember(mine) { dev.digitalducktape.openride.bryan.ghost.GhostMath.smooth(mine.toIntArray()) }
    val ghostSmooth = remember(ghost) { dev.digitalducktape.openride.bryan.ghost.GhostMath.smooth(ghost.toIntArray()) }
    val accent = OrColors.Accent
    val gridColor = OrColors.Divider
    val labelColor = OrColors.OnSurfaceMuted
    Canvas(modifier = modifier) {
        val labelPaint = android.graphics.Paint().apply {
            color = labelColor.toArgb()
            textSize = OrType.Caption.fontSize.toPx() * 0.85f
            isAntiAlias = true
        }
        val w = size.width
        val h = size.height
        val span = max(spanSec, max(max(mine.size, ghost.size), 1))
        val peak = (max(mine.maxOrNull() ?: 0, ghost.maxOrNull() ?: 0) + 10).coerceIn(20, 100).toFloat()
        fun x(i: Int) = w * (i + 1) / span.toFloat()
        fun y(v: Float) = h - (v / peak) * h
        for (step in 1..2) {
            val v = peak * step / 2
            drawLine(gridColor, Offset(0f, y(v)), Offset(w, y(v)), strokeWidth = 1f)
            drawContext.canvas.nativeCanvas.drawText("%.0f".format(v), w - labelPaint.measureText("100") - 2.dp.toPx(), y(v) + labelPaint.textSize, labelPaint)
        }
        fun series(smooth: FloatArray): Path {
            return Path().apply {
                moveTo(0f, y(smooth.firstOrNull() ?: 0f))
                for (i in smooth.indices) lineTo(x(i), y(smooth[i]))
            }
        }
        if (ghost.isNotEmpty()) drawPath(series(ghostSmooth), TrialPalette.Ghost.copy(alpha = 0.7f), style = Stroke(width = 2.dp.toPx()))
        if (mine.isNotEmpty()) {
            drawPath(series(mineSmooth), accent, style = Stroke(width = 3.dp.toPx()))
        }
    }
}

/** A small chart with its label and headline number over it. */
@Composable
internal fun MiniChart(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
    chart: @Composable (Modifier) -> Unit,
) {
    RacePanel(modifier = modifier) {
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(text = label, style = RaceEyebrow, color = OrColors.OnSurfaceMuted, modifier = Modifier.weight(1f), maxLines = 1)
                Text(text = value, style = OrType.Subtitle.copy(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black), color = valueColor, maxLines = 1)
            }
            chart(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp))
        }
    }
}

/** The rider's output minus the rival's for each second ridden; empty when there is no rival. */
internal fun gapSeries(myPower: List<Int>, ghost: TrialResult?, targetWatts: Int?): FloatArray {
    if (ghost == null && targetWatts == null) return FloatArray(0)
    val out = FloatArray(myPower.size)
    var mine = 0L
    var theirs = 0L
    for (i in myPower.indices) {
        mine += myPower[i]
        theirs += targetWatts ?: ghost!!.power.getOrElse(i) { 0 }
        out[i] = (mine - theirs) / 1000f
    }
    return out
}

/** "+12 s" / "−8 s", or "+1:05" past a minute. */
internal fun signedSeconds(gapSec: Double): String {
    val s = abs(gapSec).toInt()
    val sign = if (gapSec >= 0) "+" else "−"
    return if (s < 60) "$sign$s s" else "$sign${TimeFormat.elapsed(s)}"
}
