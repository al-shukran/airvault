package app.lensly.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import app.lensly.app.VaultGate
import app.lensly.app.entryGestureHolder
import app.lensly.ui.components.LocalVaultLock
import app.lensly.ui.flow.DeleteWalletPorts
import app.lensly.ui.flow.RemoveDuressPorts
import app.lensly.ui.flow.ShredFlow
import app.lensly.ui.flow.ShredOutcome
import app.lensly.ui.flow.ShredStep
import app.lensly.ui.flow.WipeVaultPorts
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.wallet.ShredCopy
import app.lensly.ui.wallet.ShredScreen
import kotlinx.coroutines.launch

/**
 * Delete Wallet, in the hidden graph, from the wallet detail. The owner enters the App Password again, reads the warning, and
 * confirms. The wallet's Per-Wallet Key goes first, so the wallet cannot be read afterwards, and the wallet list comes back.
 */
@Composable
internal fun DeleteWalletRoute(navController: NavHostController, gate: VaultGate, walletId: String) {
    rememberOpenSession(navController, gate) ?: return
    val view = LocalView.current
    ShredRoute(
        navController = navController,
        gate = gate,
        newFlow = { ShredFlow(DeleteWalletPorts(gate, walletId)) },
        copy = DELETE_WALLET_COPY,
        onErased = { outcome ->
            // A pending key is still a deleted wallet, so Home shows the same way out, with a note about the key.
            if (outcome == ShredOutcome.ERASED_KEY_PENDING) {
                navController.getBackStackEntry(LenslyRoute.HIDDEN).savedStateHandle[HiddenRoute.NOTICE] = KEY_CLEANUP_NOTICE
            } else {
                // Home shows no notice after a plain delete, so the result is spoken (#4118).
                view.announceForAccessibility(WALLET_DELETED_ANNOUNCEMENT)
            }
            navController.popBackStack(HiddenRoute.HOME, inclusive = false)
        },
    )
}

/**
 * Wipe, from Settings. The owner enters the App Password again, reads the warning, and confirms. The vault locks, every file
 * and key is removed, and the gate then sets up a new App Password, as on a fresh install. This screen does not read the
 * session, because the wipe closes it on purpose.
 */
@Composable
internal fun WipeRoute(navController: NavHostController, gate: VaultGate) {
    // The wipe resets the Hidden Entry Gesture.
    val gestures = LocalContext.current.entryGestureHolder()
    ShredRoute(
        navController = navController,
        gate = gate,
        newFlow = { ShredFlow(WipeVaultPorts(gate, gestures)) },
        copy = WIPE_COPY,
        onErased = { navController.openHidden(HiddenRoute.GATE) },
    )
}

/**
 * Remove the Duress Password, from Settings. The owner enters the App Password again, reads the warning, and confirms. The
 * Duress Password stops opening anything, and the wallets it opened are erased. The real vault's wallets stay.
 */
@Composable
internal fun RemoveDuressRoute(navController: NavHostController, gate: VaultGate) {
    ShredRoute(
        navController = navController,
        gate = gate,
        newFlow = { ShredFlow(RemoveDuressPorts(gate)) },
        copy = REMOVE_DURESS_COPY,
        onErased = { navController.popBackStack() },
    )
}

/**
 * The shared screen of a destructive action. It collects the App Password as Show Secret does, through [PasswordBuffer]. Each
 * outcome of the erase leaves the screen: erased runs [onErased], a lock returns to the camera, and a vault that cannot be
 * changed shows the neutral screen. [newFlow] makes its [ShredFlow] once per visit: the flow and its running check or erase are
 * held by [ShredWork] in the screen's back stack entry, so a rotation recreates the screen with the same step and still routes the outcome
 * when it ends (#3596).
 */
@Composable
internal fun ShredRoute(
    navController: NavHostController,
    gate: VaultGate,
    newFlow: () -> ShredFlow,
    copy: ShredCopy,
    onErased: (ShredOutcome) -> Unit,
) {
    val work = viewModel { ShredWork(newFlow()) }
    val flow = work.flow
    val password = remember { PasswordBuffer() }
    val step by flow.state.collectAsState()
    var length by remember { mutableIntStateOf(0) }
    val awaitingPassword = (step as? ShredStep.Password)?.busy == false
    // Back and the lock icon do not leave while the password check or the erase runs, or before its outcome is routed: the
    // outcome is read only here, so leaving would drop it (#3574). The step is read at the press, since a recomposition comes later.
    val running = {
        when (val now = flow.state.value) {
            is ShredStep.Password -> now.busy
            is ShredStep.Confirm -> now.busy
            is ShredStep.Ended -> true
        }
    }
    val back: () -> Unit = { if (!running()) navController.popBackStack() }
    BackHandler(onBack = back)
    val vaultLock = LocalVaultLock.current
    val lock: (() -> Unit)? = remember(vaultLock, flow) { vaultLock?.let { leave -> { if (!running()) leave() } } }

    var triesLeft by remember { mutableStateOf<Int?>(null) }
    // The tries left are read each time the App Password is asked, so the warning counts the wrong tries just made (#3701).
    LaunchedEffect(awaitingPassword) { if (awaitingPassword) triesLeft = gate.triesBeforeErase() }

    DisposableEffect(flow) {
        onDispose { password.clear() }
    }
    LaunchedEffect(step) {
        when (val outcome = (step as? ShredStep.Ended)?.outcome) {
            ShredOutcome.ERASED, ShredOutcome.ERASED_KEY_PENDING -> onErased(outcome)
            ShredOutcome.LOCKED, ShredOutcome.VAULT_ERASED -> leaveHidden(navController, gate)
            ShredOutcome.UNAVAILABLE -> navController.openHidden(HiddenRoute.UNAVAILABLE)
            null -> Unit
        }
    }

    CompositionLocalProvider(LocalVaultLock provides lock) {
        ShredScreen(
            step = step,
            copy = copy,
            passwordLength = length,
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
            onConfirm = work::confirm,
            onBack = back,
            warning = triesLeft?.let(::eraseWarning),
            waitMs = rememberDelayLeft((step as? ShredStep.Password)?.delayed == true) { gate.waitRemainingMs() },
        )
    }
}

/**
 * Holds the [ShredFlow] of one visit to a shred screen and runs its work on the view model scope, which is cancelled only when the screen
 * is left. A configuration change (rotation) recreates the screen around the same flow, so its outcome is still routed (#3596).
 */
internal class ShredWork(val flow: ShredFlow) : ViewModel() {
    /** [password] is zeroed by the flow. */
    fun submitPassword(password: CharArray) {
        viewModelScope.launch { flow.submitPassword(password) }
    }

    fun confirm() {
        viewModelScope.launch { flow.confirm() }
    }
}

/** Spoken when a wallet is deleted and Home shows no notice. */
private const val WALLET_DELETED_ANNOUNCEMENT = "Wallet deleted"

/** What Home says after a wallet was deleted but its Keystore key was not. Short, and not an error. */
private const val KEY_CLEANUP_NOTICE = "Wallet deleted. Key cleanup at next unlock."

private val DELETE_WALLET_COPY = ShredCopy(
    title = "Delete Wallet",
    prompt = "Enter your Application Password to delete this wallet.",
    warningTitle = "Cannot Be Recovered",
    warning = "This wallet and its accounts are erased from this device. It cannot be recovered without its backup: " +
        "the recovery phrase and passphrase, or the single key. Check that the backup is safe before you delete.",
    action = "Delete Wallet",
)

private val WIPE_COPY = ShredCopy(
    title = "Wipe",
    prompt = "Enter your Application Password to wipe the vault.",
    warningTitle = "Erases Everything",
    warning = "Every wallet, every account and the Application Password are erased from this device. Only the backups of " +
        "your wallets can bring them back. The application then asks for a new Application Password.",
    action = "Wipe",
)

internal val REMOVE_DURESS_COPY = ShredCopy(
    title = "Duress Password",
    prompt = "Enter your Application Password to remove the Duress Password.",
    warningTitle = "Cannot Be Recovered",
    warning = "The Duress Password stops opening anything, and the wallets it opened are erased from this device. " +
        "Your wallets stay.",
    action = "Remove",
)
