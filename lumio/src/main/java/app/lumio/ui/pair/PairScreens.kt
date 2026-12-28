package app.lumio.ui.pair

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.airvault.core.model.AddressGroups
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.app.addressChainLabel
import app.lensly.app.isAddressLikeName
import app.lensly.app.plainName
import app.lensly.app.plainNameOf
import app.lensly.app.withAddressLikeReason
import app.lensly.app.export.PairingPayload
import app.lensly.ui.camera.FrameSource
import app.lensly.ui.camera.openAppSettings
import app.lensly.ui.qr.DECODE_FAILED_TEXT
import app.lensly.ui.qr.QrScanner
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.data.net.Networks
import app.lumio.pair.BookDiff
import app.lumio.pair.DiffAccount
import app.lumio.pair.PairChain
import app.lumio.pair.PairImport
import app.lumio.ui.kit.ADDRESS_LINE_STYLE
import app.lumio.ui.kit.ClearAirAddressGrid
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirPageTopBar
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.scan.rememberCameraAccess
import app.lumio.ui.send.SendConfirm
import app.lumio.ui.send.SendConfirmRow
import app.lumio.ui.send.SendHint
import app.lumio.ui.update.OutdatedLenslyNote

/**
 * The camera scan for a pairing code: the Pair with Lensly page, with the live camera in its frame. [progress] fills the bar for an animated code, [status]
 * says what the scan is doing, and [complete] shows the check. The page draws the whole frame, so the scanner draws none of its own: while the scanner
 * cannot read, the status line says so in place of [status], unless [status] is a refusal ([refused]): a refusal is the only text that says why the
 * pairing did not open, so it outranks the scanner's notice and is spoken when it appears (issue #2939). The Camera Denied note takes the camera's
 * place and shows no refusal, so a refusal it would hide is handed to [onRefusalHidden], which clears it: the scan never holds a refusal it does not
 * show (issue #3012). [onStartAgain] is set while the scan read a code that is not part of the code being read (issue #3695). [frameSource] is for
 * tests, which pass their own frames.
 */
@Composable
fun PairScanScreen(
    chrome: PairChrome,
    progress: Float?,
    status: String,
    onText: (String) -> Unit,
    complete: Boolean = false,
    refused: Boolean = false,
    onRefusalHidden: () -> Unit = {},
    onStartAgain: (() -> Unit)? = null,
    frameSource: FrameSource? = null,
) {
    val camera = rememberCameraAccess(frameSource)
    val context = LocalContext.current
    val denied = camera.refused && !camera.granted
    var unreadable by remember { mutableStateOf(false) }
    LaunchedEffect(denied, refused) { if (denied && refused) onRefusalHidden() }
    PairWithLensly(
        chrome = chrome,
        progress = progress,
        status = if (unreadable && !refused) DECODE_FAILED_TEXT else status,
        alert = refused,
        onStartAgain = onStartAgain,
        complete = complete,
        denied = denied,
        onOpenSettings = { context.openAppSettings() },
    ) { viewport ->
        if (camera.granted) QrScanner(onText = onText, modifier = viewport, frameSource = frameSource, viewfinder = false, onDecodeFailed = { unreadable = it })
    }
}

/**
 * The review of a scanned pairing, before anything is saved (I11, "Add Air 1?"): the wallet's name, one row per app with its count, and the address
 * book. Only public addresses and names cross from Lensly, and saving keeps them behind the Lumio password. [alreadyPaired] means saving replaces what
 * Lumio holds for the wallet. [error] is shown when a save failed. For a wallet that is already paired, [added] and [removed] are the accounts that
 * saving adds and removes, each listed with its name, app and path and its full address in groups of 4 (a Bitcoin account its first receive address).
 * [book] is what saving changes in the wallet's Address Book (issue #1900): under the Address Book row, the entries that are Changed, New and Removed,
 * each with its name, network and full address in groups of 4, then the count of the rest. Null while the stored book is read. An update that
 * [updateNeedsTick] ends the page with the warning [REPAIR_CHECK] and its box, and Update stays disabled, with [REPAIR_HINT] under it, until the box is
 * [ticked]; [onTick] gets the new state of the box (#3654). [outdated] is the line of a paired wallet's code whose Lensly still lacks a security fix.
 */
@Composable
fun PairReviewScreen(
    pairing: PairingPayload,
    alreadyPaired: Boolean,
    error: String?,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onLock: () -> Unit,
    added: List<DiffAccount> = emptyList(),
    removed: List<DiffAccount> = emptyList(),
    book: BookDiff? = null,
    busy: Boolean = false,
    ticked: Boolean = false,
    onTick: (Boolean) -> Unit = {},
    outdated: String? = null,
) {
    val palette = LocalClearAirPalette.current
    val needsTick = alreadyPaired && updateNeedsTick(added, book)
    val ethereum = PairImport.accountsOf(pairing, Networks.EIP155).size
    val bitcoin = PairImport.bitcoinAccountsOf(pairing).size
    val solana = PairImport.solanaPublicKeysOf(pairing).size
    val algorand = PairImport.algorandPublicKeysOf(pairing).size
    Column(modifier = Modifier.fillMaxSize()) {
        ClearAirPageTopBar(title = "Pair with Lensly", backLabel = "Scan", onBack = onCancel, onLock = onLock)
        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter)) {
                ClearAirEyebrow(text = "Pair · 2 of 2")
                Spacer(Modifier.height(ClearAirSpacing.xs))
                Text(text = "Add ${pairing.name}?", modifier = Modifier.semantics { heading() }, style = ClearAirType.titleXL, color = palette.ink)
                Text(text = "Read from Lensly just now", style = ClearAirType.body, color = palette.ink2)
                if (alreadyPaired && outdated != null) {
                    Spacer(Modifier.height(ClearAirSpacing.md))
                    OutdatedLenslyNote(outdated)
                }
                Spacer(Modifier.height(ClearAirSpacing.lg))
            }
            if (ethereum > 0) AppRow(app = "Ethereum App", value = countOf(ethereum, "account"))
            if (bitcoin > 0) AppRow(app = "Bitcoin App", value = countOf(bitcoin, "account"))
            if (solana > 0) AppRow(app = "Solana App", value = countOf(solana, "account"))
            if (algorand > 0) AppRow(app = "Algorand App", value = countOf(algorand, "account"))
            if (pairing.addressBook.isNotEmpty()) {
                AppRow(app = "Address Book", value = countOf(pairing.addressBook.size, "entry", "entries"))
            }
            book?.let { BookSections(it) }
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter)) {
                Spacer(Modifier.height(ClearAirSpacing.lg))
                Text(text = "Public addresses and names only", style = ClearAirType.body, color = palette.ink)
                Text(text = "Saved behind your Lumio password", style = ClearAirType.body, color = palette.ink)
                Spacer(Modifier.height(ClearAirSpacing.md))
                Text(
                    text = "Check that the wallet name matches the one Lensly shows. Your keys stay on Lensly.",
                    style = ClearAirType.body,
                    color = palette.ink2,
                )
                if (alreadyPaired) {
                    Spacer(Modifier.height(ClearAirSpacing.md))
                    Text(
                        text = "This wallet is already paired. Saving makes its names, labels, groups and accounts match Lensly.",
                        style = ClearAirType.body,
                        color = palette.ink2,
                    )
                }
            }
            if (added.isNotEmpty()) AccountSection(title = "ADDED · ${added.size}", accounts = added)
            if (removed.isNotEmpty()) AccountSection(title = "REMOVED · ${removed.size}", accounts = removed)
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter)) {
                if (needsTick) SendConfirmRow(SendConfirm(REPAIR_CHECK, REPAIR_TICK, REPAIR_HINT, ticked, onTick))
                error?.let {
                    Spacer(Modifier.height(ClearAirSpacing.md))
                    Text(text = it, style = ClearAirType.body, color = palette.rose, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ClearAirPrimaryButton(
                text = if (alreadyPaired) "Update" else "Save Wallet",
                onClick = onSave,
                enabled = !busy && (ticked || !needsTick),
                labelStyle = ClearAirType.button,
            )
            if (needsTick && !ticked) SendHint(text = REPAIR_HINT, bottom = 0.dp, modifier = Modifier.padding(top = ClearAirSpacing.xs))
            Spacer(Modifier.height(ClearAirSpacing.xs))
            ClearAirTextAction(text = "Cancel", onClick = onCancel)
        }
    }
}

/**
 * True when an update of a paired wallet puts accounts or Address Book entries in it that it does not hold as they are: an [added] account, or a New or
 * Changed entry of [book]. The pairing code carries no signature, so Lumio cannot check that it came from the owner's Lensly, and such an update waits
 * for the tick of [REPAIR_TICK] (#3654). Removed accounts and entries alone, and a pairing that changes nothing, need no tick.
 */
fun updateNeedsTick(added: List<DiffAccount>, book: BookDiff?): Boolean =
    added.isNotEmpty() || book != null && (book.new.isNotEmpty() || book.changed.isNotEmpty())

/** The warning of an update that [updateNeedsTick]: true for every such update, since no pairing code is signed (#3654). */
const val REPAIR_CHECK =
    "Lumio cannot check that this code came from your Lensly. Compare each added account and each new or changed Address Book entry above with Lensly."

/** The label of the box that [REPAIR_CHECK] needs ticked before Update turns on. */
const val REPAIR_TICK = "I compared each one with Lensly."

/** The line under Update while the box of [REPAIR_CHECK] is not ticked. */
const val REPAIR_HINT = "Tick the box to update."

/** One app of the pairing with its count: the name on the left, the count in ink beside it. */
@Composable
private fun AppRow(app: String, value: String) {
    val palette = LocalClearAirPalette.current
    ClearAirRow(
        title = app,
        trailing = { Text(text = value, style = ClearAirType.rowValue, color = palette.ink2) },
    )
}

/**
 * A list of accounts that an update adds or removes, under [title]: one row per account, with its name as the title and its app and path as the
 * caption, and its full address under it in the address style (a Bitcoin account's first receive address).
 */
@Composable
private fun AccountSection(title: String, accounts: List<DiffAccount>) {
    ClearAirEyebrow(text = title, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter))
    accounts.forEachIndexed { index, account ->
        ClearAirRow(title = account.name, description = withAddressLikeReason("${appOf(account.chain)} · ${account.path}", account.addressLikeName), divider = index > 0)
        ClearAirAddressGrid(
            address = account.address,
            style = ADDRESS_LINE_STYLE,
            modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, bottom = ClearAirSpacing.sm),
        )
    }
}

/**
 * What saving changes in the Address Book, in the order Changed, New, Removed, as the approved #1900 frame draws it: one entry per row, with its name,
 * its network under it and its full address in the address style. The Changed eyebrow is in the caution colour; a Changed entry adds the old value
 * that differs; a Removed entry's address is all in ink2, as it leaves the book. The rest are counted on one line.
 */
@Composable
private fun BookSections(book: BookDiff) {
    val palette = LocalClearAirPalette.current
    if (book.changed.isNotEmpty()) {
        BookSection(title = "CHANGED · ${book.changed.size}", entries = book.changed.map { it.entry }, eyebrowColor = palette.sparkText) { index ->
            val change = book.changed[index]
            change.wasAddress?.let { address -> BookNote(caption = "Was", address = AddressGroups.group(address)) }
            change.wasName?.let { name -> BookNote(caption = wasNamedCaption(name)) }
        }
    }
    if (book.new.isNotEmpty()) BookSection(title = "NEW · ${book.new.size}", entries = book.new)
    if (book.removed.isNotEmpty()) BookSection(title = "REMOVED · ${book.removed.size}", entries = book.removed, removed = true)
    if (book.unchanged > 0) {
        Text(
            text = "${book.unchanged} unchanged",
            style = ClearAirType.body,
            color = palette.ink2,
            modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = BOOK_NOTE_GAP),
        )
    }
}

/**
 * The note on a Changed entry's old [name]: "Was named <name>", or that it had none. An old name that reads as an address is not printed, as it is not
 * used as a name anywhere else (#3264).
 */
private fun wasNamedCaption(name: String): String = when {
    isAddressLikeName(name) -> "Its old name looks like part of an address, so it is not shown."
    else -> plainNameOf(name).takeIf { it.isNotEmpty() }?.let { "Was named $it" } ?: "Had no name before."
}

/**
 * A list of Address Book entries under [title], its eyebrow in [eyebrowColor]: each entry 12 dp above and below, with a hairline above every entry but the
 * first, its name, its network, and its full address 10 dp under them, the address all in ink2 when the entry is [removed]; then, when its name reads as an
 * address and its address shows in its place, a note that says so ([ADDRESS_LIKE_NAME_REASON], #3264); then the [notes] of its place in the list.
 */
@Composable
private fun BookSection(
    title: String,
    entries: List<AddressBookEntry>,
    eyebrowColor: Color = LocalClearAirPalette.current.ink2,
    removed: Boolean = false,
    notes: @Composable (Int) -> Unit = {},
) {
    val palette = LocalClearAirPalette.current
    ClearAirEyebrow(text = title, modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter), top = 22.dp, bottom = 2.dp, color = eyebrowColor)
    entries.forEachIndexed { index, entry ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ClearAirSpacing.gutter)
                .drawBehind { if (index > 0) drawRect(color = palette.hairline, size = Size(size.width, 1.dp.toPx())) }
                .padding(vertical = ClearAirSpacing.sm),
        ) {
            Text(text = entry.plainName(), style = ClearAirType.rowTitle, color = palette.ink)
            addressChainLabel(entry.address)?.let { Text(text = it, style = ClearAirType.caption, color = palette.ink2) }
            Spacer(Modifier.height(BOOK_NOTE_GAP))
            ClearAirAddressGrid(address = entry.address, style = ADDRESS_LINE_STYLE, modifier = Modifier.fillMaxWidth(), dimmed = removed)
            if (isAddressLikeName(entry.name)) BookNote(caption = ADDRESS_LIKE_NAME_REASON)
            notes(index)
        }
    }
}

/**
 * The old value of a Changed entry, 10 dp under its address: [caption] on its own line, then the old [address] when there is one, in ink2, 12 dp behind a
 * 2 dp hairline rule on the start side.
 */
@Composable
private fun BookNote(caption: String, address: String? = null) {
    val palette = LocalClearAirPalette.current
    Column(
        modifier = Modifier
            .padding(top = BOOK_NOTE_GAP)
            .fillMaxWidth()
            .drawBehind {
                val rule = 2.dp.toPx()
                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - rule else 0f
                drawRect(color = palette.hairline, topLeft = Offset(x, 0f), size = Size(rule, size.height))
            }
            .padding(start = 14.dp),
    ) {
        Text(text = caption, style = ClearAirType.caption, color = palette.ink2)
        address?.let { Text(text = it, style = ADDRESS_LINE_STYLE, color = palette.ink2) }
    }
}

/** The space above a Changed entry's old value, above an entry's address, and above the unchanged count, as the approved #1900 frame sets them. */
private val BOOK_NOTE_GAP = 10.dp

/** The name of the Lensly app that holds the accounts of [chain], as the rows above name it. */
private fun appOf(chain: PairChain): String = when (chain) {
    PairChain.EVM -> "Ethereum App"
    PairChain.BITCOIN -> "Bitcoin App"
    PairChain.SOLANA -> "Solana App"
    PairChain.ALGORAND -> "Algorand App"
}

/** "1 account", "2 accounts": the count of [noun], or of [plural] when it is not one. */
private fun countOf(count: Int, noun: String, plural: String = "${noun}s"): String = "$count ${if (count == 1) noun else plural}"
