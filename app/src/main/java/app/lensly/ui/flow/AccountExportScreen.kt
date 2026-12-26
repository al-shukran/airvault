package app.lensly.ui.flow

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lensly.app.export.AccountExportView
import app.lensly.ui.components.AddressIcon
import app.lensly.ui.components.AddressText
import app.lensly.ui.components.ChainIcon
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.pressFeedback
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.navigation.rememberDelayLeft
import app.lensly.ui.qr.AnimatedQr
import app.lensly.ui.theme.ClearAirCapsule
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.wallet.PasswordStep
import app.lensly.ui.wallet.WalletEyebrow

private const val PUBLIC_LABEL = "Public — safe to share"
private const val EXPORT_PASSWORD_PROMPT = "Enter your Application Password to show the export."

/** The title of an export of [count] accounts: one account, or several. */
private fun exportTitle(count: Int): String = if (count == 1) "Export Account" else "Export $count Accounts"

/**
 * EXPORT of one account, or of a selection of accounts as one sequence. Each account is one step: its code, animated when its key
 * takes more than one frame, with its address and derivation path under it. With several accounts, "Account 2 of 5" sits above the
 * code and NEXT moves on, and DONE follows the last. CODE and TEXT switch between that code and a plain-text view of every field, in
 * full. Public data only, labelled as safe to share.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccountExportScreen(
    accounts: List<AccountExportView>,
    onDone: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var step by rememberSaveable { mutableStateOf(0) }
    var showText by rememberSaveable { mutableStateOf(false) }
    val last = accounts.lastIndex
    val current = accounts[step.coerceIn(0, last)]
    LenslyScreen(
        title = exportTitle(accounts.size),
        modifier = modifier,
        onBack = onBack,
        scrollable = false,
        bottomAction = {
            PillButton(
                text = if (step >= last) "Done" else "Next",
                onClick = { if (step >= last) onDone() else step++ },
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        Spacer(Modifier.height(ClearAirSpacing.xxs))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(ClearAirSpacing.xxs),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            AddressIcon(size = 18.dp)
            Text(text = PUBLIC_LABEL, style = ClearAirType.body.fullLine(), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (accounts.size > 1) {
                Spacer(Modifier.weight(1f))
                WalletEyebrow("Account ${step + 1} of ${accounts.size}")
            }
        }
        Spacer(Modifier.height(ClearAirSpacing.xxs))
        Row(horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs)) {
            ExportChip(text = "Code", chosen = !showText, onClick = { showText = false })
            ExportChip(text = "Text", chosen = showText, onClick = { showText = true })
        }
        if (showText) {
            AccountFields(current, modifier = Modifier.weight(1f))
        } else {
            Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                Spacer(Modifier.height(ClearAirSpacing.sm))
                // A Single Key's code is its address in letter case, so it is encoded as written. A Mnemonic code is already uppercase UR.
                AnimatedQr(
                    parts = current.parts,
                    modifier = Modifier.fillMaxWidth(),
                    keepCase = current.derivationPath == null,
                    centreLogo = { logoSize -> ChainIcon(network = null, size = logoSize) },
                )
                Spacer(Modifier.height(ClearAirSpacing.xs))
                AccountAddressDetails(address = current.address, derivationPath = current.derivationPath)
            }
        }
    }
}

/**
 * The export of [count] accounts, behind the App Password, as the pairing code is. Nothing of it is loaded or composed until
 * [checkPassword] accepts the password: [load] runs then. The export locks again when the owner leaves it or the app leaves the
 * foreground. An unavailable vault leaves through [onUnavailable], and a check that erased the vault through [onErased]. The check is held by
 * [PasswordCheckWork], so a rotation still routes its outcome (#3608). [triesBeforeErase] is read each time the password is asked, and the step
 * warns of the tries left before the erase in the gate's words (#3701). [waitRemainingMs] is the wait shown after a try made during a Failure Delay.
 */
@Composable
internal fun AccountExportGate(
    count: Int,
    checkPassword: suspend (CharArray) -> PasswordCheck,
    load: suspend () -> List<AccountExportView>,
    onUnavailable: () -> Unit,
    onErased: () -> Unit,
    onDone: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    triesBeforeErase: suspend () -> Int? = { null },
    waitRemainingMs: suspend () -> Long = { 0L },
) {
    var unlocked by remember { mutableStateOf(false) }
    val accounts by produceState<List<AccountExportView>?>(initialValue = null, unlocked) {
        value = if (unlocked) load() else null
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val password = remember { PasswordBuffer() }
    var passwordLength by remember { mutableIntStateOf(0) }
    val work = viewModel { PasswordCheckWork() }
    val checking = work.checking
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                password.clear()
                passwordLength = 0
                unlocked = false
                work.stopped()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            password.clear()
        }
    }
    // The result is routed by the screen on show, so one that ends while a rotation recreates the screen is still routed.
    val result = work.result
    LaunchedEffect(result) {
        when (result) {
            null -> return@LaunchedEffect
            // A check that ends after the app left the foreground does not unlock the export, as the lock on leaving has already run.
            PasswordCheck.Accepted ->
                if (work.noStopSinceCheck && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) unlocked = true
            PasswordCheck.Rejected, PasswordCheck.Delayed, PasswordCheck.Cancelled -> work.left = result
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
    var triesLeft by remember { mutableStateOf<Int?>(null) }
    // The tries left are read each time the App Password is asked, so the warning counts the wrong tries just made (#3701).
    LaunchedEffect(checking, unlocked) { if (!checking && !unlocked) triesLeft = triesBeforeErase() }
    if (unlocked) {
        accounts?.let { AccountExportScreen(accounts = it, onDone = onDone, onBack = onBack, modifier = modifier) }
    } else {
        PasswordStep(
            busy = checking,
            length = passwordLength,
            onKey = { c -> if (!checking && password.append(c)) passwordLength = password.length },
            onBackspace = {
                if (!checking) {
                    password.backspace()
                    passwordLength = password.length
                }
            },
            onSubmit = { submitPassword() },
            onBack = { if (!checking) onBack() },
            modifier = modifier,
            title = exportTitle(count),
            prompt = EXPORT_PASSWORD_PROMPT,
            stepCount = 2,
            step = 1,
            warning = triesLeft?.let(::eraseWarning),
            refused = work.left == PasswordCheck.Rejected,
            cancelled = work.left == PasswordCheck.Cancelled,
            waitMs = rememberDelayLeft(work.left == PasswordCheck.Delayed, waitRemainingMs),
        )
    }
}

/**
 * One of the two chips that switch the export between its code and its text: a 36 dp capsule in a 48 dp touch target, filled with the primary colour
 * when [chosen] and edged with the hairline when not. It dims while pressed and plays the key haptic.
 */
@Composable
private fun ExportChip(text: String, chosen: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    val hairline = LocalLenslyClearPalette.current?.hairline ?: colors.outlineVariant
    Box(
        modifier = Modifier
            .heightIn(min = ClearAirSpacing.touchTarget)
            .pressFeedback(interaction, enabled = true)
            .tapHaptic(haptics)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { selected = chosen },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = CHIP_HEIGHT)
                .clip(ClearAirCapsule)
                .background(if (chosen) colors.primary else Color.Transparent)
                .border(1.dp, if (chosen) colors.primary else hairline, ClearAirCapsule)
                .padding(horizontal = CHIP_PADDING, vertical = ClearAirSpacing.xxs),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = text, style = ClearAirType.label.fullLine(), color = if (chosen) colors.onPrimary else colors.onSurface, maxLines = 1)
        }
    }
}

private val CHIP_HEIGHT = 36.dp
private val CHIP_PADDING = 18.dp

/** The plain-text view: the full address, then every other field, each label over its value with a hairline under it. Nothing is cut short. */
@Composable
private fun AccountFields(account: AccountExportView, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(ClearAirSpacing.xxs))
        FieldBlock(label = "Address") {
            AddressText(address = account.address, icon = false, color = MaterialTheme.colorScheme.onSurface)
        }
        account.fields.forEach { (label, value) ->
            FieldBlock(label = label) {
                Text(
                    text = value,
                    style = ClearAirType.rowValue.fullLine().copy(fontWeight = FontWeight.Normal),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(ClearAirSpacing.sm))
    }
}

/** One field of the text view: its [label] as an eyebrow, then its value, with a hairline under it. */
@Composable
private fun FieldBlock(label: String, value: @Composable () -> Unit) {
    val hairline = LocalLenslyClearPalette.current?.hairline ?: MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind { drawLine(hairline, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx()) }
            .padding(vertical = 10.dp),
    ) {
        WalletEyebrow(label)
        value()
    }
}

/** The full address in groups of four, and the derivation path under a label when there is one. */
@Composable
private fun AccountAddressDetails(address: String, derivationPath: String?) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AddressText(
            address = address,
            icon = false,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        if (derivationPath != null) {
            Spacer(Modifier.height(ClearAirSpacing.xxs))
            WalletEyebrow("Derivation Path")
            Text(
                text = derivationPath,
                style = ClearAirType.rowValue.fullLine(),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = ClearAirSpacing.xxs),
            )
            Spacer(Modifier.height(ClearAirSpacing.sm))
        }
    }
}
