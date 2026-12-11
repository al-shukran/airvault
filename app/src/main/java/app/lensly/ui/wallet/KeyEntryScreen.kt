package app.lensly.ui.wallet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.AddressIcon
import app.lensly.ui.components.AddressText
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.BottomSlot
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.KeyboardHost
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.SecureHexKeyboard
import app.lensly.ui.gate.PasswordField
import app.lensly.ui.theme.LenslyClearTheme

/** The two screens of a private key import. The address is shown only once the typed key has been checked. */
enum class KeyImportStep { Enter, Address }

/** Height of the slot that shows why a key was refused, with the 12 dp above the note. It is kept even when there is no refusal, so nothing moves. */
private val REFUSAL_HEIGHT = 72.dp

/**
 * UI state for [KeyEntryScreen]. Like the gate screens, it holds only the character count. [error] is the reason the
 * last DONE was refused, or null. The caller owns the typed characters.
 */
data class KeyEntryState(
    val length: Int = 0,
    val error: String? = null,
)

/**
 * Typing a private key. The owner types 64 hex digits, with or without 0x, on [SecureHexKeyboard]. The field shows only
 * how many characters are typed, as the App Password does, so the key is not read off the screen. The screen warns that
 * a lost key is lost funds, because Lensly cannot make it again. DONE checks the key, and [KeyEntryState.error] says why
 * a key was refused. It takes the Lensly look approved on 2026-12-11.
 */
@Composable
fun KeyEntryScreen(
    state: KeyEntryState,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) = LenslyClearTheme {
    // The keyboard is up when the screen opens. A tap outside the field or the system Back hides it, and a tap on the field brings it back.
    var focused by rememberSaveable { mutableStateOf(true) }
    KeyboardHost(focused = focused, onUnfocus = { focused = false }) {
        LenslyScreen(
            title = "Import Key",
            modifier = modifier,
            scrollable = false,
            keyboardFooter = true,
            bottomAction = {
                BottomSlot(visible = focused) {
                    SecureHexKeyboard(
                        onKey = onKey,
                        onBackspace = onBackspace,
                        onDone = onDone,
                    )
                }
            },
        ) {
            Spacer(Modifier.height(8.dp))
            ImportHeader(title = "Private Key", titleGap = 8.dp)
            Spacer(Modifier.height(16.dp))
            InlineBanner(
                message = "A lost key is lost funds. Lensly cannot make this key again.",
                tone = BannerTone.Warning,
            )
            Spacer(Modifier.height(12.dp))
            FlowBody("Type its 64 hex digits, with or without 0x.")
            Spacer(Modifier.weight(1f))
            FlowEyebrow("${state.length} characters")
            Spacer(Modifier.height(20.dp))
            PasswordField(length = state.length, onClick = { focused = true })
            Box(
                modifier = Modifier.fillMaxWidth().heightIn(min = REFUSAL_HEIGHT),
                contentAlignment = Alignment.TopCenter,
            ) {
                state.error?.let { reason ->
                    Box(Modifier.padding(top = 12.dp)) { InlineBanner(message = reason, tone = BannerTone.Error) }
                }
            }
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** The "Import" eyebrow with the EVM chip beside it, then the [title]. */
@Composable
private fun ImportHeader(title: String, titleGap: Dp) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlowEyebrow("Import")
        FlowChip("EVM")
    }
    Spacer(Modifier.height(titleGap))
    FlowTitle(title)
}

/**
 * The address step of a private key import. It shows the address that the key controls, in full, so the owner can check
 * it before the key is kept. The address is the same on every EVM network. Back returns to the key entry.
 * It takes the Lensly look approved on 2026-12-11.
 */
@Composable
fun KeyAddressScreen(
    address: String,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) = LenslyClearTheme {
    LenslyScreen(
        title = "Check Address",
        modifier = modifier,
        onBack = onBack,
        bottomAction = {
            PillButton(
                text = "Confirm Address",
                onClick = onConfirm,
                accent = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        Spacer(Modifier.height(12.dp))
        ImportHeader(title = "Address", titleGap = 8.dp)
        Spacer(Modifier.height(12.dp))
        FlowBody("This key controls the address below. Check it is the one you expect before you continue.")
        Spacer(Modifier.height(16.dp))
        FlowPanel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AddressIcon(size = 16.dp)
                FlowEyebrow("Account 1")
            }
            AddressText(address = address, icon = false)
        }
    }
}
