package app.lensly.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.airvault.chains.algorand.algorandManifest
import app.airvault.chains.bitcoin.bitcoinManifest
import app.airvault.chains.evm.evmManifest
import app.airvault.chains.solana.solanaManifest
import app.airvault.core.model.ChainManifest
import app.airvault.core.model.NetworkSpec
import app.lensly.app.SINGLE_KEY_NO_BITCOIN
import app.lensly.app.WalletStore
import app.lensly.app.autoAccountName
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.wallet.BulkCap
import app.lensly.core.wallet.BulkPolicy
import app.lensly.core.wallet.formatAccounts
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.ChoiceDialogRow
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.MAX_NUMBER_DIGITS
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.segmentTrack
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LenslyPillShape
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.lenslyClearPalette

/**
 * The chain a Bulk Run makes accounts on, as the chain registry declares it (spec 2.1). [app] is the chain app's manifest: it names the app
 * and lists its networks. [network] is the network the run's keys come from. Keys differ between an app's networks only by coin type
 * (Bitcoin's mainnet is 0 and its testnet is 1, spec 2.2), so the screen offers a choice of network only where the coin types differ.
 * [scriptType] is the Bitcoin Script Type, which picks the purpose of the account path. It is null for an app with one kind of account.
 */
data class BulkTarget(
    val app: ChainManifest,
    val network: NetworkSpec,
    val scriptType: ScriptType? = null,
) {
    /** Every run but Ethereum's needs a seed. */
    val needsSeed: Boolean get() = app.id != evmManifest.id
}

/**
 * The bulk screen of one wallet. The screen that opened it chose the App, so the App is the subtitle, not a choice. A Bitcoin run takes
 * its network from a segmented control, Mainnet or Testnet, and its Script Type from a row that opens a list of the four types. The
 * owner types the Count into a number field with the system number keyboard. A Count above the [cap] (the owner's Bulk Cap), or below 1,
 * is refused under the field, and GENERATE stays off for it. Every run but Ethereum's needs a seed, so [bitcoinAllowed] is false for a
 * Single Key wallet, and a Bitcoin run then says why. While a run derives, the screen shows its progress and takes no input. [existingAccounts] is
 * the wallet's account count now, so the screen can name the accounts a run adds. [failure] says why the last run saved nothing, when
 * it failed.
 */
@Composable
fun BulkGenerateScreen(
    existingAccounts: Int,
    autoNameBase: String,
    cap: BulkCap,
    digits: String,
    running: Boolean,
    derived: Int,
    failure: String?,
    onDigits: (String) -> Unit,
    onGenerate: () -> Unit,
    onBack: () -> Unit,
    chain: BulkTarget = DEFAULT_EVM,
    onChain: (BulkTarget) -> Unit = {},
    bitcoinAllowed: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val check = BulkPolicy.checkTyped(digits, cap.accounts)
    val count = (check as? BulkPolicy.CountCheck.Valid)?.count
    val canRun = !chain.needsSeed || bitcoinAllowed
    val scriptType = chain.scriptType
    val choosesNetwork = chain.app.networks.distinctBy { it.slip44 }.size > 1
    LenslyClearTheme {
        val palette = lenslyClearPalette()
        LenslyScreen(
            title = "Bulk Generate",
            modifier = modifier,
            onBack = { if (!running) onBack() },
            bottomAction = {
                PillButton(
                    text = generateLabel(count),
                    onClick = onGenerate,
                    modifier = Modifier.fillMaxWidth(),
                    accent = true,
                    enabled = count != null && !running && canRun,
                )
            },
        ) {
            Text(text = subtitle(chain), style = ClearText.caption, color = palette.ink2, modifier = Modifier.padding(top = ClearAirSpacing.xs))
            if (choosesNetwork) {
                BulkNetworkControl(
                    options = chain.app.networks,
                    selected = chain.network,
                    label = { network -> if (network.testnet) "Testnet" else "Mainnet" },
                    onSelect = { network -> if (!running) onChain(chain.copy(network = network)) },
                    modifier = Modifier.padding(top = ClearAirSpacing.xs),
                )
            }
            if (scriptType != null && !bitcoinAllowed) {
                InlineBanner(message = SINGLE_KEY_NO_BITCOIN, tone = BannerTone.Warning, modifier = Modifier.padding(top = ClearAirSpacing.sm))
            }
            if (scriptType != null) {
                Box(modifier = Modifier.padding(top = ClearAirSpacing.xs)) {
                    ChoiceDialogRow(
                        label = "Script Type",
                        value = scriptName(scriptType),
                        options = BITCOIN_SCRIPT_TYPES,
                        selected = scriptType,
                        optionLabel = ::scriptName,
                        onSelect = { chosen -> onChain(chain.copy(scriptType = chosen)) },
                        description = "The address type every new account gets.",
                        enabled = !running,
                    )
                }
            }
            Column(modifier = Modifier.padding(top = ClearAirSpacing.xs, bottom = ClearAirSpacing.md)) {
                CountField(
                    text = digits,
                    onText = { typed -> if (!running) onDigits(typed) },
                    enabled = !running,
                    error = refusal(check),
                )
                Text(
                    text = "Up to ${cap.label} per run. Change the Bulk Cap in Settings.",
                    style = ClearText.caption,
                    color = palette.ink2,
                    modifier = Modifier.padding(top = ClearAirSpacing.md),
                )
                if (count != null) {
                    Text(
                        text = if (scriptType != null) {
                            bitcoinAddsLabel(scriptType, count)
                        } else {
                            addsLabel(autoNameBase, BulkPolicy.indexRange(existingAccounts, count))
                        },
                        style = ClearAirType.body.fullLine(),
                        color = palette.ink,
                        modifier = Modifier.padding(top = ClearAirSpacing.sm),
                    )
                }
                if (running && count != null) {
                    BulkProgress(derived = derived, count = count)
                }
                if (failure != null) {
                    InlineBanner(message = failure, tone = BannerTone.Error, modifier = Modifier.padding(top = ClearAirSpacing.md))
                }
            }
        }
    }
}

/**
 * The Count field as the approved frame draws it: the kit's text field, which takes the digits from the system number keyboard. The title is
 * an eyebrow, the box is 52 dp high with a hairline edge, a 2 dp ink edge while it has focus and a 2 dp refusal-colour edge with an [error]
 * under it, and the digits are followed by "accounts". Each edit that is digits only, and at most [MAX_NUMBER_DIGITS] of them, is passed to
 * [onText]; any other edit is dropped. The field has 12 dp above it.
 */
@Composable
private fun CountField(text: String, onText: (String) -> Unit, enabled: Boolean, error: String?) {
    val palette = lenslyClearPalette()
    var focused by remember { mutableStateOf(false) }
    val edge = when {
        error != null -> palette.rose
        focused -> palette.ink
        else -> palette.ink3
    }
    val shape = RoundedCornerShape(16.dp)
    BasicTextField(
        value = text,
        onValueChange = { typed -> if (typed.length <= MAX_NUMBER_DIGITS && typed.all { it.isDigit() }) onText(typed) },
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = ClearAirSpacing.sm)
            .onFocusChanged { focused = it.isFocused }
            .semantics { if (error != null) error(error) },
        enabled = enabled,
        singleLine = true,
        textStyle = ClearAirType.rowTitle.copy(color = palette.ink).fullLine(),
        cursorBrush = SolidColor(palette.sparkText),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        decorationBox = { field ->
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(text = "COUNT", style = ClearText.eyebrow, color = palette.ink2, modifier = Modifier.padding(bottom = 6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .alpha(if (enabled) 1f else DISABLED_FIELD_ALPHA)
                        .border(if (focused || error != null) 2.dp else 1.dp, edge, shape)
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
                ) {
                    Box(modifier = Modifier.weight(1f)) { field() }
                    Text(text = "accounts", style = ClearText.small, color = palette.ink2)
                }
                if (error != null) {
                    Text(text = error, style = ClearText.caption, color = palette.rose, modifier = Modifier.padding(top = ClearAirSpacing.xxs))
                }
            }
        },
    )
}

/** A field that cannot be edited is drawn at 40%, as the kit's text field is. */
private const val DISABLED_FIELD_ALPHA = 0.4f

/** The run's progress as the approved frame draws it: a 4 dp line in the hairline colour filled with ink, and its count under it. */
@Composable
private fun BulkProgress(derived: Int, count: Int) {
    val palette = lenslyClearPalette()
    val fraction = (derived.toFloat() / count).coerceIn(0f, 1f)
    Box(
        modifier = Modifier
            .padding(top = ClearAirSpacing.md)
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(palette.hairline),
    ) {
        Box(modifier = Modifier.fillMaxWidth(fraction).height(4.dp).clip(RoundedCornerShape(2.dp)).background(palette.ink))
    }
    Text(
        text = "Deriving $derived of $count",
        style = ClearText.caption,
        color = palette.ink2,
        modifier = Modifier.padding(top = ClearAirSpacing.xs).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/**
 * The Mainnet and Testnet control of a Bitcoin run as the approved frame draws it: the raised track across the page, 2 dp of padding, and
 * segments of at least 44 dp that share it, the chosen one on the sheet colour.
 */
@Composable
private fun <T> BulkNetworkControl(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val palette = lenslyClearPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .segmentTrack(fill = palette.raised, outset = 0.dp)
            .padding(horizontal = 2.dp)
            .selectableGroup(),
    ) {
        options.forEach { option ->
            val chosen = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .selectable(selected = chosen, role = Role.RadioButton, onClick = { onSelect(option) }),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .padding(vertical = 2.dp)
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clip(LenslyPillShape)
                        .background(if (chosen) palette.sheet else Color.Transparent)
                        .border(1.dp, if (chosen) palette.ink3 else Color.Transparent, LenslyPillShape)
                        .padding(horizontal = ClearAirSpacing.sm, vertical = ClearAirSpacing.xxs),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = label(option), style = ClearText.label, color = if (chosen) palette.ink else palette.ink2, maxLines = 1)
                }
            }
        }
    }
}

/** The GENERATE label names the Count, such as "Generate 20 Accounts" or "Generate 1 Account". */
private fun generateLabel(count: Int?): String = when (count) {
    null -> "Generate"
    1 -> "Generate 1 Account"
    else -> "Generate $count Accounts"
}

/**
 * The App, as the subtitle: Ethereum on every EVM network, or the name of the chain app. The network and Script Type of a run are chosen
 * below it.
 */
private fun subtitle(chain: BulkTarget): String =
    if (chain.app.id == evmManifest.id) "Ethereum · All Networks" else chain.app.displayName

/** Names the Auto-Names a run adds, as the list shows them: "Adds Seed wallet 3 to Seed wallet 22", or one name alone. */
private fun addsLabel(baseName: String, range: IntRange): String {
    val first = autoAccountName(baseName, range.first)
    val last = autoAccountName(baseName, range.last)
    return if (range.first == range.last) "Adds $first" else "Adds $first to $last"
}

/** The run of [app] that a bulk screen starts with: its first mainnet network, and [scriptType] for an app that has Script Types. */
private fun startingRun(app: ChainManifest, scriptType: ScriptType? = null): BulkTarget =
    BulkTarget(app, app.networks.first { !it.testnet }, scriptType)

/** The run each bulk screen starts with. A Bitcoin run starts on Native Segwit, the default for new Accounts. */
internal val DEFAULT_EVM: BulkTarget = startingRun(evmManifest)
internal val DEFAULT_BITCOIN: BulkTarget = startingRun(bitcoinManifest, ScriptType.NATIVE_SEGWIT)
internal val DEFAULT_SOLANA: BulkTarget = startingRun(solanaManifest)
internal val DEFAULT_ALGORAND: BulkTarget = startingRun(algorandManifest)

/** The Script Types a Bitcoin run can make, in the order the list shows them. Native Segwit is the default. */
private val BITCOIN_SCRIPT_TYPES = listOf(
    ScriptType.NATIVE_SEGWIT,
    ScriptType.TAPROOT,
    ScriptType.NESTED_SEGWIT,
    ScriptType.LEGACY,
)

/**
 * Creates the accounts of [chain] for wallet [id]: [count] Ethereum accounts, or [count] Bitcoin accounts of the chain's Script Type on
 * its network, each numbered after the last one of that kind the wallet holds. [cap] is the Bulk Cap the run is checked against.
 * [onProgress] receives the number of accounts derived so far. Returns false when the wallet changed while the run derived, and nothing
 * was saved then.
 */
internal fun runBulk(
    store: WalletStore,
    id: String,
    chain: BulkTarget,
    count: Int,
    cap: Int,
    onProgress: (Int) -> Unit,
): Boolean = when (chain.app.id) {
    evmManifest.id -> store.addAccounts(id, count, cap, onProgress) != null
    solanaManifest.id -> store.addSolanaAccounts(id, count, cap, onProgress) != null
    algorandManifest.id -> store.addAlgorandAccounts(id, count, cap, onProgress) != null
    bitcoinManifest.id -> store.addBitcoinAccounts(
        id,
        requireNotNull(chain.scriptType) { "A Bitcoin run has a Script Type" },
        bitcoinNetworkOf(chain.network),
        count,
        cap,
        onProgress,
    ) != null
    else -> error("No bulk run for ${chain.app.id}")
}

/** The Bitcoin network that a registry network stands for. Its coin type is the one the account path uses, so the two agree (spec 2.2). */
private fun bitcoinNetworkOf(network: NetworkSpec): BtcNetwork = BtcNetwork.entries.single { it.coinType == network.slip44 }

/** The full name of a Script Type, as a sentence names it. */
private fun scriptName(scriptType: ScriptType): String = when (scriptType) {
    ScriptType.LEGACY -> "Legacy"
    ScriptType.NESTED_SEGWIT -> "Nested Segwit"
    ScriptType.NATIVE_SEGWIT -> "Native Segwit"
    ScriptType.TAPROOT -> "Taproot"
}

/** The line that names what a Bitcoin run adds: its Script Type in full, and the count of accounts. */
private fun bitcoinAddsLabel(scriptType: ScriptType, count: Int): String {
    val name = scriptName(scriptType)
    return if (count == 1) "Adds 1 $name account" else "Adds $count $name accounts"
}

/** Why the typed Count cannot be generated. Null when it can, and when no Count has been typed yet. */
private fun refusal(check: BulkPolicy.CountCheck): String? = when (check) {
    BulkPolicy.CountCheck.Missing, is BulkPolicy.CountCheck.Valid -> null
    BulkPolicy.CountCheck.TooFew -> "At least 1 account"
    is BulkPolicy.CountCheck.TooMany -> "Above the Bulk Cap of ${formatAccounts(check.cap)}"
}
