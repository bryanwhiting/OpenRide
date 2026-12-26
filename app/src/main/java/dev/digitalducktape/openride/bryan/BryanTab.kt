package dev.digitalducktape.openride.bryan

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.digitalducktape.openride.bryan.trial.TimeTrialMath
import dev.digitalducktape.openride.bryan.trial.TrialResult
import dev.digitalducktape.openride.ui.designsystem.OrColors
import dev.digitalducktape.openride.ui.designsystem.OrSpacing
import dev.digitalducktape.openride.ui.designsystem.OrType
import dev.digitalducktape.openride.ui.designsystem.component.OrPrimaryButton
import dev.digitalducktape.openride.ui.designsystem.component.OrSecondaryButton
import kotlin.math.max

/** What the Bryan tab's hero shows: the rider's time-trial record at a glance. */
data class BryanStats(
    val trials: Int = 0,
    /** The best attempt at each length tried, longest first. */
    val bests: List<TrialResult> = emptyList(),
    /** Average watts of the latest attempts, oldest first, for the sparkline. */
    val recentWatts: List<Int> = emptyList(),
    val last: TrialResult? = null,
    val thisMonth: Int = 0,
) {
    companion object {
        fun from(results: List<TrialResult>, profileId: Long, nowMs: Long): BryanStats {
            val mine = results.filter { it.profileId == profileId }.sortedBy { it.finishedEpochMs }
            val bests = mine.map { it.durationMin }.distinct().sortedDescending()
                .mapNotNull { TimeTrialMath.board(mine, profileId, it).firstOrNull() }
            return BryanStats(
                trials = mine.size,
                bests = bests,
                recentWatts = mine.takeLast(12).map { it.avgWatts },
                last = mine.lastOrNull(),
                thisMonth = mine.count { it.finishedEpochMs >= nowMs - TimeTrialMath.MONTH_MS },
            )
        }
    }
}

private val Neon = Color(0xFF3DF5A0)
private val Hot = Color(0xFFFF5A36)
private val Ghostly = Color(0xFFB9C7FF)
private val Deep = Color(0xFF07090C)
private val Shout = OrType.ScreenTitle.copy(fontSize = 44.sp, lineHeight = 46.sp, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black)
private val Numeral = OrType.StatValue.copy(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black)
private val Eyebrow = OrType.Eyebrow.copy(letterSpacing = 2.4.sp)

/**
 * The Bryan tab: a performance lab. The hero on the left is the rider's record (attempts, the
 * best watts at each length, and where their recent trials are trending); the two mods sit on the
 * right as big launch tiles.
 */
@Composable
fun BryanTab(
    onOpenGhost: () -> Unit,
    onOpenTimeTrial: () -> Unit,
    modifier: Modifier = Modifier,
    stats: BryanStats = BryanStats(),
) {
    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(start = OrSpacing.ScreenGutter, end = OrSpacing.ScreenGutter, top = OrSpacing.sm, bottom = OrSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(OrSpacing.lg),
    ) {
        HeroPanel(stats, Modifier.weight(1.45f).fillMaxHeight())
        LaunchTile(
            eyebrow = "⏱  TIME TRIAL",
            title = "BEAT YOUR BEST",
            body = "5 to 45 minutes against your best at that length.",
            color = OrColors.Accent,
            primary = true,
            features = listOf("⚡" to "A live coach in your ear", "🔥" to "Boosts and flare-ups", "🌀" to "Tunnel race vs your ghost", "⚙️" to "Your ghost's resistance, live"),
            button = "Start a trial",
            onClick = onOpenTimeTrial,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        LaunchTile(
            eyebrow = "👻  GHOST RIDE",
            title = "RACE YOURSELF",
            body = "Pick any past ride and chase it second by second.",
            color = Ghostly,
            primary = false,
            features = listOf("👻" to "Any past ride becomes a rival", "📈" to "Trend line: where you'll finish", "⏱" to "Gap in kJ and in seconds"),
            button = "Pick a ghost",
            onClick = onOpenGhost,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

@Composable
private fun HeroPanel(stats: BryanStats, modifier: Modifier = Modifier) {
    val accent = OrColors.Accent
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xFF141A12), Deep, Color(0xFF0B1220))))
            .border(1.dp, accent.copy(alpha = 0.35f), shape),
    ) {
        // Speed lines across the back of the panel.
        val drift = rememberInfiniteTransition(label = "hero")
        val shift by drift.animateFloat(0f, 1f, infiniteRepeatable(tween(6000), RepeatMode.Restart), label = "shift")
        Canvas(Modifier.fillMaxSize()) {
            for (i in 0 until 9) {
                val y = size.height * (0.12f + i * 0.1f)
                val len = size.width * (0.25f + (i * 37 % 5) * 0.08f)
                val x = ((shift + i * 0.23f) % 1f) * (size.width + len) - len
                drawLine(
                    Brush.horizontalGradient(listOf(Color.Transparent, accent.copy(alpha = 0.18f)), startX = x, endX = x + len),
                    Offset(x, y),
                    Offset(x + len, y - len * 0.18f),
                    strokeWidth = 3f,
                    cap = StrokeCap.Round,
                )
            }
        }
        Column(Modifier.fillMaxSize().padding(OrSpacing.lg)) {
            Text(text = "BRYAN  ·  PERFORMANCE LAB", style = Eyebrow, color = accent)
            Text(text = "GO FASTER\nTHAN LAST TIME.", style = Shout, color = OrColors.OnBackground, modifier = Modifier.padding(top = OrSpacing.sm))
            Row(Modifier.padding(top = OrSpacing.lg), horizontalArrangement = Arrangement.spacedBy(OrSpacing.xl)) {
                HeroStat("TRIALS", "${stats.trials}", OrColors.OnBackground)
                HeroStat("LAST 30 DAYS", "${stats.thisMonth}", OrColors.OnBackground)
                stats.last?.let { HeroStat("LAST", "${it.avgWatts} W", accent, "${it.durationMin} min") }
            }
            if (stats.recentWatts.size >= 2) {
                Row(Modifier.padding(top = OrSpacing.lg), verticalAlignment = Alignment.Bottom) {
                    Text(text = "RECENT TRIALS · AVG WATTS", style = Eyebrow, color = OrColors.OnSurfaceMuted, modifier = Modifier.weight(1f))
                    val delta = stats.recentWatts.last() - stats.recentWatts.first()
                    Text(
                        text = "%+d W".format(delta),
                        style = OrType.Subtitle.copy(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black),
                        color = if (delta >= 0) Neon else Hot,
                    )
                }
                Sparkline(stats.recentWatts, accent, Modifier.weight(1f).fillMaxWidth().padding(vertical = OrSpacing.sm))
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (stats.bests.isNotEmpty()) {
                Text(text = "PERSONAL BESTS", style = Eyebrow, color = OrColors.OnSurfaceMuted)
                Row(Modifier.padding(top = OrSpacing.xs), horizontalArrangement = Arrangement.spacedBy(OrSpacing.sm)) {
                    stats.bests.take(4).forEach { BestChip(it) }
                }
            } else {
                Text(text = "No trials yet. Your first one sets the mark.", style = OrType.Body, color = OrColors.OnSurfaceMuted)
            }
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, color: Color, sub: String? = null) {
    Column {
        Text(text = label, style = Eyebrow, color = OrColors.OnSurfaceMuted)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(text = value, style = Numeral, color = color)
            if (sub != null) Text(text = "  $sub", style = OrType.Caption, color = OrColors.OnSurfaceMuted, modifier = Modifier.padding(bottom = 6.dp))
        }
    }
}

@Composable
private fun BestChip(best: TrialResult) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(text = "${best.durationMin} MIN", style = Eyebrow, color = OrColors.OnSurfaceMuted)
        Text(text = "${best.avgWatts} W", style = OrType.Subtitle.copy(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black), color = Neon)
        Text(text = "%.0f kJ".format(best.outputKj), style = OrType.Caption, color = OrColors.OnSurfaceMuted)
    }
}

/** The recent trials' average watts, with the latest point lit and the trend coloured. */
@Composable
private fun Sparkline(values: List<Int>, accent: Color, modifier: Modifier = Modifier) {
    val rising = values.last() >= values.first()
    val color = if (rising) Neon else Hot
    Canvas(modifier) {
        val lo = (values.minOrNull() ?: 0) * 0.95f
        val hi = max((values.maxOrNull() ?: 1).toFloat(), lo + 1f)
        fun x(i: Int) = size.width * i / (values.size - 1).toFloat()
        fun y(v: Int) = size.height - (v - lo) / (hi - lo) * size.height
        val line = Path().apply {
            moveTo(x(0), y(values[0]))
            for (i in 1 until values.size) lineTo(x(i), y(values[i]))
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(x(values.lastIndex), size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent)))
        drawPath(line, color, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(accent, 6.dp.toPx(), Offset(x(values.lastIndex), y(values.last())))
    }
}

/** A mod's launch tile: neon edge, a shout, what it does, and the button. */
@Composable
private fun LaunchTile(
    eyebrow: String,
    title: String,
    body: String,
    color: Color,
    primary: Boolean,
    features: List<Pair<String, String>>,
    button: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(color.copy(alpha = 0.2f), OrColors.Surface, OrColors.Surface)))
            .border(1.5.dp, color.copy(alpha = 0.6f), shape)
            .clickable(onClick = onClick)
            .padding(OrSpacing.lg),
    ) {
        Text(text = eyebrow, style = Eyebrow, color = color)
        Text(
            text = title,
            style = OrType.Title.copy(fontSize = 32.sp, lineHeight = 36.sp, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black),
            color = OrColors.OnBackground,
            modifier = Modifier.padding(top = OrSpacing.sm),
        )
        Text(text = body, style = OrType.Body, color = OrColors.OnSurfaceMuted, modifier = Modifier.padding(top = OrSpacing.sm))
        Spacer(Modifier.weight(1f))
        Column(verticalArrangement = Arrangement.spacedBy(OrSpacing.sm), modifier = Modifier.padding(bottom = OrSpacing.lg)) {
            features.forEach { (icon, text) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(color.copy(alpha = 0.08f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(text = icon, style = OrType.Body)
                    Text(text = text, style = OrType.Caption, color = OrColors.OnBackground, modifier = Modifier.padding(start = 10.dp), maxLines = 1)
                }
            }
        }
        if (primary) {
            OrPrimaryButton(text = button, onClick = onClick, modifier = Modifier.fillMaxWidth())
        } else {
            OrSecondaryButton(text = button, onClick = onClick, modifier = Modifier.fillMaxWidth())
        }
    }
}
