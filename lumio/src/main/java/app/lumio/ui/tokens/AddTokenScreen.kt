package app.lumio.ui.tokens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.tokens.Token
import app.lumio.ui.home.AssetDisc
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.ROW_DESCRIPTION
import app.lumio.ui.kit.ClearAirAlertNote
import app.lumio.ui.kit.ClearAirField
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirIconButton
import app.lumio.ui.kit.ClearAirNote
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirStatusMark
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.ClearAirTone
import app.lumio.ui.kit.TypedAddressGroups
import app.lumio.ui.settings.SettingsFrame
import app.lumio.ui.settings.SettingsGroup

/** The gap under the pinned Add Token button: the approved frame ends the button 30 dp above the page's foot. */
private val PINNED_FOOT = 30.dp

/** A fact's label: Archivo 14 as the approved frame sets it. */
private val FACT_LABEL: TextStyle = ClearAirType.body.copy(fontSize = 14.sp, lineHeight = 21.sp)

/** A fact's value in words, such as a name: the heading face at 14. */
private val FACT_NAME: TextStyle = ClearAirType.rowTitle.copy(fontSize = 14.sp, lineHeight = 21.sp)

/** A fact's value in figures, such as a symbol, a count or an amount: the figures face at 13.5. */
private val FACT_FIGURE: TextStyle = ClearAirType.rowValue.copy(fontSize = 13.5.sp, lineHeight = 21.sp)

/**
 * Add Token (J10): a token of one chain, found by its contract address. The address is looked up once it is valid: a moment after it is typed or
 * pasted, or when the owner leaves the field or presses Done. A token it finds shows a line that says so, then its name, symbol and decimals, and the owner's [holding] of it.
 * A note sits under them, because a token's name proves nothing. Below, the chain's bundled tokens and the owner's own, and Remove on
 * the owner's. The Add Token button is pinned under the page while a token is found, as the approved frame draws it. [onChangeNetwork] opens the choice of network. The screen keeps no state of its own:
 * [address], [found], [holding] and [problem] come from the caller, and each action goes back to it. [busy] holds the controls while a token is saved.
 * While a lookup runs, [checking] shows a line that says so, and holds only Add: Paste and Change still change the address or the choice.
 */
@Composable
fun AddTokenScreen(
    chainName: String,
    chainIcon: AssetIconSpec,
    defaults: List<Token>,
    custom: List<Token>,
    address: String,
    busy: Boolean,
    checking: Boolean,
    found: Token?,
    holding: TokenHolding?,
    problem: String?,
    offline: String?,
    onAddress: (address: String, pasted: Boolean) -> Unit,
    onLookUp: () -> Unit,
    onAdd: (Token) -> Unit,
    onChangeNetwork: () -> Unit,
    onRemove: (Token) -> Unit,
    onBack: () -> Unit,
    onLock: () -> Unit,
    /** An overlay drawn over this page, such as the network sheet, is open. */
    overlayOpen: Boolean = false,
) {
    val clipboard = LocalClipboardManager.current
    val palette = LocalClearAirPalette.current
    val field = remember { FocusRequester() }
    // A pasted address may arrive grouped, as the app writes it, so its spaces go before the lookup reads it.
    val addressTyped: (String) -> Unit = { onAddress(it.filterNot(Char::isWhitespace), false) }
    val addressPasted: (String) -> Unit = { onAddress(it.filterNot(Char::isWhitespace), true) }
    SettingsFrame(
        title = "Add Token",
        offline = offline,
        onBack = onBack,
        onLock = onLock,
        backLabel = "Networks",
        overlayOpen = overlayOpen,
        footer = if (found == null) null else {
            {
                ClearAirPrimaryButton(
                    text = "Add Token",
                    onClick = { onAdd(found) },
                    enabled = !busy && !checking,
                    labelStyle = ClearAirType.button,
                    modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter).padding(bottom = PINNED_FOOT).testTag("token-add"),
                )
            }
        },
    ) {
        ClearAirRow(
            title = chainName,
            description = "Network for this token",
            leading = { AssetDisc(chainIcon) },
            trailing = { ClearAirTextAction(text = "Change", onClick = onChangeNetwork, enabled = !busy) },
        )
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter)) {
            ClearAirField(
                label = "Token Contract Address",
                modifier = Modifier.focusRequester(field),
                value = address,
                onValueChange = addressTyped,
                onPaste = addressPasted,
                placeholder = "0x…",
                monospace = true,
                transformation = TypedAddressGroups,
                error = problem,
                onCommit = { if (address.isNotBlank() && !busy) onLookUp() },
                inputTag = "token-address",
                trailing = {
                    ClearAirIconButton(
                        glyph = ClearAirGlyph.PASTE,
                        label = "Paste",
                        // The paste only fills the field. Done, or leaving the field, starts the lookup, once the owner has seen the address.
                        onClick = { clipboard.getText()?.text?.let { addressPasted(it); field.requestFocus() } },
                        enabled = !busy,
                        modifier = Modifier.testTag("token-paste"),
                    )
                },
            )
            if (checking) {
                ClearAirStatusMark(
                    glyph = "…",
                    text = "Checking…",
                    tone = ClearAirTone.Pending,
                    modifier = Modifier.fillMaxWidth().padding(top = ClearAirSpacing.xs).testTag("token-checking"),
                )
            } else {
                found?.let {
                    Row(modifier = Modifier.padding(top = ClearAirSpacing.md, bottom = ClearAirSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
                        ClearAirIcon(glyph = ClearAirGlyph.CHECK, color = palette.vaultBlue, size = 15.dp)
                        Spacer(Modifier.width(ClearAirSpacing.xs))
                        Text(text = "Found on $chainName", style = ROW_DESCRIPTION, color = palette.ink2, modifier = Modifier.testTag("token-found").semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
            }
        }
        found?.let { token ->
            TokenFact(label = "Name", value = token.name, mono = false)
            TokenFact(label = "Symbol", value = token.symbol, mono = true)
            TokenFact(label = "Decimals", value = token.decimals.toString(), mono = true, last = holding == null)
            holding?.let { TokenFact(label = it.label, value = it.amount, mono = true, last = true) }
            ClearAirAlertNote(
                text = "Anyone can create a token with any name. Add only tokens you trust.",
                modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.sm),
            )
        }
        SettingsGroup(title = "Default Tokens") {
            if (defaults.isEmpty()) ClearAirNote(text = "No default tokens on this chain.")
            defaults.forEach { token -> ClearAirRow(title = token.symbol, description = tokenWords(token)) }
        }
        Spacer(Modifier.height(ClearAirSpacing.md))
        SettingsGroup(title = "Your Tokens") {
            if (custom.isEmpty()) ClearAirNote(text = "No tokens added yet.")
            custom.forEach { token ->
                ClearAirRow(
                    title = token.symbol,
                    description = tokenWords(token),
                    trailing = { ClearAirTextAction(text = "Remove", onClick = { onRemove(token) }, enabled = !busy) },
                )
            }
        }
    }
}

/** The owner's balance of a found token: the [label] names the account that holds it, and the [amount] is the balance as words. */
data class TokenHolding(val label: String, val amount: String)

/** A token's name and decimals, as its list row says them. */
private fun tokenWords(token: Token): String = "${token.name} · ${token.decimals} decimals"

/** A fact of the found token: its [label] in ink2 at the start, its [value] in ink at the end, and a hairline under it unless it is [last]. */
@Composable
private fun TokenFact(label: String, value: String, mono: Boolean, last: Boolean = false) {
    val palette = LocalClearAirPalette.current
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(if (last) 40.dp else 39.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = label, style = FACT_LABEL, color = palette.ink2)
            Text(text = value, style = if (mono) FACT_FIGURE else FACT_NAME, color = palette.ink, textAlign = TextAlign.End)
        }
        if (!last) Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(palette.hairline))
    }
}
