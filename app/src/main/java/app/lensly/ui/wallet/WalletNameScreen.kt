package app.lensly.ui.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lensly.app.DISPLAY_NAME_MAX_LENGTH
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.BottomSlot
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.KeyboardHost
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.ScreenHeadline
import app.lensly.ui.components.SecureKeyboard
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLumenPalette

/** Name suggested before the owner types one. */
const val DEFAULT_WALLET_NAME = "Wallet 1"

/** Name used when the owner confirms without typing one and no suggestion has loaded yet. */
private const val FALLBACK_WALLET_NAME = "Wallet"

private val NAME_FIELD_HEIGHT = 56.dp

/**
 * The name a wallet is saved under. [typed] is only what the owner typed, so the suggestion never mixes
 * into it. Blank input (empty or whitespace only) falls back to [suggested].
 */
fun effectiveWalletName(typed: String, suggested: String?): String =
    typed.trim().ifEmpty { suggested ?: FALLBACK_WALLET_NAME }

/**
 * The name screen. It names a new wallet, and it renames a wallet, an account, or several accounts. The caller owns [name]
 * and enforces [maxLength], which is [DISPLAY_NAME_MAX_LENGTH] unless a batch name is shorter. [placeholder] is shown muted
 * while [name] is empty and is not part of the name. When [onReset] is set, a pill labelled [resetLabel] is shown under the
 * field. [title] and [emptyHelp] replace the default title and the empty-input helper when they are set. Taps go through
 * [SecureKeyboard], and DONE finishes the flow. The keyboard is up when the screen opens. A tap outside the field or the system
 * Back hides it, and a tap on the field brings it back.
 *
 * Under the field, a counter shows the length. Empty input says what DONE will use, and a full field says it is full.
 * [errorMessage], when set, is shown as an error under the counter, for a save that failed. While [saving] is true, "Saving…"
 * is shown there instead, so the owner sees that the save is running. [batch] is true when several accounts are renamed at once:
 * the headline and the line then say "Name Them" and "You can change them later.".
 */
@Composable
fun WalletNameScreen(
    name: String,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    onReset: (() -> Unit)? = null,
    resetLabel: String = "Reset",
    title: String? = null,
    maxLength: Int = DISPLAY_NAME_MAX_LENGTH,
    emptyHelp: String? = null,
    errorMessage: String? = null,
    saving: Boolean = false,
    batch: Boolean = false,
) {
    val full = name.length >= maxLength
    val helperColor = if (full) LocalLumenPalette.current.warning else MaterialTheme.colorScheme.onSurfaceVariant
    var focused by rememberSaveable { mutableStateOf(true) }
    KeyboardHost(focused = focused, onUnfocus = { focused = false }) {
        LenslyScreen(
            title = title ?: if (onReset != null) "Account Name" else "Wallet Name",
            modifier = modifier,
            scrollable = false,
            bottomAction = {
                BottomSlot(visible = focused) {
                    SecureKeyboard(
                        onKey = onKey,
                        onBackspace = onBackspace,
                        onDone = onDone,
                    )
                }
            },
        ) {
            WalletEyebrow("Name")
            Spacer(Modifier.height(LenslySpacing.xs))
            ScreenHeadline(text = if (batch) "Name Them" else "Name It")
            Spacer(Modifier.height(LenslySpacing.sm))
            Text(
                text = if (batch) "You can change them later." else "You can change it later.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(LenslySpacing.lg))
            NameField(name = name, placeholder = placeholder, full = full, focused = focused, onFocus = { focused = true })
            Spacer(Modifier.height(LenslySpacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when {
                        full -> "Name is full"
                        name.isEmpty() -> emptyHelp ?: "Leave empty to use ${placeholder ?: "the suggested name"}"
                        else -> "Up to $maxLength characters"
                    },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = helperColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(LenslySpacing.xs))
                Text(
                    text = "${name.length}/$maxLength",
                    style = MaterialTheme.typography.labelMedium,
                    color = helperColor,
                )
            }
            if (saving) {
                Spacer(Modifier.height(LenslySpacing.md))
                InlineBanner(message = "Saving…", tone = BannerTone.Info)
            } else if (errorMessage != null) {
                Spacer(Modifier.height(LenslySpacing.md))
                InlineBanner(message = errorMessage, tone = BannerTone.Error)
            }
            if (onReset != null) {
                Spacer(Modifier.height(LenslySpacing.lg))
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    WalletPill(
                        text = resetLabel,
                        onClick = onReset,
                        style = WalletPillStyle.Outline,
                        size = WalletPillSize.Compact,
                    )
                }
            }
        }
    }
}

/**
 * The name as typed, with a caret, or the placeholder in muted text while the field is empty. The caret shows only while the field
 * has focus, and not once the name is full, since nothing more can be typed. A long name wraps onto a second line rather than cutting
 * off. A tap calls [onFocus].
 */
@Composable
private fun NameField(name: String, placeholder: String?, full: Boolean, focused: Boolean, onFocus: () -> Unit) {
    val shape = MaterialTheme.shapes.large
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = NAME_FIELD_HEIGHT)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer, shape)
            .border(1.dp, if (full) LocalLumenPalette.current.warning else MaterialTheme.colorScheme.outline, shape)
            .clickable(role = Role.Button, onClick = onFocus)
            .padding(horizontal = LenslySpacing.sm, vertical = LenslySpacing.sm),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (name.isEmpty()) {
            Text(
                text = placeholder ?: "No name",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text = if (focused && !full) "${name}_" else name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
