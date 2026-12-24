package app.lensly.ui.flow

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavHostController
import app.airvault.core.model.ChainId
import app.lensly.DebugBtcFixture
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.RegistryHolder
import app.lensly.app.VaultGate
import app.lensly.app.addressNotesOf
import app.lensly.app.sign.AppPrepared
import app.lensly.core.registry.NetworkEntry
import app.lensly.ui.camera.FrameSource
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.gate.eraseWarning
import app.lensly.ui.navigation.HiddenRoute
import app.lensly.ui.navigation.leaveHidden
import app.lensly.ui.navigation.openAddressBookFor
import app.lensly.ui.navigation.openHidden
import app.lensly.ui.navigation.rememberAddressBook
import app.lensly.ui.navigation.rememberDelayLeft
import app.lensly.ui.navigation.rememberInternalAccounts
import app.lensly.ui.qr.ScanScreen
import app.lensly.ui.qr.ShowQrScreen
import app.lensly.ui.sign.ReviewScreen
import app.lensly.ui.sign.SignRefusedScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext


/** The view model key of a scan that is not for one wallet, so it never shares a flow with a wallet's scan. */
private const val ANY_WALLET_KEY = "sign-any-wallet"

/**
 * SIGN: scan the request, read the review, approve it with the App Password, then show the signature. Leaving the flow in any
 * way pops back to where it started.
 *
 * [walletId] is the wallet to sign with, as the wallet's own SIGN scan has it. Null is a scan of any wallet of the vault: the
 * wallet the request is for is found among them, and the request is refused in plain words when none or several match.
 *
 * [frameSource] is passed to the scan step. Leave it null on a device: the camera feeds the scanner. The end-to-end test
 * passes its own source of generated frames, so the test drives this route instead of a copy of its screen mapping.
 */
@Composable
internal fun SignWalletRoute(
    navController: NavHostController,
    gate: VaultGate,
    walletId: String?,
    frameSource: FrameSource? = null,
) {
    val context = LocalContext.current.applicationContext
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(HiddenRoute.GATE)
    }
    // The Address Book is read again each time this screen is shown, so an entry saved on the form shows on the review it came from.
    val book = session?.let { rememberAddressBook(navController, it) }
    val openAddress: (String, ChainId) -> Unit = { address, chain ->
        navController.openAddressBookFor(book?.getOrNull().orEmpty(), address, chain)
    }
    // Every account of the vault, so an address that looks like one of them is flagged. Null until read, and when the read fails, so the
    // review keeps the notes it was made with and a failure never reads as "no accounts".
    val ownAccounts = session?.let { rememberInternalAccounts(navController, it, walletId) }?.getOrNull()

    val flow: SignFlowViewModel = viewModel(
        key = walletId ?: ANY_WALLET_KEY,
        factory = viewModelFactory {
            initializer { SignFlowViewModel(SignFlow(VaultSignPorts(context, gate), walletId)) }
        },
    )
    val step by flow.state.collectAsState()
    val ticked by flow.ticked.collectAsState()
    // The registry's networks give each address of a review its network's logo. They are read off the main thread.
    val networks by produceState(initialValue = emptyList<NetworkEntry>(), context) {
        value = withContext(Dispatchers.IO) { RegistryHolder.get(context).networks() }
    }
    // A debug build may offer a fixture request to a wallet's sign screen, which reads it as the first scan. Release offers none.
    LaunchedEffect(flow) {
        if (walletId != null) DebugBtcFixture.take()?.split(' ')?.forEach { flow.onScanned(it) }
    }
    BackHandler { flow.back() }
    LaunchedEffect(step) {
        if (step == SignStep.Closed) navController.popBackStack()
        if (step == SignStep.Erased) leaveHidden(navController, gate)
    }

    when (val shown = step) {
        is SignStep.Scanning -> ScanScreen(
            title = "Sign Request",
            progress = shown.progress,
            statusText = shown.status,
            onText = flow::onScanned,
            onCancel = flow::leave,
            frameSource = frameSource,
            signing = true,
        )
        is SignStep.Refused -> SignRefusedScreen(
            reason = shown.reason,
            rows = shown.rows,
            networks = networks,
            onDone = flow::leave,
        )
        is SignStep.AppReview -> {
            val ready = shown.ready
            // The lookalike scan runs once per change of its inputs, not on every recomposition.
            val notes = remember(ready, book, ownAccounts) { notesNow(ready, book, ownAccounts) }
            AppReviewStep(ready, notes.notes, networks, ticked, flow::tick, flow::approve, flow::leave, openAddress, notes.bookUnread)
        }
        is SignStep.AppConfirming -> ConfirmPasswordRoute(shown, gate = gate, onConfirm = flow::confirm)
        is SignStep.Signature -> ShowQrScreen(
            title = "Signature",
            subtitle = "Scan this with your online wallet",
            parts = shown.parts,
            onDone = flow::leave,
        )
        SignStep.Closed, SignStep.Erased -> Unit
    }
}

/**
 * The review of [ready] as the sign route shows it. It takes the prepared request whole, so the label of the hold comes from what the hold signs:
 * "Hold to Sign Both" when [AppPrepared.Ready.signsCancel] is set (#2806). [addressBookUnread] says the Address Book could not be read for
 * [addressNotes] (#3533). It has no default, so a caller cannot leave out the mark it was given (#3541).
 */
@Composable
internal fun AppReviewStep(
    ready: AppPrepared.Ready,
    addressNotes: Map<String, AddressNotes>,
    networks: List<NetworkEntry>,
    ticked: Set<String>,
    onTick: (String, Boolean) -> Unit,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onOpenAddress: (String, ChainId) -> Unit,
    addressBookUnread: Boolean,
) {
    ReviewScreen(
        review = ready.review,
        signer = ready.signer,
        addressNotes = addressNotes,
        addressChain = ready.addressChain,
        networks = networks,
        ticked = ticked,
        onTick = onTick,
        onApprove = onApprove,
        onReject = onReject,
        onOpenAddress = onOpenAddress,
        signsBoth = ready.signsCancel,
        addressBookUnread = addressBookUnread,
    )
}

/** The notes a review shows of its addresses, and whether the Address Book could not be read, so no lookalike check was made (#3533). */
internal data class ShownNotes(val notes: Map<String, AddressNotes>, val bookUnread: Boolean)

/**
 * The notes of the counterparties of [ready] as the Address Book holds them now. The device's accounts keep the notes [ready] took when the
 * review was made, since they do not change while a request is open. [own] are all the accounts of the vault, which an address is compared
 * with for a lookalike, and the notes of [ready] win for the accounts they name. Until the Address Book and [own] are read, the notes of
 * [ready] are shown as they are. A failed read of [book] keeps them too, so a lookalike an earlier read found is not dropped, and is
 * reported as unread, since the book as it is now was not checked (#3533).
 */
internal fun notesNow(ready: AppPrepared.Ready, book: Result<List<AddressBookEntry>>?, own: Map<String, InternalAccount>?): ShownNotes {
    val entries = book?.getOrNull()
    if (entries == null || own == null) {
        val failed = book?.isFailure == true && ready.counterparties.isNotEmpty()
        return ShownNotes(ready.addressNotes, ready.addressBookUnread || failed)
    }
    val internal = own + ready.addressNotes.mapNotNull { (key, notes) -> notes.internal?.let { key to it } }.toMap()
    return ShownNotes(addressNotesOf(ready.counterparties, ready.addressChain, internal, entries), bookUnread = false)
}

/**
 * The App Password check before a signature. Like the unlock screen, it shows no error: a wrong password clears the field.
 * The typed characters are copied out, and the buffer is cleared, on every submit.
 */
@Composable
private fun ConfirmPasswordRoute(step: SignStep.AppConfirming, gate: VaultGate, onConfirm: (CharArray) -> Unit) {
    val busy = step.busy
    val buffer = remember { PasswordBuffer() }
    var length by remember { mutableIntStateOf(0) }
    var triesLeft by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(Unit) {
        onDispose { buffer.clear() }
    }
    // The tries left are read each time the App Password is asked, so the warning counts the wrong tries just made.
    LaunchedEffect(busy) { if (!busy) triesLeft = gate.triesBeforeErase() }

    ConfirmPasswordScreen(
        length = length,
        busy = busy,
        warning = triesLeft?.let(::eraseWarning),
        refused = step.refused,
        cancelled = step.cancelled,
        waitMs = rememberDelayLeft(step.delayed) { gate.waitRemainingMs() },
        onKey = { c ->
            if (!busy && buffer.append(c)) length = buffer.length
        },
        onBackspace = {
            if (!busy) {
                buffer.backspace()
                length = buffer.length
            }
        },
        onSubmit = submit@{
            if (busy || buffer.isEmpty()) return@submit
            val password = buffer.toCharArray()
            buffer.clear()
            length = 0
            onConfirm(password)
        },
    )
}
