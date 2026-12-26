package app.lensly.ui.flow

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import app.lensly.R
import app.lensly.app.AppNotInstalled
import app.lensly.app.NoAppsInstalled
import app.lensly.app.UnreadableSecret
import app.lensly.app.UnreadableWallet
import app.lensly.app.RegistryHolder
import app.lensly.app.VaultGate
import app.lensly.app.WalletApp
import app.lensly.app.WalletKind
import app.lensly.app.WalletMeta
import app.lensly.app.WalletProfile
import app.lensly.app.WalletStore
import app.lensly.app.visualIdentity
import app.lensly.core.registry.WalletEntry
import app.lensly.ui.components.AddressIcon
import app.lensly.ui.components.KitIcons
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.LoadingState
import app.lensly.ui.components.LumioTextAction
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.pressFeedback
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.home.WALLET_CARD_TAG
import app.lensly.ui.home.accountCountLabel
import app.lensly.ui.navigation.HiddenRoute
import app.lensly.ui.navigation.LenslyRoute
import app.lensly.ui.navigation.leaveHidden
import app.lensly.ui.navigation.openHidden
import app.lensly.ui.navigation.rememberDelayLeft
import app.lensly.ui.navigation.rememberWalletListing
import app.lensly.ui.profile.ProfileAvatar
import app.lensly.ui.qr.AnimatedQr
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.LocalLumenPalette
import app.lensly.ui.wallet.PasswordStep
import app.lensly.ui.wallet.WalletEyebrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val DEFAULT_PAIR_NAME = "Lensly"
private const val PAIR_TITLE = "Pair Wallet"
private const val PAIR_PASSWORD_PROMPT = "Enter your Application Password to show the pairing code."
private const val STEP_ENTER_MS = 240
private const val STEP_EXIT_MS = 160

/** The message Home shows once a pairing is done. */
internal const val PAIRED_MESSAGE = "Wallet Paired"

/** The four steps of the pairing wizard, in order. The wallet step is skipped when there is only one wallet to pair. */
internal enum class PairStep { WALLET, APP, INSTRUCTIONS, CODE }

/**
 * The online wallets that pair with Lensly, the first one recommended. Each one is paired with one code for the whole wallet, so an App
 * is never paired on its own. [LUMIO] is the AirVault companion app: it reads the AirVault pairing, which holds the keys and names of every
 * App of the wallet. [RABBY] and [METAMASK] read only the Ethereum account key, as one ur:crypto-hdkey, because they hold no Bitcoin
 * account.
 */
internal enum class PairFormat(
    @StringRes val labelRes: Int,
    @StringRes val instructionRes: Int,
    val walletName: String?,
    val recommended: Boolean = false,
) {
    LUMIO(
        labelRes = R.string.pair_format_lumio_label,
        instructionRes = R.string.pair_format_lumio_instruction,
        // Not in the Wallet Compatibility Registry, so there is no Wallet Entry note to show.
        walletName = null,
        recommended = true,
    ),
    RABBY(
        labelRes = R.string.pair_format_rabby_label,
        instructionRes = R.string.pair_format_rabby_instruction,
        walletName = "Rabby",
    ),
    METAMASK(
        labelRes = R.string.pair_format_metamask_label,
        instructionRes = R.string.pair_format_metamask_instruction,
        walletName = "MetaMask",
    ),
}

/**
 * PAIR WALLET, as the wizard. [walletId] names the wallet when the route was opened for one, as a wallet's own pairing action
 * does. Null means the owner opened it from the dock and chooses. It reads only public wallet data, so the open session is all
 * it needs. When the code is done, Home shows the confirmation and this route goes back to it.
 */
@Composable
internal fun PairWalletRoute(navController: NavHostController, gate: VaultGate, walletId: String?) {
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(HiddenRoute.GATE)
    }
    val listing = rememberWalletListing(navController, gate, session)
    val haptics = LocalHapticFeedback.current
    // The Wallet Compatibility Registry is read off the main thread, and each wallet's note appears when it arrives.
    val context = LocalContext.current
    val walletEntries by produceState(initialValue = emptyList<WalletEntry>(), context) {
        value = withContext(Dispatchers.IO) { RegistryHolder.get(context).walletEntries() }
    }
    if (listing == null) {
        // The wallets are read off the main thread. Until they arrive, the screen says so instead of staying blank.
        PairLoading(label = "Loading Wallets", onBack = { navController.popBackStack() })
        return
    }
    val preselected = walletId?.let { id -> listing.wallets.firstOrNull { it.id == id } }
    if (walletId != null && preselected == null) {
        LaunchedEffect(walletId) { navController.popBackStack() }
        return
    }
    PairWizard(
        wallets = listing.wallets,
        profiles = listing.profiles,
        accounts = listing.accounts,
        preselected = preselected,
        walletEntries = walletEntries,
        lumioParts = { meta ->
            withContext(Dispatchers.IO) {
                WalletStore(requireNotNull(session) { "The vault is locked." }).pairingParts(meta.id)
            }
        },
        ethereumParts = { meta ->
            withContext(Dispatchers.IO) {
                WalletStore(requireNotNull(session) { "The vault is locked." })
                    .ethereumPairingParts(meta.id, meta.name.ifBlank { DEFAULT_PAIR_NAME })
            }
        },
        checkPassword = { password -> checkAppPassword(gate, password) },
        triesBeforeErase = { gate.triesBeforeErase() },
        waitRemainingMs = { gate.waitRemainingMs() },
        onUnavailable = { navController.openHidden(HiddenRoute.UNAVAILABLE) },
        onErased = { leaveHidden(navController, gate) },
        onUnreadable = { navController.openHidden(HiddenRoute.UNREADABLE_WALLET) },
        onOpenApps = { walletId -> navController.openHidden(HiddenRoute.apps(walletId)) },
        onDone = {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            navController.getBackStackEntry(LenslyRoute.HIDDEN).savedStateHandle[HiddenRoute.NOTICE] = PAIRED_MESSAGE
            if (!navController.popBackStack(HiddenRoute.HOME, inclusive = false)) {
                navController.openHidden(HiddenRoute.HOME)
            }
        },
        onLeave = { navController.popBackStack() },
    )
}

/** The place of [PairWizard]: the wallet, the online wallet and the step. A view model of the screen's back stack entry, so a rotation keeps it. */
internal class PairWizardPlace(walletId: String?, step: PairStep) : ViewModel() {
    var walletId by mutableStateOf(walletId)
    var format by mutableStateOf<PairFormat?>(null)
    var step by mutableStateOf(step)
}

/**
 * The pairing wizard, with its steps: the wallet, then the online wallet, its steps, and the code. A [preselected] wallet, or the
 * only wallet, skips the first step. [onDone] runs when the code is done, and [onLeave] when the owner backs out of the first
 * step shown. Back moves one step at a time.
 */
@Composable
internal fun PairWizard(
    wallets: List<WalletMeta>,
    profiles: Map<String, WalletProfile>,
    accounts: Map<String, Int> = emptyMap(),
    preselected: WalletMeta?,
    onDone: () -> Unit,
    onLeave: () -> Unit,
    walletEntries: List<WalletEntry> = emptyList(),
    /** The AirVault pairing of a wallet: the keys and names of every App it holds, in one code, read off the main thread. */
    lumioParts: suspend (WalletMeta) -> List<String> = { emptyList() },
    /** The code of Rabby or MetaMask: the address key of each Ethereum account of the wallet, read off the main thread. */
    ethereumParts: suspend (WalletMeta) -> List<String> = { emptyList() },
    /**
     * Checks the App Password before a pairing code is built. The wizard owns the password and zeroes it. The default refuses every
     * password, so a caller that does not check one never shows the code.
     */
    checkPassword: suspend (CharArray) -> PasswordCheck = { PasswordCheck.Rejected },
    /** The tries left before the erase, read each time the App Password is asked, so the step warns in the gate's words (#3701). */
    triesBeforeErase: suspend () -> Int? = { null },
    /** The Failure Delay still to run, read after a try made during one, so the step shows the remaining wait. */
    waitRemainingMs: suspend () -> Long = { 0L },
    /** The check could not read the vault, so the wizard leaves for the unavailable notice. */
    onUnavailable: () -> Unit = {},
    /** The check was the last wrong try the Failure Limits allow and erased the vault, so the wizard leaves as after every erase. */
    onErased: () -> Unit = {},
    /**
     * The wallet's stored secret, or another record a code needs, cannot be read, so the wizard leaves for the notice that the wallet could
     * not be read.
     */
    onUnreadable: () -> Unit = {},
    /** Opens the Apps of the wallet with the id it is given, where the owner installs an App that a code needs. */
    onOpenApps: (walletId: String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val skipsWalletStep = preselected != null || wallets.size == 1
    // The place in the wizard is held by a view model too, so a rotation keeps the step, and what the last try left on it (#4339).
    val place = viewModel {
        PairWizardPlace(
            walletId = (preselected ?: wallets.singleOrNull())?.id,
            step = if (skipsWalletStep) PairStep.APP else PairStep.WALLET,
        )
    }
    val format = place.format
    val step = place.step
    // Every pairing code holds the wallet's account keys, so it is built only once the App Password is right. It is locked again when
    // the owner leaves the code, and when the app leaves the foreground.
    var codeUnlocked by remember { mutableStateOf(false) }
    val chosen = preselected?.takeIf { it.id == place.walletId } ?: wallets.firstOrNull { it.id == place.walletId }
    val inCode = step == PairStep.CODE
    // Both codes are derived from the wallet's seed, so only a Mnemonic wallet has one. A Single Key has none.
    val isMnemonic = chosen?.kind == WalletKind.MNEMONIC
    // The code is built only when the owner reaches it and the App Password is right, from public wallet data. Lumio needs one App of the
    // wallet, and Rabby and MetaMask need the Ethereum App, so a wallet without them has no code, only a notice.
    // A wallet whose stored secret cannot be read has no code: the wizard leaves for the notice that the wallet could not be read.
    val code by produceState<PairCode?>(initialValue = null, chosen, inCode, format, isMnemonic, codeUnlocked) {
        value = try {
            when {
                !inCode || !codeUnlocked || chosen == null || !isMnemonic -> null
                format == PairFormat.LUMIO -> try {
                    PairCode.Frames(lumioParts(chosen))
                } catch (e: NoAppsInstalled) {
                    PairCode.NoApps
                }
                else -> try {
                    PairCode.Frames(ethereumParts(chosen))
                } catch (e: AppNotInstalled) {
                    PairCode.Missing(e.app)
                }
            }
        } catch (e: UnreadableSecret) {
            currentCoroutineContext().ensureActive() // a code step that was left does not navigate (#4236 class)
            onUnreadable()
            null
        } catch (e: UnreadableWallet) {
            // A record such as an account profile that cannot be read is not paired with a default in its place (#3187).
            currentCoroutineContext().ensureActive()
            onUnreadable()
            null
        }
    }
    val passwordAsked = inCode && !codeUnlocked
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val password = remember { PasswordBuffer() }
    var passwordLength by remember { mutableIntStateOf(0) }
    // The check is held by a view model of the screen's back stack entry, so a rotation still routes its outcome (#3608).
    val work = viewModel { PasswordCheckWork() }
    val checking = work.checking
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                password.clear()
                passwordLength = 0
                codeUnlocked = false
                work.stopped()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            password.clear()
        }
    }
    fun back() {
        // A check that is running cannot be left, as at the gate, so the owner is never sent back to a code that then unlocks.
        if (checking) return
        when (step) {
            PairStep.WALLET -> onLeave()
            PairStep.APP -> if (skipsWalletStep) onLeave() else place.step = PairStep.WALLET
            PairStep.INSTRUCTIONS -> place.step = PairStep.APP
            PairStep.CODE -> {
                password.clear()
                passwordLength = 0
                codeUnlocked = false
                work.left = null
                place.step = PairStep.INSTRUCTIONS
            }
        }
    }
    // The result is routed by the screen on show, so one that ends while a rotation recreates the screen is still routed.
    val result = work.result
    LaunchedEffect(result) {
        when (result) {
            null -> return@LaunchedEffect
            // A check that ends after the app left the foreground does not unlock the code, as the lock on leaving has already run. Nor does
            // one that ends once the password step is no longer shown.
            PasswordCheck.Accepted ->
                if (passwordAsked && work.noStopSinceCheck && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) codeUnlocked = true
            PasswordCheck.Rejected, PasswordCheck.Delayed, PasswordCheck.Cancelled -> if (passwordAsked) work.left = result
            PasswordCheck.Erased -> onErased()
            PasswordCheck.Unavailable -> onUnavailable()
        }
        work.routed()
    }
    fun submitPassword() {
        if (checking || password.isEmpty()) return
        val entered = password.toCharArray()
        password.clear()
        passwordLength = 0
        work.check(checkPassword, entered)
    }
    BackHandler { back() }
    var triesLeft by remember { mutableStateOf<Int?>(null) }
    val awaitingPassword = passwordAsked && !checking
    // The tries left are read each time the App Password is asked, so the warning counts the wrong tries just made (#3701).
    LaunchedEffect(awaitingPassword) { if (awaitingPassword) triesLeft = triesBeforeErase() }
    if (passwordAsked) {
        // The App Password step, as Show Secret asks it. It is the code's step, so it reads step 4 of 4 like the code does.
        PasswordStep(
            busy = checking,
            length = passwordLength,
            onKey = { c ->
                if (!checking && password.append(c)) passwordLength = password.length
            },
            onBackspace = {
                if (!checking) {
                    password.backspace()
                    passwordLength = password.length
                }
            },
            onSubmit = { submitPassword() },
            onBack = { back() },
            modifier = modifier,
            title = PAIR_TITLE,
            prompt = PAIR_PASSWORD_PROMPT,
            stepCount = PairStep.entries.size,
            step = PairStep.CODE.ordinal + 1,
            warning = triesLeft?.let(::eraseWarning),
            refused = work.left == PasswordCheck.Rejected,
            cancelled = work.left == PasswordCheck.Cancelled,
            waitMs = rememberDelayLeft(work.left == PasswordCheck.Delayed, waitRemainingMs),
        )
    } else {
        PairWizardScreen(
            step = step,
            wallets = wallets,
            profiles = profiles,
            accounts = accounts,
            wallet = chosen,
            format = format,
            walletEntry = format?.walletName?.let { name -> walletEntries.firstOrNull { it.name == name } },
            code = code,
            onPickWallet = { picked ->
                place.walletId = picked.id
                place.step = PairStep.APP
            },
            onPickFormat = { picked ->
                place.format = picked
                place.step = PairStep.INSTRUCTIONS
            },
            onShowCode = { place.step = PairStep.CODE },
            onDone = onDone,
            onOpenApps = { chosen?.let { onOpenApps(it.id) } },
            onBack = { back() },
            modifier = modifier,
        )
    }
}

/** What the code step of a pairing shows: its frames, or a notice in their place. */
internal sealed interface PairCode {
    class Frames(val frames: List<String>) : PairCode

    /** The App the code needs is not installed in the chosen wallet. */
    class Missing(val app: WalletApp) : PairCode

    /** No App is installed in the chosen wallet, so Lumio has no account to pair. */
    data object NoApps : PairCode
}

/**
 * The wizard's screen for one [step]: the title, the step indicator, the step's content and its action button. It holds no
 * state of its own, so every step can be shown on its own.
 */
@Composable
internal fun PairWizardScreen(
    step: PairStep,
    wallets: List<WalletMeta>,
    profiles: Map<String, WalletProfile>,
    accounts: Map<String, Int> = emptyMap(),
    wallet: WalletMeta?,
    format: PairFormat?,
    /** The Wallet Entry of the chosen online wallet, or null when the registry has none. Its note shows on the instructions step. */
    walletEntry: WalletEntry? = null,
    /** What the code step shows: its frames, or a notice in their place. Null while the code is not asked for or is still being read. */
    code: PairCode? = null,
    onPickWallet: (WalletMeta) -> Unit,
    onPickFormat: (PairFormat) -> Unit,
    onShowCode: () -> Unit,
    onDone: () -> Unit,
    onOpenApps: () -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val action: (@Composable ColumnScope.() -> Unit)? = when (step) {
        PairStep.INSTRUCTIONS -> {
            {
                PillButton(
                    text = "Show Code",
                    onClick = onShowCode,
                    accent = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        // A notice has no code to be done with, so its Done is left out.
        PairStep.CODE -> if (code == null || code is PairCode.Frames) {
            { PillButton(text = "Done", onClick = onDone, accent = true, modifier = Modifier.fillMaxWidth()) }
        } else {
            null
        }
        else -> null
    }
    LenslyScreen(
        title = PAIR_TITLE,
        modifier = modifier,
        onBack = onBack,
        // Every step scrolls under its step line, the code too, as the approved frames draw them.
        scrollable = true,
        bottomAction = action,
    ) {
        PairStepIndicator(step = step)
        Spacer(Modifier.height(ClearAirSpacing.sm))
        // Under reduced motion a step replaces the one before it at once, with no slide, fade or size change.
        val reduced = LocalReducedMotion.current
        AnimatedContent(
            targetState = step,
            modifier = Modifier.fillMaxWidth(),
            transitionSpec = {
                if (reduced) return@AnimatedContent (EnterTransition.None togetherWith ExitTransition.None).using(null)
                val forward = targetState > initialState
                val enter = fadeIn(tween(STEP_ENTER_MS)) +
                    slideInHorizontally(tween(STEP_ENTER_MS)) { if (forward) it / 8 else -it / 8 }
                val exit = fadeOut(tween(STEP_EXIT_MS)) +
                    slideOutHorizontally(tween(STEP_EXIT_MS)) { if (forward) -it / 8 else it / 8 }
                enter togetherWith exit
            },
            label = "pair-step",
        ) { shown ->
            Column(modifier = Modifier.fillMaxWidth()) {
                when (shown) {
                    PairStep.WALLET -> WalletStep(wallets = wallets, profiles = profiles, accounts = accounts, onPick = onPickWallet)
                    PairStep.APP ->
                        if (wallet?.kind == WalletKind.SINGLE_KEY) SingleKeyNotice() else FormatStep(onPick = onPickFormat)
                    PairStep.INSTRUCTIONS -> InstructionsStep(format = format, walletEntry = walletEntry)
                    PairStep.CODE -> when (code) {
                        is PairCode.Missing -> AppMissingNotice(
                            title = "${code.app.label} Is Not Installed",
                            message = "Rabby and MetaMask pair through the ${code.app.label} app. Install it on this wallet to show the code.",
                            onOpenApps = onOpenApps,
                        )
                        PairCode.NoApps -> AppMissingNotice(
                            title = "No App Is Installed",
                            message = "Lumio pairs the Apps of this wallet. Install one on this wallet to show the code.",
                            onOpenApps = onOpenApps,
                        )
                        is PairCode.Frames -> CodeStep(format = format, frames = code.frames)
                        null -> CodeStep(format = format, frames = null)
                    }
                }
            }
        }
        Spacer(Modifier.height(ClearAirSpacing.md))
    }
}

/** Four segments, one per step, then "STEP N OF 4" under them. The segments up to the current step fill, and the fill animates as the owner moves on. */
@Composable
private fun PairStepIndicator(step: PairStep) {
    val colors = MaterialTheme.colorScheme
    val hairline = LocalLenslyClearPalette.current?.hairline ?: colors.outlineVariant
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(SEGMENT_GAP)) {
            PairStep.entries.forEach { segment ->
                val colour by animateColorAsState(
                    targetValue = if (segment <= step) colors.onSurface else hairline,
                    label = "pair-segment",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(SEGMENT_HEIGHT)
                        .clip(RoundedCornerShape(2.dp))
                        .background(colour),
                )
            }
        }
        Spacer(Modifier.height(ClearAirSpacing.xs))
        WalletEyebrow("Step ${step.ordinal + 1} of ${PairStep.entries.size}")
    }
}

/** The lead line of a step: running text in the secondary ink. */
@Composable
private fun Lead(text: String) {
    Text(text = text, style = ClearAirType.body.fullLine(), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The colour of the hairlines and of the edge of a tag: the hairline of the Lensly look. */
@Composable
private fun hairlineColour(): Color = LocalLenslyClearPalette.current?.hairline ?: MaterialTheme.colorScheme.outlineVariant

/** A line under the top of a row, which starts [inset] in from the row's start and ends at its end. */
private fun Modifier.hairlineAbove(colour: Color, inset: Dp, visible: Boolean): Modifier = if (!visible) this else drawBehind {
    drawLine(colour, Offset(inset.toPx(), 0f), Offset(size.width, 0f), strokeWidth = 1.dp.toPx())
}

/** A tag: a 6 dp outline around a caption, in [colour] and with an edge of [edge]. */
@Composable
private fun Tag(text: String, colour: Color, edge: Color, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = ClearAirType.caption.fullLine(),
        color = colour,
        modifier = modifier
            .border(1.dp, edge, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp),
    )
}

/** The arrow at the end of a row that opens something. */
@Composable
private fun RowArrow() {
    Icon(
        imageVector = KitIcons.Arrow,
        contentDescription = null,
        tint = LocalLenslyClearPalette.current?.ink3 ?: MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
    )
}

/** Step one: the wallet to pair. Each wallet is a plain row, and a tap chooses it. */
@Composable
private fun WalletStep(
    wallets: List<WalletMeta>,
    profiles: Map<String, WalletProfile>,
    accounts: Map<String, Int>,
    onPick: (WalletMeta) -> Unit,
) {
    Lead("Choose the wallet you are pairing. Only its public account key is shared.")
    Spacer(Modifier.height(ClearAirSpacing.xs))
    if (wallets.isEmpty()) {
        Text(
            text = "There are no wallets to pair yet. Create or restore one first.",
            style = ClearAirType.body.fullLine(),
            color = MaterialTheme.colorScheme.onSurface,
        )
        return
    }
    wallets.forEachIndexed { position, wallet ->
        PairWalletRow(
            wallet = wallet,
            profile = profiles[wallet.id] ?: WalletProfile(),
            accounts = accounts[wallet.id] ?: 0,
            position = position,
            first = position == 0,
            onClick = { onPick(wallet) },
        )
    }
}

/** One wallet to pair: its avatar, its name, its accounts and master fingerprint, its kind as a tag, and an arrow. It dims while pressed and plays the key haptic. */
@Composable
private fun PairWalletRow(
    wallet: WalletMeta,
    profile: WalletProfile,
    accounts: Int,
    position: Int,
    first: Boolean,
    onClick: () -> Unit,
) {
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val hairline = hairlineColour()
    val identity = visualIdentity(profile.colour, profile.icon, position)
    val fingerprint = wallet.masterFingerprintHex?.let { "master ${it.uppercase()}" }
    val details = listOfNotNull(accountCountLabel(accounts), fingerprint).joinToString(" · ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(WALLET_CARD_TAG)
            .heightIn(min = ROW_MIN_HEIGHT)
            .pressFeedback(interaction, enabled = true)
            .hairlineAbove(hairline, inset = ROW_LEAD_INSET, visible = !first)
            .tapHaptic(haptics)
            .clickable(
                role = Role.Button,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = ClearAirSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProfileAvatar(identity = identity, size = AVATAR_SIZE)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = wallet.name, style = ClearAirType.rowTitle.fullLine(), color = colors.onSurface)
            Text(text = details, style = ClearAirType.caption.fullLine(), color = colors.onSurfaceVariant)
            Tag(
                text = if (wallet.kind == WalletKind.SINGLE_KEY) "Single Key" else "Mnemonic",
                colour = colors.onSurfaceVariant,
                edge = hairline,
                modifier = Modifier.padding(top = ClearAirSpacing.xxs),
            )
        }
        RowArrow()
    }
}

/** Step two: the online wallet being paired. The app never guesses it. */
@Composable
private fun FormatStep(onPick: (PairFormat) -> Unit) {
    Lead("Choose the online wallet you are pairing with. Each one has its own steps.")
    Spacer(Modifier.height(ClearAirSpacing.xs))
    PairFormat.entries.forEachIndexed { position, format ->
        PairOptionRow(format = format, first = position == 0, onClick = { onPick(format) })
    }
}

/**
 * Step two for a Single Key. Pairing hands an online wallet an account's extended public key and derivation path, and a single
 * key has neither, so no code is shown. Signing does not need pairing: SIGN reads a request that names the wallet's address.
 */
@Composable
private fun SingleKeyNotice() {
    Spacer(Modifier.height(ClearAirSpacing.xxs))
    PairNote(
        title = "Cannot Be Paired",
        message = "Pairing shares an account's extended public key and derivation path, and a single key has " +
            "neither. An online wallet that pairs by extended public key cannot watch it.",
        warning = true,
    )
    Spacer(Modifier.height(ClearAirSpacing.md))
    Text(
        text = "To sign with this key, open SIGN on this wallet and scan a request that names its address.",
        style = ClearAirType.body.fullLine(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * The note of a pairing step: an outline icon, a [title] and the [message]. A warning is the spark at 16% over the page with no edge, and
 * information is the raised fill. It is a polite live region, so TalkBack announces it when it appears.
 */
@Composable
private fun PairNote(title: String, message: String, warning: Boolean) {
    val clear = LocalLenslyClearPalette.current
    val colors = MaterialTheme.colorScheme
    val caution = clear?.sparkText ?: LocalLumenPalette.current.warning
    val accent = if (warning) caution else colors.onSurfaceVariant
    val fill = if (warning) (clear?.spark ?: caution).copy(alpha = NOTE_WASH).compositeOver(colors.background) else colors.surfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(fill)
            .padding(horizontal = 14.dp, vertical = ClearAirSpacing.sm)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (warning) KitIcons.Warning else KitIcons.Info,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.padding(top = 1.dp).size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = ClearAirType.rowTitle.fullLine(), color = if (warning) caution else colors.onSurface)
            Text(text = message, style = ClearAirType.small.fullLine(), color = colors.onSurface)
        }
    }
}

/**
 * The code step of a wallet whose Apps cannot give the code: the App it needs is missing, Ethereum for Rabby and MetaMask, or no App is
 * installed for Lumio. Nothing is installed from here: the owner opens the wallet's Apps and installs it there, so an App is never added
 * by a pairing.
 */
@Composable
private fun AppMissingNotice(title: String, message: String, onOpenApps: () -> Unit) {
    Spacer(Modifier.height(ClearAirSpacing.xxs))
    PairNote(title = title, message = message, warning = false)
    Spacer(Modifier.height(ClearAirSpacing.xs))
    LumioTextAction(text = "Open Apps", onClick = onOpenApps, flush = true)
}

/** Step three: the steps for the chosen app, with a drawing of one phone scanning the other, and its Wallet Entry note. */
@Composable
private fun InstructionsStep(format: PairFormat?, walletEntry: WalletEntry?) {
    PairIllustration(modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(ClearAirSpacing.md))
    if (format == null) return
    Text(
        text = stringResource(format.instructionRes),
        style = ClearAirType.rowTitle.fullLine(),
        color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(Modifier.height(ClearAirSpacing.xs))
    Text(
        text = "Then tap Show Code, and hold the camera of your online wallet over the code on this screen.",
        style = ClearAirType.body.fullLine(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (walletEntry != null) {
        Spacer(Modifier.height(ClearAirSpacing.md))
        WalletEntryNote(entry = walletEntry)
    }
}

/**
 * The Wallet Entry review note for the chosen online wallet: the support statement, the code formats the vault reads and writes,
 * and the known limitations. It is the owner's reading before pairing, not a condition for it.
 */
@Composable
private fun WalletEntryNote(entry: WalletEntry) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceVariant)
            .padding(horizontal = ClearAirSpacing.md, vertical = 14.dp),
    ) {
        // The eyebrow is in capitals on screen and reads "Wallet Entry" to TalkBack and to a test, as the text always was.
        Text(
            text = "WALLET ENTRY",
            style = ClearAirType.eyebrow.fullLine(),
            color = colors.onSurfaceVariant,
            modifier = Modifier.clearAndSetSemantics { text = AnnotatedString("Wallet Entry") },
        )
        Text(
            text = entry.name,
            style = ClearAirType.rowTitle.fullLine(),
            color = colors.onSurface,
            modifier = Modifier.padding(top = ClearAirSpacing.xxs),
        )
        Text(
            text = entry.note,
            style = ClearAirType.small.fullLine(),
            color = colors.onSurface,
            modifier = Modifier.padding(top = ClearAirSpacing.xs),
        )
        Text(
            text = "Formats: ${entry.formats.joinToString(", ")}. Apps: ${entry.ecosystems.joinToString(", ")}.",
            style = ClearAirType.small.fullLine(),
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(top = ClearAirSpacing.xs),
        )
        Text(
            text = "Known limitations: ${entry.limitations}",
            style = ClearAirType.small.fullLine(),
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(top = ClearAirSpacing.xs),
        )
    }
}

/**
 * Step four: the code the online wallet reads, animated when it has several parts, under the steps of the online wallet. Until the parts
 * are ready, it says so.
 */
@Composable
private fun CodeStep(format: PairFormat?, frames: List<String>?) {
    if (format != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AddressIcon(size = 18.dp, modifier = Modifier.padding(top = 2.dp))
            Text(
                text = stringResource(format.instructionRes),
                modifier = Modifier.weight(1f),
                style = ClearAirType.body.fullLine(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(ClearAirSpacing.md))
    }
    if (frames == null) {
        LoadingState(label = "Preparing Code")
    } else {
        AnimatedQr(parts = frames, modifier = Modifier.fillMaxWidth())
    }
}

/** One online wallet to pair with: its name, its steps, and an arrow. It dims while pressed and plays the key haptic. */
@Composable
private fun PairOptionRow(format: PairFormat, first: Boolean, onClick: () -> Unit) {
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val hairline = hairlineColour()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ROW_MIN_HEIGHT)
            .pressFeedback(interaction, enabled = true)
            .hairlineAbove(hairline, inset = 0.dp, visible = !first)
            .tapHaptic(haptics)
            .clickable(
                role = Role.Button,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = ClearAirSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            if (format.recommended) {
                val caution = LocalLenslyClearPalette.current?.sparkText ?: LocalLumenPalette.current.warning
                Tag(
                    text = stringResource(R.string.pair_format_recommended),
                    colour = caution,
                    edge = caution,
                    modifier = Modifier.padding(bottom = ClearAirSpacing.xxs),
                )
            }
            Text(text = stringResource(format.labelRes), style = ClearAirType.rowTitle.fullLine(), color = colors.onSurface)
            Text(text = stringResource(format.instructionRes), style = ClearAirType.caption.fullLine(), color = colors.onSurfaceVariant)
        }
        RowArrow()
    }
}

/** A pairing screen that is still reading its data: the frame with a centred loading state. */
@Composable
internal fun PairLoading(label: String, onBack: () -> Unit) {
    LenslyScreen(
        title = PAIR_TITLE,
        onBack = onBack,
        scrollable = false,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            LoadingState(label = label)
        }
    }
}

private val SEGMENT_HEIGHT = 3.dp
private val SEGMENT_GAP = 6.dp
private val ROW_MIN_HEIGHT = 62.dp
private val AVATAR_SIZE = 36.dp

/** Where a row's hairline starts: the avatar's width and the gap after it. */
private val ROW_LEAD_INSET = 48.dp

/** The share of the caution colour in a warning note's fill, over the page colour. */
private const val NOTE_WASH = 0.16f
