package app.lumio.ui.market

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.SectionStyle
import app.airvault.core.model.text
import app.lensly.core.wallet.toHex
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.evm.EvmFormat
import app.lumio.market.BrowserVisit
import app.lumio.market.ListedOrigins
import app.lumio.market.sign.transaction.SiteTransaction
import app.lumio.market.sign.transaction.TransactionDetails
import app.lumio.ui.home.AssetIcon
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.ADDRESS_LINE_STYLE
import app.lumio.ui.kit.ClearAirDisc
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.breakableHost
import app.lumio.ui.kit.decorativeMark
import app.lumio.ui.kit.saysWhole

private val SHEET_TOP = 64.dp
private val SHEET_TOP_LARGE_TEXT = 40.dp
private const val LARGE_TEXT = 1.5f

private const val UNKNOWN_REFUSED_BY_SETTING = "Lensly refuses a call it cannot read if its Unknown Contract Calls setting is Refuse."
private const val FROM_THE_BYTES = "These come from the transaction itself, not from the page."

/**
 * The sheet of a site's transaction: "Sign a Transaction", "Sign a Send" or "A Call Lumio Cannot Read", by what the reader reads of it
 * (#3871). Everything on it comes from [transaction]. [ownPending] is the warning of its nonce, and [tokenIcon] the logo of a token it calls.
 */
@Composable
internal fun SiteTransactionSheet(
    host: String,
    account: String,
    accountAddress: String,
    transaction: SiteTransaction,
    ownPending: String?,
    tokenIcon: AssetIconSpec?,
    onShow: () -> Unit,
    onRefuse: () -> Unit,
) {
    val details = transaction.details
    val unread = details as? TransactionDetails.Unread
    val footnote = when (details) {
        is TransactionDetails.Send -> "Check the address and the amount on Lensly before you sign."
        is TransactionDetails.Call -> "Check the contract and the amount on Lensly before you sign."
        is TransactionDetails.Unread -> "Check the contract on Lensly before you sign."
    }
    SignSheet(onClose = onRefuse) {
        val large = LocalDensity.current.fontScale >= LARGE_TEXT
        Body {
            RequestHead(title = "Sign a Request from $host?", host = host)
            Warnings(transactionWarnings(transaction, ownPending))
            Fact("Account", account)
            Address("Account Address", accountAddress)
            TransactionRows(transaction, tokenIcon)
            if (large) Line(footnote)
            Spacer(Modifier.height(4.dp))
        }
        Footer(note = footnote.takeUnless { large }) {
            ClearAirPrimaryButton(text = "Show to Lensly", onClick = onShow)
            ClearAirTextAction(text = "Refuse", onClick = onRefuse)
        }
    }
}

/** The warnings of [transaction], in order. The reader's warning of an unknown call says what the first warning says, so it is shown once. */
internal fun transactionWarnings(transaction: SiteTransaction, ownPending: String?): List<String> {
    val unknown = (transaction.details as? TransactionDetails.Unread)?.unknownCallWarning
    return listOfNotNull(transaction.warning, ownPending, transaction.feeWarning) + transaction.lenslyWarnings.filterNot { it == unknown }
}

/**
 * What the bytes of [transaction] give: its network, what it does, its fee and the lines on them. The sheet of a transaction and its
 * trading-key warning both show it.
 */
@Composable
internal fun ColumnScope.TransactionRows(transaction: SiteTransaction, tokenIcon: AssetIconSpec?) {
    val details = transaction.details
    val unread = details as? TransactionDetails.Unread
    val value = EvmFormat.amount(transaction.tx.value, transaction.chain.decimals, transaction.chain.symbol)
    Fact("Network", transaction.chain.name)
    when (details) {
        is TransactionDetails.Send -> {
            Fact("Amount", value, mono = true)
            Address("To", details.to)
        }
        is TransactionDetails.Call -> {
            Fact("Call", details.function, mono = true)
            details.token?.let { TokenFact(it, tokenIcon) }
            Sections(details.sections)
            if (transaction.tx.value.signum() != 0) Fact("Sends", value, mono = true)
            Address("Contract", details.contract)
        }
        is TransactionDetails.Unread -> {
            Fact("Sends", value, mono = true)
            Address("Contract", details.contract)
            Block("Data · ${details.data.size} bytes", "0x" + details.data.toHex())
        }
    }
    Fact("Network Fee", EvmFormat.amount(transaction.maxFeeWei, transaction.chain.decimals, transaction.chain.symbol), mono = true)
    transaction.feeNote?.let { Line(it) }
    if (unread == null) Line(FROM_THE_BYTES)
    if (unread?.unknownCallWarning != null) Line(UNKNOWN_REFUSED_BY_SETTING)
}

/**
 * The "Request Refused" sheet of [requests], over the page in [visit]. It waits behind the Leave sheet. A request that is being read or refused is
 * dropped when the person opens a held link or the view shows another site than the one that asked, and when this leaves the screen, as the app
 * lock makes it.
 */
@Composable
internal fun SiteRefusal(requests: SiteTransactionRequests, session: SiteSession, visit: BrowserVisit) {
    LaunchedEffect(visit.opened) {
        if (visit.opened > 0) session.requests.drop()
    }
    DisposableEffect(session) { onDispose { session.requests.drop() } }
    val refused = requests.refused
    LaunchedEffect(refused?.host, visit.host) {
        if (refused != null && refused.host != visit.host) session.requests.drop()
    }
    // The last refusal is kept, so the sheet keeps its words while it slides away.
    val last = remember { arrayOfNulls<RefusedRequest>(1) }
    if (refused != null) last[0] = refused
    val shown = last[0] ?: return
    RefusedSheet(refused?.host == visit.host && visit.leaving == null, shown.host, shown.reason, shown.note, onBack = requests::close)
}

@Composable
private fun SignSheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val top = if (LocalDensity.current.fontScale >= LARGE_TEXT) SHEET_TOP_LARGE_TEXT else SHEET_TOP
    ClearAirSheet(visible = true, onClose = onClose, top = top) { Column(content = content) }
}

/** The part of a sheet that scrolls, above its pinned buttons. */
@Composable
private fun ColumnScope.Body(content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = ClearAirSpacing.gutter), content = content)
}

@Composable
private fun Footer(note: String?, buttons: @Composable ColumnScope.() -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 8.dp, end = 18.dp, bottom = 12.dp)) {
        note?.let {
            Text(
                text = it,
                style = ClearAirType.caption,
                color = LocalClearAirPalette.current.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 9.dp),
            )
        }
        buttons()
    }
}

/** The mark and title of a sheet: the app's logo, or the site's first letter, or "!" for a site that is not listed. */
@Composable
private fun RequestHead(title: String, host: String) {
    val palette = LocalClearAirPalette.current
    val app = ListedOrigins.appOf("https://$host")
    val mark = markOf(host)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp)) {
        ClearAirDisc {
            if (mark != null) mark() else Text(text = if (app != null) host.take(1).uppercase() else "!", style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.decorativeMark())
        }
        Spacer(Modifier.width(12.dp))
        Text(text = title.breakableHost(), style = ClearAirType.titleL, color = palette.ink, modifier = Modifier.semantics { heading() }.saysWhole(title))
    }
}

/** The warnings, before every row, 2 dp apart. */
@Composable
private fun Warnings(warnings: List<String>) {
    val palette = LocalClearAirPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(bottom = 4.dp)) {
        warnings.forEach { warning ->
            Row(modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Text(text = "!", style = ClearAirType.label, color = palette.sparkText, modifier = Modifier.width(16.dp).decorativeMark(), textAlign = TextAlign.Center)
                Spacer(Modifier.width(ClearAirSpacing.xs))
                Text(text = warning, style = ClearAirType.label, color = palette.sparkText, modifier = Modifier.testTag(SIGN_WARNING_TAG))
            }
        }
    }
}

/** One named value with the hairline under it, read together. At large text the value goes under the name when the two do not fit on one line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Fact(name: String, value: String, mono: Boolean = false, icon: AssetIconSpec? = null) {
    val palette = LocalClearAirPalette.current
    val large = LocalDensity.current.fontScale >= LARGE_TEXT
    val style = if (mono) ClearAirType.rowValue else ClearAirType.rowTitle
    val shown: @Composable (Modifier) -> Unit = { modifier ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), modifier = modifier) {
            icon?.let { AssetIcon(spec = it, size = 22.dp) }
            Text(text = value, style = style, color = palette.ink, textAlign = TextAlign.End)
        }
    }
    val merged = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 11.dp)
    if (large) {
        FlowRow(modifier = merged, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(text = name, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.align(Alignment.CenterVertically))
            shown(Modifier.weight(1f).align(Alignment.CenterVertically).width(IntrinsicSize.Max))
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = merged) {
            Text(text = name, style = ClearAirType.small, color = palette.ink2)
            shown(Modifier.weight(1f).padding(start = 14.dp))
        }
    }
    Rule()
}

@Composable
private fun TokenFact(symbol: String, icon: AssetIconSpec?) = Fact("Token", symbol, icon = icon)

/** A named address over its own lines, whole, in groups of four. */
@Composable
private fun Address(name: String, address: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp)) {
        Text(text = name, style = ClearAirType.small, color = LocalClearAirPalette.current.ink2, modifier = Modifier.padding(bottom = 4.dp))
        GroupedAddress(address, Modifier)
    }
    Rule()
}

/** A named value too long to stand beside its name, whole. */
@Composable
private fun Block(name: String, value: String) {
    val palette = LocalClearAirPalette.current
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp)) {
        Text(text = name, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(bottom = 4.dp))
        Text(text = value, style = ADDRESS_LINE_STYLE, color = palette.ink2)
    }
    Rule()
}

/** The longest value that stands beside its name: an amount with its symbol fits, a longer text takes its own lines. */
private const val BESIDE_CHARS = 24

/** The reader's own rows of a call, in its order. The selector, the calldata and its words repeat the arguments as raw bytes, and are left out. */
@Composable
private fun ColumnScope.Sections(sections: List<ReviewSection>) {
    val palette = LocalClearAirPalette.current
    sections.forEach { section ->
        if (section.heading !in UNNAMED_SECTIONS) Line(section.heading)
        section.rows.filterNot(::repeatsTheBytes).forEachIndexed { index, row ->
            val value = row.value
            Column(modifier = Modifier.padding(start = (row.depth * 12).dp)) {
                when {
                    // A row with a value is no step, even in a section of steps.
                    section.style == SectionStyle.Steps && value == null -> Text(text = "${index + 1}. ${row.label}", style = ClearAirType.small, color = palette.ink, modifier = Modifier.padding(vertical = 4.dp))
                    value == null -> Line(row.label)
                    value is DisplayValue.Address -> Address(row.label, value.address)
                    value.text().length > BESIDE_CHARS -> Block(row.label, value.text())
                    else -> Fact(row.label, value.text(), mono = true)
                }
                row.notes.forEach { Line(it) }
            }
        }
    }
}

/** The reader's headings of a call's own header and arguments, which need no line. */
private val UNNAMED_SECTIONS = setOf("Transaction", "Arguments")
private val WORD_LABEL = Regex("Word \\d+")

/** By the reader's own labels and fields, so an argument that the contract names `selector` or `calldata` stays. */
private fun repeatsTheBytes(row: ReviewRow): Boolean {
    val field = row.field?.value.orEmpty()
    return (row.label == "Selector" && field.endsWith(".selector")) || (row.label == "Calldata" && field.endsWith(".calldata")) ||
        (row.field == null && WORD_LABEL.matches(row.label))
}

/** A line of the request in the secondary ink. */
@Composable
private fun Line(text: String) =
    Text(text = text, style = ClearAirType.caption, color = LocalClearAirPalette.current.ink2, modifier = Modifier.padding(top = 10.dp))

@Composable
private fun Rule() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(LocalClearAirPalette.current.hairline))
