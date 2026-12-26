package app.lumio.ui.settings

import app.lensly.ui.navigation.rememberDelayLeft
import app.lumio.DebugDemoData
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lensly.ui.components.BottomSlot
import app.lensly.ui.components.KeyboardHost
import app.lensly.ui.components.SecureKeyboard
import app.lensly.ui.gate.DEVICE_CHECK_NOTICE
import app.lensly.ui.gate.MIN_PASSWORD_LENGTH
import app.lensly.ui.gate.WRITE_DECLINED_NOTICE
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.PasswordChange
import app.lumio.PasswordWork
import app.lumio.R
import app.lumio.ui.gate.WaitLine
import app.lumio.zeroingAfter
import app.lumio.ui.firstrun.NewPasswordProblem
import app.lumio.ui.firstrun.policyMessage
import app.lumio.ui.kit.ClearAirEyeToggle
import app.lumio.ui.gate.EraseWarning
import app.lumio.ui.kit.ClearAirKeyboardField
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.TypedPassword

/** The words of the three-field password page: Change Password is the App Password's change, and Duress Password sets the second password. [warning] is a string resource shown under [intro]. */
data class PasswordFormCopy(
    val title: String,
    val newLabel: String,
    val repeatLabel: String,
    val button: String,
    val intro: String? = null,
    @StringRes val warning: Int? = null,
) {
    companion object {
        val Change = PasswordFormCopy(
            title = "Change Password",
            newLabel = "New Password",
            repeatLabel = "Repeat New Password",
            button = "Change Password",
        )
        val Duress = PasswordFormCopy(
            title = "Duress Password",
            newLabel = "Duress Password",
            repeatLabel = "Repeat Duress Password",
            button = "Set Duress Password",
            intro = "It opens an empty Lumio if you're forced to unlock. It must differ from your Lumio password.",
            warning = R.string.duress_password_warning,
        )
    }
}

/**
 * Change Password, the App Password's change in Settings → Security: the current password, then the new one and its repeat. The three are typed on
 * Lumio's own keyboard, as at the gate, never on the system keyboard (#3658): a tap on a field shows the keyboard for it, and Done moves to the next
 * field, or submits from the last. The capsule stays off until all three fields are filled, and a hint under the fields says so. A problem shows on the
 * field it belongs to, in the gate's words. Once the next wrong current password can erase the vault, the tries left show under the current password
 * in the gate's words (#3657): [triesLeft] reads them when the page shows and after each check. After a try made during a Failure Delay the wait shows
 * there too, read through [waitRemainingMs] and counted down (#4339). [onSubmit] runs the change, [onChanged] leaves the page once it is made, and
 * [onLocked] and [onUnavailable] take the owner to the gate's answer for a vault that cannot be used, and [onErased] leaves as every erase
 * does. [onBack] leaves the page, and Back and the lock icon do nothing while the check or the change runs. A rotation keeps the fields and
 * the running work, and the outcome is still shown or routed (#3602). [copy] turns the page into the Duress Password's set, which asks for the
 * current password in the same way. The fields hold the passwords in zeroable buffers, never in Strings (#3720): [onSubmit] gets copies of the
 * three, which the page zeroes once it returns.
 */
@Composable
fun ChangePasswordSettingsPage(
    offline: String?,
    onSubmit: suspend (current: CharArray, password: CharArray, repeat: CharArray) -> PasswordChange,
    onChanged: () -> Unit,
    onLocked: () -> Unit,
    onUnavailable: () -> Unit,
    onErased: () -> Unit,
    onBack: () -> Unit,
    onLock: () -> Unit,
    triesLeft: suspend () -> Int?,
    copy: PasswordFormCopy = PasswordFormCopy.Change,
    waitRemainingMs: suspend () -> Long = { 0L },
) {
    val palette = LocalClearAirPalette.current
    // The fields, the running check or change and its outcome live in the page's back stack entry, so a rotation keeps them (#3602).
    val work = viewModel {
        PasswordWork<PasswordChange, PasswordChange>(
            DebugDemoData.text("current").toCharArray(),
            DebugDemoData.text("new").toCharArray(),
            DebugDemoData.text("repeat").toCharArray(),
        )
    }
    var shown by remember { mutableStateOf(false) }
    // The field the keyboard types into, or null while the keyboard is hidden.
    var typing by rememberSaveable { mutableStateOf<PasswordField?>(null) }
    var tries by remember { mutableStateOf<Int?>(null) }
    // Read when the page shows and each time a check ends, so the warning counts the wrong try just made.
    LaunchedEffect(work.busy) { if (!work.busy) tries = triesLeft() }
    // What the last submit found and left on the page. Editing a field clears it, so an old problem does not stay on screen.
    val problem = work.problem
    val filled = work.current.isNotEmpty() && work.password.isNotEmpty() && work.repeat.isNotEmpty()
    val refused = (problem as? PasswordChange.NewPassword)?.problem

    // Back and the lock icon do not leave while the check or the change runs: only this page reads its outcome, so leaving would drop it
    // (#3593). busy is read at the press, not from the last composition, so a press in the frame the work starts is held too.
    val back: () -> Unit = { if (!work.busy) onBack() }
    val lock: () -> Unit = { if (!work.busy) onLock() }
    BackHandler(onBack = back)

    // The outcome is shown or routed by the page on show, so one that ends while a rotation recreates the page is still shown or routed.
    val ended = work.ended
    LaunchedEffect(ended) {
        val outcome = ended?.value ?: return@LaunchedEffect
        // A wrong current password keeps the three fields as they were typed, so the owner corrects the one that is wrong. So does a try made
        // during a Failure Delay, which judged none of them.
        if (outcome != PasswordChange.WrongCurrent && outcome != PasswordChange.Delayed) work.clearFields()
        when (outcome) {
            PasswordChange.Changed -> onChanged()
            PasswordChange.Locked -> onLocked()
            PasswordChange.Unavailable -> onUnavailable()
            PasswordChange.Erased -> onErased()
            else -> work.problem = outcome
        }
        work.taken()
    }

    fun submit() {
        typing = null
        if (work.busy || !filled) return
        work.problem = null
        val current = work.current.toCharArray()
        val password = work.password.toCharArray()
        val repeat = work.repeat.toCharArray()
        work.start { zeroingAfter(current, password, repeat) { onSubmit(current, password, repeat) } }
    }

    fun edit(change: TypedPassword.() -> Unit) {
        val field = when (typing) {
            PasswordField.Current -> work.current
            PasswordField.New -> work.password
            PasswordField.Repeat -> work.repeat
            null -> return
        }
        field.change()
        // The wait runs on whatever is typed.
        if (work.problem != PasswordChange.Delayed) work.problem = null
    }

    KeyboardHost(focused = typing != null, onUnfocus = { typing = null }) {
        SettingsFrame(
            title = copy.title,
            offline = offline,
            onBack = back,
            onLock = lock,
            footer = {
                Column {
                    BottomSlot(visible = typing != null) {
                        SecureKeyboard(
                            onKey = { c -> edit { type(c) } },
                            onBackspace = { edit { backspace() } },
                            onDone = {
                                when (typing) {
                                    PasswordField.Current -> typing = PasswordField.New
                                    PasswordField.New -> typing = PasswordField.Repeat
                                    else -> submit()
                                }
                            },
                            enabled = !work.busy,
                        )
                    }
                }
            },
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter)) {
                copy.intro?.let {
                    Text(text = it, style = ClearAirType.body, color = palette.ink2)
                    Spacer(Modifier.height(ClearAirSpacing.sm))
                }
                copy.warning?.let {
                    Text(text = stringResource(it), style = ClearAirType.body, color = palette.ink2)
                }
                if (copy.intro != null || copy.warning != null) Spacer(Modifier.height(ClearAirSpacing.lg))
                ClearAirKeyboardField(
                    label = "Current Password",
                    value = work.current,
                    focused = typing == PasswordField.Current,
                    onFocus = { typing = PasswordField.Current },
                    masked = !shown,
                    error = when (problem) {
                        PasswordChange.WrongCurrent -> WRONG_CURRENT_PASSWORD
                        PasswordChange.Cancelled -> DEVICE_CHECK_NOTICE
                        PasswordChange.WriteDeclined -> WRITE_DECLINED_NOTICE
                        else -> null
                    },
                    trailing = { ClearAirEyeToggle(shown = shown, field = "Current Password", onToggle = { shown = !shown }) },
                )
                WaitLine(rememberDelayLeft(problem == PasswordChange.Delayed, waitRemainingMs))
                tries?.let {
                    Spacer(Modifier.height(ClearAirSpacing.xs))
                    EraseWarning(it)
                }
                Spacer(Modifier.height(ClearAirSpacing.lg))
                ClearAirKeyboardField(
                    label = copy.newLabel,
                    value = work.password,
                    focused = typing == PasswordField.New,
                    onFocus = { typing = PasswordField.New },
                    placeholder = "At least $MIN_PASSWORD_LENGTH characters",
                    masked = !shown,
                    error = policyMessage(refused),
                    trailing = { ClearAirEyeToggle(shown = shown, field = copy.newLabel, onToggle = { shown = !shown }) },
                )
                Spacer(Modifier.height(ClearAirSpacing.lg))
                ClearAirKeyboardField(
                    label = copy.repeatLabel,
                    value = work.repeat,
                    focused = typing == PasswordField.Repeat,
                    onFocus = { typing = PasswordField.Repeat },
                    masked = !shown,
                    error = if (refused == NewPasswordProblem.Mismatch) "The passwords don't match" else null,
                    trailing = { ClearAirEyeToggle(shown = shown, field = copy.repeatLabel, onToggle = { shown = !shown }) },
                )
                Spacer(Modifier.height(ClearAirSpacing.lg))
                if (!filled) {
                    Text(text = "Fill in all three fields to continue", style = ClearAirType.body, color = palette.ink2)
                    Spacer(Modifier.height(ClearAirSpacing.xs))
                }
                ClearAirPrimaryButton(
                    text = copy.button,
                    onClick = { submit() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = filled && !work.busy,
                )
            }
        }
    }
}

/** The three fields of the page, for the keyboard to type into. */
private enum class PasswordField { Current, New, Repeat }
