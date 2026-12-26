package dev.digitalducktape.openride.bryan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import dev.digitalducktape.openride.AppContainer
import dev.digitalducktape.openride.bryan.ghost.GhostPickerRoute
import dev.digitalducktape.openride.bryan.ghost.GhostPickerViewModel
import dev.digitalducktape.openride.bryan.ghost.GhostRideScreen
import dev.digitalducktape.openride.bryan.ghost.GhostRideViewModel
import dev.digitalducktape.openride.bryan.trial.TimeTrialOptions
import dev.digitalducktape.openride.bryan.trial.TimeTrialRideScreen
import dev.digitalducktape.openride.bryan.trial.TimeTrialRideViewModel
import dev.digitalducktape.openride.bryan.trial.TimeTrialSetupRoute
import dev.digitalducktape.openride.bryan.sync.LifeSync
import dev.digitalducktape.openride.bryan.trial.TimeTrialSetupViewModel
import dev.digitalducktape.openride.bryan.trial.TimeTrialStore
import dev.digitalducktape.openride.ui.navigation.Destinations
import dev.digitalducktape.openride.ui.ride.LiveRideFeed
import dev.digitalducktape.openride.viewModelFactory

/**
 * Bryan's mods: everything added on top of upstream OpenRide lives in this `bryan` package, so
 * pulling upstream changes rarely conflicts. Upstream files are touched in only three places:
 *
 * 1. `ui/main/TopLevelDestination.kt`: the `Bryan` entry, between History and Settings.
 * 2. `ui/main/MainScaffold.kt`: `composable(BryanNav.Tab) { BryanTab(...) }` in the tab host.
 * 3. `ui/navigation/OpenRideNavHost.kt`: one `bryanGraph(navController, appContainer)` call,
 *    and one `BryanBackground(appContainer)` call before the `NavHost`.
 *
 * (Plus the tab list in `TopLevelDestinationTest`.) A new mod is a sub-package here, a tile in
 * [BryanTab] and, if it has full-screen pages, routes in [bryanGraph].
 */
object BryanNav {
    /** The Bryan tab's route in the tab host. */
    const val Tab = "bryan"

    /** Ghost ride: pick a past ride to race. */
    const val GhostPicker = "bryan_ghost_picker"

    private const val GhostRideBase = "bryan_ghost_ride"
    const val GhostRideIdArg = "ghostRideId"

    /** Ghost ride: the ride itself, against the past ride named by [GhostRideIdArg]. */
    const val GhostRide = "$GhostRideBase/{$GhostRideIdArg}"
    fun ghostRide(ghostRideId: Long) = "$GhostRideBase/$ghostRideId"

    /** Time trial: pick a length, warm-up and target; holds the leaderboards. */
    const val TrialSetup = "bryan_trial_setup"

    private const val TrialRideBase = "bryan_trial_ride"
    const val TrialDurationArg = "durationMin"
    const val TrialWarmupArg = "warmupMin"

    /** The target output in joules; 0 for no target. */
    const val TrialTargetArg = "targetJoules"

    /** Ride or Die: the trial dies if the rider stays too far behind. */
    const val TrialRideOrDieArg = "rideOrDie"

    /** Time trial: the ride itself. */
    const val TrialRide = "$TrialRideBase/{$TrialDurationArg}/{$TrialWarmupArg}/{$TrialTargetArg}/{$TrialRideOrDieArg}"
    fun trialRide(durationMin: Int, warmupMin: Int, targetJoules: Long, rideOrDie: Boolean = false) =
        "$TrialRideBase/$durationMin/$warmupMin/$targetJoules/$rideOrDie"
}

/** Work that runs for as long as the app does, whatever screen is showing: the sync to Life. */
@Composable
fun BryanBackground(appContainer: AppContainer) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { LifeSync.start(context, appContainer) }
}

/** The Bryan tab's content, for the tab host in `MainScaffold`. */
@Composable
fun BryanTabRoute(outerNavController: NavHostController, appContainer: AppContainer) {
    val context = LocalContext.current
    val store = remember { TimeTrialStore.get(context) }
    LaunchedEffect(store) { store.load() }
    val results by store.results.collectAsState()
    val profileId by appContainer.activeProfileHolder.activeProfileId.collectAsState()
    val stats = remember(results, profileId) { BryanStats.from(results, profileId ?: 0L, System.currentTimeMillis()) }
    BryanTab(
        onOpenGhost = { outerNavController.navigate(BryanNav.GhostPicker) },
        onOpenTimeTrial = { outerNavController.navigate(BryanNav.TrialSetup) },
        stats = stats,
    )
}

/** The full-screen pages of Bryan's mods, for the outer `NavHost`. */
fun NavGraphBuilder.bryanGraph(navController: NavHostController, appContainer: AppContainer) {
    composable(BryanNav.TrialSetup) {
        val context = LocalContext.current
        val viewModel: TimeTrialSetupViewModel = viewModel(
            factory = viewModelFactory {
                TimeTrialSetupViewModel(
                    appContainer.activeProfileHolder,
                    TimeTrialStore.get(context),
                    appContainer.rideSessionManager,
                    routeLoaded = { appContainer.routeHolder.activeRoute.value != null },
                )
            },
        )
        TimeTrialSetupRoute(
            viewModel = viewModel,
            onStartTrial = { durationMin, warmupMin, targetJoules, rideOrDie ->
                // The setup screen leaves the stack: Back from the ride returns to the tabs.
                navController.navigate(BryanNav.trialRide(durationMin, warmupMin, targetJoules, rideOrDie)) {
                    popUpTo(BryanNav.TrialSetup) { inclusive = true }
                }
            },
            onBack = { navController.popBackStack() },
        )
    }

    composable(
        route = BryanNav.TrialRide,
        arguments = listOf(
            navArgument(BryanNav.TrialDurationArg) { type = NavType.IntType },
            navArgument(BryanNav.TrialWarmupArg) { type = NavType.IntType },
            navArgument(BryanNav.TrialTargetArg) { type = NavType.LongType },
            navArgument(BryanNav.TrialRideOrDieArg) { type = NavType.BoolType },
        ),
    ) { backStackEntry ->
        val context = LocalContext.current
        // Only the setup screen builds this route, but a bad value must not reach the ride's maths.
        val durationMin = backStackEntry.arguments?.getInt(BryanNav.TrialDurationArg)
            ?.takeIf { it in TimeTrialOptions.DurationsMin } ?: TimeTrialOptions.DEFAULT_DURATION_MIN
        val warmupMin = backStackEntry.arguments?.getInt(BryanNav.TrialWarmupArg)
            ?.takeIf { it in TimeTrialOptions.WarmupsMin } ?: TimeTrialOptions.DEFAULT_WARMUP_MIN
        val targetJoules = (backStackEntry.arguments?.getLong(BryanNav.TrialTargetArg) ?: 0L).coerceIn(0L, 10_000_000L)
        val rideOrDie = backStackEntry.arguments?.getBoolean(BryanNav.TrialRideOrDieArg) ?: false
        val viewModel: TimeTrialRideViewModel = viewModel(
            factory = viewModelFactory {
                TimeTrialRideViewModel(
                    appContainer.rideSessionManager,
                    appContainer.bikeDataSource,
                    TimeTrialStore.get(context),
                    profileId = appContainer.activeProfileHolder.activeProfileId.value ?: 0L,
                    durationMin = durationMin,
                    warmupMin = warmupMin,
                    targetJoules = targetJoules,
                    feed = LiveRideFeed(
                        appContainer.rideSessionManager,
                        appContainer.bikeDataSource,
                        appContainer.profileRepository,
                        appContainer.activeProfileHolder,
                        appContainer.heartRateManager,
                        appContainer.routeHolder,
                        sensorsOffline = appContainer.sensorsOffline,
                        units = appContainer.unitsSettings.system,
                    ),
                    rideRepository = appContainer.rideRepository,
                    rideOrDie = rideOrDie,
                )
            },
        )
        TimeTrialRideScreen(
            viewModel = viewModel,
            durationMin = durationMin,
            onRideEnded = { rideId ->
                navController.navigate(Destinations.rideSummary(rideId)) {
                    popUpTo(Destinations.Main) { inclusive = false }
                    launchSingleTop = true
                }
            },
        )
    }

    composable(BryanNav.GhostPicker) {
        val viewModel: GhostPickerViewModel = viewModel(
            factory = viewModelFactory {
                GhostPickerViewModel(
                    appContainer.activeProfileHolder,
                    appContainer.rideRepository,
                    appContainer.rideSessionManager,
                    routeLoaded = { appContainer.routeHolder.activeRoute.value != null },
                )
            },
        )
        GhostPickerRoute(
            viewModel = viewModel,
            onStartGhostRide = { ghostRideId ->
                // The picker leaves the stack: Back from the ride returns to the tabs, as from a Quick Start.
                navController.navigate(BryanNav.ghostRide(ghostRideId)) {
                    popUpTo(BryanNav.GhostPicker) { inclusive = true }
                }
            },
            onBack = { navController.popBackStack() },
        )
    }

    composable(
        route = BryanNav.GhostRide,
        arguments = listOf(navArgument(BryanNav.GhostRideIdArg) { type = NavType.LongType }),
    ) { backStackEntry ->
        val ghostRideId = backStackEntry.arguments?.getLong(BryanNav.GhostRideIdArg) ?: 0L
        val viewModel: GhostRideViewModel = viewModel(
            key = "bryan_ghost_ride_$ghostRideId",
            factory = viewModelFactory {
                GhostRideViewModel(
                    appContainer.rideSessionManager,
                    appContainer.bikeDataSource,
                    appContainer.rideRepository,
                    ghostRideId,
                    LiveRideFeed(
                        appContainer.rideSessionManager,
                        appContainer.bikeDataSource,
                        appContainer.profileRepository,
                        appContainer.activeProfileHolder,
                        appContainer.heartRateManager,
                        appContainer.routeHolder,
                        sensorsOffline = appContainer.sensorsOffline,
                        units = appContainer.unitsSettings.system,
                    ),
                )
            },
        )
        GhostRideScreen(
            viewModel = viewModel,
            onRideEnded = { rideId ->
                navController.navigate(Destinations.rideSummary(rideId)) {
                    popUpTo(Destinations.Main) { inclusive = false }
                    launchSingleTop = true
                }
            },
        )
    }
}
