package app.lumio.send.solana

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.navigation.NavHostController
import app.airvault.core.islands.PairedSignature
import app.airvault.core.model.AccountId
import app.lensly.core.solana.SolanaPriorityFee
import app.lensly.DebugBtcFixture
import app.lensly.app.SOLANA_FAMILY
import app.lensly.app.VaultGate
import app.lensly.app.addressNotesOf
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.LumioApp
import app.lumio.LumioRoute
import app.lumio.LumioVault
import app.lumio.backLabel
import app.lumio.data.provider.solana.SOLANA_DEVNET
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.refusedCancelsOf
import app.lumio.dropStoredCancel
import app.lumio.keepRefusedCancel
import app.lumio.evm.SignatureScan
import app.lumio.evm.SignatureStep
import app.lumio.network.NetworkMode
import app.lumio.pair.PairedWallets
import app.lumio.pair.ownAccountsOf
import app.lumio.scan.rememberScanPump
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import app.lumio.send.cancel.ReplacementFee
import app.lumio.send.outcomeUnknown
import app.lumio.send.sendAccountNameOf
import app.lumio.ui.scan.ReplyReading
import app.lumio.ui.send.CANCEL_SCAN_BODY
import app.lumio.ui.send.CANCEL_STEPS
import app.lumio.ui.send.CANCEL_STEP_SIGN
import app.lumio.ui.send.CancelNoLongerPendingPage
import app.lumio.ui.send.CancelReviewPage
import app.lumio.ui.send.CancelSentPage
import app.lumio.ui.send.EvmCancelCopy
import app.lumio.ui.send.GO_BACK
import app.lumio.ui.send.SendFailedPage
import app.lumio.ui.send.SendReadingPage
import app.lumio.ui.send.SendShowPage
import app.lumio.ui.send.SignatureScanScreen
import app.lumio.ui.send.SolanaCancelCopy
import app.lumio.ui.send.SolanaFeeSheet
import app.lumio.ui.send.rememberSendOffline
import com.sparrowwallet.hummingbird.UR
import java.math.BigInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PREPARE_FAILED = "The send could not be prepared. Try again."
private const val REQUEST_FAILED = "The sign request could not be made. Try again."
private const val SIGNATURE_FAILED = "That code could not be used. Scan the signature again."
private const val NO_BROWSER = "No browser can open the explorer."

/** What the cancel route reads before its review opens: the cancel, how to plan it again and its words, or why it could not be built. */
private sealed interface SolanaCancelLoad {
    /**
     * [cancel] with the Priority Fee switch on; [planAt] plans it again with the switch and its price per compute unit as given. [store] is the open
     * vault's attempt store. [stored] is the
     * cancel Lensly signed with the send, when Lumio uses it (#2806), and [storedCopy] its words. [price] is the Priority Fee price [cancel] is planned
     * at, and [refused] the messages of the cancels of the send the node refused (#3294).
     */
    class Ready(
        val cancel: SolanaSendPlan,
        val planAt: (Boolean, Long) -> SolanaSendPlan,
        val copyOf: (SolanaSendPlan) -> SolanaCancelCopy,
        val store: TxAttemptStore,
        val stored: SolanaSignedCancel?,
        val storedCopy: SolanaCancelCopy?,
        val price: Long,
        val refused: List<ByteArray>,
        /** True when the paired Lensly announced that its signature responses may add map keys (pairing feature 2). */
        val mayAddSignatureKeys: Boolean,
    ) : SolanaCancelLoad

    class Failed(val notice: String) : SolanaCancelLoad
}

/**
 * The cancel of the pending Solana send [sendId] from [account] of the wallet [walletId] (#2805 T3, flow A): the cancel review, Show This Cancel to
 * Lensly, the scan of Lensly's reply, which sends the cancel at once, and Your Cancel Is on Its Way. It reads the send's attempts from the open vault and
 * the account's balance and nonce account, and stores the broadcast as the send's next attempt, of kind CANCEL. A send whose nonce has moved has landed,
 * or another transaction with its nonce has, so it offers no cancel ([SolanaCancel.NONCE_USED]). Lumio holds no wallet key: it sends only a signature that
 * Lensly made for the cancel's message, checked against the account's key. The network is read through [readScheduler] when it is given (tests), else
 * through the app's scheduler of the open vault.
 */
@Composable
internal fun SolanaCancelRoute(
    navController: NavHostController,
    gate: VaultGate,
    mode: NetworkMode,
    walletId: String,
    account: AccountId,
    sendId: String,
    onLock: () -> Unit,
    readScheduler: Scheduler? = null,
) {
    val app = LocalContext.current.applicationContext as LumioApp
    val context = LocalContext.current
    val offline = rememberSendOffline(app)
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    // A lock closes the session while this route is still composed for its exit transition; nothing below may read it.
    if (session == null) return
    val backLabel = navController.backLabel()
    val network = if (mode == NetworkMode.TESTNET) SOLANA_DEVNET else SOLANA_MAINNET
    val scheduler = readScheduler ?: app.nativeSchedulerFor(session)
    val load by produceState<SolanaCancelLoad?>(initialValue = null, session, network, walletId, account, sendId) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val wallets = PairedWallets.list(session)
                val from = loadSolanaSend(wallets, walletId, account) ?: error("No such account.")
                val wallet = wallets.first { it.id == walletId }
                val vault = checkNotNull((gate.sessionAttachment() as? LumioVault)?.takeIf { it.session === session })
                val attempts = vault.attempts.attempts(sendId)
                val (balance, heldNonce) = SolanaCancel.read(scheduler, network, from)
                val planAt = { priority: Boolean, price: Long ->
                    SolanaCancel.plan(network, from, attempts, balance, heldNonce, priority, SolanaSend.newRequestId(), price)
                }
                // The cancel starts with the Priority Fee switch on (Decision 2026-12-07, #2805), at a price whose message is never that of a cancel an
                // endpoint refused (#3294).
                val refused = refusedCancelsOf(attempts).mapNotNull(SolanaCancel::messageOf)
                val price = SolanaCancel.startPrice(refused, planAt)
                val cancel = planAt(true, price)
                val recipient = SolanaCancel.sendOf(attempts)?.recipient.orEmpty()
                val notes = addressNotesOf(recipient, SOLANA_FAMILY, ownAccountsOf(wallets), wallet.addressBook)
                val own = sendAccountNameOf(wallet, wallet.solanaNames, from.index)
                val copyOf = { plan: SolanaSendPlan -> SolanaCancel.copyOf(plan, attempts, own, notes, solanaNetworkName(network)) }
                copyOf(cancel)
                // The cancel Lensly signed with the send (#2806), when Lumio uses it; the plan above has checked the nonce and the balance it needs.
                val stored = SolanaCancel.stored(network, from, attempts, heldNonce)
                val storedCopy = stored?.let {
                    runCatching { SolanaCancel.copyOf(it.send.plan, attempts, own, notes, solanaNetworkName(network), it.signedAtMs) }.getOrNull()
                }
                SolanaCancelLoad.Ready(cancel, planAt, copyOf, vault.attempts, stored.takeIf { storedCopy != null }, storedCopy, price, refused, wallet.mayAddSignatureKeys)
            }.getOrElse { error -> SolanaCancelLoad.Failed(SolanaCancel.notice(error, PREPARE_FAILED)) }
        }
    }
    fun openExplorer(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, NO_BROWSER, Toast.LENGTH_SHORT).show()
        }
    }
    when (val now = load) {
        null, is SolanaCancelLoad.Failed -> {
            BackHandler { navController.popBackStack() }
            SendReadingPage(
                title = EvmCancelCopy.TITLE,
                notice = (now as? SolanaCancelLoad.Failed)?.notice,
                backLabel = backLabel,
                onBack = { navController.popBackStack() },
                onLock = onLock,
            )
        }
        is SolanaCancelLoad.Ready -> SolanaCancelFlow(
            start = now.cancel,
            planAt = now.planAt,
            copyOf = now.copyOf,
            broadcast = { signed -> SolanaSend.broadcast(scheduler, signed) },
            attempts = now.store,
            stored = now.stored,
            storedCopy = now.storedCopy,
            broadcastStored = { kept -> SolanaSend.broadcastSigned(scheduler, kept.send) },
            startPrice = now.price,
            refused = now.refused,
            onExplorer = { signature -> openExplorer(SolanaSend.explorerTxUrl(now.cancel.network, signature)) },
            onLeave = { navController.popBackStack() },
            backLabel = backLabel,
            offline = offline,
            onLock = onLock,
            mayAddSignatureKeys = now.mayAddSignatureKeys,
            onPendingSend = {
                // Pending Send in place of the cancel (#2764 T5): the one under it, when the cancel was opened from there, takes the new attempt on its next read.
                navController.navigate(LumioRoute.solanaPendingSend(walletId, account, sendId)) {
                    popUpTo(LumioRoute.SOLANA_CANCEL) { inclusive = true }
                    launchSingleTop = true
                }
            },
        )
    }
}

/** Where the cancel stands: its review, its code for Lensly, the scan of Lensly's reply, and its broadcast, which starts the moment the reply is read. */
private sealed interface SolanaCancelStep {
    data object Review : SolanaCancelStep

    class Show(val cancel: SolanaSendPlan, val parts: List<String>) : SolanaCancelStep

    class Scanning(val cancel: SolanaSendPlan, val parts: List<String>) : SolanaCancelStep

    /**
     * [machine] sends [cancel], which Lensly signed at [signedAtMs]; [stored] is true for the cancel Lensly signed with the send (#2806).
     */
    class Sending(
        val cancel: SolanaSendPlan,
        val machine: SubmitMachine<*, String>,
        val copy: SolanaCancelCopy,
        val signedAtMs: Long,
        val stored: Boolean = false,
    ) : SolanaCancelStep

    /** The review of the cancel Lensly signed with the send (#2806), which Lumio sends the moment the owner taps. */
    data object Presigned : SolanaCancelStep
}

/**
 * The pages of a Solana cancel, from its review to its sent page. [start] is the cancel as prepared, and Change Fee opens the Solana fee sheet, whose
 * Priority Fee switch plans it again through [planAt] (the switch, the price per compute unit); Solana has no replacement minimum, so the switch can
 * turn off too. [copyOf] gives the words of a
 * cancel. When the whole reply is read and it is a signature of the cancel by the account ([SolanaSend.signed]), [broadcast] runs at once, once: there is
 * no Last Chance and nothing to tap. Once the network takes it, it is stored in [attempts] as the send's next attempt, of kind CANCEL. A failure reads as
 * [SolanaCancel.failure] says; a refusal of the moved nonce is final and offers no Try Again. [onLeave] leaves the flow.
 *
 * [stored], the cancel Lensly signed with the send (#2806), opens first with its words [storedCopy]: Cancel This Send sends it at once through
 * [broadcastStored], with no Lensly trip, and stores it the same way. The node's own refusal of the stored bytes ([SolanaCancel.storedFailure]) drops them
 * from the send's attempt, and Try Again opens a new cancel signed on Lensly, whose bytes differ from the refused ones ([SolanaCancel.retryAfter]); when
 * none can differ, the page offers no Try Again.
 *
 * [start] is planned at [startPrice], and [refused] holds the messages of the cancels of the send the node refused (#3294): the fee sheet never applies
 * a cancel with one of them, which only the switch turned off can give, for a refused cancel with no priority fee. The node's refusal of a cancel
 * signed on Lensly here keeps its bytes with the send. [onPendingSend] opens Pending Send from the sent page's Pending Send row (#2764 T5).
 */
@Composable
internal fun SolanaCancelFlow(
    start: SolanaSendPlan,
    planAt: (Boolean, Long) -> SolanaSendPlan,
    copyOf: (SolanaSendPlan) -> SolanaCancelCopy,
    broadcast: suspend (PairedSignature<SolanaSignedSend>) -> String,
    attempts: TxAttemptStore,
    onExplorer: (String) -> Unit,
    onLeave: () -> Unit,
    backLabel: String,
    offline: String?,
    onLock: () -> Unit,
    stored: SolanaSignedCancel? = null,
    storedCopy: SolanaCancelCopy? = null,
    broadcastStored: suspend (SolanaSignedCancel) -> String = { error("No cancel was stored with this send.") },
    startPrice: Long = SolanaPriorityFee.MICRO_LAMPORTS_PER_UNIT,
    refused: List<ByteArray> = emptyList(),
    onPendingSend: (() -> Unit)? = null,
    /** True when the paired Lensly announced that its signature responses may add map keys (pairing feature 2). */
    mayAddSignatureKeys: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    var cancel by remember { mutableStateOf(start) }
    // The Priority Fee's price per compute unit; a Try Again after a final failure raises it, so Lensly never signs the failed bytes again (#3291).
    var price by remember { mutableStateOf(startPrice) }
    // Why the switch the fee sheet applied cannot be planned, such as a balance too low; the review keeps the last cancel that could.
    var refusal by remember { mutableStateOf<String?>(null) }
    var step by remember { mutableStateOf<SolanaCancelStep>(if (stored != null && storedCopy != null) SolanaCancelStep.Presigned else SolanaCancelStep.Review) }
    var sheetOpen by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var scan by remember { mutableStateOf(SignatureScan()) }
    val scanPump = rememberScanPump()
    var scanReading by remember { mutableStateOf<ReplyReading?>(null) }
    // True while the scan read a code that is not part of the reply being read: the scan page says so, with Start Scan Again (#3695).
    var scanNotPart by remember { mutableStateOf(false) }
    var scanBusy by remember { mutableStateOf(false) }

    fun startScan(now: SolanaCancelStep.Show) {
        scan = SignatureScan()
        scanReading = null
        scanNotPart = false
        notice = null
        step = SolanaCancelStep.Scanning(now.cancel, now.parts)
    }

    /** Start Scan Again: a new scan of the same reply, on the same page and step (#3695). */
    fun scanAgain() {
        scan = SignatureScan()
        scanReading = null
        notice = null
        scanNotPart = false
    }

    /** Checks Lensly's reply against the cancel and, when it is the cancel's signature, sends it at once. */
    fun applySignature(scanning: SolanaCancelStep.Scanning, ur: UR) {
        scanBusy = true
        val owner = scan
        scope.launch {
            val checked = withContext(Dispatchers.Default) { runCatching { SolanaSend.signed(scanning.cancel, ur, allowUnknownKeys = mayAddSignatureKeys) } }
            scanBusy = false
            // Back, Cancel or Start Scan Again while the reply was checked left this scan: its result is dropped (#3763).
            if (scan !== owner || step !== scanning) return@launch
            checked.fold(
                onFailure = { error ->
                    scan = SignatureScan()
                    scanReading = null
                    notice = if (error is IllegalArgumentException) error.message ?: SIGNATURE_FAILED else SIGNATURE_FAILED
                },
                onSuccess = { paired ->
                    var mayHaveLeft = false
                    val machine = SubmitMachine(
                        signed = paired,
                        broadcast = { signed ->
                            withContext(Dispatchers.IO) {
                                try {
                                    attempts.recordingSolanaBroadcast(signed.value, setup = false, shown = SolanaAssets.native, cancel = true) { broadcast(signed) }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    // The node's refusal of these bytes stays with the send, so no cancel planned again is them (#3294).
                                    mayHaveLeft = mayHaveLeft || outcomeUnknown(e)
                                    if (SolanaCancel.nodeRefused(e, mayHaveLeft)) attempts.keepRefusedCancel(scanning.cancel.sendId, signed.value.raw)
                                    throw e
                                }
                            }
                        },
                        describe = SolanaCancel::failure,
                    )
                    step = SolanaCancelStep.Sending(scanning.cancel, machine, copyOf(scanning.cancel), machine.signedAtMs)
                    machine.submit()
                },
            )
        }
    }

    /**
     * Sends the cancel Lensly signed with the send, as it is, and stores it once the network takes it or may hold it (#3422). The node's own refusal of these bytes
     * ([SolanaCancel.nodeRefused]) drops them from the send's attempt, so Cancel never offers them again.
     */
    fun sendStored(kept: SolanaSignedCancel, copy: SolanaCancelCopy) {
        var mayHaveLeft = false
        val machine = SubmitMachine(
            signed = kept,
            broadcast = { now: SolanaSignedCancel ->
                withContext(Dispatchers.IO) {
                    try {
                        attempts.recordingSolanaBroadcast(now.send, setup = false, shown = SolanaAssets.native, cancel = true) { broadcastStored(now) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        mayHaveLeft = mayHaveLeft || outcomeUnknown(e)
                        if (SolanaCancel.nodeRefused(e, mayHaveLeft)) attempts.dropStoredCancel(now.send.plan.sendId)
                        throw e
                    }
                }
            },
            describe = SolanaCancel::storedFailure,
        )
        step = SolanaCancelStep.Sending(kept.send.plan, machine, copy, kept.signedAtMs, stored = true)
        scope.launch { machine.submit() }
    }

    fun onSignatureText(scanning: SolanaCancelStep.Scanning, text: String) {
        if (scanBusy) return
        val owner = scan
        // A step applies only while this scan page and this scan still show: Back or Cancel during a decode drops it (#3751).
        scanPump.submit(text, isCurrent = { scan === owner && step === scanning }, decode = { owner.onText(it) }) { result ->
            // A taken part clears the not-part line, as a new code does on Lensly; Ignored changes nothing.
            if (result != SignatureStep.Ignored) scanNotPart = result == SignatureStep.NotPart
            when (result) {
                is SignatureStep.Reading -> scanReading = ReplyReading(result.received, result.expected)
                is SignatureStep.Complete -> {
                    scanReading = scanReading?.let { ReplyReading(it.expected, it.expected) }
                    applySignature(scanning, result.ur)
                }
                SignatureStep.Refused -> {
                    scan = SignatureScan()
                    scanReading = null
                    notice = SIGNATURE_FAILED
                }
                SignatureStep.NotPart, SignatureStep.Ignored -> Unit
            }
        }
    }

    // A debug build can read a fixture in place of the camera, as the send does. Release builds have no fixture.
    LaunchedEffect(step) {
        val now = step
        if (now is SolanaCancelStep.Scanning) DebugBtcFixture.take()?.split(' ')?.forEach { onSignatureText(now, it) }
    }

    BackHandler {
        when (val now = step) {
            SolanaCancelStep.Presigned, SolanaCancelStep.Review -> onLeave()
            is SolanaCancelStep.Show -> step = SolanaCancelStep.Review
            is SolanaCancelStep.Scanning -> step = SolanaCancelStep.Show(now.cancel, now.parts)
            is SolanaCancelStep.Sending -> if (now.machine.state.value !is SubmitState.Submitting) onLeave()
        }
    }

    when (val now = step) {
        SolanaCancelStep.Presigned -> {
            val kept = checkNotNull(stored)
            val copy = checkNotNull(storedCopy)
            CancelReviewPage(
                copy = copy,
                onCancel = { sendStored(kept, copy) },
                onChangeFee = {},
                backLabel = backLabel,
                offline = offline,
                onBack = onLeave,
                onLock = onLock,
            )
        }
        SolanaCancelStep.Review -> {
            val copy = copyOf(cancel)
            CancelReviewPage(
                copy = copy,
                onCancel = {
                    val showing = cancel
                    runCatching { SolanaSend.requestParts(showing) }
                        .onSuccess { parts ->
                            notice = null
                            step = SolanaCancelStep.Show(showing, parts)
                        }
                        .onFailure { notice = REQUEST_FAILED }
                },
                onChangeFee = { sheetOpen = true },
                backLabel = backLabel,
                offline = offline,
                onBack = onLeave,
                onLock = onLock,
                overlayOpen = sheetOpen,
                refusal = refusal,
            )
            SolanaFeeSheet(
                visible = sheetOpen,
                networkFee = "${SolanaSendInput.format(BigInteger.valueOf(SOLANA_FEE_LAMPORTS))} SOL",
                timing = "About 1 second on ${copy.network}",
                priority = cancel.priorityFeeLamports > 0,
                priorityFee = "${SolanaSendInput.format(BigInteger.valueOf(SolanaCancel.priorityFee(price)))} SOL",
                onApply = { on ->
                    runCatching { planAt(on, price) }
                        .onSuccess {
                            // A cancel with the refused message is never applied: the review keeps the one it shows (#3294).
                            if (refused.none { message -> message.contentEquals(it.message) }) {
                                cancel = it
                                refusal = null
                            }
                        }
                        .onFailure { error -> refusal = SolanaCancel.notice(error, PREPARE_FAILED) }
                },
                onClose = { sheetOpen = false },
            )
        }
        is SolanaCancelStep.Show -> SendShowPage(
            parts = now.parts,
            onNext = { startScan(now) },
            onCancel = { step = SolanaCancelStep.Review },
            backLabel = backLabel,
            offline = offline,
            onBack = { step = SolanaCancelStep.Review },
            onLock = onLock,
            heading = EvmCancelCopy.QR_HEADING,
            step = CANCEL_STEP_SIGN,
            steps = CANCEL_STEPS,
            shows = copyOf(now.cancel).lenslyShows,
            leaveLabel = GO_BACK,
        )
        is SolanaCancelStep.Scanning -> SignatureScanScreen(
            reading = scanReading,
            notice = notice,
            onText = { text -> onSignatureText(now, text) },
            onBack = { step = SolanaCancelStep.Show(now.cancel, now.parts) },
            onCancel = { step = SolanaCancelStep.Show(now.cancel, now.parts) },
            backLabel = backLabel,
            onLock = onLock,
            body = CANCEL_SCAN_BODY,
            step = CANCEL_STEP_SIGN,
            steps = CANCEL_STEPS,
            leaveLabel = GO_BACK,
            onStartAgain = if (scanNotPart) ({ scanAgain() }) else null,
        )
        is SolanaCancelStep.Sending -> {
            val state by now.machine.state.collectAsState()
            when (val sent = state) {
                // The cancel Lensly signed with the send keeps its review, every action off, while it is sent (#2806).
                SubmitState.Idle, SubmitState.Submitting -> if (now.stored) {
                    CancelReviewPage(copy = now.copy, onCancel = {}, onChangeFee = {}, backLabel = backLabel, offline = null, onBack = {}, onLock = onLock, busy = true)
                } else {
                    SignatureScanScreen(
                        reading = scanReading,
                        notice = null,
                        onText = {},
                        onBack = {},
                        onCancel = {},
                        backLabel = backLabel,
                        onLock = onLock,
                        body = CANCEL_SCAN_BODY,
                        step = CANCEL_STEP_SIGN,
                        steps = CANCEL_STEPS,
                        leaveLabel = GO_BACK,
                    )
                }
                is SubmitState.Sent -> CancelSentPage(
                    copy = now.copy,
                    signedAtMs = now.signedAtMs,
                    sentAtMs = sent.sentAtMs,
                    explorerLabel = "View on Explorer",
                    onExplorer = { onExplorer(sent.id) },
                    onDone = onLeave,
                    backLabel = backLabel,
                    onLock = onLock,
                    onPendingSend = onPendingSend,
                )
                is SubmitState.Failed -> if (sent.retryable || !SolanaCancel.noLongerPending(sent.message)) {
                    // The cancel sends 0 SOL to the account itself, so only its fee can have left it: that is the amount the page names. A failure with no
                    // Try Again on these bytes is the node's refusal of the stored cancel (#2806): Try Again opens a new cancel for Lensly to sign, at a
                    // price that makes its bytes differ from the refused ones, or the page offers no Try Again when none can (Decision 2026-12-10).
                    val next = if (sent.retryable) null else SolanaCancel.retryAfter(now.cancel, price, planAt)
                    SendFailedPage(
                        failed = sent,
                        amount = now.copy.cancelFee,
                        fromName = now.copy.ownName,
                        fromAddress = now.copy.ownAddress,
                        onTryAgain = when {
                            sent.retryable -> { { scope.launch { now.machine.submit() } } }
                            next != null -> {
                                {
                                    price += 1
                                    cancel = next
                                    refusal = null
                                    step = SolanaCancelStep.Review
                                }
                            }
                            else -> null
                        },
                        onDone = onLeave,
                        backLabel = backLabel,
                        onLock = onLock,
                        notTakenHeading = EvmCancelCopy.NOT_SENT_HEADING,
                        notTaken = EvmCancelCopy.NOT_SENT,
                        startAgain = if (sent.retryable || next != null) EvmCancelCopy.START_NEW else SolanaCancel.OPEN_CANCEL_AGAIN,
                    )
                } else {
                    // A final failure is the network's refusal of the moved nonce ([SolanaCancel.failure]): the send can no longer land as pending, and these
                    // signed bytes can never be sent, so the page offers no new try.
                    CancelNoLongerPendingPage(
                        body = sent.message,
                        whatHappened = SolanaCancel.whatHappened(sent.message),
                        whatYouCanDo = EvmCancelCopy.USED_NEXT,
                        detail = sent.detail,
                        fromName = now.copy.ownName,
                        onDone = onLeave,
                        backLabel = backLabel,
                        onLock = onLock,
                    )
                }
            }
        }
    }
}
