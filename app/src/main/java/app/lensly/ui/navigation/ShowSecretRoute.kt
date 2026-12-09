package app.lensly.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavHostController
import app.lensly.app.VaultGate
import app.lensly.app.WalletStore
import app.lensly.core.vault.RealClock
import app.lensly.core.vault.VaultSession
import app.lensly.ui.flow.ClearReason
import app.lensly.ui.flow.RevealFlow
import app.lensly.ui.flow.RevealStep
import app.lensly.ui.flow.VaultRevealPorts
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.wallet.ShowSecretScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How often the countdown on the Show Secret screen is updated. */
private const val COUNTDOWN_TICK_MS = 1_000L

/**
 * Show Secret, in the hidden graph. The owner enters the App Password again through the gate's unlock, reads a warning,
 * and then sees the secret one page at a time. The secret is cleared when the countdown ends, when the owner leaves, when
 * the app leaves the foreground, and when this screen goes away. Lock still takes the owner to the camera.
 */
@Composable
internal fun ShowSecretRoute(navController: NavHostController, gate: VaultGate, walletId: String) {
    val session = rememberOpenSession(navController, gate) ?: return
    val scope = rememberCoroutineScope()
    val password = remember { PasswordBuffer() }
    val flow = remember(walletId) { RevealFlow(VaultRevealPorts(gate, walletId)) { RealClock.elapsedMillis() } }
    val step by flow.state.collectAsState()
    var length by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val awaitingPassword = (step as? RevealStep.Password)?.busy == false
    var triesLeft by remember { mutableStateOf<Int?>(null) }

    BackHandler { flow.leave(ClearReason.DONE) }
    DisposableEffect(lifecycleOwner, flow) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                password.clear()
                flow.leave(ClearReason.LOCKED)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            password.clear()
            flow.leave(ClearReason.LOCKED)
        }
    }
    LaunchedEffect(flow) {
        while (true) {
            delay(COUNTDOWN_TICK_MS)
            flow.tick()
        }
    }
    // The tries left are read each time the App Password is asked, so the warning counts the wrong tries just made.
    LaunchedEffect(awaitingPassword) { if (awaitingPassword) triesLeft = gate.triesBeforeErase() }
    // A lock has its own navigation, so LOCKED does nothing here.
    LaunchedEffect(step) {
        when ((step as? RevealStep.Cleared)?.reason) {
            ClearReason.TIMEOUT, ClearReason.DONE -> navController.popBackStack()
            ClearReason.VAULT_CLOSED -> navController.openHidden(HiddenRoute.GATE)
            ClearReason.UNAVAILABLE -> navController.openHidden(HiddenRoute.UNAVAILABLE)
            ClearReason.UNREADABLE -> navController.openHidden(HiddenRoute.UNREADABLE_WALLET)
            ClearReason.ERASED -> leaveHidden(navController, gate)
            ClearReason.LOCKED, null -> Unit
        }
    }

    ShowSecretScreen(
        step = step,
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
            scope.launch { flow.submitPassword(entered) }
        },
        onShow = { scope.launch { flow.show() } },
        onMove = { delta -> flow.move(delta) },
        onSelect = { part -> flow.select(part) },
        onDone = { flow.leave(ClearReason.DONE) },
        // The last page's Done. The wallet counts as backed up only when every part of the secret has been shown to its last
        // page in this session, so a passphrase-first pass or the words alone leave the flag as it was.
        onFinish = {
            val backedUp = flow.everyPartShown
            scope.launch {
                if (backedUp) markBackedUp(session, walletId)
                flow.leave(ClearReason.DONE)
            }
        },
        warning = triesLeft?.let(::eraseWarning),
    )
}

/**
 * Records that wallet [walletId]'s seed phrase is backed up. A write that fails leaves the flag as it was, so Home asks again. The vault
 * closing mid-write is such a failure, and the screen leaves all the same.
 */
private suspend fun markBackedUp(session: VaultSession, walletId: String) {
    try {
        withContext(Dispatchers.IO) { WalletStore(session).markSeedBackedUp(walletId) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The flag stays off, and Home asks for the backup again.
    }
}
