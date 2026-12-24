package app.lumio

import androidx.compose.runtime.Composable
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import app.lensly.app.VaultGate
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.leaveHidden
import app.lensly.ui.navigation.openHidden
import app.lumio.ui.kit.lumioComposable
import app.lumio.ui.settings.ChangePasswordSettingsPage
import app.lumio.ui.settings.PasswordFormCopy

/**
 * The App Password change in Settings → Security. The page is Lumio's own Clear Air page. The change re-wraps the key of Lumio's own vault,
 * and Lensly's vault is not changed. The change runs only while the vault is open, as on every Lumio screen.
 */
internal fun NavGraphBuilder.changePasswordRoutes(navController: NavHostController, gate: VaultGate, selection: NetworkSelection) {
    lumioComposable(LumioRoute.CHANGE_PASSWORD) {
        LumioBackdrop(selection) { LumioChangePasswordRoute(navController, gate) }
    }
}

/** The Duress Password set in Settings → Security, on the Change Password page with its own words. It asks for the App Password first, as every change does. */
internal fun NavGraphBuilder.duressPasswordRoutes(navController: NavHostController, gate: VaultGate, selection: NetworkSelection) {
    lumioComposable(LumioRoute.DURESS_PASSWORD) {
        LumioBackdrop(selection) { LumioDuressPasswordRoute(navController, gate) }
    }
}

/**
 * The set of the Duress Password. A locked vault shows the gate, a vault that cannot be changed shows the neutral screen, and a set that erased
 * the vault leaves as every erase does.
 */
@Composable
private fun LumioDuressPasswordRoute(navController: NavHostController, gate: VaultGate) {
    if (!rememberGateSession(navController, gate)) return
    ChangePasswordSettingsPage(
        offline = rememberSettingsOffline(),
        onSubmit = { current, password, repeat -> setLumioDuressPassword(gate, current, password, repeat) },
        onChanged = { navController.popBackStack() },
        onLocked = { leaveHidden(navController, gate) },
        onUnavailable = { navController.openHidden(GateRoutes.UNAVAILABLE) },
        onErased = { leaveHidden(navController, gate) },
        onBack = { navController.popBackStack() },
        onLock = { leaveHidden(navController, gate) },
        triesLeft = { gate.triesBeforeErase() },
        waitRemainingMs = { gate.waitRemainingMs() },
        copy = PasswordFormCopy.Duress,
    )
}

/** The change of Lumio's App Password. A locked vault shows the gate, and a vault that cannot be changed shows the neutral screen. */
@Composable
private fun LumioChangePasswordRoute(navController: NavHostController, gate: VaultGate) {
    if (!rememberGateSession(navController, gate)) return
    ChangePasswordSettingsPage(
        offline = rememberSettingsOffline(),
        onSubmit = { current, password, repeat -> changeLumioPassword(gate, current, password, repeat) },
        onChanged = { navController.popBackStack() },
        onLocked = { leaveHidden(navController, gate) },
        onUnavailable = { navController.openHidden(GateRoutes.UNAVAILABLE) },
        onErased = { leaveHidden(navController, gate) },
        onBack = { navController.popBackStack() },
        onLock = { leaveHidden(navController, gate) },
        triesLeft = { gate.triesBeforeErase() },
        waitRemainingMs = { gate.waitRemainingMs() },
    )
}
