package app.lensly.ui.gate

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import app.lensly.ui.components.BottomSlot
import app.lensly.ui.components.KeyboardHost
import app.lensly.ui.components.SecureKeyboard
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.CoverKeyStyle
import app.lensly.ui.theme.fullLine

/**
 * The notice shown as the last tries come: "2 tries left before this vault is erased", in sentence case. With one try left it goes on to
 * [CANCEL_ERASES_NOTICE], since that try erases also when its device check is declined (#4338).
 */
fun eraseWarning(triesLeft: Int): String =
    if (triesLeft == 1) "1 try left before this vault is erased. $CANCEL_ERASES_NOTICE" else "$triesLeft tries left before this vault is erased"

/** What the last try adds to the warning: a declined or failed screen lock prompt on it erases too, whichever password was typed. */
const val CANCEL_ERASES_NOTICE = "Cancelling the screen lock erases it too."

/** The one short line the unlock page shows when biometric unlock fails and turns itself off. */
const val BIOMETRIC_OFF_NOTICE = "Biometric unlock is off. Type your password."

/** The notice of an unlock or App Password check whose device check (screen lock or biometric) was cancelled or failed: the try stays counted (#4324, #4338). */
const val DEVICE_CHECK_NOTICE = "Screen lock not confirmed. This try counts."

/** The notice of a password change or a Duress Password set whose device check was declined at the write: no password changed, no try counts (#4341). */
const val WRITE_DECLINED_NOTICE = "Screen lock not confirmed. Nothing changed."

/**
 * Unlock screen. It shows no password error, ever: a wrong password just clears the field, so the screen
 * never says which factor failed. Near the erase, [warning] says how many tries are left (see [eraseWarning]). After a declined device
 * check, [declined] shows [DEVICE_CHECK_NOTICE], which is the same for every password.
 *
 * The keyboard is up when the screen opens, since the password is the only task. A tap outside the field or the system
 * Back hides it, and a tap on the field brings it back.
 *
 * While [busy] (key derivation takes about a second) the status line shows a progress row, and the keyboard ignores
 * input. The line has a fixed height, so the keyboard does not move when the row comes and goes.
 */
@Composable
fun UnlockScreen(
    length: Int,
    busy: Boolean,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    warning: String? = null,
    refused: Boolean = false,
    declined: Boolean = false,
) {
    var focused by rememberSaveable { mutableStateOf(true) }
    GatePage {
        KeyboardHost(focused = focused, onUnfocus = { focused = false }) {
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = LenslySpacing.md),
            ) {
                GateBody(
                    modifier = Modifier.weight(1f),
                    header = {
                        Spacer(Modifier.height(LenslySpacing.lg))
                        Text(
                            text = "Application Password".uppercase(),
                            style = MaterialTheme.typography.labelSmall.fullLine(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(LenslySpacing.sm))
                        Text(
                            text = "Unlock",
                            style = (
                                if (LocalDensity.current.fontScale >= LARGE_TEXT_SCALE) {
                                    MaterialTheme.typography.headlineMedium
                                } else {
                                    MaterialTheme.typography.headlineLarge
                                }
                                ).fullLine(),
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    },
                    field = {
                        PasswordField(length = length, onClick = { focused = true })
                        Spacer(Modifier.height(LenslySpacing.sm))
                        when {
                            busy -> GateStatusLine(text = "Unlocking", working = true)
                            declined -> CheckNotices(cancelled = true, warning = warning)
                            else -> GateStatusLine(text = warning)
                        }
                        RefusalAnnouncement(refused)
                    },
                )

                BottomSlot(visible = focused) {
                    CoverKeyStyle {
                        SecureKeyboard(
                            onKey = onKey,
                            onBackspace = onBackspace,
                            onDone = onSubmit,
                            enabled = !busy,
                        )
                    }
                }
            }
        }
    }
}
