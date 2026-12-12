package app.lumio.ui.firstrun

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.core.vault.PasswordForm
import app.lensly.core.vault.PasswordPolicy
import app.lensly.core.vault.PolicyReason
import app.lensly.core.vault.PolicyResult
import app.lensly.ui.components.BottomSlot
import app.lensly.ui.components.KeyboardHost
import app.lensly.ui.components.SecureKeyboard
import app.lensly.ui.gate.MIN_PASSWORD_LENGTH
import app.lensly.ui.theme.ClearAirSpacing
import androidx.compose.ui.text.TextStyle
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.R
import app.lumio.ui.kit.ClearAirEyeToggle
import app.lumio.ui.kit.ClearAirKeyboardField
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirLineBox
import app.lumio.ui.kit.NoteCard
import app.lumio.ui.kit.ClearAirPrimaryButton

/** The first problem with a new App Password or Duress Password. [SameAsLumio] is only a Duress Password that opens the real vault. Null means the password is acceptable and the repeat matches it. */
enum class NewPasswordProblem { TooShort, TooWeak, Mismatch, SameAsLumio }

/** The first problem with [password] and its [repeat], or null when both are acceptable. The policy is checked first, as the gate does. */
fun newPasswordProblem(password: String, repeat: String): NewPasswordProblem? =
    when (val policy = policyOf(password)) {
        is PolicyResult.Refused ->
            if (policy.reason == PolicyReason.TOO_SHORT) NewPasswordProblem.TooShort else NewPasswordProblem.TooWeak
        PolicyResult.Accepted -> if (sameText(password, repeat)) null else NewPasswordProblem.Mismatch
    }

/** How many of the four strength steps [password] fills: none when empty, all four once the policy accepts it, and one before that. */
fun strengthSegments(password: String): Int = when {
    password.isEmpty() -> 0
    policyOf(password) == PolicyResult.Accepted -> STRENGTH_STEPS
    else -> 1
}

private const val STRENGTH_STEPS = 4

private fun sameText(first: String, second: String): Boolean {
    val a = first.toCharArray()
    val b = second.toCharArray()
    return try {
        PasswordForm.sameText(a, b)
    } finally {
        a.fill('\u0000')
        b.fill('\u0000')
    }
}

private fun policyOf(password: String): PolicyResult {
    val chars = password.toCharArray()
    return try {
        PasswordPolicy.check(chars)
    } finally {
        chars.fill('\u0000')
    }
}

/** The words and step of a first-run password page: I7 makes the App Password, and the duress page makes the Duress Password in the same layout. */
internal data class FirstRunPasswordCopy(
    val step: FirstRunStep,
    val eyebrow: String,
    val title: String,
    val body: String,
    val label: String,
    val repeatLabel: String,
    val button: String,
    val buttonStyle: TextStyle = ClearAirType.rowTitle,
    val note: String,
    @StringRes val warning: Int? = null,
) {
    companion object {
        val Create = FirstRunPasswordCopy(
            step = FirstRunStep.CreatePassword,
            eyebrow = "Protect · 1 of 3",
            title = "Create Password",
            body = "It opens Lumio and locks the pairing data on this phone.",
            label = "Password",
            repeatLabel = "Repeat Password",
            button = "Next",
            buttonStyle = ClearAirType.button,
            note = "Lumio can't recover this password. If you forget it, reset Lumio and pair again. Your keys stay safe on Lensly.",
        )
        val Duress = FirstRunPasswordCopy(
            step = FirstRunStep.DuressPassword,
            eyebrow = "Protect · 2 of 3",
            title = "Create Duress Password",
            body = "It opens an empty Lumio. It must differ from your Lumio password.",
            label = "Duress Password",
            repeatLabel = "Repeat Duress Password",
            button = "Create",
            note = "Lumio never says which password opened it. If you forget this one, set a new one in Settings → Security.",
            warning = R.string.duress_password_warning,
        )
    }
}

/**
 * Steps I7 and I8's password: a password and its repeat, typed on Lumio's own keyboard as at the gate, never on the system keyboard (#3658). A tap
 * on a field shows the keyboard over the footer for it, and Done moves to the repeat, or runs [onNext] from the repeat. The strength line and the
 * hint sit under the first field, and a mismatch shows under the second. [onPassword] and [onRepeat] apply a key's change to the value they hold. Next stays tappable, and [onNext] decides what the problem is. [copy] says
 * whether it is the App Password or the Duress Password.
 */
@Composable
internal fun FirstRunPasswordScreen(
    password: String,
    repeat: String,
    shown: Boolean,
    problem: NewPasswordProblem?,
    busy: Boolean,
    onPassword: ((String) -> String) -> Unit,
    onRepeat: ((String) -> String) -> Unit,
    onToggleShown: () -> Unit,
    onNext: () -> Unit,
    copy: FirstRunPasswordCopy = FirstRunPasswordCopy.Create,
) {
    val palette = LocalClearAirPalette.current
    // The field the keyboard types into: true for the repeat, false for the password, null while the keyboard is hidden.
    var typingRepeat by rememberSaveable { mutableStateOf<Boolean?>(null) }
    // A key's change is applied to the value the caller holds, not to the one of the last composition, so two keys in one frame both count.
    val type: ((String) -> String) -> Unit = { change ->
        when (typingRepeat) {
            false -> onPassword(change)
            true -> onRepeat(change)
            null -> Unit
        }
    }
    KeyboardHost(focused = typingRepeat != null, onUnfocus = { typingRepeat = null }) {
        FirstRunPage(
            step = copy.step,
            eyebrow = copy.eyebrow,
            title = copy.title,
            footer = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    BottomSlot(visible = typingRepeat != null) {
                        SecureKeyboard(
                            onKey = { c -> type { it + c } },
                            onBackspace = { type { it.dropLast(1) } },
                            onDone = {
                                if (typingRepeat == false) {
                                    typingRepeat = true
                                } else {
                                    typingRepeat = null
                                    onNext()
                                }
                            },
                            enabled = !busy,
                        )
                    }
                    ClearAirPrimaryButton(
                        text = copy.button,
                        onClick = {
                            typingRepeat = null
                            onNext()
                        },
                        enabled = !busy,
                        labelStyle = copy.buttonStyle,
                    )
                }
            },
            spacing = PageSpacing(eyebrowTop = 25.5.dp, bodyTop = 9.2.dp),
        ) {
            Text(
                text = copy.body,
                style = PageBody,
                color = palette.ink2,
            )
            copy.warning?.let {
                Spacer(Modifier.height(ClearAirSpacing.sm))
                Text(text = stringResource(it), style = PageBody, color = palette.ink2)
            }
            // A field's label reaches 9 dp above its outline, so the mock's 22 dp above the first field and 20 dp above the second come out as these.
            Spacer(Modifier.height(11.3.dp))
            ClearAirKeyboardField(
                label = copy.label,
                value = password,
                focused = typingRepeat == false,
                onFocus = { typingRepeat = false },
                masked = !shown,
                error = policyMessage(problem),
                trailing = { ClearAirEyeToggle(shown = shown, onToggle = onToggleShown) },
            )
            Spacer(Modifier.height(8.4.dp))
            StrengthLine(segments = strengthSegments(password))
            Spacer(Modifier.height(9.8.dp))
            ClearAirKeyboardField(
                label = copy.repeatLabel,
                value = repeat,
                focused = typingRepeat == true,
                onFocus = { typingRepeat = true },
                masked = !shown,
                error = if (problem == NewPasswordProblem.Mismatch) "The passwords don't match" else null,
                trailing = { ClearAirEyeToggle(shown = shown, onToggle = onToggleShown) },
            )
            Spacer(Modifier.height(18.7.dp))
            NoteCard(
                glyph = ClearAirGlyph.INFO,
                text = copy.note,
                modifier = Modifier,
            )
        }
    }
}

/** The first field's error for a password the policy refuses. A mismatch is shown under the repeat instead. Change Password words it the same way. */
internal fun policyMessage(problem: NewPasswordProblem?): String? = when (problem) {
    NewPasswordProblem.TooShort -> "Use at least $MIN_PASSWORD_LENGTH characters."
    NewPasswordProblem.TooWeak -> "Too easy to guess. Add variety."
    NewPasswordProblem.SameAsLumio -> "That's your Lumio password. Use a different one."
    NewPasswordProblem.Mismatch, null -> null
}

/** Four steps in ink as the password gets stronger, with the hint on the left and the word "Strong" on the right once it is accepted. */
@Composable
private fun StrengthLine(segments: Int) {
    val palette = LocalClearAirPalette.current
    val hint = ClearAirType.small.copy(fontSize = 12.5.sp, lineHeight = 17.sp, lineHeightStyle = ClearAirLineBox)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xxs)) {
            repeat(STRENGTH_STEPS) { index ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(if (index < segments) palette.ink else palette.hairline),
                )
            }
        }
        Spacer(Modifier.height(6.7.dp))
        Row(modifier = Modifier.fillMaxWidth().padding(start = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = "Use at least $MIN_PASSWORD_LENGTH characters", style = hint, color = palette.ink2)
            if (segments == STRENGTH_STEPS) Text(text = "Strong", style = hint, color = palette.ink)
        }
    }
}
