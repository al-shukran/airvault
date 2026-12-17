package app.lumio.ui.send

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lensly.app.AddressBookEntry
import app.lensly.app.InternalAccount
import app.lensly.app.YOUR_ACCOUNT
import app.lensly.app.hasAddressLikeName
import app.lensly.app.plainLabel
import app.lensly.app.plainName
import app.lensly.app.withAddressLikeReason
import app.lensly.ui.qr.AnimatedQr
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.evm.SendInput
import app.lumio.nameDropped
import app.lumio.receive.monogramOf
import app.airvault.core.model.AddressGroups
import app.lumio.ui.kit.ClearAirAlertNote
import app.lumio.ui.kit.ClearAirCheckbox
import app.lumio.ui.kit.ClearAirField
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirIconButton
import app.lumio.ui.kit.ClearAirMonogram
import app.lumio.ui.kit.NoteCard
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirStatusMark
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.ClearAirTone
import app.lumio.ui.kit.ValueLayout
import app.lumio.ui.kit.ValueRow
import app.lumio.ui.kit.canonicalAddress
import app.lumio.ui.kit.decorativeMark
import app.lumio.ui.kit.lineWidth
import app.lumio.ui.kit.spokenAddress
import app.lumio.ui.kit.spokenMint
import app.lumio.ui.kit.verbatimGroups
import app.lumio.ui.kit.valuesStack
import app.lumio.ui.shell.LumioPageScreen
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import java.math.BigInteger
import java.util.Locale

/** The five steps of a send, in the order the owner goes through them: Recipient, Amount, Review, Lensly Signs, Send. */
internal const val STEP_RECIPIENT = 0
internal const val STEP_AMOUNT = 1
internal const val STEP_REVIEW = 2
internal const val STEP_SIGN = 3
internal const val STEP_SEND = 4

/** An address the recipient can be picked from: its [title], its [detail] line and the [address] it sends to. */
class SendChoice(val title: String, val detail: String, val address: String, val index: String? = null)

/** The choice of an Address Book [AddressBookEntry] on a recipient page: its name, else its address, and its label, with the reason a name that looks like part of an address is not shown (#3386). */
fun AddressBookEntry.sendChoice(): SendChoice = SendChoice(title = plainName(), detail = withAddressLikeReason(plainLabel(), hasAddressLikeName()), address = address)

/**
 * The line under an own account on a recipient page: "Your account", with the reason when its Display Name, or its Auto-Name with no Display Name,
 * looks like part of an address ([nameDropped], #3386, #3442).
 */
fun ownAccountDetail(account: InternalAccount?): String = withAddressLikeReason(YOUR_ACCOUNT, account?.nameDropped() == true)

/** What a screen reader says of a send row's detail and address: the [detail], then the whole address character by character. */
private fun rowDetailSpoken(detail: String, address: String): String? =
    if (!isEvm(address)) null else listOf(detail, spokenAddress(address, lead = null).text).filter { it.isNotBlank() }.joinToString(", ")

/** An EVM address is drawn after its detail, in the compact form the approved Ethereum frames show. */
private fun isEvm(address: String): Boolean = address.startsWith("0x")

/** The compact address after a row's detail, for an EVM address; null for any other. */
private fun rowDetailAddress(address: String): String? = if (isEvm(address)) AddressGroups.compact(canonicalAddress(address)) else null

/** The grouped address line under a row's header, for an address that is not EVM, as master draws it; null for an EVM address. */
private fun rowFooterAddress(address: String): String? = if (isEvm(address)) null else address

/**
 * One line of the Review page's facts, under the recipient: its [label], its [value], and whether the value is set in the mono figures. [note], when
 * there is one, is a line under the row that says why the value is what it is.
 */
class SummaryRow(
    val label: String,
    val value: String,
    val mono: Boolean = false,
    val spoken: AnnotatedString? = null,
    val note: String? = null,
    /** A line under the value that says where it comes from, and [onChange], the Change link under it (#3320). */
    val detail: String? = null,
    val onChange: (() -> Unit)? = null,
    /** Whether [detail] is an address, drawn in the address face. */
    val detailAddress: Boolean = false,
    /** Opens what the row offers, with a chevron, as the Network Fee row of the Amount page opens its sheet (#3465). */
    val onClick: (() -> Unit)? = null,
)

/** One option of a choice sheet, such as a coin of the send: its [title] and what it says under it. */
class SendOption(val title: String, val detail: String)

/** A small sheet that lists [options] under [heading]; the owner picks one by its index. */
@Composable
fun SendOptionSheet(visible: Boolean, heading: String, options: List<SendOption>, onPick: (Int) -> Unit, onClose: () -> Unit) {
    ClearAirSheet(visible = visible, onClose = onClose) {
        Column(modifier = Modifier.fillMaxWidth().padding(ClearAirSpacing.lg)) {
            Text(text = heading, style = ClearAirType.titleL, color = LocalClearAirPalette.current.ink)
            options.forEachIndexed { index, option ->
                ClearAirRow(title = option.title, description = option.detail, onClick = { onPick(index) }, divider = index > 0)
            }
        }
    }
}


/** Why [text] is not a recipient the EVM send can pay, or null when it is one. The words are the ones the send refuses with. */
internal fun recipientError(text: String): String? = runCatching { SendInput.recipient(text) }
    .exceptionOrNull()
    ?.let { it.message ?: "Enter a valid recipient address." }

/**
 * The shell every send page shares: the page top bar with a back arrow to [backLabel], the offline band under it when [offline] is set, the page
 * body, and the page's one action in [bottomAction]. The band says which balances are shown; a send needs a connection, so its action is disabled
 * while the band shows (K2).
 */
@Composable
internal fun SendPage(
    title: String,
    backLabel: String,
    offline: String?,
    onBack: () -> Unit,
    onLock: () -> Unit,
    bottomAction: (@Composable () -> Unit)? = null,
    close: Boolean = false,
    overlayOpen: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    LumioPageScreen(title = title, backLabel = backLabel, offline = offline, onBack = onBack, onLock = onLock, close = close, overlayOpen = overlayOpen) {
        SendPageFrame(bottomAction = bottomAction, content = content)
    }
}

/**
 * The body of a send page: its content scrolls, and the page's one action is held at the foot, under the content, above the navigation bar.
 */
@Composable
private fun SendPageFrame(bottomAction: (@Composable () -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ClearAirSpacing.gutter)
                .padding(top = 6.dp, bottom = ClearAirSpacing.sm),
            content = content,
        )
        bottomAction?.let {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.sm, bottom = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { it() }
        }
    }
}

/** The line above a page's action, such as what to do next. The pairing review uses it under Update too. */
@Composable
internal fun SendHint(text: String, bottom: Dp = 10.dp, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.fillMaxWidth().padding(bottom = bottom),
        style = ClearAirType.body.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
        color = LocalClearAirPalette.current.ink2,
        textAlign = TextAlign.Center,
    )
}

/**
 * The Recipient page, step 1 of 5: one field for an address or a name, with a clear icon while it holds text and a scan icon at its end, then the
 * owner's own accounts and the Address Book, each row showing its address in groups. [error] is the words for a typed value that is not a recipient,
 * and [hint] says what Lumio can tell about it. Continue is disabled until [canContinue], and the hint line says what is missing.
 */
@Composable
fun SendRecipientPage(
    value: String,
    onValueChange: (String) -> Unit,
    error: String?,
    hint: String?,
    canContinue: Boolean,
    accounts: List<SendChoice>,
    addressBook: List<SendChoice>,
    onPick: (SendChoice) -> Unit,
    onScan: () -> Unit,
    onContinue: () -> Unit,
    backLabel: String,
    offline: String?,
    onBack: () -> Unit,
    onLock: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    val clipboard = LocalClipboardManager.current
    SendPage(
        title = "Send",
        backLabel = backLabel,
        offline = offline,
        onBack = onBack,
        onLock = onLock,
        bottomAction = {
            SendHint(text = "Tap a name, or paste or scan an address.", bottom = 13.5.dp)
            ClearAirPrimaryButton(text = "Continue", onClick = onContinue, enabled = canContinue)
        },
    ) {
        SendStepper(current = STEP_RECIPIENT)
        SendStepLabel(name = "Recipient", number = STEP_RECIPIENT + 1, modifier = Modifier.padding(top = 5.dp))
        SendHeading(text = "Who Are You Sending To?", top = 23.dp, bottom = 11.dp)
        ClearAirField(
            label = "Address or Name",
            value = value,
            onValueChange = onValueChange,
            placeholder = "0x…, bc1…, or a name",
            error = error,
            monospace = true,
            keyboard = KeyboardType.Uri,
            trailing = {
                if (value.isNotEmpty()) ClearAirIconButton(glyph = ClearAirGlyph.CLOSE, label = "Clear", onClick = { onValueChange("") })
                if (value.isEmpty()) ClearAirIconButton(
                    glyph = ClearAirGlyph.PASTE,
                    label = "Paste",
                    onClick = { clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let(onValueChange) },
                )
                ClearAirIconButton(glyph = ClearAirGlyph.SCAN, label = "Scan", onClick = onScan)
            },
        )
        hint?.let {
            Text(text = it, modifier = Modifier.fillMaxWidth().padding(top = ClearAirSpacing.xs), style = ClearAirType.body.copy(fontSize = 12.5.sp, lineHeight = 18.sp), color = palette.ink2)
        }
        if (accounts.isNotEmpty()) {
            SendGroupHeading(text = "Your Accounts", top = if (hint != null) 21.dp else 23.dp)
            accounts.forEachIndexed { index, choice ->
                ClearAirRow(
                    title = choice.title,
                    index = choice.index,
                    description = choice.detail.ifBlank { null },
                    descriptionAddress = rowDetailAddress(choice.address),
                    address = rowFooterAddress(choice.address),
                    descriptionSpoken = rowDetailSpoken(choice.detail, choice.address),
                    descriptionLift = (-1).dp,
                    leading = { ClearAirMonogram(text = monogramOf(choice.title)) },
                    onClick = { onPick(choice) },
                    divider = index > 0,
                    modifier = Modifier.fullBleed(),
                )
            }
        }
        if (addressBook.isNotEmpty()) {
            SendGroupHeading(text = "Address Book", top = 21.dp, note = "from Lensly")
            Spacer(Modifier.height(2.dp))
            addressBook.forEachIndexed { index, choice ->
                ClearAirRow(
                    title = choice.title,
                    index = choice.index,
                    description = choice.detail.ifBlank { null },
                    descriptionAddress = rowDetailAddress(choice.address),
                    address = rowFooterAddress(choice.address),
                    descriptionSpoken = rowDetailSpoken(choice.detail, choice.address),
                    descriptionLift = (-1).dp,
                    leading = { ClearAirMonogram(text = monogramOf(choice.title)) },
                    onClick = { onPick(choice) },
                    divider = index > 0,
                    modifier = Modifier.fullBleed(),
                )
            }
        }
    }
}

/** The Network Fee row's value while an EVM send has no gas limit, because the gas could not be estimated (#1927). */
internal const val SET_GAS_LIMIT = "Set Gas Limit"

/** The Amount page's note while an EVM send has no gas limit: the fee sheet opens with [suggestedGas] (#1927). */
internal fun noEstimateAmountNote(suggestedGas: BigInteger): String =
    "Gas could not be estimated, so Lumio will not guess a limit. Set Gas Limit opens with ${String.format(Locale.US, "%,d", suggestedGas)} gas, " +
        "a starting point you can change. Unused gas is refunded."

/**
 * The Amount page, step 2 of 5: the owner's amount set large and typed on the system's decimal keyboard, the To and From accounts, and the network
 * fee, which opens the fee sheet. [leaves] is what stays after the fee, and [amountError] replaces it, so the line under the amount never jumps.
 * Use Max is a text action. [note] says what the app chose for the owner, when it chose anything. [feeAlert] is an alert note under the fee row,
 * such as the one that asks for a gas limit when the gas could not be estimated.
 */
@Composable
fun SendAmountPage(
    symbol: String,
    toTitle: String,
    toDetail: String,
    toAddress: String,
    toIndex: String? = null,
    fromTitle: String,
    fromIndex: String? = null,
    fromDetail: String,
    /** The coin the send moves, when the owner can pick among several; the row opens [onAsset]. Null when the coin is chosen for them. */
    asset: String?,
    onAsset: (() -> Unit)?,
    amount: String,
    onAmount: (String) -> Unit,
    amountError: String?,
    leaves: String?,
    onUseMax: (() -> Unit)?,
    networkName: String,
    feeText: String?,
    /** Opens the fee sheet. Null when the chain has no fee to choose, and the fee is then a plain line. */
    onFee: (() -> Unit)?,
    /** The value of the row that opens coin control, under the label "Spends", such as "5 Inputs". Null when the chain has no coins to choose, and no row shows. */
    spends: String? = null,
    onSpends: (() -> Unit)? = null,
    note: String?,
    feeAlert: String? = null,
    canReview: Boolean,
    onReview: () -> Unit,
    onChangeRecipient: () -> Unit,
    backLabel: String,
    offline: String?,
    onBack: () -> Unit,
    onLock: () -> Unit,
    /** An overlay drawn over this page, such as the coin picker, is open. */
    overlayOpen: Boolean = false,
) {
    val palette = LocalClearAirPalette.current
    SendPage(
        title = "Send $symbol",
        backLabel = backLabel,
        offline = offline,
        overlayOpen = overlayOpen,
        onBack = onBack,
        onLock = onLock,
        bottomAction = {
            ClearAirPrimaryButton(text = "Review", onClick = onReview, enabled = canReview && offline == null)
            if (offline != null) Text(text = "Sending needs a connection", style = ClearAirType.label, color = palette.ink2)
        },
    ) {
        SendStepper(current = STEP_AMOUNT)
        SendStepLabel(name = "Amount", number = STEP_AMOUNT + 1, modifier = Modifier.padding(top = 5.dp))
        SendGroupHeading(text = "To", top = 22.dp)
        // The To row's Change action stacks under the name when the name would break inside a word (#1795, D3 C).
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val widthPx = with(LocalDensity.current) { (maxWidth + ClearAirSpacing.gutter + ClearAirSpacing.gutter).roundToPx() }
            val changePx = with(LocalDensity.current) { ClearAirSpacing.touchTarget.roundToPx() }
            val valuePx = maxOf(rememberTextMeasurer().lineWidth("Change", ClearAirType.rowTitle), changePx)
            // The address under the name is one unbreakable run: a row whose address cannot fit beside the Change action stacks it (#1795, D3 C).
            val addressRun = buildAnnotatedString { withStyle(SpanStyle(fontFamily = ClearAirType.address.fontFamily)) { append(rowDetailAddress(toAddress).orEmpty()) } }
            val row = ValueRow(title = toTitle, index = toIndex, description = toDetail.ifBlank { null }, descriptionRun = addressRun, valuePx = valuePx, chevron = false)
            val stacked = valuesStack(listOf(row), widthPx)
            ClearAirRow(
                title = toTitle,
                index = toIndex,
                description = toDetail.ifBlank { null },
                descriptionAddress = rowDetailAddress(toAddress),
                address = rowFooterAddress(toAddress),
                descriptionSpoken = rowDetailSpoken(toDetail, toAddress),
                titleLift = 2.dp,
                indexLift = 2.5.dp,
                leading = { ClearAirMonogram(text = monogramOf(toTitle)) },
                trailing = { ClearAirTextAction(text = "Change", onClick = onChangeRecipient) },
                compact = true,
                modifier = Modifier.fullBleed(),
                valueLayout = ValueLayout(widthPx, valuePx, stacked),
            )
        }
        SendGroupHeading(text = "From", top = 5.dp)
        ClearAirRow(
            title = fromTitle,
            index = fromIndex,
            description = fromDetail,
            leading = { ClearAirMonogram(text = monogramOf(fromTitle)) },
            titleLift = 2.dp,
            descriptionLift = (-2).dp,
            indexLift = 2.5.dp,
            compact = true,
            modifier = Modifier.fullBleed().padding(top = 4.dp),
        )
        Spacer(Modifier.height(18.dp))
        SendAmountInput(value = amount, onValueChange = onAmount, symbol = symbol, error = amountError)
        amountError?.let {
            // The warning is one centred line: the alert glyph, a 6 dp gap, then the text (frame p2-22). The glyph is decorative, as on the field error.
            Row(modifier = Modifier.fillMaxWidth().padding(top = ClearAirSpacing.xxs), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                ClearAirIcon(glyph = ClearAirGlyph.ALERT, color = palette.rose, size = 15.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = it,
                    modifier = Modifier.spokenMint(it).semantics { liveRegion = LiveRegionMode.Polite },
                    style = ClearAirType.label.copy(fontWeight = FontWeight.Normal),
                    color = palette.rose,
                )
            }
        } ?: leaves?.let {
            Text(
                text = it,
                modifier = Modifier.fillMaxWidth().padding(top = ClearAirSpacing.xxs),
                style = ClearAirType.label.copy(fontWeight = FontWeight.Normal),
                color = palette.ink2,
                textAlign = TextAlign.Center,
            )
        }
        onUseMax?.let {
            Box(modifier = Modifier.fillMaxWidth().offset(y = if (amountError == null) (-4).dp else (-2).dp), contentAlignment = Alignment.Center) {
                ClearAirTextAction(text = "Use Max", onClick = it)
            }
        }
        Spacer(Modifier.height(ClearAirSpacing.xxs))
        SendFactRow(label = "Network", value = networkName, text = true, modifier = Modifier.offset(y = if (amountError == null) (-7).dp else (-5).dp))
        if (asset != null && onAsset != null) SendFactRow(label = "Asset", value = asset, text = true, onClick = onAsset)
        SendFactRow(label = "Network Fee", value = feeText ?: "Reading the network", amount = true, hairline = spends != null, onClick = onFee, modifier = Modifier.offset(y = if (amountError == null) (-2).dp else 0.dp))
        spends?.let { SendFactRow(label = "Spends", value = it, text = true, hairline = false, onClick = onSpends) }
        feeAlert?.let { ClearAirAlertNote(text = it, modifier = Modifier.padding(top = ClearAirSpacing.xs)) }
        note?.let { NoteCard(glyph = ClearAirGlyph.INFO, text = it, modifier = Modifier.padding(top = ClearAirSpacing.xs), vertical = 14.dp) }
    }
}

/**
 * The Review hint of a send. It promises no sentence: the EVM and Bitcoin headings name the sending account by the name the pairing carried, which a
 * rename on Lensly after the pairing makes stale (#3277), and the Solana and Algorand headings name no sending account, where Lensly's sentence does
 * (#3278). Lensly's review shows the amount, the recipient's address and the fee of each of these sends.
 */
const val SAME_AMOUNT_HINT = "Lensly shows this same amount, address and fee next."

/** The Review hint of an Algorand opt-in: Lensly's review shows its asset and fee, and no amount and no receiver (#3280). */
const val OPT_IN_HINT = "Lensly shows this same asset and fee next."

/**
 * The Review hint of a Solana token send: Lensly's review shows its amount and fee, and shows the send to the recipient's token account, where this
 * page shows the recipient's wallet address (#3280). Lensly names that wallet only as the owner of a token account the send creates.
 */
const val TOKEN_SEND_HINT = "Lensly shows this same amount and fee next. It shows the send to the recipient's token account, not to this address."

/**
 * The Review page, step 3 of 5, in order of risk: the heading, then the recipient with the full address in groups of four,
 * wrapped to as many rows as the width takes, then the amount, the most the fee can be, the network and the sender. [warnings] and [firstTime] say what to look at before signing.
 * Show to Lensly is the one primary action; Edit goes back to the Amount page with the send kept. Each of [confirms] adds its warning and tick row at
 * the end of the page, and Show to Lensly stays disabled, with the hint of the first unticked one under it, until every box is ticked.
 * [lenslyShows] is the hint above Show to Lensly, naming only what Lensly's review of the same request shows: [SAME_AMOUNT_HINT] for a send.
 * A send that takes a pending send's slot shows [replaces] above the recipient and [slotAttempts], the attempts already sent in the slot, under the facts.
 */
@Composable
fun SendReviewPage(
    heading: AnnotatedString,
    toTitle: String,
    toIndex: String? = null,
    toDetail: String,
    toAddress: String,
    validLine: String,
    firstTime: String?,
    rows: List<SummaryRow>,
    warnings: List<String>,
    notice: String?,
    onShow: () -> Unit,
    onEdit: () -> Unit,
    backLabel: String,
    offline: String?,
    onBack: () -> Unit,
    onLock: () -> Unit,
    overlayOpen: Boolean = false,
    confirms: List<SendConfirm> = emptyList(),
    canShow: Boolean = true,
    lenslyShows: String = SAME_AMOUNT_HINT,
    replaces: SlotCard? = null,
    slotAttempts: SlotAttempts? = null,
) {
    val palette = LocalClearAirPalette.current
    val waitsFor = confirms.firstOrNull { !it.ticked }
    SendPage(
        title = "Review",
        backLabel = backLabel,
        offline = offline,
        onBack = onBack,
        onLock = onLock,
        overlayOpen = overlayOpen,
        bottomAction = {
            SendHint(text = lenslyShows, bottom = 14.dp)
            ClearAirPrimaryButton(text = "Show to Lensly", onClick = onShow, enabled = canShow && waitsFor == null)
            if (waitsFor != null) SendHint(text = waitsFor.hint, bottom = 0.dp, modifier = Modifier.padding(top = ClearAirSpacing.xs))
            ClearAirTextAction(text = "Edit", onClick = onEdit, modifier = Modifier.padding(top = 1.dp), labelLift = 6.dp)
        },
    ) {
        SendStepper(current = STEP_REVIEW)
        SendHeading(text = heading, top = 14.dp, bottom = 15.dp, small = true)
        // A send that takes a pending send's slot says so above the recipient (approved frame us-review-algo, #3320).
        replaces?.let { SlotReplacesCard(card = it, modifier = Modifier.padding(bottom = 14.dp)) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(palette.sheet)
                .border(1.5.dp, palette.ink, RoundedCornerShape(18.dp))
                .padding(start = 14.dp, top = 14.dp, end = 14.dp, bottom = 18.dp),
        ) {
            Text(
                text = "TO",
                style = ClearAirType.eyebrow.copy(letterSpacing = 0.09.em),
                color = palette.ink2,
            )
            // The frame sets the TO rows' positions by measure; see scripts/design/measure-bands.py.
            Row(
                modifier = Modifier.padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm),
                verticalAlignment = Alignment.Top,
            ) {
                ClearAirMonogram(text = monogramOf(toTitle))
                Column(modifier = Modifier.weight(1f).padding(top = 1.dp)) {
                    Text(
                        text = buildAnnotatedString {
                            append(toTitle)
                            toIndex?.let { index ->
                                withStyle(SpanStyle(fontFamily = ClearAirType.address.fontFamily, fontSize = 11.5.sp, color = palette.ink2)) { append(" $index") }
                            }
                        },
                        style = ClearAirType.titleL.copy(fontSize = 16.sp, lineHeight = 21.sp),
                        color = palette.ink,
                    )
                    Text(
                        text = toDetail,
                        modifier = Modifier.padding(top = 5.dp),
                        style = ClearAirType.label.copy(fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
                        color = palette.ink2,
                    )
                }
            }
            AddressGrid(address = toAddress, modifier = Modifier.padding(top = 13.dp, bottom = 14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs)) {
                ClearAirIcon(glyph = ClearAirGlyph.CHECK, color = palette.vaultBlue, size = 15.dp)
                Text(text = validLine, style = ClearAirType.body.copy(fontSize = 12.5.sp, lineHeight = 18.sp), color = palette.ink2)
            }
        }
        firstTime?.let {
            Spacer(Modifier.height(ClearAirSpacing.sm))
            ClearAirStatusMark(glyph = "!", text = it, tone = ClearAirTone.Pending)
        }
        Spacer(Modifier.height(ClearAirSpacing.xxs))
        rows.forEachIndexed { index, row ->
            val figure = row.label !in TEXT_ROWS
            // Each row is 40 dp, as the frame has it; the text sits where the frame puts it (the 16 sp first figure 2 dp higher than the others).
            SendFactRow(
                label = row.label,
                value = row.value,
                modifier = Modifier.heightIn(min = 40.dp),
                text = !figure,
                amount = row.label in AMOUNT_ROWS,
                figureSize = if (index == 0 && figure) 16f else 0f,
                hairline = index < rows.lastIndex,
                spoken = row.spoken,
                note = row.note,
                padTop = if (index == 0) 8.dp else if (figure) 10.dp else 11.dp,
                padBottom = if (figure) 9.dp else 8.dp,
                detail = row.detail,
                detailAddress = row.detailAddress,
                onChange = row.onChange,
                onClick = row.onClick,
            )
        }
        slotAttempts?.let { SlotAttemptsList(list = it, modifier = Modifier.padding(top = 22.dp)) }
        warnings.forEach { warning ->
            Spacer(Modifier.height(ClearAirSpacing.xs))
            ClearAirStatusMark(glyph = "!", text = warning, tone = ClearAirTone.Pending)
        }
        confirms.forEach { SendConfirmRow(it) }
        notice?.let {
            Spacer(Modifier.height(ClearAirSpacing.sm))
            ClearAirStatusMark(glyph = "!", text = it, tone = ClearAirTone.Failed)
        }
    }
}

/**
 * A warning on the Review page that needs a tick before Show to Lensly turns on: [text] is the warning, [tick] the label of the box, and [hint] the
 * line under Show to Lensly while the box is not [ticked]. [onTick] gets the new state of the box.
 */
class SendConfirm(val text: String, val tick: String, val hint: String, val ticked: Boolean, val onTick: (Boolean) -> Unit)

/** The confirm row of [confirm]: its warning in full as an alert note, then the standard checkbox with its label in body type. */
@Composable
internal fun SendConfirmRow(confirm: SendConfirm) {
    val palette = LocalClearAirPalette.current
    ClearAirAlertNote(text = confirm.text, modifier = Modifier.padding(top = ClearAirSpacing.sm))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = ClearAirSpacing.xs)
            .heightIn(min = ClearAirSpacing.touchTarget)
            .toggleable(value = confirm.ticked, role = Role.Checkbox, onValueChange = confirm.onTick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearAirCheckbox(checked = confirm.ticked)
        Spacer(Modifier.width(ClearAirSpacing.sm))
        Text(text = confirm.tick, style = ClearAirType.body.copy(fontSize = 14.5.sp, lineHeight = 21.sp), color = palette.ink)
    }
}

/** The facts of a review that are words, not figures: the network and the accounts are set in the heading face. */
private val TEXT_ROWS = setOf("Network", "From", "Asset")

/** The facts of a review that are amounts: each moves whole to a line of its own when it does not fit beside its label (#2287). */
private val AMOUNT_ROWS = setOf("Amount", "Change", "Fee", "Max Fee", "Network Fee", "Priority Fee", "Rent", "Total at Most", CANCEL_FEE_LABEL)

/** The label of [alsoSignedRow]. */
internal const val CANCEL_FEE_LABEL = "Cancel Fee"

/** The line of [alsoSignedRow] that says what is signed, after Lensly's "Also Signed: Its Cancel". */
internal const val ALSO_SIGNED_DETAIL = "Also signed: a cancel back to this wallet's own address"

/**
 * The review row of the cancel that the request carries for Lensly to sign with the send (#2806, #3810): the most that cancel can pay in fee,
 * [maxFee], which can be more than the send's, and where it goes.
 */
internal fun alsoSignedRow(maxFee: String) = SummaryRow(CANCEL_FEE_LABEL, "up to $maxFee", detail = ALSO_SIGNED_DETAIL)

/**
 * An address in the groups of four that every screen breaks an address into, so Lensly and Lumio break it in the same places. Rows of five groups, as the
 * design has them; a narrower width takes fewer per row. A line breaks only between two groups. The `0x` of an EVM address leads the first line in ink3,
 * and the first and last groups are bold ink, because that is where people compare.
 */
@Composable
internal fun AddressGrid(address: String, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    val prefix = if (address.startsWith("0x")) "0x" else ""
    val groups = address.removePrefix(prefix).chunked(ADDRESS_GROUP)
    val style = ClearAirType.rowValue.copy(fontSize = 16.sp, lineHeight = 25.sp)
    val edgeStyle = style.copy(fontWeight = FontWeight.Bold)
    val measurer = rememberTextMeasurer()
    val gap = 11.dp
    // A line holds up to five whole groups, and fewer when the width beside the prefix's column takes no more (#1972). A line breaks only between groups,
    // and a later line starts with a transparent prefix of the same width, so its groups line up under the first line's.
    // The address is one node that says every group verbatim, so the groups read as one address and not as the separate texts drawn.
    val spoken = verbatimGroups(listOf(groups.mapIndexed { index, group -> if (index == 0) prefix + group else group }))
    BoxWithConstraints(modifier = modifier.fillMaxWidth().clearAndSetSemantics { text = spoken }) {
        val gapPx = with(LocalDensity.current) { gap.toPx() }
        val groupPx = maxOf(measurer.measure("0000", style).size.width, measurer.measure("0000", edgeStyle).size.width).toFloat()
        val slotPx = if (prefix.isEmpty()) 0f else measurer.measure(prefix, style).size.width + gapPx
        // A group never splits (#2291). When the prefix and the widest group are wider than the width, the whole address is set smaller until
        // they fit, one group to a line; the gap between the prefix and the first group keeps its size.
        val widestPx = groups.maxOf { maxOf(measurer.measure(it, style).size.width, measurer.measure(it, edgeStyle).size.width) }.toFloat()
        val naturalPx = slotPx + widestPx
        val fixedPx = if (prefix.isEmpty()) 0f else gapPx
        val scale = if (naturalPx <= constraints.maxWidth) 1f else (constraints.maxWidth - fixedPx) / (naturalPx - fixedPx)
        val lineStyle = style.scaledBy(scale)
        val lineEdgeStyle = edgeStyle.scaledBy(scale)
        val fits = floor((constraints.maxWidth - slotPx + gapPx) / (groupPx + gapPx)).toInt()
        val perLine = if (scale < 1f) 1 else min(GRID_COLUMNS, max(1, fits))
        Column(verticalArrangement = Arrangement.spacedBy(ADDRESS_LINE_GAP)) {
            groups.chunked(perLine).forEachIndexed { lineIndex, line ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    if (prefix.isNotEmpty()) {
                        Text(text = prefix, style = lineStyle, color = if (lineIndex == 0) palette.ink3 else Color.Transparent, maxLines = 1, softWrap = false)
                    }
                    line.forEachIndexed { column, group ->
                        val edge = lineIndex * perLine + column == 0 || lineIndex * perLine + column == groups.lastIndex
                        Text(
                            text = group,
                            style = if (edge) lineEdgeStyle else lineStyle,
                            color = if (edge) palette.ink else palette.ink2,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

private const val ADDRESS_GROUP = 4

/** [style] with its sizes multiplied by [scale]: the same type, set smaller (see [AddressGrid]). */
private fun TextStyle.scaledBy(scale: Float): TextStyle =
    if (scale == 1f) this else copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)

/** The space between two lines of an address: the frame sets its lines 27 dp apart, and a line of 16 sp type takes 21 dp of ink box, plus 6. */
private val ADDRESS_LINE_GAP = 6.dp
private const val GRID_COLUMNS = 5

/**
 * The Show to Lensly page, step 4 of 5: the request as an animated code on a white card, so it reads in either theme, with the words that say the
 * code moves and the brightness rises. [parts] are the frames of the request. Next moves on to the scan of Lensly's reply, and [leaveLabel] ends it.
 * A cancel (#2805) passes its own [heading], its [steps] with the [step] it is on, the line [shows] naming what Lensly shows, and "Go Back" as [leaveLabel].
 * A [compact] page, a site's request at a large font, has a smaller code and no crossing line, as its approved frame draws it.
 * A request that runs out of time passes [timeLimit], the warning that says so; at a large font it comes first, so the code never pushes it out of sight.
 */
@Composable
fun SendShowPage(
    parts: List<String>,
    onNext: () -> Unit,
    onCancel: () -> Unit,
    backLabel: String,
    offline: String?,
    onBack: () -> Unit,
    onLock: () -> Unit,
    heading: String = "Show This to Lensly",
    step: Int = STEP_SIGN,
    steps: Int = SEND_STEPS,
    shows: String? = null,
    leaveLabel: String = "Cancel Send",
    timeLimit: String? = null,
    compact: Boolean = false,
) {
    val palette = LocalClearAirPalette.current
    SendPage(
        title = "Lensly Signs",
        backLabel = backLabel,
        offline = offline,
        onBack = onBack,
        onLock = onLock,
        bottomAction = {
            ClearAirPrimaryButton(text = "Next: Scan Lensly's Reply", onClick = onNext)
            ClearAirTextAction(text = leaveLabel, onClick = onCancel, labelLift = 6.dp)
        },
    ) {
        SendStepper(current = step, steps = steps)
        val large = LocalDensity.current.fontScale >= LARGE_FONT
        if (large) timeLimit?.let { TimeLimitWarning(it) }
        if (!compact) CrossingLine()
        SendHeading(text = heading, top = 14.dp, bottom = 15.dp)
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(24.dp))
                .background(Color.White)
                .padding(ClearAirSpacing.md),
            contentAlignment = Alignment.Center,
        ) {
            BrightnessWhileShown()
            AnimatedQr(parts = parts, modifier = Modifier.size(if (compact) QR_SIZE_COMPACT else QR_SIZE_DP))
        }
        Text(
            text = "This code moves. Hold steady until Lensly shows the details.",
            modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
            style = ClearAirType.label.copy(fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
            color = palette.ink2,
            textAlign = TextAlign.Center,
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ClearAirIcon(glyph = ClearAirGlyph.SUN, color = palette.ink2, size = 15.dp)
            Text(text = "Brightness raised while the code shows", style = ClearAirType.label.copy(fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp), color = palette.ink2)
        }
        if (!large) timeLimit?.let { TimeLimitWarning(it) }
        shows?.let {
            Text(
                text = it,
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 16.dp, end = 4.dp),
                style = ClearAirType.small,
                color = palette.ink,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** The warning under the code that the reply must come back in time. */
@Composable
private fun TimeLimitWarning(text: String) {
    val color = LocalClearAirPalette.current.sparkText
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Text(text = "!", style = ClearAirType.label, color = color, modifier = Modifier.decorativeMark())
        Text(text = text, style = ClearAirType.label, color = color, modifier = Modifier.weight(1f, fill = false))
    }
}

private const val LARGE_FONT = 1.5f

/** The crossing: Lumio on one side, Lensly on the other, and the spark between them, as the handoff is light that crosses the gap. */
@Composable
private fun CrossingLine() {
    val palette = LocalClearAirPalette.current
    val side = ClearAirType.label.copy(fontSize = 11.5.sp, lineHeight = 21.sp)
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearAirIcon(glyph = ClearAirGlyph.PHONE, color = palette.ink, size = 18.dp)
        Text(text = "Lumio", style = side, color = palette.ink2)
        Row(modifier = Modifier.weight(1f).padding(horizontal = ClearAirSpacing.xxs), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            repeat(CROSSING_DOTS) { index ->
                if (index == CROSSING_SPARK) {
                    Canvas(Modifier.size(8.dp)) { rotate(45f) { drawRect(color = palette.spark) } }
                } else {
                    Canvas(Modifier.size(3.dp)) { drawCircle(color = palette.ink3) }
                }
            }
        }
        Text(text = "Lensly", style = side, color = palette.ink2)
        ClearAirIcon(glyph = ClearAirGlyph.PHONE, color = palette.ink, size = 18.dp)
    }
}

private const val CROSSING_DOTS = 6
private const val CROSSING_SPARK = 2

private val QR_SIZE_DP = 204.dp

/** The code on a compact page, so that the whole of it shows above the buttons at a large font (#3889). */
private val QR_SIZE_COMPACT = 164.dp

/**
 * The page an opt-in shows while its asset is read from the network, before its review opens. It holds no action; [notice] is why the read failed,
 * and it is empty while the read runs.
 */
@Composable
fun SendReadingPage(title: String, notice: String?, backLabel: String, onBack: () -> Unit, onLock: () -> Unit) {
    val palette = LocalClearAirPalette.current
    SendPage(title = title, backLabel = backLabel, offline = null, onBack = onBack, onLock = onLock) {
        Text(text = notice ?: "Reading the network", style = ClearAirType.body, color = palette.ink2)
    }
}

