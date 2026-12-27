package app.lumio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import app.lensly.app.GateBiometric
import app.lensly.app.VaultGate
import app.lensly.core.vault.VaultSession
import app.lensly.ui.flow.BiometricEnableAppPorts
import app.lensly.ui.flow.BiometricEnableFlow
import app.lensly.ui.flow.BiometricEnableOutcome
import app.lensly.ui.flow.BiometricEnableStep
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.leaveHidden
import app.lensly.ui.navigation.openHidden
import app.lensly.ui.navigation.rememberDelayLeft
import app.lensly.ui.wallet.PasswordStep
import app.lumio.ui.gate.lumioEraseWarning
import app.lumio.ui.kit.lumioComposable
import kotlinx.coroutines.launch

/**
 * Device Protection: the App Password step that turning the Biometric Unlock switch of Settings → Security on asks for first. Turning it off needs no
 * password: it deletes the sealed Vault Key and the biometric key. In a Duress Password session the switch reads off and neither change is made, as
 * turning it on there seals nothing.
 */
internal fun NavGraphBuilder.deviceProtectionRoutes(navController: NavHostController, gate: VaultGate, selection: NetworkSelection) {
    lumioComposable(LumioRoute.DEVICE_PROTECTION_ENABLE) {
        LumioBackdrop(selection) { DeviceProtectionEnableRoute(navController = navController, gate = gate) }
    }
}

/** The App Password step of turning Biometric Unlock on. Either outcome returns to the page, which reads the switch again. */
@Composable
private fun DeviceProtectionEnableRoute(navController: NavHostController, gate: VaultGate) {
    if (!rememberGateSession(navController, gate)) return
    DeviceProtectionEnableScreen(
        gate = gate,
        biometric = (LocalContext.current.applicationContext as LumioApp).biometricUnlock,
        onDone = { navController.popBackStack() },
        onUnavailable = { navController.openHidden(GateRoutes.UNAVAILABLE) },
        onErased = { leaveHidden(navController, gate) },
        onBack = { navController.popBackStack() },
    )
}

/**
 * The App Password, checked through the shared flow. A right password runs the biometric prompt, which Lumio draws nothing over. A wrong one
 * shows nothing, as at the gate, except the tries left once the next wrong try can erase the vault.
 */
@Composable
private fun DeviceProtectionEnableScreen(
    gate: VaultGate,
    biometric: GateBiometric,
    onDone: () -> Unit,
    onUnavailable: () -> Unit,
    onErased: () -> Unit,
    onBack: () -> Unit,
) {
    val work = viewModel { DeviceProtectionWork(BiometricEnableFlow(DeviceProtectionPorts(BiometricEnableAppPorts(gate, biometric), gate))) }
    val flow = work.flow
    val password = remember { PasswordBuffer() }
    val step by flow.state.collectAsState()
    var length by remember { mutableIntStateOf(0) }
    val awaitingPassword = (step as? BiometricEnableStep.Password)?.busy == false
    var triesLeft by remember { mutableStateOf<Int?>(null) }
    // The tries left are read each time the App Password is asked, so the warning counts the wrong tries just made (#3657).
    LaunchedEffect(awaitingPassword) { if (awaitingPassword) triesLeft = gate.triesBeforeErase() }

    DisposableEffect(flow) {
        onDispose { password.clear() }
    }
    LaunchedEffect(step) {
        when ((step as? BiometricEnableStep.Ended)?.outcome) {
            BiometricEnableOutcome.ON, BiometricEnableOutcome.OFF -> onDone()
            BiometricEnableOutcome.UNAVAILABLE -> onUnavailable()
            BiometricEnableOutcome.ERASED -> onErased()
            null -> Unit
        }
    }

    val current = step
    if (current is BiometricEnableStep.Password) {
        PasswordStep(
            busy = current.busy,
            refused = current.refused,
            cancelled = current.cancelled,
            waitMs = rememberDelayLeft(current.delayed) { gate.waitRemainingMs() },
            length = length,
            onKey = { c ->
                if (awaitingPassword && password.append(c)) length = password.length
            },
            onBackspace = {
                if (awaitingPassword) {
                    password.backspace()
                    length = password.length
                }
            },
            onSubmit = submit@{
                if (!awaitingPassword || password.isEmpty()) return@submit
                val entered = password.toCharArray()
                password.clear()
                length = 0
                work.submitPassword(entered)
            },
            onBack = onBack,
            modifier = Modifier,
            title = "Device Protection",
            prompt = "Enter your Application Password to turn on Biometric Unlock.",
            stepCount = 2,
            warning = triesLeft?.let(::lumioEraseWarning),
        )
    }
}

/**
 * Holds the [BiometricEnableFlow] of one visit to the step and runs its work on the view model scope. A configuration change (rotation)
 * recreates the screen around the same flow, so the shown wait, the cancelled notice and a running check are kept (#4358).
 */
private class DeviceProtectionWork(val flow: BiometricEnableFlow) : ViewModel() {
    fun submitPassword(password: CharArray) {
        viewModelScope.launch { flow.submitPassword(password) }
    }
}
