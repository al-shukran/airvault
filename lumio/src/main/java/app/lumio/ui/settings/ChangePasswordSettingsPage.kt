package app.lumio.ui.settings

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lensly.ui.gate.MIN_PASSWORD_LENGTH
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.PasswordChange
import app.lumio.PasswordWork
import app.lumio.R
import app.lumio.ui.firstrun.NewPasswordProblem
import app.lumio.ui.firstrun.policyMessage
import app.lumio.ui.kit.ClearAirEyeToggle
import app.lumio.ui.kit.ClearAirField
import app.lumio.ui.kit.ClearAirPrimaryButton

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
 * Change Password, the App Password's change in Settings → Security: the current password, then the new one and its repeat. The capsule stays off
 * until all three fields are filled, and a hint under the fields says so. A problem shows on the field it belongs to, in the gate's words, and a
 * wrong current password never says how close a lockout is. [onSubmit] runs the change, [onChanged] leaves the page once it is made, and
 * [onLocked] and [onUnavailable] take the owner to the gate's answer for a vault that cannot be used, and [onErased] leaves as every erase
 * does. [onBack] leaves the page, and Back and the lock icon do nothing while the check or the change runs. A rotation keeps the fields and
 * the running work, and the outcome is still shown or routed (#3602). [copy] turns the page into the Duress Password's set, which asks for the
 * current password in the same way.
 */
@Composable
fun ChangePasswordSettingsPage(
    offline: String?,
    onSubmit: suspend (current: String, password: String, repeat: String) -> PasswordChange,
    onChanged: () -> Unit,
    onLocked: () -> Unit,
    onUnavailable: () -> Unit,
    onErased: () -> Unit,
    onBack: () -> Unit,
    onLock: () -> Unit,
    copy: PasswordFormCopy = PasswordFormCopy.Change,
) {
    val palette = LocalClearAirPalette.current
    // The fields, the running check or change and its outcome live in the page's back stack entry, so a rotation keeps them (#3602).
    val work = viewModel {
        PasswordWork<PasswordChange, PasswordChange>(DebugDemoData.text("current"), DebugDemoData.text("new"), DebugDemoData.text("repeat"))
    }
    var shown by remember { mutableStateOf(false) }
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
        // A wrong current password keeps the three fields as they were typed, so the owner corrects the one that is wrong.
        if (outcome != PasswordChange.WrongCurrent) work.clearFields()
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
        if (work.busy || !filled) return
        work.problem = null
        val current = work.current
        val password = work.password
        val repeat = work.repeat
        work.start { onSubmit(current, password, repeat) }
    }

    val reveal: @Composable () -> Unit = {
        ClearAirEyeToggle(shown = shown, onToggle = { shown = !shown })
    }

    SettingsFrame(title = copy.title, offline = offline, onBack = back, onLock = lock) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter)) {
            copy.intro?.let {
                Text(text = it, style = ClearAirType.body, color = palette.ink2)
                Spacer(Modifier.height(ClearAirSpacing.sm))
            }
            copy.warning?.let {
                Text(text = stringResource(it), style = ClearAirType.body, color = palette.ink2)
            }
            if (copy.intro != null || copy.warning != null) Spacer(Modifier.height(ClearAirSpacing.lg))
            ClearAirField(
                label = "Current Password",
                value = work.current,
                onValueChange = {
                    work.current = it
                    work.problem = null
                },
                keyboard = KeyboardType.Password,
                masked = !shown,
                error = if (problem == PasswordChange.WrongCurrent) WRONG_CURRENT_PASSWORD else null,
                trailing = reveal,
            )
            Spacer(Modifier.height(ClearAirSpacing.lg))
            ClearAirField(
                label = copy.newLabel,
                value = work.password,
                onValueChange = {
                    work.password = it
                    work.problem = null
                },
                placeholder = "At least $MIN_PASSWORD_LENGTH characters",
                keyboard = KeyboardType.Password,
                masked = !shown,
                error = policyMessage(refused),
                trailing = reveal,
            )
            Spacer(Modifier.height(ClearAirSpacing.lg))
            ClearAirField(
                label = copy.repeatLabel,
                value = work.repeat,
                onValueChange = {
                    work.repeat = it
                    work.problem = null
                },
                keyboard = KeyboardType.Password,
                masked = !shown,
                onSubmit = { submit() },
                error = if (refused == NewPasswordProblem.Mismatch) "The passwords don't match" else null,
                trailing = reveal,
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
