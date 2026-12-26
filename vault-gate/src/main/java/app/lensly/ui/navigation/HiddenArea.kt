package app.lensly.ui.navigation

import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.navigation
import app.lensly.app.GateBiometric
import app.lensly.app.VaultGate
import app.lensly.core.vault.BiometricOutcome
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.PasswordForm
import app.lensly.core.vault.PasswordPolicy
import app.lensly.core.vault.PolicyReason
import app.lensly.core.vault.PolicyResult
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.VAULT_DAMAGED
import app.lensly.core.vault.VaultDeviceLockedException
import app.lensly.core.vault.VaultAuthRequiredException
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultKeystoreUnavailableException
import app.lensly.core.vault.VaultKeystore
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.flow.PasswordCheckWork
import app.lensly.ui.flow.checkAppPassword
import app.lensly.ui.gate.CreatePasswordScreen
import app.lensly.ui.gate.CreatePasswordState
import app.lensly.ui.gate.BIOMETRIC_OFF_NOTICE
import app.lensly.ui.gate.CreateStep
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.gate.PolicyError
import app.lensly.ui.gate.DURESS_UNFINISHED_MESSAGE
import app.lensly.ui.gate.DURESS_UNFINISHED_TITLE
import app.lensly.ui.gate.UnavailableScreen
import app.lensly.ui.gate.UnlockScreen
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.wallet.PasswordStep
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/** The gate's routes inside the hidden area. Every app's Hidden Area starts with them. */
object GateRoutes {
    /** Decides between create and unlock, and shows the neutral screen when the vault cannot open. */
    const val GATE = "gate"
    const val CREATE_PASSWORD = "create-password"
    const val UNLOCK = "unlock"
    const val UNAVAILABLE = "unavailable"

    /** The Keystore refuses the vault's keys until the phone is unlocked with its PIN, pattern or password. */
    const val DEVICE_LOCKED = "device-locked"

    /** The Keystore threw a temporary fault, so nothing was checked or erased; the owner can try again. */
    const val KEYSTORE_UNAVAILABLE = "keystore-unavailable"

    /** Shown once the vault is open, before home, when a lock cut a Duress setup short (#3820). */
    const val DURESS_UNFINISHED = "duress-unfinished"

    /** Asks for the App Password again, over the screen that opened a system file picker, before the hidden area shows (see [askAppPasswordAgain]). */
    const val CONFIRM_PASSWORD = "confirm-password"

    /** Vault files without a whole vault. Nothing is created over them, so the owner clears the app's data. */
    const val DAMAGED = "damaged"

    /** The device has no screen lock, and the vault key needs one. Nothing is created until the owner sets one. */
    const val NO_SCREEN_LOCK = "no-screen-lock"
}

internal const val DEVICE_LOCKED_DETAIL = "Lock the phone, unlock it with its PIN, pattern or password, then try again."
internal const val KEYSTORE_UNAVAILABLE_DETAIL = "The phone's key service did not answer. Try again."

private const val NO_SCREEN_LOCK_DETAIL =
    "Set a screen lock first. The vault is tied to it, so the vault cannot be created without one."

/**
 * The gate's pages, unlock, unavailable and the App Password asked again, as one look. [CoverGateLook] draws the camera cover's screens, which Lensly keeps. An app
 * that wants another look passes its own to [hiddenArea]. The routes, the counts and the state stay the same, and a look only words and
 * draws them.
 */
interface GateLook {
    @Composable fun Unlock(state: UnlockUi)

    @Composable fun Unavailable(detail: String?, onClose: () -> Unit)

    @Composable fun DuressUnfinished(onClose: () -> Unit)

    /** The App Password asked again while the vault is open. [ConfirmPasswordStep] draws it in the look's theme and words. */
    @Composable fun ConfirmPassword(state: UnlockUi)
}

/**
 * What the unlock page shows. [refused] is true from a refused try until the next one starts, so a look can react to each refusal.
 * [declined] is true from a try whose device check the owner did not pass, which stays counted, until the next one starts. [triesLeft]
 * is set when the warning is due (see [app.lensly.core.vault.FailureDelay.WARN_TRIES_LEFT]). [waitMs] is the Failure Delay still to run, counted
 * down, or null when none runs.
 */
class UnlockUi(
    val length: Int,
    val busy: Boolean,
    val refused: Boolean,
    val triesLeft: Int?,
    val biometricOff: Boolean,
    val waitMs: Long?,
    val onClose: () -> Unit,
    val onKey: (Char) -> Unit,
    val onBackspace: () -> Unit,
    val onSubmit: () -> Unit,
    val declined: Boolean = false,
)

/** The camera cover's gate: the pages Lensly shows, which are today's unlock and unavailable screens. */
object CoverGateLook : GateLook {
    @Composable
    override fun Unlock(state: UnlockUi) {
        UnlockScreen(
            length = state.length,
            busy = state.busy,
            warning = if (state.biometricOff) BIOMETRIC_OFF_NOTICE else state.triesLeft?.let(::eraseWarning),
            refused = state.refused,
            declined = state.declined,
            onKey = state.onKey,
            onBackspace = state.onBackspace,
            onSubmit = state.onSubmit,
        )
    }

    @Composable
    override fun Unavailable(detail: String?, onClose: () -> Unit) {
        UnavailableScreen(onClose = onClose, detail = detail)
    }

    @Composable
    override fun DuressUnfinished(onClose: () -> Unit) {
        UnavailableScreen(onClose = onClose, title = DURESS_UNFINISHED_TITLE, message = DURESS_UNFINISHED_MESSAGE)
    }

    @Composable
    override fun ConfirmPassword(state: UnlockUi) {
        LenslyClearTheme { ConfirmPasswordStep(state, ::eraseWarning) }
    }
}

/** The App Password step that the settings changes use, for the App Password asked again. [warningOf] words the tries left before the erase. */
@Composable
fun ConfirmPasswordStep(state: UnlockUi, warningOf: (Int) -> String) {
    HiddenBackdrop {
        PasswordStep(
            busy = state.busy,
            length = state.length,
            onKey = state.onKey,
            onBackspace = state.onBackspace,
            onSubmit = state.onSubmit,
            onBack = state.onClose,
            modifier = Modifier,
            title = "Application Password",
            prompt = "Enter your Application Password to continue.",
            stepCount = 1,
            warning = state.triesLeft?.let(warningOf),
            refused = state.refused,
            cancelled = state.declined,
            waitMs = state.waitMs,
        )
    }
}

/**
 * The hidden area: a nested graph that opens on the gate. The gate sends the owner to [home], or to the screen that fits the
 * vault's state. [warmUp] runs when the owner submits the App Password, so an app can load what [home] shows while the key is derived.
 * [newVault] is where the gate sends an owner with no vault yet. It is the App Password screen unless the app shows screens first, as
 * Lumio's first run does, and then that app's own App Password screen creates the vault with [createVault]. [biometric] is the app's
 * biometric unlock, which the unlock screen opens only when Done is pressed with nothing typed. [gateLook] draws the gate's pages, and
 * [appName] is the app's name in the copy of a build that refuses to create a vault. [content] adds the app's own screens to the graph.
 */
fun NavGraphBuilder.hiddenArea(
    navController: NavHostController,
    gate: VaultGate,
    home: String,
    appName: String,
    warmUp: (Context) -> Unit = {},
    newVault: String = GateRoutes.CREATE_PASSWORD,
    biometric: GateBiometric? = null,
    gateLook: GateLook = CoverGateLook,
    content: NavGraphBuilder.() -> Unit,
) {
    navigation(startDestination = GateRoutes.GATE, route = LenslyRoute.HIDDEN) {
        composable(GateRoutes.GATE) { HiddenBackdrop { GateRoute(navController, gate, home, newVault) } }
        composable(GateRoutes.CREATE_PASSWORD) { HiddenBackdrop { CreatePasswordRoute(navController, gate, home) } }
        composable(GateRoutes.UNLOCK) { HiddenBackdrop { UnlockRoute(navController, gate, home, warmUp, biometric, gateLook) } }
        // It shows at once: a slide would draw the screen beneath it meanwhile.
        composable(GateRoutes.CONFIRM_PASSWORD, enterTransition = { EnterTransition.None }) {
            HiddenBackdrop { ConfirmPasswordRoute(navController, gate, gateLook) }
        }
        notice(GateRoutes.UNAVAILABLE, navController, gate) {
            gateLook.Unavailable(detail = gate.vault.refusal(appName), onClose = { leaveHidden(navController, gate) })
        }
        notice(GateRoutes.DEVICE_LOCKED, navController, gate) {
            gateLook.Unavailable(detail = DEVICE_LOCKED_DETAIL, onClose = { leaveHidden(navController, gate) })
        }
        notice(GateRoutes.KEYSTORE_UNAVAILABLE, navController, gate) {
            gateLook.Unavailable(detail = KEYSTORE_UNAVAILABLE_DETAIL, onClose = { leaveHidden(navController, gate) })
        }
        notice(GateRoutes.DAMAGED, navController, gate) {
            gateLook.Unavailable(detail = VAULT_DAMAGED, onClose = { leaveHidden(navController, gate) })
        }
        notice(GateRoutes.NO_SCREEN_LOCK, navController, gate) {
            gateLook.Unavailable(detail = NO_SCREEN_LOCK_DETAIL, onClose = { leaveHidden(navController, gate) })
        }
        notice(GateRoutes.DURESS_UNFINISHED, navController, gate) {
            gateLook.DuressUnfinished(
                onClose = {
                    gate.dismissDuressUnfinished()
                    navController.openHidden(home)
                },
            )
        }
        content()
    }
}

/** A gate page that only states something. A vault can be open behind it, so system Back locks, as leaving any other way does. */
private fun NavGraphBuilder.notice(route: String, navController: NavHostController, gate: VaultGate, page: @Composable () -> Unit) {
    composable(route) {
        BackHandler { leaveHidden(navController, gate) }
        HiddenBackdrop { page() }
    }
}

/** Where an open vault goes: [home], after the notice of a Duress setup that a lock cut short. */
private fun afterOpen(gate: VaultGate, home: String): String = if (gate.duressUnfinished) GateRoutes.DURESS_UNFINISHED else home

/**
 * Paints an opaque black backdrop behind a hidden screen. The camera stays composed underneath the hidden graph,
 * so without this its viewfinder or permission prompt would show through.
 */
@Composable
fun HiddenBackdrop(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        content()
    }
}

/**
 * Locks the vault and returns to the camera. Popping the hidden graph also drops whatever the app keeps for the visit, so no
 * secret outlives it.
 */
fun leaveHidden(navController: NavHostController, gate: VaultGate) {
    gate.lock()
    navController.navigate(LenslyRoute.CAMERA) {
        popUpTo(LenslyRoute.CAMERA) { inclusive = false }
        launchSingleTop = true
    }
}

/**
 * Keeps the vault open, but puts [GateRoutes.CONFIRM_PASSWORD] over the current screen, which leaves the composition and keeps its place and its
 * saved state. A right App Password goes back to it, and everything else locks. The need for the password is kept with the open session
 * ([VaultGate.confirmDue]), so a recreated activity, or a new one, meets it too. With no open session it leaves the hidden area.
 */
internal fun askAppPasswordAgain(navController: NavHostController, gate: VaultGate) {
    if (!gate.requireConfirm()) return leaveHidden(navController, gate)
    navController.navigate(GateRoutes.CONFIRM_PASSWORD) { launchSingleTop = true }
}

/**
 * Moves within the hidden graph. The gate and password screens behind the new screen are removed.
 *
 * From the camera cover this does nothing: a lock has already left the hidden area, and the screen it left, still composed while it
 * animates out, must not bring the gate back (#3813). Only the Hidden Entry Gesture enters the hidden area from the cover.
 */
fun NavHostController.openHidden(route: String) {
    if (currentBackStackEntry?.destination?.route == LenslyRoute.CAMERA) return
    navigate(route) {
        popUpTo(LenslyRoute.HIDDEN) { inclusive = false }
    }
}

/**
 * The outcome of creating or unlocking the vault from a screen. [Declined] is an unlock whose device check the owner did not pass: the try
 * stays counted. [Cancelled] counts nothing: a creation whose device check was not passed, or a vault locked while the unlock ran. After
 * either one nothing is opened, and the owner can try again.
 */
enum class GateOutcome { Opened, Rejected, Erased, Unavailable, Cancelled, Declined, DeviceLocked, KeystoreUnavailable }

/**
 * Leaves the App Password step after a [createVault] that opened nothing. A vault that was created stays, so the step is never shown again
 * for it: an unlock that was declined or cancelled goes on at the unlock page, which treats [outcome] as its own. Returns false when nothing
 * was created and the owner can type the password again, so the step stays.
 */
fun NavHostController.leaveCreate(gate: VaultGate, outcome: GateOutcome): Boolean {
    when (outcome) {
        GateOutcome.Declined, GateOutcome.Cancelled -> {
            if (!gate.vault.exists()) return false
            openHidden(GateRoutes.UNLOCK)
            // From the camera cover openHidden does nothing, and there is no unlock page to tell.
            currentBackStackEntry?.takeIf { it.destination.route == GateRoutes.UNLOCK }
                ?.let { ViewModelProvider.create(it)[GateWork::class].run { outcome } }
        }
        GateOutcome.DeviceLocked -> openHidden(GateRoutes.DEVICE_LOCKED)
        GateOutcome.KeystoreUnavailable -> openHidden(GateRoutes.KEYSTORE_UNAVAILABLE)
        else -> openHidden(GateRoutes.UNAVAILABLE)
    }
    return true
}

@Composable
private fun GateRoute(navController: NavHostController, gate: VaultGate, home: String, newVault: String) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(Unit) {
        // An open session goes straight to home, without a Dispatchers.IO hop. A wipe marker cannot coexist with an open session:
        // every wipe locks the gate first, and the gate never unlocks while the marker exists (see VaultLayout.exists). So nothing
        // is left to finish, and the route does not wait on a background round trip.
        val next = if (gate.openSession() != null) {
            afterOpen(gate, home)
        } else {
            // A reset that stopped half way is finished before the vault is looked at. If it fails again, the vault stays hidden (see isPartial).
            withContext(Dispatchers.IO) { gate.vault.finishPendingWipe() }
            when {
                gate.vault.exists() -> GateRoutes.UNLOCK
                withContext(Dispatchers.IO) { gate.vault.isPartial() } -> GateRoutes.DAMAGED
                // A device that may not hold a vault is told so before the owner types a password for nothing.
                withContext(Dispatchers.IO) { gate.vault.canCreate() } ->
                    if (VaultKeystore.isDeviceSecure(context)) newVault else GateRoutes.NO_SCREEN_LOCK
                else -> GateRoutes.UNAVAILABLE
            }
        }
        // The IO hops above may resume this coroutine off Main, and navigation must run on Main. Immediate runs inline on Main, so an
        // open session still navigates within the first pass.
        withContext(Dispatchers.Main.immediate) {
            navController.openHidden(next)
        }
    }
}

/**
 * The running unlock or vault creation of a gate screen, and its outcome. It is a view model of the screen's back stack entry, so a
 * configuration change (rotation) recreates the screen with the work still running, and the recreated screen routes the outcome when it
 * ends (#3608). The work runs on the view model scope, which is cancelled only when the screen is left.
 */
internal class GateWork : ViewModel() {
    /** The work runs, or its outcome waits in [outcome] to be routed. The keyboard waits for it. */
    var busy by mutableStateOf(false)
        private set

    /** The outcome of the work, until the screen has routed it. */
    var outcome by mutableStateOf<GateOutcome?>(null)
        private set

    /** The owner declined the device check of the last try, which was counted. Kept here, so a rotation does not drop the notice (#4339). */
    var declined by mutableStateOf(false)

    /** Runs [work], which zeroes any password it was given. */
    fun run(work: suspend () -> GateOutcome) {
        busy = true
        viewModelScope.launch { outcome = work() }
    }

    /** The screen routed [outcome]. */
    fun routed() {
        outcome = null
        busy = false
    }
}

@Composable
private fun CreatePasswordRoute(navController: NavHostController, gate: VaultGate, home: String) {
    // work.busy is read at the press, not from the last composition, so a second press in the frame the work starts is held too.
    val work = viewModel { GateWork() }
    val buffer = remember { PasswordBuffer() }
    var first by remember { mutableStateOf<CharArray?>(null) }
    var state by remember { mutableStateOf(CreatePasswordState()) }

    BackHandler { leaveHidden(navController, gate) }
    DisposableEffect(Unit) {
        onDispose {
            buffer.clear()
            first?.fill('\u0000')
        }
    }
    // The outcome is routed by the screen on show, so one that ends while a rotation recreates the screen is still routed.
    val outcome = work.outcome
    LaunchedEffect(outcome) {
        when (outcome) {
            null -> return@LaunchedEffect
            GateOutcome.Opened -> navController.openHidden(home)
            else -> if (!navController.leaveCreate(gate, outcome)) state = CreatePasswordState(step = CreateStep.Enter)
        }
        work.routed()
    }

    CreatePasswordScreen(
        state = state,
        busy = work.busy,
        onKey = { c ->
            if (!work.busy && buffer.append(c)) state = state.copy(length = buffer.length, error = null)
        },
        onBackspace = {
            if (!work.busy) {
                buffer.backspace()
                state = state.copy(length = buffer.length, error = null)
            }
        },
        onSubmit = submit@{
            if (work.busy) return@submit
            if (state.step == CreateStep.Enter) {
                val entered = buffer.toCharArray()
                buffer.clear()
                when (val policy = PasswordPolicy.check(entered)) {
                    is PolicyResult.Refused -> {
                        entered.fill('\u0000')
                        state = CreatePasswordState(step = CreateStep.Enter, error = policy.reason.toPolicyError())
                    }
                    PolicyResult.Accepted -> {
                        first?.fill('\u0000')
                        first = entered
                        state = CreatePasswordState(step = CreateStep.Confirm)
                    }
                }
            } else {
                val second = buffer.toCharArray()
                buffer.clear()
                val expected = first
                val matches = expected != null && PasswordForm.sameText(expected, second)
                second.fill('\u0000')
                if (expected == null || !matches) {
                    state = CreatePasswordState(step = CreateStep.Confirm, error = PolicyError.Mismatch)
                } else {
                    first = null
                    work.run { createVault(gate, expected) }
                }
            }
        },
    )
}

/**
 * The Failure Delay still to run, counted down once a second from [remainingMs], which is read again whenever it changes. It is null once the
 * wait is over, and while none runs. The count uses the monotonic clock, so a moved wall clock does not change it.
 */
@Composable
internal fun rememberWaitLeft(remainingMs: Long?): State<Long?> = produceState(remainingMs, remainingMs) {
    if (remainingMs == null) return@produceState
    val end = SystemClock.elapsedRealtime() + remainingMs
    while (true) {
        val left = end - SystemClock.elapsedRealtime()
        if (left <= 0L) {
            value = null
            return@produceState
        }
        value = left
        delay(min(left, COUNT_STEP_MS))
    }
}

private const val COUNT_STEP_MS = 1_000L

@Composable
private fun UnlockRoute(
    navController: NavHostController,
    gate: VaultGate,
    home: String,
    warmUp: (Context) -> Unit,
    biometric: GateBiometric?,
    gateLook: GateLook,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    // work.busy is read at the press, not from the last composition, so a second Done in the frame the unlock starts never opens the
    // biometric prompt.
    val work = viewModel { GateWork() }
    val buffer = remember { PasswordBuffer() }
    var length by remember { mutableIntStateOf(0) }
    var refused by remember { mutableStateOf(false) }
    var triesLeft by remember { mutableStateOf<Int?>(null) }
    var waitMs by remember { mutableStateOf<Long?>(null) }
    val waitLeft by rememberWaitLeft(waitMs)
    var biometricOff by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }

    BackHandler { leaveHidden(navController, gate) }
    DisposableEffect(Unit) {
        onDispose { buffer.clear() }
    }
    LaunchedEffect(Unit) {
        triesLeft = gate.triesBeforeErase()
        waitMs = gate.vault.waitRemainingMs()
    }
    // The outcome is routed by the screen on show, so one that ends while a rotation recreates the screen is still routed: the erase by
    // the last allowed try leaves the hidden area from the recreated screen too.
    val outcome = work.outcome
    LaunchedEffect(outcome) {
        when (outcome) {
            null -> return@LaunchedEffect
            GateOutcome.Opened -> navController.openHidden(afterOpen(gate, home))
            // A wrong password clears the field. Near the erase, the warning is read again, since this try may have counted. The wait
            // is read again too, so a refused try shows the countdown the next try faces.
            GateOutcome.Rejected -> {
                refused = true
                triesLeft = gate.triesBeforeErase()
                waitMs = gate.vault.waitRemainingMs()
            }
            // A device authentication the owner declined leaves the try counted, for every password, so the page says so, and the warning
            // and the wait are read again. It is no refused password: no refusal is announced. The field was cleared on submit.
            GateOutcome.Declined, GateOutcome.Cancelled -> {
                work.declined = outcome == GateOutcome.Declined
                triesLeft = gate.triesBeforeErase()
                waitMs = gate.vault.waitRemainingMs()
            }
            // The last allowed try erased the vault, so the owner leaves as after any wipe.
            GateOutcome.Erased -> leaveHidden(navController, gate)
            GateOutcome.Unavailable -> navController.openHidden(GateRoutes.UNAVAILABLE)
            GateOutcome.DeviceLocked -> navController.openHidden(GateRoutes.DEVICE_LOCKED)
            GateOutcome.KeystoreUnavailable -> navController.openHidden(GateRoutes.KEYSTORE_UNAVAILABLE)
        }
        work.routed()
    }
    // The biometric prompt opens only when the owner presses Done with nothing typed. The page never opens it by itself, and looks the same
    // with biometric unlock on or off, so someone who forces the owner to unlock cannot see that it is on (or that a second vault exists).
    // A cancel leaves the password; a failure turns biometric unlock off.
    fun askBiometric() {
        if (biometric == null || asking || !biometric.isOn()) return
        asking = true
        work.declined = false
        scope.launch {
            try {
                launch(Dispatchers.IO) { runCatching { warmUp(context) } }
                val epoch = gate.unlockEpoch()
                when (val outcome = biometric.unlock.unlock(gate.vault)) {
                    // The session is adopted, and home opened, by the work of the screen, so a rotation from here on still opens home.
                    is BiometricOutcome.Unlocked -> work.run {
                        val kept = withContext(Dispatchers.IO + NonCancellable) { gate.adopt(outcome.session, epoch) }
                        if (kept) GateOutcome.Opened else GateOutcome.Cancelled
                    }
                    BiometricOutcome.Declined -> {}
                    BiometricOutcome.TurnedOff -> biometricOff = true
                    BiometricOutcome.DeviceLocked -> navController.openHidden(GateRoutes.DEVICE_LOCKED)
                    BiometricOutcome.KeystoreUnavailable -> navController.openHidden(GateRoutes.KEYSTORE_UNAVAILABLE)
                }
            } finally {
                asking = false
            }
        }
    }

    gateLook.Unlock(
        UnlockUi(
            length = length,
            busy = work.busy,
            refused = refused,
            declined = work.declined,
            triesLeft = triesLeft,
            biometricOff = biometricOff,
            waitMs = waitLeft,
            onClose = { leaveHidden(navController, gate) },
            onKey = { c ->
                if (!work.busy && buffer.append(c)) length = buffer.length
            },
            onBackspace = {
                if (!work.busy) {
                    buffer.backspace()
                    length = buffer.length
                }
            },
            onSubmit = submit@{
                if (work.busy) return@submit
                if (buffer.isEmpty()) {
                    askBiometric()
                    return@submit
                }
                val password = buffer.toCharArray()
                buffer.clear()
                length = 0
                biometricOff = false
                refused = false
                work.declined = false
                // The app's warm-up runs while the key is derived, so what Home shows is ready when it opens.
                scope.launch(Dispatchers.IO) { runCatching { warmUp(context) } }
                work.run { unlockWith(gate, password) }
            },
        ),
    )
}

/**
 * The App Password asked again (see [askAppPasswordAgain]). A right password goes back to the screen beneath. A wrong one stays here and counts as
 * at every App Password step. Back, an erase, a vault that cannot be checked and a lock from elsewhere all end locked on the cover.
 */
@Composable
private fun ConfirmPasswordRoute(navController: NavHostController, gate: VaultGate, gateLook: GateLook) {
    val work = viewModel { PasswordCheckWork() }
    val buffer = remember { PasswordBuffer() }
    var length by remember { mutableIntStateOf(0) }
    var triesLeft by remember { mutableStateOf<Int?>(null) }

    BackHandler { leaveHidden(navController, gate) }
    DisposableEffect(Unit) {
        onDispose { buffer.clear() }
    }
    // A vault that is locked while this page shows, or was when the process restarted on it, has nothing to go back to.
    val open = gate.openSession() != null
    LaunchedEffect(open) {
        if (!open && navController.currentDestination?.route == GateRoutes.CONFIRM_PASSWORD) leaveHidden(navController, gate)
    }
    // Read each time the password is asked, so the warning counts the wrong try just made.
    LaunchedEffect(work.checking) { if (!work.checking) triesLeft = gate.triesBeforeErase() }
    // The result is routed by the screen on show, so one that ends while a rotation recreates the screen is still routed.
    val result = work.result
    LaunchedEffect(result) {
        when (result) {
            null -> return@LaunchedEffect
            PasswordCheck.Accepted -> if (gate.confirmed()) navController.popBackStack(GateRoutes.CONFIRM_PASSWORD, inclusive = true)
            PasswordCheck.Rejected, PasswordCheck.Delayed, PasswordCheck.Cancelled -> work.left = result
            PasswordCheck.Erased, PasswordCheck.Unavailable -> leaveHidden(navController, gate)
        }
        work.routed()
    }

    gateLook.ConfirmPassword(
        UnlockUi(
            length = length,
            busy = work.checking,
            refused = work.left == PasswordCheck.Rejected,
            declined = work.left == PasswordCheck.Cancelled,
            triesLeft = triesLeft,
            biometricOff = false,
            waitMs = rememberDelayLeft(work.left == PasswordCheck.Delayed) { gate.waitRemainingMs() },
            onClose = { leaveHidden(navController, gate) },
            onKey = { c ->
                if (!work.checking && buffer.append(c)) length = buffer.length
            },
            onBackspace = {
                if (!work.checking) {
                    buffer.backspace()
                    length = buffer.length
                }
            },
            onSubmit = submit@{
                if (work.checking || buffer.isEmpty()) return@submit
                val password = buffer.toCharArray()
                buffer.clear()
                length = 0
                work.check({ checkAppPassword(gate, it) }, password)
            },
        ),
    )
}

/**
 * Creates the vault with [password], then opens it with the same password. [app.lensly.core.vault.Vault.create]
 * zeroes the array it is given, so it gets a copy. The original is zeroed here, on every path. A lock during the creation keeps the new
 * vault locked and gives [GateOutcome.Cancelled] before the unlock runs, so no try is counted and no Failure Delay starts. The caller
 * routes any outcome but [GateOutcome.Opened] with [leaveCreate], since the vault may be on disk.
 */
suspend fun createVault(gate: VaultGate, password: CharArray): GateOutcome = try {
    val epoch = gate.unlockEpoch()
    if (gate.vault.create(password.copyOf()) != CreateResult.Created) {
        GateOutcome.Unavailable
    } else if (gate.unlockEpoch() != epoch) {
        GateOutcome.Cancelled
    } else {
        when (val outcome = unlockWith(gate, password, epoch)) {
            GateOutcome.Rejected -> GateOutcome.Unavailable
            else -> outcome
        }
    }
} catch (e: VaultAuthRequiredException) {
    GateOutcome.Cancelled
} catch (e: VaultDeviceLockedException) {
    GateOutcome.DeviceLocked
} catch (e: VaultKeystoreUnavailableException) {
    GateOutcome.KeystoreUnavailable
} catch (e: VaultException) {
    GateOutcome.Unavailable
} finally {
    password.fill('\u0000')
}

/**
 * Unlocks with [password], which the vault zeroes, and keeps the session if the vault was not locked since [epoch], else the result is
 * [GateOutcome.Cancelled]. A declined device check gives [GateOutcome.Declined].
 * A deleted vault key erases the vault inside the unlock, so it gives [GateOutcome.Erased]. Any other vault error, such as a damaged
 * vault or a Keystore refusal, gives [GateOutcome.Unavailable].
 */
internal suspend fun unlockWith(gate: VaultGate, password: CharArray, epoch: Long = gate.unlockEpoch()): GateOutcome {
    return try {
        when (val result = gate.vault.unlock(password)) {
            is UnlockResult.Unlocked -> {
                // Adopting attaches the session, which removes the wallets a crash left unfinished: file and Keystore work, so it runs off
                // Main. It runs under NonCancellable, so an opened session is always adopted, or closed if the vault was locked meanwhile.
                val kept = withContext(Dispatchers.IO + NonCancellable) { gate.adopt(result.session, epoch) }
                // A vault locked meanwhile is no wrong password. The Duress Password may just have been promoted, so it is not shown as one: the
                // field is cleared, nothing is counted, and the same password opens the vault on the next try.
                if (kept) GateOutcome.Opened else GateOutcome.Cancelled
            }
            UnlockResult.Rejected -> GateOutcome.Rejected
            UnlockResult.Erased -> GateOutcome.Erased
        }
    } catch (e: VaultAuthRequiredException) {
        // Only the vault's hardware step asks, after the try is counted and before a right password clears the count.
        GateOutcome.Declined
    } catch (e: VaultDeviceLockedException) {
        GateOutcome.DeviceLocked
    } catch (e: VaultKeystoreUnavailableException) {
        GateOutcome.KeystoreUnavailable
    } catch (e: VaultException) {
        GateOutcome.Unavailable
    }
}

/** The gate's message for a password the policy refuses. */
fun PolicyReason.toPolicyError(): PolicyError = when (this) {
    PolicyReason.TOO_SHORT -> PolicyError.TooShort
    PolicyReason.WEAK_SCORE, PolicyReason.LOW_ENTROPY -> PolicyError.TooWeak
}
