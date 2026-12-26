package app.lumio.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.SecureKeyboard
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.gate.DEVICE_CHECK_NOTICE
import app.lensly.ui.navigation.rememberDelayLeft
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.data.config.AutoLock
import app.lumio.ui.gate.WaitLine
import app.lumio.ui.kit.ChoiceGroup
import app.lumio.ui.kit.ChoiceRow
import app.lumio.ui.kit.ClearAirChoiceSheet
import app.lumio.ui.kit.ClearAirDialog
import app.lumio.ui.gate.EraseWarning
import app.lumio.ui.kit.ClearAirKeyboardField
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirGlyphDisc
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.TypedPassword
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** The error under the password when it is not the App Password. It is the same words the Change Password page uses. */
internal const val WRONG_CURRENT_PASSWORD = "That isn't your current password"

/** The Auto-Lock row of the Security page: its value in words. [onOpen] asks the page to open [AutoLockSheet]. */
@Composable
fun AutoLockRow(
    current: AutoLock,
    onOpen: () -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    titleLift: Dp = 0.dp,
    descriptionLift: Dp = 0.dp,
) {
    val palette = LocalClearAirPalette.current
    ClearAirRow(
        title = "Auto-Lock",
        description = "When Lumio locks itself",
        leading = { ClearAirGlyphDisc(ClearAirGlyph.CLOCK, size = 19.dp) },
        trailing = { Text(text = current.label, style = ClearAirType.body.copy(fontSize = 13.sp, lineHeight = 18.sp), color = palette.ink) },
        onClick = onOpen,
        compact = compact,
        modifier = modifier,
        titleLift = titleLift,
        descriptionLift = descriptionLift,
    )
}

/**
 * The radio sheet of the Auto-Lock choices, like Currency's, over the Security page. It closes on a choice, and [onPick] gets a choice other than the
 * [current] one. The page asks for the App Password in [AutoLockPasswordDialog] before it applies that choice.
 */
@Composable
fun AutoLockSheet(visible: Boolean, current: AutoLock, onClose: () -> Unit, onPick: (AutoLock) -> Unit) {
    ClearAirSheet(visible = visible, onClose = onClose) {
        ClearAirChoiceSheet(
            title = "Auto-Lock",
            groups = listOf(
                ChoiceGroup(
                    null,
                    AutoLock.entries.map { choice ->
                        ChoiceRow(
                            title = choice.label,
                            selected = choice == current,
                            onPick = {
                                onClose()
                                if (choice != current) onPick(choice)
                            },
                        )
                    },
                ),
            ),
        )
    }
}

/**
 * The App Password step of an Auto-Lock change: one masked field, typed on Lumio's own keyboard as at the gate, never on the system keyboard
 * (#3658), cleared on each try, and the change once the password is accepted. Done on the keyboard runs the check as Change does. Once the next
 * wrong password can erase the vault, the tries left show under the field in the gate's words (#3657): [triesLeft] reads them when the dialog
 * opens and after each check. A check that erased the vault leaves through [onErased], never with the wrong-password error. A cancelled device
 * check keeps the dialog open with its own words under the field, and a try made during a Failure Delay shows the wait there, read through
 * [waitRemainingMs] and counted down (#4339).
 */
@Composable
internal fun AutoLockPasswordDialog(
    choice: AutoLock,
    checkPassword: suspend (CharArray) -> PasswordCheck,
    triesLeft: suspend () -> Int?,
    onClose: () -> Unit,
    onAccepted: () -> Unit,
    onErased: () -> Unit,
    waitRemainingMs: suspend () -> Long = { 0L },
) {
    val scope = rememberCoroutineScope()
    // A zeroable buffer, never a String (#3720).
    val password = remember { TypedPassword() }
    // The notice and the wait survive a rotation while the dialog stays open (#4358).
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    // The last try was made during a Failure Delay. Typing does not end the wait, so it does not clear this, as it clears an error.
    var delayed by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var tries by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(Unit) { onDispose { password.clear() } }
    // Read when the dialog opens and each time a check ends, so the warning counts the wrong try just made.
    LaunchedEffect(busy) { if (!busy) tries = triesLeft() }

    fun submit() {
        if (busy || password.isEmpty()) return
        val entered = password.toCharArray()
        password.clear()
        error = null
        delayed = false
        busy = true
        scope.launch {
            val check = checkPassword(entered)
            // A Cancel during the check has closed the dialog: the choice is not applied.
            ensureActive()
            busy = false
            when (check) {
                PasswordCheck.Accepted -> onAccepted()
                PasswordCheck.Rejected -> error = WRONG_CURRENT_PASSWORD
                PasswordCheck.Delayed -> delayed = true
                PasswordCheck.Cancelled -> error = DEVICE_CHECK_NOTICE
                PasswordCheck.Erased -> onErased()
                PasswordCheck.Unavailable -> onClose()
            }
        }
    }

    ClearAirDialog(
        title = "Auto-Lock",
        text = "Enter your current password to set Auto-Lock to ${choice.label}.",
        onDismiss = onClose,
    ) {
        Column {
            ClearAirKeyboardField(label = "Current Password", value = password, focused = true, onFocus = {}, error = error)
            WaitLine(rememberDelayLeft(delayed, waitRemainingMs))
        }
        tries?.let { EraseWarning(it) }
        ClearAirPrimaryButton(text = "Change", onClick = { submit() }, enabled = password.isNotEmpty() && !busy)
        ClearAirTextAction(text = "Cancel", onClick = onClose)
        // The dialog is a window of its own, so its keyboard sits in the card, under the actions, and shows while the dialog is open.
        SecureKeyboard(
            onKey = { c ->
                password.type(c)
                error = null
            },
            onBackspace = {
                password.backspace()
                error = null
            },
            onDone = { submit() },
            enabled = !busy,
        )
    }
}
