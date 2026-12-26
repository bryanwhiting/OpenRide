package dev.digitalducktape.openride.bryan.trial

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.digitalducktape.openride.bryan.BryanStats
import dev.digitalducktape.openride.bryan.BryanTab
import dev.digitalducktape.openride.core.ride.LiveAggregates
import dev.digitalducktape.openride.core.ride.RideSessionState
import dev.digitalducktape.openride.core.sensor.BikeMetrics
import dev.digitalducktape.openride.ui.ride.InRideUiState
import dev.digitalducktape.openride.ui.theme.OpenRideTheme
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Writes PNGs of the time trial and the Bryan tab for design review; runs only with -Popenride.snapshots=<dir>. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
class TrialSnapshots {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val durationSec = 20 * 60

    /** A 20-minute best around 230 W with two hard surges and resistance to match. */
    private val ghost = run {
        val power = List(durationSec) { t ->
            val surge = if (t in 420..480 || t in 900..960) 70 else 0
            230 + surge + ((t * 7) % 13) - 6
        }
        TrialResult(
            profileId = 1, durationMin = 20, warmupMin = 2, finishedEpochMs = 0,
            power = power,
            resistance = power.map { 30 + (it - 200) / 4 },
            cadence = power.map { 86 + (it - 230) / 10 },
        )
    }

    private fun state(doneSec: Int, flare: Boolean = false, target: TargetStanding? = null, myWatts: (Int) -> Int): TimeTrialRideUiState {
        val effort = List(doneSec) { myWatts(it) }
        val coach = TrialCoach.state(effort, durationSec, ghost, target, resistanceNow = 40, cadenceNow = 82)
        return TimeTrialRideUiState(
            durationMin = 20,
            ride = InRideUiState(
                elapsedSec = 120 + doneSec,
                sessionState = RideSessionState.Active,
                metrics = BikeMetrics(cadenceRpm = 82, resistancePercent = 40, powerWatts = effort.last(), speedMph = 19.4),
                aggregates = LiveAggregates(avgCadence = 84, maxCadence = 101, avgPower = coach.avgWatts, maxPower = 330, avgResistance = 41),
                distanceMiles = 3.1,
                ftp = 250,
            ),
            phase = TrialPhase.Effort(doneSec = doneSec, remainingSec = durationSec - doneSec),
            best = ghost,
            bestGhost = ghost.toGhost(),
            effortPower = effort,
            projection = TimeTrialMath.projection(effort, durationSec),
            target = target,
            coach = coach,
            flare = if (flare) TrialFlare("PASSED THE GHOST!", "You're in front. Now stay there.", CueTone.BOOST, doneSec) else null,
            effortResistance = effort.map { 30 + (it - 200) / 4 },
            effortCadence = effort.map { 84 },
        )
    }

    /** A Ride or Die trial [doneSec] in; once it has died, the screen as the view model leaves it. */
    private fun rideOrDie(doneSec: Int, myWatts: (Int) -> Int): TimeTrialRideUiState {
        val pace = RideOrDie.paceJoules(ghost, 0, durationSec)
        val status = RideOrDie.judge(List(doneSec) { myWatts(it) }, pace)
        val died = status.diedAtSec
        if (died == null) {
            val base = state(doneSec, myWatts = myWatts)
            val cue = if (status.inDanger) RideOrDie.cue(status) else base.coach.cue
            return base.copy(rideOrDieMode = true, rideOrDie = status, coach = base.coach.copy(cue = cue))
        }
        val base = state(died, myWatts = myWatts)
        return base.copy(
            phase = TrialPhase.Done,
            rideOrDieMode = true,
            rideOrDie = status,
            coach = CoachState.Idle.copy(
                cue = CoachCue("TRIAL DEAD", "Fell behind and stayed there. Spin it out.", CueTone.PUSH),
                avgWatts = base.effortPower.sum() / base.effortPower.size,
                paceWatts = ghost.avgWatts,
            ),
        )
    }

    @Test fun snapshots() {
        val dir = System.getProperty("openride.snapshots")
        assumeTrue("set -Popenride.snapshots=<dir> to write snapshots", dir != null)
        compose.mainClock.autoAdvance = false

        val behind = state(440) { t -> 222 + ((t * 5) % 11) }
        val ahead = state(700) { t -> 250 + ((t * 5) % 11) }
        val shots = listOf(
            Triple("trial-dashboard-behind", behind, 0),
            Triple("trial-dashboard-ahead", ahead, 0),
            Triple("trial-tunnel-behind", behind, 1),
            Triple("trial-tunnel-ahead", ahead, 1),
            Triple("trial-flare", state(700, flare = true) { t -> 250 + ((t * 5) % 11) }, 0),
            Triple("rod-danger", rideOrDie(330) { t -> if (t < 250) 225 else 120 }, 0),
            Triple("rod-danger-tunnel", rideOrDie(330) { t -> if (t < 250) 225 else 120 }, 1),
            Triple("rod-dead", rideOrDie(600) { t -> if (t < 250) 225 else 120 }, 0),
            Triple("rod-safe", rideOrDie(440) { t -> 222 + ((t * 5) % 11) }, 0),
        )
        var current by mutableStateOf(shots.first())
        var showTab by mutableStateOf(false)
        var showSetup by mutableStateOf(false)
        compose.setContent {
            OpenRideTheme {
                Box(Modifier.size(1280.dp, 672.dp).testTag("shot")) {
                    if (showSetup) {
                        TimeTrialSetupScreen(
                            uiState = TimeTrialSetupUiState(
                                board = TrialBoardMapper.rows(listOf(ghost)),
                                availableTargets = TargetChoice.entries.toSet(),
                                targetChoice = TargetChoice.CUSTOM,
                                rideOrDie = true,
                                rideOrDieAvailable = true,
                            ),
                            onPickDuration = {}, onPickWarmup = {}, onPickTarget = {}, onNudgeCustom = {}, onStart = {}, onBack = {},
                        )
                    } else if (showTab) {
                        val results = List(9) { i ->
                            ghost.copy(durationMin = listOf(20, 10, 30)[i % 3], finishedEpochMs = i * 86_400_000L, power = ghost.power.map { it - 30 + i * 6 })
                        }
                        BryanTab(onOpenGhost = {}, onOpenTimeTrial = {}, stats = BryanStats.from(results, 1, 9 * 86_400_000L))
                    } else {
                        androidx.compose.runtime.key(current.first) {
                            TimeTrialRideContent(
                                uiState = current.second,
                                onTogglePause = {},
                                onSkipWarmup = {},
                                onEndRide = {},
                                initialPage = current.third,
                            )
                        }
                    }
                }
            }
        }
        for (shot in shots) {
            current = shot
            compose.mainClock.advanceTimeBy(1_500)
            save(File(dir, "${shot.first}.png"))
        }
        showTab = true
        compose.mainClock.advanceTimeBy(1_500)
        save(File(dir, "bryan-tab.png"))
        showSetup = true
        compose.mainClock.advanceTimeBy(1_500)
        save(File(dir, "trial-setup.png"))
    }

    private fun save(file: File) {
        file.parentFile?.mkdirs()
        val bounds = compose.onNodeWithTag("shot").fetchSemanticsNode().boundsInRoot
        val root = compose.activity.window.decorView
        val full = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(android.graphics.Canvas(full))
        val bmp = Bitmap.createBitmap(
            full, bounds.left.toInt(), bounds.top.toInt(),
            bounds.width.toInt().coerceAtMost(full.width - bounds.left.toInt()),
            bounds.height.toInt().coerceAtMost(full.height - bounds.top.toInt()),
        )
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
