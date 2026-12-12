package dev.digitalducktape.openride.bryan

import androidx.compose.runtime.Composable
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
import dev.digitalducktape.openride.ui.navigation.Destinations
import dev.digitalducktape.openride.ui.ride.LiveRideFeed
import dev.digitalducktape.openride.viewModelFactory

/**
 * Bryan's mods: everything added on top of upstream OpenRide lives in this `bryan` package, so
 * pulling upstream changes rarely conflicts. Upstream files are touched in only three places:
 *
 * 1. `ui/main/TopLevelDestination.kt`: the `Bryan` entry, between History and Settings.
 * 2. `ui/main/MainScaffold.kt`: `composable(BryanNav.Tab) { BryanTab(...) }` in the tab host.
 * 3. `ui/navigation/OpenRideNavHost.kt`: one `bryanGraph(navController, appContainer)` call.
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
}

/** The Bryan tab's content, for the tab host in `MainScaffold`. */
@Composable
fun BryanTabRoute(outerNavController: NavHostController) {
    BryanTab(onOpenGhost = { outerNavController.navigate(BryanNav.GhostPicker) })
}

/** The full-screen pages of Bryan's mods, for the outer `NavHost`. */
fun NavGraphBuilder.bryanGraph(navController: NavHostController, appContainer: AppContainer) {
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
