package dev.digitalducktape.openride.bryan.trial

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import dev.digitalducktape.openride.bryan.BryanPrefs
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.digitalducktape.openride.bryan.ghost.CumulativeChart
import dev.digitalducktape.openride.bryan.ghost.GhostChart
import dev.digitalducktape.openride.bryan.ghost.GhostChartLabels
import dev.digitalducktape.openride.bryan.ghost.GhostLine
import dev.digitalducktape.openride.bryan.ghost.LegendDot
import dev.digitalducktape.openride.bryan.ghost.Notice
import kotlin.math.roundToInt
import dev.digitalducktape.openride.ui.common.TimeFormat
import dev.digitalducktape.openride.ui.designsystem.OrColors
import dev.digitalducktape.openride.ui.designsystem.OrSpacing
import dev.digitalducktape.openride.ui.designsystem.OrType
import dev.digitalducktape.openride.ui.designsystem.component.OrAccentButton
import dev.digitalducktape.openride.ui.designsystem.component.OrConfirmDialog
import dev.digitalducktape.openride.ui.designsystem.component.OrSecondaryButton
import dev.digitalducktape.openride.ui.ride.RideMetricsDock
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
    val prefs = BryanPrefs.get(LocalContext.current)
    val coachOn by prefs.coachOn.collectAsState()
    ShowSummaryWhenFinished(uiState.ride.sessionState, onRideEnded)

    TimeTrialRideContent(
        uiState = uiState,
        onTogglePause = { if (uiState.ride.isPaused) viewModel.resume() else viewModel.pause() },
        onSkipWarmup = viewModel::skipWarmup,
        onEndRide = { showEndConfirmation = true },
        modifier = modifier,
        coachOn = coachOn,
        onToggleCoach = { prefs.setCoachOn(!coachOn) },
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

/** The screen without its view model. Swipe between the dashboard (page 0) and the tunnel (page 1). */
@Composable
fun TimeTrialRideContent(
    uiState: TimeTrialRideUiState,
    onTogglePause: () -> Unit,
    onSkipWarmup: () -> Unit,
    onEndRide: () -> Unit,
    modifier: Modifier = Modifier,
    initialPage: Int = 0,
    /** The coach's cues, flares and glow; boosts and Ride or Die show either way. */
    coachOn: Boolean = true,
    onToggleCoach: () -> Unit = {},
) {
    val ride = uiState.ride
    val phase = uiState.phase
    val coach = uiState.coach
    val pager = rememberPagerState(initialPage = initialPage) { 2 }
    val durationSec = uiState.durationMin * 60
    val effortSec = when (phase) {
        is TrialPhase.Effort -> phase.doneSec
        TrialPhase.Done -> uiState.rideOrDie?.diedAtSec ?: durationSec
        is TrialPhase.Warmup -> -1
    }
    val clock = TrialLabels.clock(phase, ride.elapsedSec)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(TrialPalette.Deep, OrColors.Background))),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (!ride.sensorsAvailable) {
                Notice("Sensors not detected. Check the bike's connection")
            }
            if (ride.autoPaused) {
                Notice("Auto-paused. Pedal to resume")
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = OrSpacing.ScreenGutter, end = OrSpacing.ScreenGutter, top = OrSpacing.md, bottom = OrSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = clock,
                        style = OrType.MetricTimerCompact.copy(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black),
                        // The last ten seconds of the warm-up count in, in the rider's colour.
                        color = when {
                            phase is TrialPhase.Warmup && phase.remainingSec <= 10 -> OrColors.Accent
                            phase is TrialPhase.Effort && phase.remainingSec <= 60 -> TrialPalette.Final
                            else -> OrColors.OnBackground
                        },
                    )
                    Text(text = TrialLabels.clockCaption(phase, uiState.durationMin).uppercase(), style = RaceEyebrow, color = OrColors.OnSurfaceMuted)
                }
                Column(modifier = Modifier.weight(1f).padding(horizontal = OrSpacing.lg)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PageDots(current = pager.currentPage, labels = listOf("DASHBOARD", "TUNNEL"))
                        if (uiState.rideOrDieMode) {
                            RideOrDieBadge(uiState.rideOrDie, phase, Modifier.padding(start = OrSpacing.md))
                        }
                        if (uiState.boosts.claimed > 0) {
                            BoostBadge(uiState.boosts.claimed, Modifier.padding(start = OrSpacing.md))
                        }
                        Spacer(Modifier.weight(1f))
                        Text(text = "SWIPE  ⟷", style = RaceEyebrow, color = OrColors.OnSurfaceMuted.copy(alpha = 0.7f))
                    }
                    RaceProgress(
                        progress = if (phase is TrialPhase.Effort) coach.progress else if (phase == TrialPhase.Done) 1f else 0f,
                        gapSec = if (phase is TrialPhase.Effort) coach.gapSec else null,
                        durationSec = durationSec,
                        modifier = Modifier.fillMaxWidth().padding(top = OrSpacing.sm),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(OrSpacing.md), verticalAlignment = Alignment.CenterVertically) {
                    // No pausing the clock mid-effort; a trial is one continuous effort.
                    if (phase !is TrialPhase.Effort) {
                        OrSecondaryButton(text = if (ride.isPaused) "Resume" else "Pause", onClick = onTogglePause)
                    }
                    OrSecondaryButton(text = if (coachOn) "Coach on" else "Coach off", onClick = onToggleCoach)
                    OrAccentButton(text = "End ride", onClick = onEndRide)
                    TrialClock(phase, uiState.durationMin)
                }
            }

            HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = OrSpacing.ScreenGutter),
                pageSpacing = OrSpacing.ScreenGutter,
            ) { page ->
                val pageModifier = Modifier.fillMaxSize().padding(top = OrSpacing.xs, bottom = OrSpacing.md)
                when (page) {
                    0 -> TrialDashboard(uiState, onSkipWarmup, coachOn, pageModifier)
                    else -> TunnelRace(
                        coach = coach,
                        phase = phase,
                        clock = clock,
                        modifier = pageModifier,
                        coachOn = coachOn,
                        boost = uiState.boosts.active.takeIf { phase is TrialPhase.Effort },
                    )
                }
            }

            // The tunnel is immersive: it has its own power meter, so the bar steps aside for it.
            if (pager.currentPage == 0) RideMetricsDock(uiState = ride)
        }

        if (phase is TrialPhase.Effort && coachOn) EdgeGlow(coach.cue.tone)
        FlareOverlay(flare = uiState.flare?.takeIf { coachOn || it.boost }, effortSec = effortSec)
        val rod = uiState.rideOrDie
        if (phase is TrialPhase.Effort && rod != null && rod.inDanger) {
            // Low on the screen, clear of the coach and the tunnel's own shout.
            // Over the chart on the dashboard; over the tunnel's own shout (it says the same) there.
            val spot = if (pager.currentPage == 0) Modifier.align(Alignment.Center) else Modifier.align(Alignment.TopCenter).padding(top = 112.dp)
            RideOrDieCountdown(rod, spot)
        }
    }
}

/**
 * The dashboard page: the coach and the duel numbers on the left; on the right the power chart
 * (with the rider's average against the pace) beside three small diagnostics charts.
 */
@Composable
private fun TrialDashboard(uiState: TimeTrialRideUiState, onSkipWarmup: () -> Unit, coachOn: Boolean, modifier: Modifier = Modifier) {
    val phase = uiState.phase
    val coach = uiState.coach
    val durationSec = uiState.durationMin * 60
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(OrSpacing.md)) {
        Column(
            modifier = Modifier.weight(2.1f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (phase) {
                is TrialPhase.Warmup -> {
                    CoachCard(coach.cue, modifier = Modifier.fillMaxWidth()) {
                        OrSecondaryButton(text = "Start now", onClick = onSkipWarmup, modifier = Modifier.padding(top = OrSpacing.sm))
                    }
                    WarmupBrief(uiState, Modifier.weight(1f).fillMaxWidth())
                }
                is TrialPhase.Effort -> {
                    // A boost on offer takes the coach's place, and shows with the coach off too.
                    val boost = uiState.boosts.active
                    when {
                        boost != null -> BoostCard(boost, uiState.boosts.claimed, Modifier.fillMaxWidth())
                        coachOn -> CoachCard(coach.cue, modifier = Modifier.fillMaxWidth())
                    }
                    DuelGrid(uiState, Modifier.weight(1f).fillMaxWidth())
                }
                TrialPhase.Done -> if (uiState.rideOrDie?.dead == true) {
                    DeadPanel(uiState, Modifier.weight(1f).fillMaxWidth())
                } else {
                    DonePanel(uiState, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }

        Row(modifier = Modifier.weight(4f).fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RacePanel(modifier = Modifier.weight(3f).fillMaxHeight()) {
                Column(Modifier.fillMaxSize()) {
                    PowerHeadline(uiState)
                    GhostChart(
                        ghost = uiState.bestGhost,
                        myPower = uiState.effortPower,
                        minSpanSec = durationSec,
                        targetWatts = coach.paceWatts,
                        paceLabel = if (uiState.target != null) "Target" else "Best avg",
                        avgWatts = coach.avgWatts.takeIf { uiState.effortPower.isNotEmpty() },
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(top = OrSpacing.lg),
                    )
                }
            }
            Column(modifier = Modifier.weight(2f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val myKj = uiState.effortPower.sumOf { it.toLong() } / 1000.0
                MiniChart(
                    label = "OUTPUT",
                    value = GhostChartLabels.cumulative(myKj, uiState.target?.targetKj ?: uiState.best?.outputKj),
                    valueColor = OrColors.OnBackground,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) { m ->
                    CumulativeChart(
                        ghost = uiState.bestGhost,
                        myPower = uiState.effortPower,
                        minSpanSec = durationSec,
                        targetKj = uiState.target?.targetKj,
                        targetSpanSec = durationSec,
                        showValueAxis = false,
                        modifier = m,
                    )
                }
                val gaps = remember(uiState.effortPower, uiState.best, uiState.target?.targetWatts) {
                    gapSeries(uiState.effortPower, uiState.best, uiState.target?.targetWatts)
                }
                MiniChart(
                    label = if (uiState.target != null) "VS TARGET" else "VS BEST",
                    value = coach.gapKj?.let { "%+.1f kJ".format(it) } ?: "—",
                    valueColor = if (coach.gapKj == null) OrColors.OnSurfaceMuted else if (coach.ahead) TrialPalette.Boost else TrialPalette.Push,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) { m -> GapChart(gaps, durationSec, m) }
                MiniChart(
                    label = "RESISTANCE",
                    value = "${uiState.ride.metrics.resistancePercent}" + (coach.ghostResistanceNow?.let { " / $it" } ?: ""),
                    valueColor = OrColors.Accent,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) { m ->
                    ResistanceChart(
                        mine = uiState.effortResistance,
                        ghost = uiState.best?.takeIf { it.hasDetail }?.resistance.orEmpty(),
                        spanSec = durationSec,
                        modifier = m,
                    )
                }
            }
        }
    }
}

/** Over the power chart: the rider's average against the pace it must beat, and the legend. */
@Composable
private fun PowerHeadline(uiState: TimeTrialRideUiState) {
    val coach = uiState.coach
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(OrSpacing.md)) {
        Column {
            Text(text = "AVG POWER", style = RaceEyebrow, color = OrColors.OnSurfaceMuted)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = if (uiState.effortPower.isEmpty()) "—" else "${coach.avgWatts} W",
                    style = RaceNumeral,
                    color = if (uiState.effortPower.isEmpty()) OrColors.OnSurfaceMuted else if (coach.avgOnPace) TrialPalette.Boost else TrialPalette.Push,
                )
                coach.paceWatts?.let {
                    Text(
                        text = "  vs $it W ${if (uiState.target != null) "target" else "best"}",
                        style = OrType.Body,
                        color = OrColors.OnSurfaceMuted,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(OrSpacing.md)) {
                LegendDot(OrColors.Accent, "You")
                if (uiState.bestGhost != null) LegendDot(GhostLine, "Best")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(OrSpacing.md)) {
                LegendDot(OrColors.Info, if (uiState.target != null) "Target" else "Best avg")
                LegendDot(if (coach.avgOnPace) TrialPalette.Boost else TrialPalette.Push, "Your avg")
            }
        }
    }
}

/** The four numbers that decide the race, each against its rival. */
@Composable
private fun DuelGrid(uiState: TimeTrialRideUiState, modifier: Modifier = Modifier) {
    val coach = uiState.coach
    val metrics = uiState.ride.metrics
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val need = coach.neededWatts
            if (need != null) {
                DuelTile(
                    label = "NEED",
                    value = "$need W",
                    versus = "now ${coach.powerNow} W",
                    color = if (coach.powerNow >= need) TrialPalette.Boost else TrialPalette.Push,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            } else {
                DuelTile(
                    label = "TRENDING",
                    value = "%.0f kJ".format(uiState.projection.projectedKj),
                    versus = "at ${uiState.projection.trendWatts} W",
                    color = OrColors.Accent,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
            DuelTile(
                label = coach.rivalName?.let { if (coach.ahead) "AHEAD" else "BEHIND" } ?: "OUTPUT",
                value = coach.gapSec?.let { signedSeconds(it) } ?: "%.1f kJ".format(uiState.projection.liveKj),
                versus = coach.gapKj?.let { "%+.1f kJ vs ${coach.rivalName?.lowercase()}".format(it) },
                color = if (coach.gapSec == null) OrColors.OnBackground else if (coach.ahead) TrialPalette.Boost else TrialPalette.Push,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DuelTile(
                label = "RESISTANCE",
                value = "${metrics.resistancePercent}",
                versus = coach.ghostResistanceNow?.let { "ghost $it here" } ?: "avg ${uiState.ride.aggregates.avgResistance}",
                color = coach.ghostResistanceNow?.let { if (metrics.resistancePercent >= it) TrialPalette.Boost else TrialPalette.Push } ?: OrColors.OnBackground,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            DuelTile(
                label = "CADENCE",
                value = "${metrics.cadenceRpm}",
                versus = coach.ghostCadenceNow?.let { "ghost $it rpm" } ?: "avg ${uiState.ride.aggregates.avgCadence} rpm",
                color = coach.ghostCadenceNow?.let { if (metrics.cadenceRpm >= it - TrialCoach.CADENCE_SLACK) TrialPalette.Boost else TrialPalette.Push } ?: OrColors.OnBackground,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
}

/** During the warm-up: what the rider is about to race, including how the best was ridden. */
@Composable
private fun WarmupBrief(uiState: TimeTrialRideUiState, modifier: Modifier = Modifier) {
    val best = uiState.best
    RacePanel(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text = "TODAY'S RIVAL", style = RaceEyebrow, color = OrColors.OnSurfaceMuted)
            Text(text = TrialLabels.toBeat(best, uiState.target), style = OrType.Subtitle, color = OrColors.OnBackground)
            if (best != null && best.hasDetail) {
                Text(
                    text = "Your best rode at resistance ${best.resistance.average().roundToInt()} and ${best.cadence.average().roundToInt()} rpm on average.",
                    style = OrType.Body,
                    color = TrialPalette.Ghost,
                )
            }
            Text(
                text = "Swipe left for the tunnel: race your ghost lane by lane.",
                style = OrType.Caption,
                color = OrColors.OnSurfaceMuted,
            )
        }
    }
}

@Composable
private fun DonePanel(uiState: TimeTrialRideUiState, modifier: Modifier = Modifier) {
    val outcome = uiState.outcome
    RacePanel(modifier = modifier, glow = if (outcome?.newBest == true) TrialPalette.Boost else null) {
        if (outcome == null) {
            Text("Saving your result…", style = OrType.Subtitle, color = OrColors.OnSurfaceMuted)
            return@RacePanel
        }
        Column {
            Text(text = "${uiState.durationMin}-MINUTE RESULT", style = RaceEyebrow, color = OrColors.OnSurfaceMuted)
            Text(
                text = "%.1f kJ".format(outcome.result.outputKj),
                style = OrType.MetricPrimary.copy(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Black),
                color = if (outcome.newBest) TrialPalette.Boost else OrColors.OnBackground,
            )
            Text(text = TrialLabels.placing(outcome), style = RaceShout, color = if (outcome.newBest) TrialPalette.Boost else OrColors.OnBackground)
            Text(
                text = TrialLabels.resultDetail(outcome, uiState.target),
                style = OrType.Body,
                color = OrColors.OnSurfaceMuted,
                modifier = Modifier.padding(top = OrSpacing.sm),
            )
            if (outcome.result.boostsOffered > 0) {
                Text(
                    text = TrialLabels.boostsLine(outcome.result),
                    style = OrType.Body,
                    color = if (outcome.result.boostsClaimed > 0) TrialPalette.Boost else OrColors.OnSurfaceMuted,
                    modifier = Modifier.padding(top = OrSpacing.sm),
                )
            }
            if (!outcome.saved) {
                Text(
                    text = "Couldn't save this result to the leaderboard (storage error).",
                    style = OrType.Body,
                    color = TrialPalette.Push,
                    modifier = Modifier.padding(top = OrSpacing.sm),
                )
            }
        }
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

/** The screen's wording, kept apart from the composables so it can be unit-tested. */
object TrialLabels {
    /** The big clock: time left in the warm-up or the effort, then the ride's own elapsed time. */
    fun clock(phase: TrialPhase, rideElapsedSec: Int): String = when (phase) {
        is TrialPhase.Warmup -> TimeFormat.elapsed(phase.remainingSec)
        is TrialPhase.Effort -> TimeFormat.elapsed(phase.remainingSec)
        TrialPhase.Done -> TimeFormat.elapsed(rideElapsedSec)
    }

    /** The coach during the warm-up: what is coming, and a count-in for the last ten seconds. */
    fun warmupCue(phase: TrialPhase.Warmup, best: TrialResult?, target: TargetStanding?): CoachCue = when {
        phase.remainingSec <= 10 -> CoachCue("${phase.remainingSec}…", "Clock starts at zero. Go hard from the gun.", CueTone.FINAL)
        target != null -> CoachCue("WARM UP", "Target ${target.targetWatts} W for %.0f kJ. Spin easy until the clock runs out.".format(target.targetKj), CueTone.READY)
        best != null -> CoachCue("WARM UP", "Your ghost averaged ${best.avgWatts} W. Spin easy until the clock runs out.", CueTone.READY)
        else -> CoachCue("WARM UP", "First attempt at this length: you set the mark.", CueTone.READY)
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

    /** A finished attempt's boosts: "🥈 Silver medal · 4 of 5 boosts claimed". */
    fun boostsLine(result: TrialResult): String {
        val medal = Medal.forBoosts(result.boostsClaimed)?.let { "${it.icon} ${it.label} medal · " }.orEmpty()
        return "$medal${result.boostsClaimed} of ${result.boostsOffered} boosts claimed"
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
