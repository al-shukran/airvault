package app.lumio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import app.lensly.app.VaultGate
import app.lensly.app.entryGestureHolder
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.leaveHidden
import app.lensly.ui.navigation.openHidden
import app.lensly.ui.settings.EntryGestureChangeScreen
import app.lensly.ui.settings.EntryGestureScreen
import app.lumio.ui.gate.lumioEraseWarning
import app.lumio.ui.kit.lumioComposable

/**
 * The Hidden Entry Gesture in Lumio's Settings: the choice of a gesture, and the change to the one chosen. Both screens are Lensly's,
 * shared through :shared, so the two apps offer the same gestures and check the App Password the same way.
 */
internal fun NavGraphBuilder.entryGestureRoutes(navController: NavHostController, gate: VaultGate, selection: NetworkSelection) {
    lumioComposable(LumioRoute.ENTRY_GESTURE) {
        LumioBackdrop(selection) { EntryGestureChoiceRoute(navController, gate) }
    }
    lumioComposable(
        route = LumioRoute.ENTRY_GESTURE_CHANGE,
        arguments = listOf(navArgument(LumioRoute.GESTURE_ARG) { type = NavType.IntType }),
    ) { entry ->
        LumioBackdrop(selection) { EntryGestureChangeRoute(navController, gate, entry.gesture()) }
    }
}

/** The gesture the route names. A missing one reads as the default. */
private fun NavBackStackEntry.gesture(): EntryGesture =
    EntryGesture.fromStoredId(arguments?.getInt(LumioRoute.GESTURE_ARG) ?: EntryGesture.DEFAULT.storedId)

/** The four gestures. Choosing the current one does nothing, and choosing another opens its change. */
@Composable
private fun EntryGestureChoiceRoute(navController: NavHostController, gate: VaultGate) {
    if (!rememberGateSession(navController, gate)) return
    EntryGestureScreen(
        current = LocalContext.current.entryGestureHolder().current,
        onChoose = { gesture -> navController.navigate(LumioRoute.entryGestureChange(gesture)) },
        onBack = { navController.popBackStack() },
    )
}

/**
 * The change to [target]: the App Password, then the practice of [target]. Only a practice that works saves it, and the saved gesture
 * then shows in the choice. An unavailable vault shows the neutral screen.
 */
@Composable
private fun EntryGestureChangeRoute(navController: NavHostController, gate: VaultGate, target: EntryGesture) {
    if (!rememberGateSession(navController, gate)) return
    EntryGestureChangeScreen(
        gate = gate,
        gestures = LocalContext.current.entryGestureHolder(),
        target = target,
        onSaved = { navController.popBackStack(LumioRoute.ENTRY_GESTURE, inclusive = false) },
        onUnavailable = { navController.openHidden(GateRoutes.UNAVAILABLE) },
        onErased = { leaveHidden(navController, gate) },
        onBack = { navController.popBackStack() },
        eraseWarning = ::lumioEraseWarning,
    )
}

/** True while the vault is open. While it is locked, the gate takes over, as on every Lumio screen. Shared by the Lumio routes that need the vault open. */
@Composable
internal fun rememberGateSession(navController: NavHostController, gate: VaultGate): Boolean {
    val open = gate.openSession() != null
    LaunchedEffect(open) {
        if (!open) navController.openHidden(GateRoutes.GATE)
    }
    return open
}
