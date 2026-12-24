package app.lensly.ui.settings

import androidx.compose.ui.unit.Dp
import app.lensly.ui.gate.RefusalAnnouncement
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.components.PinnedFieldLayout
import app.lensly.ui.components.KitIcons
import app.lensly.ui.components.isShortWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.BottomSlot
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.KeyboardHost
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.LoadingState
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.ClearHintChip
import app.lensly.ui.components.ScreenHeadline
import app.lensly.ui.components.SecureKeyboard
import app.lensly.ui.gate.CheckNotices
import app.lensly.ui.gate.GateStatusLine
import app.lensly.ui.gate.MIN_PASSWORD_LENGTH
import app.lensly.ui.gate.PasswordField
import app.lensly.ui.gate.PolicyError
import app.lensly.ui.gate.WRITE_DECLINED_NOTICE
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLumenPalette
import app.lensly.ui.wallet.WalletEyebrow

/** The three entries of a change: the current password, then the new one, then the new one again. */
enum class ChangeStep { Current, New, Confirm }

/**
 * The words of the change screen. The App Password change and the Duress Password set share the screen, and differ only here.
 * The current step always asks for the password that opened this vault, so its words are the same.
 */
data class ChangeCopy(
    val title: String,
    val newHeadline: String,
    val newHint: String,
    val changedText: String,
    /** The progress row of the Confirm step, while the vault saves the new password. */
    val savingLabel: String,
    /** A warning shown under the hint on every step, or null for none. */
    val warning: String? = null,
) {
    companion object {
        val APP_PASSWORD = ChangeCopy(
            title = "Application Password",
            newHeadline = "New Password",
            newHint = "$MIN_PASSWORD_LENGTH+ characters, hard to guess",
            changedText = "The new password opens the vault now. The old one does not.",
            savingLabel = "Changing the Application Password",
        )

        val DURESS_PASSWORD = ChangeCopy(
            title = "Duress Password",
            newHeadline = "New Password",
            newHint = "$MIN_PASSWORD_LENGTH+ characters, not your Application Password",
            changedText = "The Duress Password is set. The old one does not open anything.",
            savingLabel = "Setting the Duress Password",
        )
    }
}

/**
 * What the change-password screen shows. The screen never sees a password, only its length. [error] is set only on
 * the new-password steps, where the owner can be told why a password was refused. [busy] covers a key derivation,
 * which takes about a second. [changed] is set once the vault accepts the new password. [eraseWarning] is the gate's tries-left line, shown
 * under the field of the current-password step, whose check counts a wrong try toward the erase (#3701). [cancelled] shows on that step too: the
 * device check of the last try was cancelled or failed. [waitMs] too: the wait still to run after a try made during a Failure Delay. [writeDeclined] shows on the Confirm step: the device check of the change itself was
 * declined, so nothing changed.
 */
data class ChangePasswordState(
    val step: ChangeStep = ChangeStep.Current,
    val length: Int = 0,
    val error: PolicyError? = null,
    val busy: Boolean = false,
    val changed: Boolean = false,
    val eraseWarning: String? = null,
    val cancelled: Boolean = false,
    val waitMs: Long? = null,
    val writeDeclined: Boolean = false,
)

/**
 * Change the App Password, in three steps. The current password is checked through the gate's unlock, so the
 * Failure Delay applies, and a wrong one clears the field and shows nothing, as the gate does. The new password is
 * entered twice on the in-app keyboard. [onSubmit] is the keyboard's done key, and the caller checks the policy for
 * each step.
 *
 * While [ChangePasswordState.busy] the keyboard is off and a progress row says what is running. Back does nothing then,
 * so the owner waits for the change to finish. A refused password shows its reason in a banner,
 * and a finished change shows a confirmation with DONE.
 */
@Composable
fun ChangePasswordScreen(
    state: ChangePasswordState,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    copy: ChangeCopy = ChangeCopy.APP_PASSWORD,
) {
    if (state.changed) {
        ChangedContent(copy = copy, onDone = onDone, modifier = modifier)
        return
    }
    // Each step opens with the keyboard up. A tap outside the field or the system Back hides it, and a tap on the field brings it back.
    var focused by rememberSaveable(state.step) { mutableStateOf(true) }
    KeyboardHost(focused = focused, onUnfocus = { focused = false }) {
        LenslyScreen(
            title = copy.title,
            modifier = modifier,
            // The arrow stays in place so the title does not move. It does nothing while the change runs.
            onBack = { if (!state.busy) onBack() },
            scrollable = false,
        ) {
            if (LocalLenslyClearPalette.current != null) {
                ClearBody(state = state, copy = copy, onFocus = { focused = true }, modifier = Modifier.weight(1f).fillMaxWidth())
            } else {
            // The part above the keyboard scrolls when large text makes it taller than its space, so the keyboard stays on screen. At least
            // as tall as that space, so its weighted spacers place the field as before when it fits (#3524).
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)) {
                    WalletEyebrow("Step ${state.step.ordinal + 1} of 3", modifier = Modifier.fillMaxWidth().padding(top = LenslySpacing.xs))
                    Spacer(Modifier.height(LenslySpacing.sm))
                    // A fixed height keeps the hint chip in the same place on every step.
                    Box(modifier = Modifier.fillMaxWidth().height(HEADLINE_HEIGHT)) {
                        ScreenHeadline(text = headline(state.step, copy))
                    }
                    ClearHintChip(text = hint(state.step, copy))
                    copy.warning?.let {
                        Spacer(Modifier.height(LenslySpacing.sm))
                        InlineBanner(message = it, tone = BannerTone.Warning)
                    }

                    Spacer(Modifier.weight(1f))

                    PasswordField(length = state.length, onClick = { focused = true })
                    Spacer(Modifier.height(LenslySpacing.sm))
                    StatusSlot(state = state, copy = copy)

                    Spacer(Modifier.weight(1f))
                }
            }
            }

            BottomSlot(visible = focused) {
                SecureKeyboard(
                    onKey = onKey,
                    onBackspace = onBackspace,
                    onDone = onSubmit,
                    enabled = !state.busy,
                )
            }
            Spacer(Modifier.height(LenslySpacing.md))
        }
    }
}

/** The text size from which a screen puts large-text rules in force (decision D3 of the 2026-12-11 foundation). */
private const val LARGE_TEXT_SCALE = 1.5f

/**
 * The body of the change under LenslyClearTheme: the step line, the headline, the hint chip and the warning, which scroll, above the password
 * field and its status line, which stay. At normal text the status line has a place of its own, so the field does not move when it comes and
 * goes, and at large text it takes only what it shows. At large text the warning comes above the chip, so it shows in full.
 */
@Composable
private fun ClearBody(state: ChangePasswordState, copy: ChangeCopy, onFocus: () -> Unit, modifier: Modifier) {
    val large = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
    val short = isShortWindow()
    val warning: @Composable ColumnScope.() -> Unit = {
        copy.warning?.let { InlineBanner(message = it, tone = BannerTone.Warning) }
    }
    PinnedFieldLayout(
        modifier = modifier,
        top = {
            WalletEyebrow("Step ${state.step.ordinal + 1} of 3", modifier = Modifier.fillMaxWidth().padding(top = LenslySpacing.xs))
            Spacer(Modifier.height(LenslySpacing.sm))
            ScreenHeadline(text = headline(state.step, copy))
            Spacer(Modifier.height(LenslySpacing.md))
            if (large && copy.warning != null) {
                warning()
                Spacer(Modifier.height(LenslySpacing.md))
            }
            ClearHintChip(text = hint(state.step, copy))
            if (!large && copy.warning != null) {
                Spacer(Modifier.height(LenslySpacing.md))
                warning()
            }
        },
        field = {
            // In a short window the current step's field is compact, which leaves more of the room above the keyboard to the rest.
            PasswordField(length = state.length, onClick = onFocus, compact = short && state.step == ChangeStep.Current)
            Spacer(Modifier.height(LenslySpacing.xs))
            StatusSlot(state = state, copy = copy, minHeight = if (large) 0.dp else STATUS_HEIGHT)
        },
    )
}

/**
 * The reserved line under the password field. It holds a progress row while the vault works, or the banner for a
 * refused password. It has one height, so the keyboard does not move when either comes and goes.
 */
@Composable
private fun StatusSlot(state: ChangePasswordState, copy: ChangeCopy, minHeight: Dp = STATUS_HEIGHT) {
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = minHeight),
        contentAlignment = Alignment.Center,
    ) {
        RefusalAnnouncement(refused = false, waitMs = state.waitMs)
        val error = state.error
        when {
            state.busy -> LoadingState(
                label = if (state.step == ChangeStep.Confirm) copy.savingLabel else "Checking the Password",
            )
            error != null -> InlineBanner(message = error.sentence(), tone = BannerTone.Error)
            state.step == ChangeStep.Current -> CheckNotices(cancelled = state.cancelled, warning = state.eraseWarning, waitMs = state.waitMs)
            state.writeDeclined -> GateStatusLine(text = WRITE_DECLINED_NOTICE)
        }
    }
}

@Composable
private fun ChangedContent(copy: ChangeCopy, onDone: () -> Unit, modifier: Modifier) {
    LenslyScreen(
        title = copy.title,
        modifier = modifier,
        onBack = null,
        scrollable = false,
        bottomAction = {
            PillButton(text = "Done", onClick = onDone, accent = true, modifier = Modifier.fillMaxWidth())
        },
    ) {
        val clear = LocalLenslyClearPalette.current != null
        WalletEyebrow("Complete", modifier = Modifier.fillMaxWidth().padding(top = LenslySpacing.xs))
        Spacer(Modifier.height(if (clear) 20.dp else LenslySpacing.lg))
        Icon(
            imageVector = if (clear) KitIcons.Check else Icons.Filled.Check,
            contentDescription = null,
            tint = LocalLumenPalette.current.positive,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(LenslySpacing.sm))
        ScreenHeadline(text = "Changed")
        Spacer(Modifier.height(LenslySpacing.md))
        Text(
            text = copy.changedText,
            style = if (clear) ClearAirType.body.fullLine() else MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun headline(step: ChangeStep, copy: ChangeCopy): String = when (step) {
    ChangeStep.Current -> "Current"
    ChangeStep.New -> copy.newHeadline
    ChangeStep.Confirm -> "Confirm"
}

private fun hint(step: ChangeStep, copy: ChangeCopy): String = when (step) {
    ChangeStep.Current -> "Your password now"
    ChangeStep.New -> copy.newHint
    ChangeStep.Confirm -> "Type the new password again"
}

/** The sentence the owner reads when a new password is refused. */
private fun PolicyError.sentence(): String = when (this) {
    PolicyError.TooShort -> "Use $MIN_PASSWORD_LENGTH or more characters."
    PolicyError.TooWeak -> "Too easy to guess. Add more variety."
    PolicyError.Mismatch -> "The two passwords do not match. Try again."
    PolicyError.SameAsApp -> "That is the Application Password. Choose another."
}

private val HEADLINE_HEIGHT = 136.dp
private val STATUS_HEIGHT = 88.dp
