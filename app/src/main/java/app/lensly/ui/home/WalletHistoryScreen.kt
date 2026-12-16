package app.lensly.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.airvault.core.model.ChainId
import app.airvault.core.model.RecordRow
import app.airvault.core.model.isSingleLinePrintable
import app.lensly.app.AddressBookEntry
import app.lensly.app.BITCOIN_FAMILY
import app.lensly.app.InternalAccount
import app.lensly.app.VisualIdentity
import app.lensly.app.addressKeyOf
import app.lensly.app.addressNotesOf
import app.lensly.app.isAddressLikeName
import app.lensly.app.plainName
import app.lensly.app.withAddressLikeReason
import app.lensly.app.sign.BitcoinRecordFacts
import app.lensly.app.sign.NoticeLevel
import app.lensly.app.sign.ReviewKind
import app.lensly.app.sign.ReviewOutcome
import app.lensly.app.sign.ReviewRecord
import app.lensly.app.sign.recordChainOf
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.wallet.toHex
import app.lensly.ui.components.DetailTopBar
import app.lensly.ui.components.LenslyIcons
import app.lensly.ui.profile.swatch
import app.lensly.ui.sign.ChainNetworkLogo
import app.lensly.ui.sign.ReviewAddress
import app.lensly.ui.sign.ReviewField
import app.airvault.chains.bitcoin.signer.btcText
import app.airvault.chains.bitcoin.signer.tenthsText
import app.lensly.ui.sign.groupHex
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.lenslyClearPalette
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val EMPTY_BODY =
    "Each request you review on this wallet is listed here, with what you decided. The list stays on this device."
private const val REQUEST_LABEL = "Request"
private const val BITCOIN_LABEL = "Bitcoin Transaction"

/**
 * The Review Records of one wallet, newest first, under the day each was made. A row shows the outcome, the network, what the
 * request did, its amount and the time. A tap opens every recorded fact, with each address in full. With no record yet, the screen
 * says what will be listed here.
 *
 * [networks] is the registry. A row's logo is the logo of the network its record names, looked up there by name.
 * [addressBook] is read for the notes of each address the sheet shows. A tap on an address calls [onOpenAddress] with the address and its
 * chain, so the Address Book can open its entry, or a new one for it.
 */
@Composable
fun WalletHistoryScreen(
    walletName: String,
    records: List<ReviewRecord>,
    networks: List<NetworkEntry>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    addressBook: List<AddressBookEntry> = emptyList(),
    accounts: Map<String, InternalAccount> = emptyMap(),
    onOpenAddress: ((String, ChainId) -> Unit)? = null,
) {
    var open by remember { mutableStateOf<ReviewRecord?>(null) }
    LenslyClearTheme {
        ClearScreen(
            modifier = modifier,
            topBar = { DetailTopBar(title = "History", onBack = onBack) },
        ) {
            Text(
                text = walletName.uppercase(),
                style = if (isLargeText()) ClearText.titleL else ClearText.titleXL,
                color = lenslyClearPalette().ink,
                modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xs),
            )
            if (records.isEmpty()) {
                ClearEmpty(title = "No Reviews Yet", body = EMPTY_BODY)
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    records.groupBy { dayOf(it.atMs) }.forEach { (day, dayRecords) ->
                        item(key = day.toString()) { DayHeader(day) }
                        itemsIndexed(dayRecords) { index, record ->
                            HistoryRow(record = record, networks = networks, onClick = { open = record }, first = index == 0)
                        }
                    }
                }
            }
        }
    }
    open?.let { record ->
        HistoryDetailSheet(
            record = record,
            networks = networks,
            addressBook = addressBook,
            accounts = accounts,
            onDismiss = { open = null },
            onOpenAddress = onOpenAddress,
        )
    }
}

@Composable
internal fun DayHeader(day: LocalDate) {
    ClearSection(title = day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)))
}

/** What a list with no record says, centred under the heading: a mark, a title and a line. */
@Composable
internal fun ClearEmpty(title: String, body: String) {
    val palette = lenslyClearPalette()
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 48.dp, bottom = ClearAirSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(imageVector = HomeIcons.History, contentDescription = null, tint = palette.ink2, modifier = Modifier.size(32.dp))
        Text(
            text = title,
            style = ClearText.titleL,
            color = palette.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = ClearAirSpacing.md).semantics { heading() },
        )
        Text(
            text = body,
            style = ClearAirType.body.fullLine(),
            color = palette.ink2,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = ClearAirSpacing.xs),
        )
    }
}

/**
 * One record: its outcome, its logo, what the request did, and the time, with its amount at the end of the row, or under it at large text. A
 * row on the all-wallet Activity screen also names its wallet, through [walletName], after a dot in that wallet's colour, through
 * [walletIdentity]. The [first] row of a day has no hairline above it.
 */
@Composable
internal fun HistoryRow(
    record: ReviewRecord,
    networks: List<NetworkEntry>,
    onClick: () -> Unit,
    walletName: String? = null,
    walletIdentity: VisualIdentity? = null,
    first: Boolean = false,
) {
    val palette = lenslyClearPalette()
    val (markIcon, markTint) = outcomeMark(record.outcome)
    val amount = shownAmount(record)
    val large = isLargeText()
    val amountText: @Composable () -> Unit = {
        if (amount != null) Text(text = amount, style = ClearAirType.rowValue.fullLine(), color = palette.ink, softWrap = !large, maxLines = if (large) Int.MAX_VALUE else 1)
    }
    ClearRow(first = first, onClick = onClick) {
        Box(modifier = Modifier.width(22.dp), contentAlignment = Alignment.Center) {
            Icon(imageVector = markIcon, contentDescription = outcomeLabel(record.outcome), tint = markTint, modifier = Modifier.size(20.dp))
        }
        // The row is read as one item and no text beside the logo names the network, so the logo carries the name.
        Box(modifier = record.networkName?.let { name -> Modifier.semantics { contentDescription = name } } ?: Modifier) {
            ChainNetworkLogo(chain = recordChainOf(record), networkName = record.networkName, networks = networks, size = 18.dp)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = record.function ?: record.refusal ?: requestLabel(record),
                style = ClearText.rowTitle,
                color = palette.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (walletName == null) {
                Text(text = timeOf(record.atMs), style = ClearText.caption, color = palette.ink2)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    walletIdentity?.let { identity -> Box(Modifier.size(10.dp).clip(CircleShape).background(identity.colour.swatch())) }
                    Text(
                        text = walletName,
                        modifier = Modifier.weight(1f, fill = false),
                        style = ClearText.caption,
                        color = palette.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(text = "· ${timeOf(record.atMs)}", style = ClearText.caption, color = palette.ink2, softWrap = false)
                }
            }
            if (large) amountText()
        }
        if (!large) amountText()
    }
}

/**
 * Every fact the record holds. Each address it shows is a list row: a tap closes the sheet, then calls [onOpenAddress] with the address
 * and its chain. Each row shows what the Address Book holds for the address, from [addressBook]: its name, label and notes, or "Not in
 * address book". The sheet scrolls, since a message or a long call can be tall.
 */
@Composable
internal fun HistoryDetailSheet(
    record: ReviewRecord,
    networks: List<NetworkEntry>,
    addressBook: List<AddressBookEntry>,
    accounts: Map<String, InternalAccount> = emptyMap(),
    onDismiss: () -> Unit,
    onOpenAddress: ((String, ChainId) -> Unit)? = null,
) {
    ClearSheet(onDismiss = onDismiss) {
        HistoryDetailContent(record, networks, addressBook, accounts, onDismiss, onOpenAddress)
    }
}

/** What the record sheet holds: the outcome, then every fact of [record]. A screenshot test draws it in place of the sheet window. */
@Composable
internal fun HistoryDetailContent(
    record: ReviewRecord,
    networks: List<NetworkEntry>,
    addressBook: List<AddressBookEntry>,
    accounts: Map<String, InternalAccount>,
    onDismiss: () -> Unit,
    onOpenAddress: ((String, ChainId) -> Unit)?,
) {
    val chain = recordChainOf(record)
    val open = tapOf(chain, onOpenAddress, onDismiss)
    // Each address of the record shows the logo of the network the record names, as its row does.
    val logo: @Composable () -> Unit = { ChainNetworkLogo(chain = chain, networkName = record.networkName, networks = networks, size = 16.dp) }
    Column {
        OutcomeHero(record)
        Column(modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, bottom = ClearAirSpacing.md)) {
            RecordField("Network") { FactText(networkLine(record)) }
            record.address?.let { address ->
                AddressFact(
                    label = if (record.accountIndex == null) "Account" else "Account ${record.accountIndex}",
                    value = address,
                    chain = chain,
                    book = addressBook,
                    accounts = accounts,
                    open = open,
                    logo = logo,
                )
            }
            RecordField("Kind") { FactText(kindLabel(record.kind)) }
            record.bitcoin?.let { facts -> BitcoinFacts(record, facts, addressBook, accounts, open, logo) }
            record.function?.let { function -> RecordField("Function") { FactText(function) } }
            record.to?.let { to ->
                AddressFact(label = "To", value = to, chain = chain, book = addressBook, accounts = accounts, open = open, logo = logo)
            }
            shownAmount(record)?.let { amount -> RecordField("Amount") { RecordMono(amount) } }
            record.tokenContract?.let { contract ->
                AddressFact(
                    label = "Token Contract",
                    value = contract,
                    chain = chain,
                    book = addressBook,
                    accounts = accounts,
                    open = open,
                    logo = logo,
                )
            }
            if (record.fee.isNotEmpty()) RecordField("Fee") { LabelledRows(record.fee, chain, addressBook, accounts, open, logo) }
            if (record.params.isNotEmpty()) RecordField("Details") { LabelledRows(record.params, chain, addressBook, accounts, open, logo) }
            record.origin?.let { origin -> RecordField("Claimed by Request (Not Verified)") { FactText(historyOrigin(origin)) } }
            record.refusal?.let { reason -> RecordField("Refusal Reason") { FactText(reason) } }
            RecordField("Sign Data Hash (SHA-256)") { Text(text = groupHex(record.dataHash), style = ClearText.address, color = lenslyClearPalette().ink) }
        }
    }
}

/**
 * The outcome of a record as the head of the sheet: its mark in a 48 dp raised disc, its label in the outcome's colour, and when it was made,
 * centred.
 */
@Composable
private fun OutcomeHero(record: ReviewRecord) {
    val palette = lenslyClearPalette()
    val (markIcon, markTint) = outcomeMark(record.outcome)
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xxs, bottom = ClearAirSpacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(modifier = Modifier.size(48.dp).clip(CircleShape).background(palette.raised), contentAlignment = Alignment.Center) {
            Icon(imageVector = markIcon, contentDescription = null, tint = markTint, modifier = Modifier.size(24.dp))
        }
        Text(
            text = outcomeLabel(record.outcome),
            style = ClearText.titleL,
            color = markTint,
            modifier = Modifier.padding(top = ClearAirSpacing.xs),
        )
        Text(text = dateTimeOf(record.atMs), style = ClearText.caption, color = palette.ink2)
    }
}

/**
 * One labelled block of the record sheet: its [label] in the eyebrow style, then its [content], with a hairline under it. The block is 10 dp
 * from the lines above and below.
 */
@Composable
private fun RecordField(label: String, content: @Composable ColumnScope.() -> Unit) {
    val palette = lenslyClearPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind { drawRect(palette.hairline, topLeft = Offset(0f, size.height - 1.dp.toPx()), size = Size(size.width, 1.dp.toPx())) }
            .padding(vertical = 10.dp),
    ) {
        // The label is drawn in capitals and read as written, so a screen reader and a test find the words of the record.
        Text(
            text = label.uppercase(),
            style = ClearText.eyebrow,
            color = palette.ink2,
            modifier = Modifier.semantics { text = AnnotatedString(label) },
        )
        Spacer(Modifier.height(ClearAirSpacing.xxs / 2))
        content()
    }
}

/** A value of the record in the monospace face, so each character can be compared by eye. */
@Composable
private fun RecordMono(text: String) {
    Text(text = text, style = ClearAirType.rowValue.fullLine(), color = lenslyClearPalette().ink, modifier = Modifier.fillMaxWidth())
}

/** A note under a value, in the secondary colour. */
@Composable
private fun RecordMuted(text: String) {
    Text(text = text, style = ClearText.caption, color = lenslyClearPalette().ink2)
}

/**
 * The tap of an address row: it closes the sheet, then opens the address on [chain]. Null when there is no action or no chain, so the
 * addresses are shown without a tap.
 */
private fun tapOf(
    chain: ChainId?,
    onOpenAddress: ((String, ChainId) -> Unit)?,
    onDismiss: () -> Unit,
): ((String) -> Unit)? {
    if (chain == null || onOpenAddress == null) return null
    return { address ->
        onDismiss()
        onOpenAddress(address, chain)
    }
}

/**
 * A fact that holds an address by its kind: the account, the recipient or the token contract of a record. It is an address row on [chain], and
 * text only when the record names no chain. The text is never read to decide it.
 */
@Composable
private fun AddressFact(
    label: String,
    value: String,
    chain: ChainId?,
    book: List<AddressBookEntry>,
    accounts: Map<String, InternalAccount>,
    open: ((String) -> Unit)?,
    logo: @Composable () -> Unit,
) {
    RecordField(label) {
        if (chain != null) {
            AddressBlock(address = value, chain = chain, book = book, accounts = accounts, open = open, logo = logo)
        } else {
            FactText(value)
        }
    }
}

/**
 * One address as a [ReviewAddress] row, with what the vault's [accounts] and the Address Book hold for it on [chain], and the [logo] of its
 * network. A tap opens it when [open] is set.
 */
@Composable
private fun AddressBlock(
    address: String,
    chain: ChainId,
    book: List<AddressBookEntry>,
    accounts: Map<String, InternalAccount>,
    open: ((String) -> Unit)?,
    logo: @Composable () -> Unit,
) {
    ReviewAddress(
        address = address,
        notes = addressNotesOf(address, chain, accounts, book),
        logo = logo,
        onClick = open?.let { tap -> { tap(address) } },
        beforeSigning = false,
    )
}

@Composable
private fun FactText(text: String) {
    Text(text = text, style = ClearAirType.body.fullLine(), color = lenslyClearPalette().ink)
}

/**
 * The origin a record names, as the history shows it. The origin is the wallet's claim, so it shows as text only when every character can
 * be read, the same check the reviews make. Otherwise it shows its UTF-8 bytes in hex, the fallback the reviews give text they cannot
 * show, so a right-to-left override in the claim cannot reorder the line.
 */
internal fun historyOrigin(origin: String): String =
    if (isSingleLinePrintable(origin)) origin else origin.toByteArray(Charsets.UTF_8).toHex()

/**
 * What a Bitcoin review showed: the account and its Script Type, each output with its address and amount, the fee and its rate, and every
 * notice the review gave, as a warning or as the reason it was blocked. Each output address is an address row, and so is a change output. An
 * output with no address shows the script text the review showed, as the review's Script row does.
 */
@Composable
private fun BitcoinFacts(
    record: ReviewRecord,
    facts: BitcoinRecordFacts,
    book: List<AddressBookEntry>,
    accounts: Map<String, InternalAccount>,
    open: ((String) -> Unit)?,
    logo: @Composable () -> Unit,
) {
    record.accountIndex?.let { index -> RecordField("Account $index") { FactText(facts.scriptType) } }
    facts.outputs.forEachIndexed { index, output ->
        RecordField("Output $index") {
            val address = output.address
            if (address != null) {
                AddressBlock(address = address, chain = BITCOIN_FAMILY, book = book, accounts = accounts, open = open, logo = logo)
            } else {
                RecordMuted("No address. The script is not paid to an address.")
                ReviewField(label = "Script", value = output.script.orEmpty(), logo = logo, isAddress = false)
            }
            RecordMono(btcText(output.amountSats))
            if (output.isOwnChange) {
                // The change goes to the account that signed, named the way every other own account is: "Your change · <name>".
                RecordMuted(changeLine(accounts[addressKeyOf(facts.accountAddress)]))
            }
        }
    }
    if (facts.outputsNotKept > 0) RecordField("More") { FactText("${facts.outputsNotKept} outputs not kept") }
    RecordField("Fee") {
        RecordMono(facts.feeSats?.let { "$it sat (${btcText(it)})" } ?: "Unknown")
    }
    RecordField("Fee Rate") {
        RecordMono(feeRateText(facts.feeRateTenths))
    }
    facts.notices.forEach { notice ->
        RecordField(if (notice.level == NoticeLevel.BLOCK) "Blocked" else "Warning") { FactText(notice.text) }
    }
}

/** A recorded fee rate in the review's own text, such as "12.3 sat/vB", or "Unknown" when the fee was not known. */
internal fun feeRateText(tenths: Long?): String = tenths?.let { "${tenthsText(it)} sat/vB" } ?: "Unknown"

/**
 * The record's rows, as the review showed them. A row the review showed as an address is an address row on [chain]. Any other row is text in
 * the monospace face, so each character can be compared by eye. The kind comes from [RecordRow.isAddress] alone, never from the text.
 */
@Composable
private fun LabelledRows(
    rows: List<RecordRow>,
    chain: ChainId?,
    book: List<AddressBookEntry>,
    accounts: Map<String, InternalAccount>,
    open: ((String) -> Unit)?,
    logo: @Composable () -> Unit,
) {
    rows.forEach { row ->
        Text(text = row.label, style = ClearText.small, color = lenslyClearPalette().ink2, modifier = Modifier.padding(top = ClearAirSpacing.xxs))
        if (row.isAddress && chain != null) {
            AddressBlock(address = row.text, chain = chain, book = book, accounts = accounts, open = open, logo = logo)
        } else {
            RecordMono(row.text)
        }
    }
}

/** The mark of an outcome and its colour: a tick in the gain colour, a triangle in the refusal colour, a cross in the secondary colour. */
@Composable
internal fun outcomeMark(outcome: ReviewOutcome): Pair<ImageVector, Color> {
    val palette = lenslyClearPalette()
    return when (outcome) {
        ReviewOutcome.SIGNED -> LenslyIcons.ClearCheck to palette.gain
        ReviewOutcome.REFUSED -> LenslyIcons.ClearWarning to palette.rose
        ReviewOutcome.CANCELLED -> LenslyIcons.ClearCross to palette.ink2
    }
}

/** The word for an outcome, shared with the Home activity rows. */
internal fun outcomeLabel(outcome: ReviewOutcome): String = when (outcome) {
    ReviewOutcome.SIGNED -> "Signed"
    ReviewOutcome.REFUSED -> "Refused"
    ReviewOutcome.CANCELLED -> "Cancelled"
}

/** The title of a record that named no function and was not refused: a Bitcoin transaction, or a request. */
private fun requestLabel(record: ReviewRecord): String =
    if (record.kind == ReviewKind.BITCOIN_TRANSACTION) BITCOIN_LABEL else REQUEST_LABEL

private fun kindLabel(kind: ReviewKind): String = when (kind) {
    ReviewKind.TRANSACTION -> "Transaction"
    ReviewKind.MESSAGE -> "Message"
    ReviewKind.BITCOIN_TRANSACTION -> BITCOIN_LABEL
}

private fun networkLine(record: ReviewRecord): String = record.networkName ?: "The request named no network"

private fun zoned(atMs: Long) = Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault())

internal fun dayOf(atMs: Long): LocalDate = zoned(atMs).toLocalDate()

// The formatters are made per call, so they follow the locale the screen is shown in, not the one the app started in.
private fun timeOf(atMs: Long): String = zoned(atMs).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

private fun dateTimeOf(atMs: Long): String =
    zoned(atMs).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))

/**
 * The line under the change of a Bitcoin send: "Your change · <name>", named the way every other own account is, with the reason above it when the
 * account's Display Name looks like part of an address and its Auto-Name stands in (#3386).
 */
internal fun changeLine(account: InternalAccount?): String =
    withAddressLikeReason(listOfNotNull("Your change", account?.plainName()).joinToString(" · "), isAddressLikeName(account?.displayName))
