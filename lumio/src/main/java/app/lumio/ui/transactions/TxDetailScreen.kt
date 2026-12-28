package app.lumio.ui.transactions

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.app.AddressBookEntry
import app.lensly.app.addressKeyOf
import app.lensly.app.isAddressLikeName
import app.lensly.app.plainName
import app.lensly.app.withAddressLikeReason
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.solana.SolanaAccount
import app.lensly.ui.components.lumioPress
import app.lensly.ui.components.pressOutset
import app.lensly.ui.theme.ClearAirMotion
import app.lensly.ui.theme.ClearAirPalette
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.data.net.Networks
import app.lumio.home.Masking
import app.lumio.pair.PairedWallet
import app.lumio.portfolio.PortfolioFormat
import app.lumio.transactions.ActivityText
import app.lumio.transactions.PendingAttempt
import app.lumio.transactions.TxDetail
import app.lumio.ui.kit.ClearAirAddressGrid
import app.lumio.ui.kit.AddressRow
import app.lumio.ui.kit.ClearAirDialog
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirTag
import app.lumio.ui.kit.ClearAirTestnetHatch
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.LocalFiat
import app.lumio.ui.kit.hashLineText
import app.lumio.ui.kit.spokenHash
import app.lumio.ui.kit.rememberCopyAction
import app.lumio.ui.send.PendingSendCard
import app.lumio.ui.shell.LumioPageScreen
import app.lumio.ui.wallets.unnamedMonogram
import app.lumio.ui.wallets.unnamedTitle
import java.math.BigDecimal
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The test tag of the explorer action, which asks before it opens a browser. */
const val TX_EXPLORER_TAG = "tx-explorer"

/** The side of the status disc, which is the mock's 56 dp circle, and the side of a row's monogram. */
private val STATUS_DISC = 56.dp
private val ADDRESS_DISC = 36.dp

/** The side of the monogram on the address sheet, which is larger than a row's. */
internal val MONOGRAM_BIG = 48.dp

/** The side of the spark on a pending status disc, and of the spark that leads a pending status line. */
private val STATUS_SPARK = 7.dp
private val LINE_SPARK = 5.dp

/** The corner and outline of a check card. */
private val CARD_CORNER = 18.dp
private val CARD_BORDER = 1.5.dp

/** The start of an unverified token's contract address: the gutter, the row's disc and the gap after it, so it lines up with the name above it. */
private val UNVERIFIED_CONTRACT_INSET = ClearAirSpacing.gutter + ADDRESS_DISC + ClearAirSpacing.sm

/** The gap between the status line and the UNVERIFIED tag under it. */
private val UNVERIFIED_TAG_GAP = 6.dp

/** The height of an address row, which is one line of name and one of detail. */
private val ADDRESS_ROW_MIN_HEIGHT = 54.dp

/**
 * The transaction page: its status, its two sides, its details and its hash. The page is titled by the transaction itself, such as "Sent 0.25 MON".
 * Every address on the page is tappable and opens its address-book sheet, so a counterparty is named the same way everywhere. [accountNames] names the
 * wallet's own accounts, and [book] is the wallet's address book, both by the address key; [addressLikeNamed] holds the keys of the accounts whose
 * Display Name looks like part of an address, so their line says why it is not shown (#3386). The page is read only: names are made on Lensly.
 * [onCancelSend] opens the cancel of a pending send by its send's ID, from the Pending Send card, and [onOpenPending] its Pending Send, null on a chain
 * whose Pending Send is not built.
 */
@Composable
fun TransactionDetailScreen(
    detail: TxDetail,
    accountNames: Map<String, String>,
    book: List<AddressBookEntry>,
    backLabel: String,
    showBalance: Boolean,
    onAddress: (String) -> Unit,
    onExplorer: () -> Unit,
    onBack: () -> Unit,
    onLock: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
    unnamedAccount: AccountFace = AccountFace.UNKNOWN,
    addressLikeNamed: Set<String> = emptySet(),
    onCancelSend: (sendId: String) -> Unit = {},
    onOpenPending: ((sendId: String) -> Unit)? = null,
) {
    val palette = LocalClearAirPalette.current
    val tx = detail.tx
    val title = titleOf(detail, zone = zone, shown = showBalance)
    var askExplorer by remember { mutableStateOf(false) }
    LumioPageScreen(title = title, backLabel = backLabel, offline = null, onBack = onBack, onLock = onLock) {
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = ClearAirSpacing.xxl)) {
            if (tx.network.testnet) ClearAirTestnetHatch(text = "TESTNET · TEST FUNDS HAVE NO VALUE")
            StatusHero(detail = detail, title = title, zone = zone, shown = showBalance)
            if (ActivityText.isNotSent(tx)) NotSentNote()
            detail.attempt?.takeIf { tx.status == TxStatus.PENDING }?.let { attempt ->
                val sendId = attempt.sendId
                PendingSendCard(
                    summary = pendingSummaryOf(attempt),
                    onCancel = { sendId?.let(onCancelSend) },
                    onOpen = if (sendId != null && onOpenPending != null) ({ onOpenPending(sendId) }) else null,
                )
            }
            val counterparty = tx.counterparty
            val incoming = tx.direction == TxDirection.IN
            if (counterparty != null) {
                CheckCard(
                    eyebrow = if (incoming) "From" else "To",
                    address = counterparty,
                    line = counterpartyLine(entryOf(counterparty, book)),
                    onClick = { onAddress(counterparty) },
                )
            }
            // An Algorand transaction that rekeyed the account, or closed it out, names where control or the remaining balance went (#2802).
            tx.rekeyTo?.let { to ->
                CheckCard(eyebrow = "Control Moved To", address = to, line = counterpartyLine(entryOf(to, book)), onClick = { onAddress(to) })
            }
            tx.closeTo?.let { to ->
                CheckCard(eyebrow = "Remaining Balance Sent To", address = to, line = counterpartyLine(entryOf(to, book)), onClick = { onAddress(to) })
            }
            Sectioned(label = if (incoming) "To" else "From")
            PartyRow(
                line = ownLine(tx.account, name = accountNames[addressKeyOf(tx.account)], unnamed = unnamedAccount, addressLike = addressKeyOf(tx.account) in addressLikeNamed),
                onClick = { onAddress(tx.account) },
            )
            // An Algorand asset is a number, not an address: the details name it by its Asset ID instead.
            tx.asset.contract?.takeIf { !tx.network.isAlgo }?.let { contract ->
                Sectioned(label = "Token Contract")
                val entry = entryOf(contract, book)
                PartyRow(
                    line = PartyLine(
                        name = tx.asset.name,
                        detail = entry?.let(::addressBookSourceOf) ?: "Tap to add it on Lensly",
                        named = true,
                    ),
                    onClick = { onAddress(contract) },
                )
                // A token that no list knows shows its whole contract: a lookalike contract matches the first and last digits (#3659).
                if (detail.unverified) {
                    ClearAirAddressGrid(
                        address = contract,
                        style = ClearAirType.address,
                        modifier = Modifier.padding(start = UNVERIFIED_CONTRACT_INSET, end = ClearAirSpacing.gutter, bottom = ClearAirSpacing.xs),
                    )
                }
            }
            Spacer(Modifier.height(ClearAirSpacing.lg))
            Details(detail = detail)
            // A send that was never confirmed has no hash on chain and nothing on the explorer. A chain with no explorer on file has none either.
            if (!ActivityText.isNotSent(tx)) {
                Spacer(Modifier.height(ClearAirSpacing.md))
                if (detail.explorerUrl != null) {
                    ClearAirTextAction(
                        text = "View on Explorer",
                        onClick = { askExplorer = true },
                        modifier = Modifier.padding(start = ClearAirSpacing.gutter),
                    )
                }
            }
            if (detail.flags.isNotEmpty()) {
                Spacer(Modifier.height(ClearAirSpacing.lg))
                Text(
                    text = "Flagged by the Spam Check",
                    style = ClearAirType.label,
                    color = palette.ink2,
                    modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
                )
                for (flag in detail.flags) {
                    Text(text = flag, style = ClearAirType.body, color = palette.ink2, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
                }
            }
        }
    }
    if (askExplorer) {
        val host = detail.explorerUrl?.let { runCatching { URI(it).host }.getOrNull() } ?: "the explorer"
        ClearAirDialog(
            title = "Open $host in Your Browser?",
            onDismiss = { askExplorer = false },
            actions = {
                ClearAirPrimaryButton(
                    text = "Open",
                    onClick = {
                        askExplorer = false
                        onExplorer()
                    },
                    modifier = Modifier.testTag(TX_EXPLORER_TAG),
                )
                ClearAirTextAction(text = "Cancel", onClick = { askExplorer = false }, modifier = Modifier.align(Alignment.CenterHorizontally))
            },
        )
    }
}

/** What an address reads as on the page: its name, the line under it, and whether the name is a known one that gets a sunk monogram. */
internal data class PartyLine(val name: String, val detail: String, val named: Boolean, val address: String? = null, val monogram: String? = null)

/** The name and monogram of an own account that has no name: the wallet list's "Account 1" and "E1", or "Account" and "?" when the wallet does not hold it. */
data class AccountFace(val title: String, val monogram: String) {
    companion object {
        val UNKNOWN = AccountFace(title = "Account", monogram = "?")
    }
}

/**
 * The title of the page: the transaction's line, its amount and its ticker, such as "Sent 0.25 MON". The amount is hidden when balances are. An Algorand
 * opt-in is "Opted In to {unit}", and a transaction that moved no coin of the account is "Other Transaction".
 */
private fun titleOf(detail: TxDetail, zone: ZoneId, shown: Boolean): String {
    val tx = detail.tx
    val line = ActivityText.line(tx, chain = detail.chain, usd = detail.usd, party = null, zone = zone)
    // A Not Sent opt-in keeps the Not Sent title with its amount: "Not Sent to USDC" would read as a send to USDC.
    if (ActivityText.isOptIn(tx) && !line.notSent) return "${line.title} to ${tx.asset.symbol}"
    if (line.title == OTHER_TRANSACTION) return line.title
    val coins = PortfolioFormat.coins(BigDecimal(tx.amount).movePointLeft(tx.asset.decimals))
    return "${line.title} ${Masking.amount(coins, hidden = !shown)} ${tx.asset.symbol}"
}

/** The address-book entry of [address], matched by its key, or null when the book has none. */
private fun entryOf(address: String, book: List<AddressBookEntry>): AddressBookEntry? =
    book.firstOrNull { addressKeyOf(it.address) == addressKeyOf(address) }

/**
 * The other side's line: its entry's name, as plain text, when the address book has it, with the reason when that name looks like part of an
 * address and is not shown (#3386), and otherwise "Not in Address Book", with the invitation to add it.
 */
internal fun counterpartyLine(entry: AddressBookEntry?): PartyLine = if (entry != null) {
    PartyLine(name = entry.plainName(), detail = withAddressLikeReason(addressBookSourceOf(entry), isAddressLikeName(entry.name)), named = true)
} else {
    PartyLine(name = "Not in Address Book", detail = "Tap to add it on Lensly", named = false)
}

/**
 * The face of the account at [address] when it has no name: its place among [wallet]'s accounts of its chain, or [AccountFace.UNKNOWN] when the wallet does not
 * hold it. A Bitcoin account holds an address on its receive and its change chain, as far as the scan's gap limit reaches, since a transaction is stored
 * under each address it touched.
 */
internal fun unnamedFaceOf(wallet: PairedWallet?, address: String): AccountFace {
    if (wallet == null) return AccountFace.UNKNOWN
    val key = addressKeyOf(address)
    val place = wallet.evmAccounts.firstOrNull { addressKeyOf(it.address) == key }?.let { Networks.EIP155 to it.index }
        ?: wallet.bitcoinKeys.indexOfFirst { key in it }
            .takeIf { it >= 0 }?.let { Networks.BIP122 to it }
        ?: wallet.solana.indexOfFirst { addressKeyOf(SolanaAccount.addressOf(it)) == key }.takeIf { it >= 0 }?.let { Networks.SOLANA to it }
        ?: wallet.algorand.indexOfFirst { addressKeyOf(AlgorandAccount.addressOf(it)) == key }.takeIf { it >= 0 }?.let { Networks.ALGORAND to it }
        ?: return AccountFace.UNKNOWN
    return AccountFace(title = unnamedTitle(place.second), monogram = unnamedMonogram(place.first, place.second))
}

/** The wallet's own account: its name, or the face of an unnamed one, the line that says it is the owner's, and its address on a line of its own. */
internal fun ownLine(address: String, name: String?, unnamed: AccountFace, addressLike: Boolean = false): PartyLine = PartyLine(
    name = name ?: unnamed.title,
    detail = withAddressLikeReason("Your account", addressLike),
    named = true,
    address = address,
    monogram = if (name == null) unnamed.monogram else null,
)

/**
 * The status hero: the status glyph in a disc, the title with its amount, and under it the time, the status and the value in dollars. A pending item
 * leads its line with the spark and says "Confirming", and a failed one shows its alert in a rose ring.
 */
@Composable
private fun StatusHero(detail: TxDetail, title: String, zone: ZoneId, shown: Boolean) {
    val palette = LocalClearAirPalette.current
    val tx = detail.tx
    val pending = tx.status == TxStatus.PENDING
    val fiat = detail.usd?.takeIf { !tx.network.testnet }?.let { Masking.amount(LocalFiat.current.amount(it), hidden = !shown) }
    val date = dateOf(tx.timestampMs, zone)
    val summary = if (pending) listOfNotNull(statusOf(tx.status), date, fiat).joinToString(" · ") else listOfNotNull(date, statusOf(tx.status), fiat).joinToString(" · ")
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDisc(
            glyph = heroGlyph(tx),
            color = heroColor(tx, palette),
            failed = tx.status == TxStatus.FAILED,
            pending = pending,
        )
        Spacer(Modifier.width(ClearAirSpacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = ClearAirType.titleL, color = palette.ink)
            Row(verticalAlignment = Alignment.Top) {
                if (pending) {
                    SparkMark(side = LINE_SPARK, modifier = Modifier.padding(top = 7.dp))
                    Spacer(Modifier.width(ClearAirSpacing.xs))
                }
                Text(text = summary, style = ClearAirType.body, color = palette.ink2)
            }
            if (detail.unverified) {
                Spacer(Modifier.height(UNVERIFIED_TAG_GAP))
                ClearAirTag(text = UNVERIFIED)
            }
        }
    }
}

/** The status disc: a sunk circle with the glyph in it, a rose ring when the transaction failed, and the spark when it is pending. */
@Composable
private fun StatusDisc(glyph: TxGlyph, color: Color, failed: Boolean, pending: Boolean) {
    val palette = LocalClearAirPalette.current
    Box(
        modifier = Modifier
            .size(STATUS_DISC)
            .clip(CircleShape)
            .background(if (failed) Color.Transparent else palette.raised)
            .then(if (failed) Modifier.border(2.dp, palette.rose, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        TxGlyphIcon(glyph = glyph, color = color)
        if (pending) SparkMark(side = STATUS_SPARK, modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp))
    }
}

/** The glyph of the status: a failed transaction is an alert, a settled send is a tick, and every other one is its direction. */
private fun heroGlyph(tx: LumioTx): TxGlyph = when {
    tx.status == TxStatus.FAILED -> TxGlyph.FAILED
    tx.status == TxStatus.CONFIRMED && tx.direction == TxDirection.OUT -> TxGlyph.SETTLED
    else -> glyphOf(tx.direction)
}

/** The colour of the status: rose when it failed, ink while it is pending or moves to the account itself, and vault blue when it settled. */
private fun heroColor(tx: LumioTx, palette: ClearAirPalette): Color = when {
    tx.status == TxStatus.FAILED -> palette.rose
    tx.status == TxStatus.PENDING || tx.direction == TxDirection.SELF -> palette.ink
    else -> palette.vaultBlue
}

/**
 * The check card of the other side of a transaction: an outline in ink around its eyebrow, its name with the line that says how Lumio knows it, and the
 * full address in groups of four. The whole card opens the address's sheet.
 */
@Composable
private fun CheckCard(eyebrow: String, address: String, line: PartyLine, onClick: () -> Unit) {
    val palette = LocalClearAirPalette.current
    val shape = RoundedCornerShape(CARD_CORNER)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.xs)
            .lumioPress(scale = ClearAirMotion.PRESS_SCALE, shape = shape, releaseSpring = ClearAirMotion.press, onClick = onClick)
            .clip(shape)
            .background(palette.sheet)
            .border(CARD_BORDER, palette.ink, shape)
            .padding(horizontal = 14.dp, vertical = ClearAirSpacing.xs),
    ) {
        ClearAirEyebrow(text = eyebrow)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Monogram(text = monogramOf(line.name, named = line.named), known = line.named)
            Spacer(Modifier.width(ClearAirSpacing.sm))
            AddressText(line = line, modifier = Modifier.weight(1f), wrapName = true)
            ClearAirIcon(glyph = ClearAirGlyph.CHEVRON, color = palette.ink3)
        }
        ClearAirAddressGrid(address = address, modifier = Modifier.padding(top = ClearAirSpacing.xs, bottom = ClearAirSpacing.xxs))
    }
}

/** A row of an address on the page: its monogram, its name with the line under it, and a chevron, since the row opens the address's sheet. */
@Composable
private fun PartyRow(line: PartyLine, onClick: () -> Unit) {
    val palette = LocalClearAirPalette.current
    AddressRow(
        minHeight = ADDRESS_ROW_MIN_HEIGHT,
        addressInset = ADDRESS_DISC + ClearAirSpacing.sm,
        footerAddress = line.address,
        press = Modifier.lumioPress(scale = ClearAirMotion.PRESS_SCALE, releaseSpring = ClearAirMotion.press, onClick = onClick),
    ) {
        Monogram(text = line.monogram ?: monogramOf(line.name, named = line.named), known = line.named)
        Spacer(Modifier.width(ClearAirSpacing.sm))
        AddressText(line = line, modifier = Modifier.weight(1f))
        ClearAirIcon(glyph = ClearAirGlyph.CHEVRON, color = palette.ink3)
    }
}

/**
 * The name of an address with the line under it, as a column. The name is one line cut with an ellipsis, or with [wrapName] it wraps at word boundaries
 * to as many lines as it needs (#1801).
 */
@Composable
private fun AddressText(line: PartyLine, modifier: Modifier = Modifier, wrapName: Boolean = false) {
    val palette = LocalClearAirPalette.current
    Column(modifier = modifier) {
        Text(
            text = line.name,
            style = ClearAirType.rowTitle,
            color = palette.ink,
            maxLines = if (wrapName) Int.MAX_VALUE else 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(text = line.detail, style = ClearAirType.body, color = palette.ink2)
    }
}

/**
 * The details: the network, the fee, and the hash, which copies on tap and says so for a moment. The fee of a pending attempt is its Max Fee on an EVM chain,
 * whose fee is a cap, and its Fee elsewhere, as on Bitcoin, where the attempt pays exactly its planned fee (frame p-txdetail).
 */
@Composable
private fun Details(detail: TxDetail) {
    val palette = LocalClearAirPalette.current
    val copy = rememberCopyAction(value = detail.tx.hash, label = "Transaction Hash")
    val attempt = detail.attempt?.takeIf { detail.tx.status == TxStatus.PENDING }
    val tx = detail.tx
    KeyValue(label = "Network", value = detail.chain)
    if (tx.network.isAlgo) tx.asset.contract?.let { KeyValue(label = "Asset ID", value = it) }
    when {
        attempt != null -> KeyValue(label = if (tx.network.isEvm) "Max Fee" else "Fee", value = attempt.maxFee, note = "Attempt ${attempt.number}, if it confirms")
        // An Algorand row with no fee is one the account did not pay for (a receive): it has no Fee row, as the approved frame draws it. A send that was
        // never confirmed paid none.
        tx.network.isAlgo && detail.feeText == null && !ActivityText.isNotSent(tx) -> Unit
        else -> KeyValue(label = "Fee", value = detail.feeText ?: "None")
    }
    tx.blockNumber?.let { KeyValue(label = "Block", value = String.format(Locale.ROOT, "%,d", it)) }
    if (ActivityText.isNotSent(tx)) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressOutset(Modifier.clickable(onClick = copy.copy), vertical = 7.dp)
            .padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = "Hash", style = ClearAirType.body, color = palette.ink2, modifier = Modifier.weight(1f))
        if (copy.copied) {
            Text(text = "Hash copied", style = ClearAirType.rowValue, color = palette.ink, textAlign = TextAlign.End)
        } else {
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = hashLineText(detail.tx.hash),
                    style = ClearAirType.rowValue,
                    color = palette.ink,
                    textAlign = TextAlign.End,
                    modifier = Modifier.clearAndSetSemantics { text = spokenHash(detail.tx.hash) },
                )
                if (attempt != null) {
                    Text(text = "Attempt ${attempt.number}", style = ClearAirType.caption, color = palette.ink2, textAlign = TextAlign.End, modifier = Modifier.padding(top = 1.dp))
                }
            }
        }
    }
}

/**
 * The note under the hero of an Algorand send that was never confirmed: an alert in rose and the sentence that says what happened, on a raised card.
 */
@Composable
private fun NotSentNote() {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ClearAirSpacing.gutter)
            .clip(RoundedCornerShape(NOTE_CORNER))
            .background(palette.raised)
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        ClearAirIcon(glyph = ClearAirGlyph.ALERT, color = palette.rose, size = 18.dp)
        Spacer(Modifier.width(10.dp))
        Text(text = NOT_SENT_TEXT, style = ClearAirType.body, color = palette.ink, modifier = Modifier.weight(1f))
    }
}

/** One label and its value, as a row of the details. */
@Composable
internal fun KeyValue(
    label: String,
    value: String,
    valueStyle: TextStyle = ClearAirType.rowValue,
    labelStyle: TextStyle = ClearAirType.body,
    minHeight: Dp = 0.dp,
    divider: Boolean = false,
    note: String? = null,
) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ClearAirSpacing.gutter)
            .heightIn(min = minHeight)
            .then(if (divider) Modifier.drawBehind { drawRect(palette.hairline, topLeft = Offset(0f, size.height - 1.dp.toPx()), size = Size(size.width, 1.dp.toPx())) } else Modifier)
            .padding(vertical = ClearAirSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = labelStyle, color = palette.ink2, modifier = Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            Text(text = value, style = valueStyle, color = palette.ink, textAlign = TextAlign.End)
            if (note != null) Text(text = note, style = ClearAirType.caption, color = palette.ink2, textAlign = TextAlign.End, modifier = Modifier.padding(top = 1.dp))
        }
    }
}

/** A small label above a group of addresses. */
@Composable
private fun Sectioned(label: String) {
    ClearAirEyebrow(text = label, modifier = Modifier.padding(start = ClearAirSpacing.gutter, top = ClearAirSpacing.md))
}

/**
 * The initials in a circle: a sunk disc for a known party, and a dashed ring for one that is not in the address book. The letters are sized in the disc's
 * own pixels, not the system font scale, so both stay in it at a large font scale.
 */
@Composable
internal fun Monogram(text: String, known: Boolean = true, size: Dp = ADDRESS_DISC, textStyle: TextStyle = ClearAirType.label, ring: Dp = 1.6.dp, textColor: Color? = null) {
    val palette = LocalClearAirPalette.current
    val density = LocalDensity.current
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        if (known) {
            Box(modifier = Modifier.fillMaxSize().clip(CircleShape).background(palette.raised))
        } else {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = ring.toPx()
                drawCircle(
                    color = palette.ink3,
                    radius = this.size.minDimension / 2 - stroke / 2,
                    style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH, GAP))),
                )
            }
        }
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
            Text(text = text, style = textStyle, color = textColor ?: palette.ink)
        }
    }
}

/** The initials of [name]: its first letters, or a question mark for an address that no one has named. */
internal fun monogramOf(name: String, named: Boolean): String {
    if (!named) return "?"
    val words = name.split(' ', '#').filter { it.isNotBlank() }
    return words.take(2).joinToString("") { it.first().uppercase(Locale.ROOT) }.ifEmpty { "?" }
}

/** The line under the pending card: the attempts of the send, that it is not confirmed yet, and the max fee per gas when the attempt holds it. */
private fun pendingSummaryOf(attempt: PendingAttempt): String {
    val count = if (attempt.attempts == 1) "1 attempt" else "${attempt.attempts} attempts"
    val fee = attempt.gwei?.let { " · max fee $it gwei" }.orEmpty()
    return "$count · not confirmed yet$fee"
}

/** The date and clock of [epochMs], such as "21 Nov · 14:02" in the wording of the page. */
private fun dateOf(epochMs: Long, zone: ZoneId): String {
    val time = Instant.ofEpochMilli(epochMs).atZone(zone)
    return "${DATE.format(time)} · ${CLOCK.format(time)}"
}

/** The status in words: confirmed, confirming, or failed. */
private fun statusOf(status: TxStatus): String = when (status) {
    TxStatus.CONFIRMED -> "Confirmed"
    TxStatus.PENDING -> "Confirming"
    TxStatus.FAILED -> "Failed"
}

/** What a Not Sent page says happened (#2802). */
internal const val NOT_SENT_TEXT = "This transaction was not confirmed and can no longer confirm. It moved nothing and paid no fee."

/** The title of a transaction that moved no coin of the account. */
private const val OTHER_TRANSACTION = "Other Transaction"

/** The corner of the Not Sent note. */
private val NOTE_CORNER = 14.dp

private val DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private const val DASH = 4f
private const val GAP = 3f
