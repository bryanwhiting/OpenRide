package dev.digitalducktape.openride.bryan.trial

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.digitalducktape.openride.ui.designsystem.OrColors
import dev.digitalducktape.openride.ui.designsystem.OrType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/**
 * The tunnel: the same race as the dashboard, as a ride. The rider is seen from behind, pedalling
 * down a neon tunnel whose speed follows their power. Their rival (the ghost, or the target's
 * pacer) rides the next lane at the distance the gap puts it: ahead and shrinking into the tunnel
 * when the rider is behind, in the mirror when the rider leads. When the ghost's next stretch is
 * harder than its average the road tilts up into a hill, so the climb shows before it hurts.
 *
 * Everything is drawn from [coach]; nothing here changes the race.
 */
@Composable
internal fun TunnelRace(
    coach: CoachState,
    phase: TrialPhase,
    clock: String,
    modifier: Modifier = Modifier,
    /** With the coach off the shout stays quiet, unless a boost is on offer. */
    coachOn: Boolean = true,
    boost: BoostChallenge? = null,
) {
    val accent = OrColors.Accent
    val live by rememberUpdatedState(coach)
    // Distance travelled down the tunnel, in ring spacings; it advances with the rider's power.
    var travel by remember { mutableFloatStateOf(0f) }
    var cadencePhase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = ((now - last) / 1e9f).coerceAtMost(0.1f)
                    val watts = live.powerNow.toFloat()
                    travel += dt * (0.25f + watts / 90f)
                    cadencePhase += dt * (0.6f + watts / 120f) * 6.28f
                }
                last = now
            }
        }
    }
    val grade by animateFloatAsState(coach.gradePercent, tween(1200), label = "grade")
    // The rival's distance ahead in seconds, eased so it glides rather than jumps.
    val rivalAhead by animateFloatAsState(-(coach.gapSec ?: 0.0).toFloat(), tween(900), label = "rival")
    val toneColor = TrialPalette.tone(coach.cue.tone, accent)

    Box(modifier = modifier.clip(RoundedCornerShape(20.dp)).background(TrialPalette.Deep)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawTunnel(travel, grade, accent, toneColor, coach.boostLevel)
            val rival = coach.rivalName
            if (rival != null && phase is TrialPhase.Effort) drawRival(rival, rivalAhead, grade, coach, cadencePhase)
            drawRider(accent, grade, cadencePhase, coach.boostLevel)
        }

        // HUD: the shout across the top, gap and clock in the corners, the power meter at the foot.
        Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                HudBlock(
                    label = coach.rivalName?.let { if (coach.ahead) "AHEAD OF $it".uppercase() else "BEHIND $it".uppercase() } ?: "OUTPUT",
                    value = coach.gapSec?.let { signedSeconds(it) } ?: "${coach.avgWatts} W",
                    color = if (coach.gapSec == null) accent else if (coach.ahead) TrialPalette.Boost else TrialPalette.Push,
                    sub = coach.gapKj?.let { "%+.1f kJ".format(it) },
                )
                Spacer(Modifier.weight(1f))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 22.dp, vertical = 8.dp),
                ) {
                    if (boost != null) {
                        val boostColor = if (boost.holding && !boost.onTrack) TrialPalette.Push else TrialPalette.Boost
                        Text(text = BoostLabels.headline(boost), style = RaceShout.copy(fontSize = 44.sp, lineHeight = 48.sp), color = boostColor, maxLines = 1)
                        Text(text = BoostLabels.detail(boost), style = OrType.Caption, color = OrColors.OnBackground, maxLines = 1)
                    } else if (coachOn) {
                        Text(text = coach.cue.headline, style = RaceShout.copy(fontSize = 44.sp, lineHeight = 48.sp), color = toneColor, maxLines = 1)
                        Text(text = coach.cue.detail, style = OrType.Caption, color = OrColors.OnBackground, maxLines = 1)
                        coach.cue.matchHint?.let { Text(text = "👻  $it", style = OrType.Caption, color = TrialPalette.Ghost, maxLines = 1) }
                    }
                    if (abs(grade) >= 2f) {
                        HillChip(grade)
                    }
                }
                Spacer(Modifier.weight(1f))
                HudBlock(label = "REMAINING", value = clock, color = OrColors.OnBackground, sub = null, alignEnd = true)
            }
            Spacer(Modifier.weight(1f))
            PowerMeter(coach)
        }
    }
}

@Composable
private fun HudBlock(label: String, value: String, color: Color, sub: String?, alignEnd: Boolean = false) {
    Column(
        horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(text = label, style = RaceEyebrow, color = OrColors.OnSurfaceMuted)
        Text(text = value, style = RaceNumeral.copy(fontSize = 40.sp, lineHeight = 44.sp), color = color)
        if (sub != null) Text(text = sub, style = OrType.Caption, color = OrColors.OnSurfaceMuted)
    }
}

@Composable
private fun HillChip(grade: Float) {
    val up = grade > 0
    Text(
        text = if (up) "⛰  CLIMB AHEAD  +%.0f%%".format(grade) else "⤵  DESCENT  %.0f%%".format(grade),
        style = RaceEyebrow.copy(fontSize = 16.sp),
        color = if (up) TrialPalette.Push else TrialPalette.Hold,
        modifier = Modifier
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.5f))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

/**
 * The rider's power against what they need: a bar that fills with their watts, a white notch at
 * the watts that win, and the ghost's watts as a pale notch.
 */
@Composable
private fun PowerMeter(coach: CoachState) {
    val accent = OrColors.Accent
    val need = coach.neededWatts
    val top = max(max(coach.powerNow, need ?: 0), max(coach.ghostPowerNow ?: 0, 100)) * 1.25f
    val fillColor = when {
        need == null -> accent
        coach.powerNow >= need -> TrialPalette.Boost
        else -> TrialPalette.Push
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = 0.5f))
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(text = "${coach.powerNow}", style = RaceNumeral.copy(fontSize = 44.sp, lineHeight = 46.sp), color = fillColor)
            Text(text = "W", style = OrType.Subtitle, color = OrColors.OnSurfaceMuted, modifier = Modifier.padding(bottom = 6.dp))
            Spacer(Modifier.weight(1f))
            if (need != null) MeterStat("NEED", "$need W", OrColors.OnBackground)
            coach.ghostPowerNow?.let { MeterStat("GHOST", "$it W", TrialPalette.Ghost) }
            coach.ghostResistanceNow?.let { MeterStat("GHOST RES", "$it", TrialPalette.Ghost) }
            MeterStat("AVG", "${coach.avgWatts} W", if (coach.avgOnPace) TrialPalette.Boost else TrialPalette.Push)
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(18.dp).padding(top = 4.dp)) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(Color.White.copy(alpha = 0.1f), cornerRadius = r)
            val w = size.width * (coach.powerNow / top).coerceIn(0f, 1f)
            drawRoundRect(
                Brush.horizontalGradient(listOf(fillColor.copy(alpha = 0.4f), fillColor)),
                size = Size(max(w, size.height), size.height),
                cornerRadius = r,
            )
            coach.ghostPowerNow?.let {
                val x = size.width * (it / top).coerceIn(0f, 1f)
                drawLine(TrialPalette.Ghost, Offset(x, -4f), Offset(x, size.height + 4f), strokeWidth = 3.dp.toPx())
            }
            if (need != null) {
                val x = size.width * (need / top).coerceIn(0f, 1f)
                drawLine(Color.White, Offset(x, -6f), Offset(x, size.height + 6f), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun MeterStat(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.End) {
        Text(text = label, style = RaceEyebrow, color = OrColors.OnSurfaceMuted)
        Text(text = value, style = OrType.Subtitle.copy(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black), color = color)
    }
    Spacer(Modifier.width(2.dp))
}

/** The tunnel's geometry: where the far end is, given the road's grade. */
private fun DrawScope.vanishingPoint(grade: Float): Offset =
    Offset(size.width / 2, size.height * 0.44f - grade * size.height * 0.022f)

/** Perspective: depth 0 is the screen, 1 the far end. Returns the scale for a ring at [depth]. */
private fun perspective(depth: Float): Float = 1f / (0.35f + depth * 4f)

private const val RINGS = 14

private fun DrawScope.ringRect(depth: Float, grade: Float): Pair<Offset, Size> {
    val vp = vanishingPoint(grade)
    val near = Offset(size.width / 2, size.height * 0.56f)
    val s = perspective(depth) / perspective(0f)
    // Nearer rings sit lower; with a grade the far ones lift further, so the floor reads as a hill.
    val lift = grade * size.height * 0.012f * depth * depth * 6f
    val center = Offset(vp.x + (near.x - vp.x) * s, vp.y + (near.y - vp.y) * s - lift * (1f - s))
    val half = Size(size.width * 0.62f * s, size.height * 0.62f * s)
    return center to half
}

private fun DrawScope.drawTunnel(travel: Float, grade: Float, accent: Color, tone: Color, boost: Int) {
    // Depth haze toward the far end.
    val vp = vanishingPoint(grade)
    drawRect(Brush.radialGradient(listOf(tone.copy(alpha = 0.22f), Color.Transparent), center = vp, radius = size.minDimension * 0.6f))

    val frac = travel - kotlin.math.floor(travel)
    // Rings, far to near, so near ones draw on top.
    for (k in RINGS downTo 0) {
        val depth = ((k - frac) / RINGS).coerceAtLeast(0.0001f)
        val (c, half) = ringRect(depth, grade)
        val alpha = (1f - depth).coerceIn(0f, 1f)
        val color = if (k % 4 == 0) tone else accent
        drawRoundRect(
            color = color.copy(alpha = alpha * if (k % 4 == 0) 0.9f else 0.45f),
            topLeft = Offset(c.x - half.width, c.y - half.height),
            size = Size(half.width * 2, half.height * 2),
            cornerRadius = CornerRadius(half.width * 0.25f),
            style = Stroke(width = (2f + 8f * (1f - depth)) * (if (k % 4 == 0) 1.4f else 1f)),
        )
        // Floor stripes: the centre line and the lane edges, dashed by alternating rings.
        if (k % 2 == 0 && k < RINGS) {
            val nextDepth = ((k + 1 - frac) / RINGS)
            val (c2, half2) = ringRect(nextDepth, grade)
            for (lane in listOf(-0.33f, 0.33f)) {
                drawLine(
                    color = Color.White.copy(alpha = alpha * 0.7f),
                    start = Offset(c.x + half.width * lane, c.y + half.height),
                    end = Offset(c2.x + half2.width * lane, c2.y + half2.height),
                    strokeWidth = 3f + 10f * (1f - depth),
                )
            }
        }
    }
    // The floor's long edges, to the far end.
    val (nearC, nearHalf) = ringRect(0f, grade)
    for (side in listOf(-1f, 1f)) {
        drawLine(
            Brush.linearGradient(listOf(accent.copy(alpha = 0.9f), Color.Transparent), start = Offset(nearC.x + nearHalf.width * side, nearC.y + nearHalf.height), end = vp),
            start = Offset(nearC.x + nearHalf.width * side, nearC.y + nearHalf.height),
            end = vp,
            strokeWidth = 4f,
        )
    }
    // Speed streaks while boosting: more and longer with each level.
    if (boost > 0) {
        val streaks = 14 * boost
        for (i in 0 until streaks) {
            val angle = (i * 137.5f) % 360f * (Math.PI / 180f).toFloat()
            val t = ((travel * (1.6f + boost * 0.4f) + i * 0.37f) % 1f)
            val r1 = size.minDimension * (0.15f + t * 0.9f)
            val r2 = r1 + size.minDimension * (0.08f + 0.06f * boost)
            val dir = Offset(kotlin.math.cos(angle), kotlin.math.sin(angle))
            drawLine(
                color = TrialPalette.Boost.copy(alpha = (1f - t) * 0.8f),
                start = vp + dir * r1,
                end = vp + dir * r2,
                strokeWidth = 2f + 3f * t,
                cap = StrokeCap.Round,
            )
        }
    }
}

/** A rider on a bike seen from behind, centred at [base] (the wheel's contact point), [scale] tall. */
private fun DrawScope.drawBikeRider(base: Offset, scale: Float, color: Color, glow: Color, pedal: Float, lean: Float) {
    val h = scale
    rotate(degrees = lean, pivot = base) {
        // Glow under the rider.
        drawOval(
            Brush.radialGradient(listOf(glow.copy(alpha = 0.55f), Color.Transparent), center = base, radius = h * 0.6f),
            topLeft = Offset(base.x - h * 0.6f, base.y - h * 0.15f),
            size = Size(h * 1.2f, h * 0.3f),
        )
        // Rear wheel: a tall thin ellipse from behind.
        drawOval(color, topLeft = Offset(base.x - h * 0.05f, base.y - h * 0.42f), size = Size(h * 0.1f, h * 0.42f), style = Stroke(width = h * 0.03f))
        // Legs: two strokes swinging with the pedal stroke.
        val hip = Offset(base.x, base.y - h * 0.62f)
        val legSwing = sin(pedal) * h * 0.09f
        for (side in listOf(-1f, 1f)) {
            val knee = Offset(base.x + side * h * 0.12f, base.y - h * 0.38f - side * legSwing)
            val foot = Offset(base.x + side * h * 0.08f, base.y - h * 0.16f + side * legSwing)
            drawLine(color, hip, knee, strokeWidth = h * 0.07f, cap = StrokeCap.Round)
            drawLine(color, knee, foot, strokeWidth = h * 0.06f, cap = StrokeCap.Round)
        }
        // Back and shoulders, low and aero.
        val body = Path().apply {
            moveTo(base.x - h * 0.1f, hip.y)
            lineTo(base.x - h * 0.2f, base.y - h * 0.86f)
            quadraticBezierTo(base.x, base.y - h * 0.95f, base.x + h * 0.2f, base.y - h * 0.86f)
            lineTo(base.x + h * 0.1f, hip.y)
            close()
        }
        drawPath(body, color)
        // Helmet.
        drawCircle(color, radius = h * 0.085f, center = Offset(base.x, base.y - h * 0.98f))
    }
}

private fun DrawScope.drawRider(accent: Color, grade: Float, pedal: Float, boost: Int) {
    // Stands just above the power meter, so the meter never covers the wheel.
    val base = Offset(size.width * 0.5f, size.height * 0.8f)
    val h = size.height * 0.27f
    if (boost > 0) {
        // An afterburner glow behind the wheel.
        drawCircle(
            Brush.radialGradient(listOf(TrialPalette.Boost.copy(alpha = 0.35f + 0.1f * boost), Color.Transparent), center = base, radius = h * (0.7f + 0.15f * boost)),
            radius = h * (0.7f + 0.15f * boost),
            center = base,
        )
    }
    drawBikeRider(base, h, accent, accent, pedal, lean = sin(pedal * 0.5f) * 2.5f - grade * 0.2f)
}

/**
 * The rival in the left lane. [aheadSec] > 0 puts it that many seconds up the tunnel; behind the
 * rider it shows beside them while close, then only in the mirror.
 */
private fun DrawScope.drawRival(name: String, aheadSec: Float, grade: Float, coach: CoachState, pedal: Float) {
    val labelPaint = android.graphics.Paint().apply {
        color = TrialPalette.Ghost.toArgb()
        textSize = 18.dp.toPx()
        isAntiAlias = true
        isFakeBoldText = true
    }
    val ghostColor = TrialPalette.Ghost.copy(alpha = 0.75f)
    if (aheadSec > -2.5f) {
        // Seconds ahead map onto the tunnel: 45 s ahead is nearly at the far end.
        val depth = (max(aheadSec, -2.5f) / 45f).coerceIn(-0.04f, 0.9f)
        val (c, half) = ringRect(max(depth, 0f), grade)
        val laneX = c.x - half.width * 0.55f
        val baseY = c.y + half.height * 0.98f + if (depth < 0f) -depth * size.height * 2f else 0f
        val s = perspective(max(depth, 0f)) / perspective(0f)
        val h = size.height * 0.34f * s
        drawBikeRider(Offset(laneX, baseY), h, ghostColor, TrialPalette.Ghost, pedal + 1.3f, lean = -grade * 0.2f)
        val label = "$name ${coach.ghostPowerNow?.let { "$it W" } ?: ""}".trim()
        val tw = labelPaint.measureText(label)
        val ly = baseY - h * 1.12f
        drawRoundRect(Color.Black.copy(alpha = 0.5f), topLeft = Offset(laneX - tw / 2 - 10f, ly - labelPaint.textSize), size = Size(tw + 20f, labelPaint.textSize * 1.35f), cornerRadius = CornerRadius(10f))
        drawContext.canvas.nativeCanvas.drawText(label, laneX - tw / 2, ly, labelPaint)
    } else {
        // In the mirror: a pill at the top centre, with a small ghost and the gap.
        val text = "$name ${abs(aheadSec).toInt()} s BEHIND"
        val tw = labelPaint.measureText(text)
        val w = tw + 80f
        val left = size.width / 2 - w / 2
        val top = size.height * 0.4f
        drawRoundRect(Color.Black.copy(alpha = 0.55f), topLeft = Offset(left, top), size = Size(w, 44.dp.toPx()), cornerRadius = CornerRadius(22.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Fill)
        drawRoundRect(TrialPalette.Ghost.copy(alpha = 0.6f), topLeft = Offset(left, top), size = Size(w, 44.dp.toPx()), cornerRadius = CornerRadius(22.dp.toPx()), style = Stroke(2f))
        drawBikeRider(Offset(left + 34f, top + 40.dp.toPx()), 36.dp.toPx(), ghostColor, TrialPalette.Ghost, pedal, 0f)
        drawContext.canvas.nativeCanvas.drawText(text, left + 64f, top + 29.dp.toPx(), labelPaint)
    }
}

