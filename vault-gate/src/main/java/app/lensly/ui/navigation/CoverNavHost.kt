package app.lensly.ui.navigation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.lensly.app.VaultGate
import app.lensly.app.entryGestureHolder
import app.lensly.app.vaultGate
import app.lensly.core.vault.AndroidKeystoreBackend
import app.lensly.core.vault.ensurePendingPhotoKey
import app.lensly.ui.camera.CameraScreen
import app.lensly.ui.components.LocalVaultLock
import app.lensly.ui.theme.LocalReducedMotion
import kotlinx.coroutines.delay

/** The routes of the camera cover and of the Hidden Area, which both apps share. */
object LenslyRoute {
    const val CAMERA = "camera"
    const val GALLERY = "gallery"
    const val HIDDEN = "hidden"
}

/**
 * The camera cover and the navigation around it, which Lensly and Lumio share. It opens on the camera. The hidden area is entered by the
 * viewfinder gesture, and it is the only place the vault stays unlocked. The gallery checks its password without keeping the vault open.
 * Pressing LOCK, or leaving the hidden area, locks the vault and returns to the camera. [lockPolicy] says what else locks it: leaving
 * the foreground, and the idle timeout. [hidden] adds the app's own hidden area, which starts with [hiddenArea]. [lockVault] is what the
 * top bar's lock icon does, and [leaveHidden] by default.
 *
 * [debugHiddenRequest] counts debug launches that asked for the hidden area. It is always zero in release builds. [navController] is the
 * host's controller; a test passes its own to read the graph that the host builds.
 */
@Composable
fun CoverNavHost(
    debugHiddenRequest: Int = 0,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    lockVault: (NavHostController, VaultGate) -> Unit = ::leaveHidden,
    lockPolicy: LockPolicy = LockPolicy.LENSLY,
    hidden: NavGraphBuilder.(NavHostController, VaultGate) -> Unit,
) {
    val gate = LocalContext.current.vaultGate()
    val appContext = LocalContext.current.applicationContext
    val entryGestures = LocalContext.current.entryGestureHolder()
    ReturnToCameraWhenBackgrounded(navController, gate, lockPolicy)
    OpenHiddenOnDebugLaunch(navController, debugHiddenRequest)
    UndoStaleHiddenMoves(navController, gate)
    val touchModifier = InactivityLock(navController, gate, lockPolicy)

    Box(modifier = modifier.fillMaxSize().then(touchModifier)) {
        CompositionLocalProvider(LocalVaultLock provides { lockVault(navController, gate) }) {
            CoverNavContainer(navController = navController, modifier = Modifier.fillMaxSize()) {
                composable(LenslyRoute.CAMERA) {
                    CameraScreen(
                        onOpenGallery = { navController.navigate(LenslyRoute.GALLERY) { launchSingleTop = true } },
                        onHiddenEntry = { navController.navigate(LenslyRoute.HIDDEN) { launchSingleTop = true } },
                        entryGesture = entryGestures.current,
                        ensurePendingPhotoKey = { ensurePendingPhotoKey(appContext) },
                        photoKeys = AndroidKeystoreBackend(appContext),
                    )
                }
                composable(LenslyRoute.GALLERY) {
                    // The gallery opens from the camera while the vault is locked, so it shows no lock icon.
                    // Its gate asks for a vault password before any photo is shown.
                    CompositionLocalProvider(LocalVaultLock provides null) {
                        GalleryGate(
                            gate = gate,
                            onBack = { navController.popBackStack() },
                            // The last allowed try erased the vault, so the gallery leaves with the session locked, as after any wipe.
                            onErased = {
                                gate.lock()
                                navController.popBackStack()
                            },
                        )
                    }
                }
                hidden(navController, gate)
            }
        }
    }
}

/**
 * The NavHost of the camera cover, which starts on the camera. [graph] adds the cover's own routes. Its six transitions are the app's plain
 * push, so a cover page slides in and out the same way as the rest of the app.
 */
@Composable
internal fun CoverNavContainer(
    navController: NavHostController,
    modifier: Modifier,
    graph: NavGraphBuilder.() -> Unit,
) {
    val reduced = LocalReducedMotion.current
    NavHost(
        navController = navController,
        startDestination = LenslyRoute.CAMERA,
        modifier = modifier,
        enterTransition = { cutWhenReduced(reduced, EnterTransition.None) { LenslyNavTransitions.enter(this) } },
        exitTransition = { cutWhenReduced(reduced, ExitTransition.None) { LenslyNavTransitions.exit(this) } },
        popEnterTransition = { cutWhenReduced(reduced, EnterTransition.None) { LenslyNavTransitions.popEnter(this) } },
        popExitTransition = { cutWhenReduced(reduced, ExitTransition.None) { LenslyNavTransitions.popExit(this) } },
        predictivePopEnterTransition = {
            cutWhenReduced(reduced, EnterTransition.None) { LenslyNavTransitions.predictivePopEnter(this, it) }
        },
        predictivePopExitTransition = {
            cutWhenReduced(reduced, ExitTransition.None) { LenslyNavTransitions.predictivePopExit(this, it) }
        },
        builder = graph,
    )
}

/**
 * Locks the vault once [LockPolicy.idleTimeoutMs] pass without a touch while the hidden area is showing. The countdown starts when the
 * hidden area opens, restarts with each touch, and keeps running in the background and while an own launch is open. When
 * the policy keeps own launches unlocked, a launch that returns before the lock is due restarts it too (see [LockRules.idleRemainingMs]).
 * Returns a modifier that records every touch. [clock] reads the time in milliseconds: the app uses the elapsed real time, and a test supplies its own clock.
 *
 * Each touch is also reported to [gate] as activity on the session's idle deadline. The session checks that deadline itself before
 * every read of [VaultGate.openSession] or [VaultGate.sessionAttachment], so a process that was frozen and missed this timer still
 * locks at the first caller that reaches the session (#4325). Both countdowns use [LockPolicy] and the same monotonic clock.
 */
@Composable
fun InactivityLock(
    navController: NavHostController,
    gate: VaultGate,
    policy: LockPolicy = LockPolicy.LENSLY,
    clock: () -> Long = { SystemClock.elapsedRealtime() },
): Modifier {
    val lifecycleOwner = LocalLifecycleOwner.current
    val entry by navController.currentBackStackEntryAsState()
    val inHidden = entry?.destination.inHiddenGraph()
    // Both times survive a rotation, which recreates the activity, so only a touch restarts the countdown. They are readings of the
    // device's elapsed real time, which a restored state cannot move forward. For a frame after a recreation the graph is not attached
    // and the screen reads as outside the hidden area, so the entry time is cleared only by a leave that this composition has seen.
    var enteredAt by rememberSaveable { mutableLongStateOf(NOT_ENTERED) }
    var lastTouch by rememberSaveable { mutableLongStateOf(0L) }
    var sawHidden by remember { mutableStateOf(false) }
    LaunchedEffect(inHidden) {
        if (inHidden) {
            sawHidden = true
            if (enteredAt == NOT_ENTERED) enteredAt = clock()
        } else if (sawHidden) {
            sawHidden = false
            enteredAt = NOT_ENTERED
        }
    }
    // Coming back to the foreground checks the countdown again: a process that was frozen or asleep has missed its timer.
    var resumes by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_START) resumes++ }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // A key of the countdown, so the return of a launch works out the time left again.
    val launchOpen = PickerStop.openCount > 0
    LaunchedEffect(inHidden, enteredAt, lastTouch, resumes, policy, launchOpen) {
        if (!inHidden || enteredAt == NOT_ENTERED) return@LaunchedEffect
        val remaining = LockRules.idleRemainingMs(policy, enteredAt, lastTouch, PickerStop.lastReturnMs, clock())
        if (remaining > 0) delay(remaining)
        leaveHidden(navController, gate)
    }
    return Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            val now = clock()
            // A touch at or after the deadline locks the session. The cover follows at once, and its countdown does not start again.
            if (gate.noteActivity(now)) leaveHidden(navController, gate) else lastTouch = now
        }
    }
}

private const val NOT_ENTERED = -1L

/** A debug launch that asks for the hidden area opens it, unless it is already open. Each request acts once. */
@Composable
private fun OpenHiddenOnDebugLaunch(navController: NavHostController, request: Int) {
    LaunchedEffect(request) {
        if (request == 0) return@LaunchedEffect
        val inHidden = navController.currentBackStackEntry?.destination.inHiddenGraph()
        if (!inHidden) navController.navigate(LenslyRoute.HIDDEN) { launchSingleTop = true }
    }
}

/**
 * The Hidden Area is entered from outside only through its gate. A move from outside it straight to another of its screens comes from a
 * screen that a lock has already left, still composed while it animates out: work that ends late, such as a device prompt, navigates from
 * there. Such a move is undone at once, so the lock ends on the cover (#3813).
 *
 * While the App Password is due again ([VaultGate.confirmDue]), [GateRoutes.CONFIRM_PASSWORD] is the only screen that may show. Arriving on any
 * other one, the cover included, locks the vault and ends on the cover.
 */
@Composable
fun UndoStaleHiddenMoves(navController: NavHostController, gate: VaultGate) {
    DisposableEffect(navController) {
        var outside = false
        val listener = NavController.OnDestinationChangedListener { _, destination, _ ->
            val entered = outside && destination.inHiddenGraph()
            outside = !destination.inHiddenGraph()
            val stale = entered && destination.route != GateRoutes.GATE
            val unconfirmed = gate.confirmDue() && destination.route != GateRoutes.CONFIRM_PASSWORD
            if (stale || unconfirmed) leaveHidden(navController, gate)
        }
        navController.addOnDestinationChangedListener(listener)
        onDispose { navController.removeOnDestinationChangedListener(listener) }
    }
}

/**
 * When the policy locks on a stop ([LockPolicy.lockWhenBackgrounded]), leaving the foreground locks the vault and the back stack returns
 * to the camera, so the app reopens on the camera. Configuration changes such as rotation also stop the activity, so they are excluded.
 * A stop that an own launch causes does not lock. Under such a policy it puts the App Password step before the screen that made the launch,
 * so every way back meets the step first (see [askAppPasswordAgain]). A rotation can hide that stop, so a launch that is still armed when
 * the app shows again is due as the stop it missed. Under every policy, the app showing again ends the own launches that still count as open.
 */
@Composable
fun ReturnToCameraWhenBackgrounded(navController: NavHostController, gate: VaultGate, policy: LockPolicy = LockPolicy.LENSLY) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val current by rememberUpdatedState(policy)
    DisposableEffect(lifecycleOwner, navController) {
        val observer = LifecycleEventObserver { _, event ->
            val rotating = context.findActivity()?.isChangingConfigurations == true
            if (event == Lifecycle.Event.ON_START) {
                // The app shows again, so every own launch is over, also one whose result never arrives (#4365).
                val stopMissed = PickerStop.endAll()
                // A rotation skipped the launch's own stop, so it was still armed when the app shows again. Under a policy that locks on a
                // stop the App Password is asked as after any own launch, unless it is due already.
                if (stopMissed && !gate.confirmDue() && LockRules.confirmAfterStop(current, causedByOwnLaunch = true)) {
                    askAppPasswordAgain(navController, gate)
                }
            }
            if (event == Lifecycle.Event.ON_STOP && !rotating) {
                // The document picker and the other launches of the app stop it on purpose. Their stop does not lock the vault.
                val causedByLaunch = PickerStop.takeStop()
                when {
                    LockRules.lockOnStop(current, causedByOwnLaunch = causedByLaunch) -> leaveHidden(navController, gate)
                    LockRules.confirmAfterStop(current, causedByOwnLaunch = causedByLaunch) -> askAppPasswordAgain(navController, gate)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/** True when [this] is the hidden graph itself or one of its screens. Walks up the parent chain. */
private fun NavDestination?.inHiddenGraph(): Boolean {
    var current: NavDestination? = this
    while (current != null) {
        if (current.route == LenslyRoute.HIDDEN) return true
        current = current.parent
    }
    return false
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
