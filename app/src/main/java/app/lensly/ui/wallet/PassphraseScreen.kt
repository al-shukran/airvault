package app.lensly.ui.wallet

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.core.wallet.LedgerPassphraseIssue
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.BottomSlot
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.KeyboardHost
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.SecureKeyboard
import app.lensly.ui.gate.GateBody
import app.lensly.ui.gate.PasswordField
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.lenslyClearPalette
import app.lensly.ui.theme.fullLine

/** Steps of the optional passphrase screen. Enter and Confirm each take the same typed input. */
enum class PassphraseStep { Ask, Enter, Confirm }

/**
 * UI state for [PassphraseScreen]. Like the gate screens, it holds only the character count. The
 * caller owns the [app.lensly.ui.gate.PasswordBuffer]. [mismatch] is set when the confirm entry differs.
 * [ledgerIssue] is set when the passphrase cannot be typed on a Ledger. It is a warning, not a blocker.
 */
data class PassphraseState(
    val step: PassphraseStep = PassphraseStep.Ask,
    val length: Int = 0,
    val mismatch: Boolean = false,
    val ledgerIssue: LedgerPassphraseIssue? = null,
)

private const val TITLE = "Add Passphrase"

/** Shown when [PassphraseState.ledgerIssue] is set. A Ledger cannot type the passphrase, so the accounts cannot be restored there. */
private const val LEDGER_WARNING = "This passphrase can't be typed on a Ledger, so these accounts can't be restored there."

/** Enter and Confirm are the two numbered steps. The Ask question before them is optional and not counted. */
private const val ENTRY_STEPS = 2

/**
 * Room for a two-line banner (the Ledger warning), so the field above does not move when a message appears or clears. It grows with larger text, so no message is cut.
 */
private val MESSAGE_SLOT_HEIGHT = 72.dp

/**
 * Optional BIP39 passphrase. In [PassphraseStep.Ask] the owner chooses yes or skip. In Enter and
 * Confirm the entry goes through [SecureKeyboard]. Skip is always available, and an empty entry is the
 * caller's to treat as "no passphrase". The passphrase is part of the backup, so the screen says it must
 * be written down separately from the words. It takes the Lensly look approved on 2026-12-11.
 */
@Composable
fun PassphraseScreen(
    state: PassphraseState,
    onYes: () -> Unit,
    onSkip: () -> Unit,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) = LenslyClearTheme {
    when (state.step) {
        PassphraseStep.Ask -> PassphraseAsk(onYes = onYes, onSkip = onSkip, modifier = modifier)
        PassphraseStep.Enter, PassphraseStep.Confirm -> PassphraseEntry(
            state = state,
            onSkip = onSkip,
            onKey = onKey,
            onBackspace = onBackspace,
            onSubmit = onSubmit,
            modifier = modifier,
        )
    }
}

@Composable
private fun PassphraseAsk(
    onYes: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier,
) {
    LenslyScreen(
        title = TITLE,
        modifier = modifier,
        bottomAction = {
            PillButton(
                text = "Yes, Add One",
                onClick = onYes,
                modifier = Modifier.fillMaxWidth(),
                accent = true,
            )
            Spacer(Modifier.height(8.dp))
            PillButton(
                text = "Skip",
                onClick = onSkip,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        Spacer(Modifier.height(12.dp))
        FlowEyebrow("Optional Step")
        Spacer(Modifier.height(4.dp))
        FlowTitle("Passphrase")
        Spacer(Modifier.height(12.dp))
        FlowBody("Without the passphrase, the 24 words restore a different, empty wallet.")
        Spacer(Modifier.height(16.dp))
        InlineBanner(
            title = "Part of the Backup",
            message = "Write it down separately from the 24 words. A lost passphrase cannot be recovered.",
            tone = BannerTone.Warning,
        )
    }
}

@Composable
private fun PassphraseEntry(
    state: PassphraseState,
    onSkip: () -> Unit,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier,
) {
    val palette = lenslyClearPalette()
    val confirming = state.step == PassphraseStep.Confirm
    val step = if (confirming) 2 else 1
    // Each step opens with the keyboard up, so Confirm comes up even when Enter was left with it hidden.
    var focused by rememberSaveable(state.step) { mutableStateOf(true) }
    KeyboardHost(focused = focused, onUnfocus = { focused = false }) {
        LenslyScreen(
            title = TITLE,
            modifier = modifier,
            scrollable = false,
            keyboardFooter = true,
            bottomAction = {
                BottomSlot(visible = focused) {
                    SecureKeyboard(
                        onKey = onKey,
                        onBackspace = onBackspace,
                        onDone = onSubmit,
                    )
                }
            },
        ) {
            // The header scrolls when it is taller than the space left, so at large text the field and its message stay on screen above the keyboard.
            GateBody(
                modifier = Modifier.weight(1f),
                inset = 0.dp,
                header = {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FlowEyebrow("Step $step of $ENTRY_STEPS", modifier = Modifier.weight(1f))
                        FlowOutlineButton(text = "Skip", onClick = onSkip)
                    }
                    Spacer(Modifier.height(8.dp))
                    FlowSteps(count = ENTRY_STEPS, filled = step, barHeight = 3.dp, gap = 8.dp)
                    Spacer(Modifier.height(16.dp))
                    FlowTitle(if (confirming) "Confirm" else "Passphrase")
                    Spacer(Modifier.height(8.dp))
                    FlowSmall(if (confirming) "Type it again to check it." else "Part of the backup. Write it down separately.")
                },
                field = {
                    PasswordField(length = state.length, onClick = { focused = true })
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = MESSAGE_SLOT_HEIGHT),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        when {
                            state.mismatch -> Box(Modifier.padding(top = 12.dp)) {
                                InlineBanner(message = "Does not match. Try again.", tone = BannerTone.Error)
                            }
                            state.ledgerIssue != null -> Box(Modifier.padding(top = 16.dp)) {
                                InlineBanner(message = LEDGER_WARNING, tone = BannerTone.Warning)
                            }
                            !confirming && state.length == 0 -> Text(
                                text = "Leave empty for no passphrase.",
                                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                                style = ClearAirType.caption.fullLine(),
                                color = palette.ink2,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                },
            )
        }
    }
}
