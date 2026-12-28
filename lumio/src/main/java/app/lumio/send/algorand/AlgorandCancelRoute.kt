package app.lumio.send.algorand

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
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.DebugBtcFixture
import app.lensly.app.ALGORAND_FAMILY
import app.lensly.app.VaultGate
import app.lensly.app.addressNotesOf
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.LumioApp
import app.lumio.LumioRoute
import app.lumio.LumioVault
import app.lumio.backLabel
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptKind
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
import app.lumio.send.outcomeUnknown
import app.lumio.send.sendAccountNameOf
import app.lumio.ui.scan.ReplyReading
import app.lumio.ui.send.AlgorandCancelCopy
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
import app.lumio.ui.send.rememberSendOffline
import com.sparrowwallet.hummingbird.UR
import java.math.BigInteger
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PREPARE_FAILED = "The send could not be prepared. Try again."
private const val REQUEST_FAILED = "The sign request could not be made. Try again."
private const val SIGNATURE_FAILED = "That code could not be used. Scan the signature again."
private const val NO_BROWSER = "No browser can open the explorer."
private const val REQUEST_ID_BYTES = 16

/** What the cancel route reads before its review opens: the cancel and its words, or why it could not be built. */
private sealed interface AlgorandCancelLoad {
    /**
     * [cancel] as prepared; [planAbove] plans it again at a least fee ([AlgorandCancel.planOf]) and [copyOf] gives the words of a cancel. [store] is the
     * open vault's attempt store, where the broadcast is stored; [confirmed] reads whether an attempt of the send has confirmed. [stored] is the cancel
     * Lensly signed with the send, when Lumio uses it (#2806), and [storedCopy] its words. [refused] holds the signed bytes of every cancel of the send
     * the node refused (#3294).
     */
    class Ready(
        val cancel: AlgorandPaymentPlan,
        val planAbove: (BigInteger) -> AlgorandPaymentPlan,
        val copyOf: (AlgorandPaymentPlan) -> AlgorandCancelCopy,
        val store: TxAttemptStore,
        val confirmed: suspend () -> Boolean,
        val stored: AlgorandSignedCancel?,
        val storedCopy: AlgorandCancelCopy?,
        val refused: List<ByteArray>,
        /** True when the paired Lensly announced that its signature responses may add map keys (pairing feature 2). */
        val mayAddSignatureKeys: Boolean,
    ) : AlgorandCancelLoad

    class Failed(val notice: String) : AlgorandCancelLoad
}

/**
 * The cancel of the pending Algorand send [sendId] from [account] of the wallet [walletId] (#2797, flow A): the cancel review, Show This Cancel to
 * Lensly, the scan of Lensly's reply, which sends the cancel at once, and Your Cancel Is on Its Way. It reads the send's attempts from the open vault and
 * the network's funds and landing, and stores the broadcast as the send's next attempt, of kind CANCEL. Lumio holds no wallet key: it sends only a signature
 * that answers its own request from the account that sends. The network is read through [readScheduler] when it is given (tests), else through the
 * app's scheduler of the open vault, and [newRequestId] makes the request's ID.
 */
@Composable
internal fun AlgorandCancelRoute(
    navController: NavHostController,
    gate: VaultGate,
    mode: NetworkMode,
    walletId: String,
    account: AccountId,
    sendId: String,
    onLock: () -> Unit,
    readScheduler: Scheduler? = null,
    newRequestId: () -> ByteArray = ::newCancelRequestId,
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
    val network = if (mode.holds(ALGORAND_TESTNET.testnet)) ALGORAND_TESTNET else ALGORAND_MAINNET
    val networkLabel = if (network.testnet) "Algorand Testnet" else "Algorand Mainnet"
    val scheduler = readScheduler ?: app.nativeSchedulerFor(session)
    val load by produceState<AlgorandCancelLoad?>(initialValue = null, session, network, walletId, account, sendId) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val wallets = PairedWallets.list(session)
                val (wallet, index) = loadAlgorandSend(wallets, walletId, account) ?: error("No such account.")
                val signer = wallet.algorand[index]
                val slotAccount = AlgorandSlot.Account(network, AlgorandAccount.addressOf(signer), signer, wallet.fingerprint, index)
                val vault = checkNotNull((gate.sessionAttachment() as? LumioVault)?.takeIf { it.session === session })
                val attempts = vault.attempts.attempts(sendId)
                // A transaction the pool no longer holds and the indexer does not know is read as pending: nothing shows it confirmed.
                val funds = AlgorandSend.funds(scheduler, network, slotAccount.address)
                val reads = AlgorandCancel.landingReads(scheduler, network, attempts)
                val cancel = AlgorandCancel.build(attempts, slotAccount, funds, reads)
                val recipient = AlgorandCancel.sendOf(attempts)?.recipient.orEmpty()
                val notes = addressNotesOf(recipient, ALGORAND_FAMILY, ownAccountsOf(wallets), wallet.addressBook)
                val own = sendAccountNameOf(wallet, wallet.algorandNames, index)
                val copyOf = { plan: AlgorandPaymentPlan -> AlgorandCancel.copyOf(plan, attempts, own, notes, networkLabel) }
                copyOf(cancel)
                // The cancel Lensly signed with the send (#2806), when Lumio uses it; build has checked that no attempt confirmed.
                val stored = AlgorandCancel.stored(attempts, slotAccount, funds)
                val storedCopy = stored?.let {
                    runCatching { AlgorandCancel.copyOf(it.plan, attempts, own, notes, networkLabel, it.signedAtMs) }.getOrNull()
                }
                AlgorandCancelLoad.Ready(
                    cancel = cancel,
                    planAbove = { least -> AlgorandCancel.planOf(attempts, slotAccount, funds, least) },
                    copyOf = copyOf,
                    store = vault.attempts,
                    confirmed = { AlgorandCancel.anyConfirmed(attempts, reads) },
                    stored = stored.takeIf { storedCopy != null },
                    storedCopy = storedCopy,
                    refused = refusedCancelsOf(attempts),
                    mayAddSignatureKeys = wallet.mayAddSignatureKeys,
                )
            }.getOrElse { error -> AlgorandCancelLoad.Failed(AlgorandCancel.notice(error, PREPARE_FAILED)) }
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
        null, is AlgorandCancelLoad.Failed -> {
            BackHandler { navController.popBackStack() }
            SendReadingPage(
                title = EvmCancelCopy.TITLE,
                notice = (now as? AlgorandCancelLoad.Failed)?.notice,
                backLabel = backLabel,
                onBack = { navController.popBackStack() },
                onLock = onLock,
            )
        }
        is AlgorandCancelLoad.Ready -> AlgorandCancelFlow(
            start = now.cancel,
            planAbove = now.planAbove,
            copyOf = now.copyOf,
            broadcast = { signed -> algorandBroadcast(scheduler, signed) },
            attempts = now.store,
            sendConfirmed = now.confirmed,
            stored = now.stored,
            storedCopy = now.storedCopy,
            broadcastStored = { kept -> algorandBroadcastSigned(scheduler, kept.send) },
            refused = now.refused,
            onExplorer = { txid -> openExplorer(AlgorandSend.explorerUrl(now.cancel.network, txid)) },
            onLeave = { navController.popBackStack() },
            backLabel = backLabel,
            offline = offline,
            onLock = onLock,
            newRequestId = newRequestId,
            mayAddSignatureKeys = now.mayAddSignatureKeys,
            onPendingSend = {
                // Pending Send in place of the cancel (#2764 T6): the one under it, when the cancel was opened from there, takes the new attempt on its next read.
                navController.navigate(LumioRoute.algorandPendingSend(walletId, account, sendId)) {
                    popUpTo(LumioRoute.ALGORAND_CANCEL) { inclusive = true }
                    launchSingleTop = true
                }
            },
        )
    }
}

private fun newCancelRequestId(): ByteArray = ByteArray(REQUEST_ID_BYTES).also { SecureRandom().nextBytes(it) }

/** Where the cancel stands: its review, its code for Lensly, the scan of Lensly's reply, and its broadcast, which starts the moment the reply is read. */
private sealed interface AlgorandCancelStep {
    data object Review : AlgorandCancelStep

    class Show(val cancel: AlgorandPaymentPlan, val requestId: ByteArray, val parts: List<String>) : AlgorandCancelStep

    class Scanning(val cancel: AlgorandPaymentPlan, val requestId: ByteArray, val parts: List<String>) : AlgorandCancelStep

    /**
     * [machine] sends [cancel], whose words are [copy] and which Lensly signed at [signedAtMs]; [stored] is true for the cancel Lensly signed with the
     * send (#2806).
     */
    class Sending(
        val cancel: AlgorandPaymentPlan,
        val machine: SubmitMachine<*, String>,
        val copy: AlgorandCancelCopy,
        val signedAtMs: Long,
        val stored: Boolean = false,
    ) : AlgorandCancelStep

    /** The review of the cancel Lensly signed with the send (#2806), which Lumio sends the moment the owner taps. */
    data object Presigned : AlgorandCancelStep
}

/**
 * The pages of an Algorand cancel, from its review to its sent page. [start] is the cancel as prepared, and [copyOf] gives the words of a cancel; Algorand
 * has no fee sheet. [newRequestId] makes the request's ID. When the whole reply is read and it is a signature of the cancel from the account that sends,
 * [broadcast] runs at once, once: there is no Last Chance and nothing to tap. Once the network takes it, it is stored in [attempts] as the send's next
 * attempt, of kind CANCEL. When the network refuses it, [sendConfirmed] reads whether an attempt of the send confirmed meanwhile ([AlgorandCancel.broadcast]).
 * A failure reads as [AlgorandCancel.failure] says. [onLeave] leaves the flow.
 *
 * [stored], the cancel Lensly signed with the send (#2806), opens first with its words [storedCopy]: Cancel This Send sends it at once through
 * [broadcastStored], with no Lensly trip, and stores it the same way. The node's own refusal of the stored bytes ([AlgorandCancel.storedFailure]) drops them
 * from the send's attempt, and Try Again opens a new cancel signed on Lensly, whose bytes differ from the refused ones ([AlgorandCancel.retryAfter], at a
 * least fee through [planAbove]); when none can differ, the page offers no Try Again.
 *
 * No cancel the review opens with, or Try Again opens, is the transaction of [refused], the signed bytes of every cancel of the send the node refused: such
 * a cancel is planned at least 1 microAlgo higher, each time ([AlgorandCancel.unlike], #3294). When none can be planned, the review says why and keeps
 * Cancel This Send off. The node's refusal of a cancel signed on Lensly here keeps its bytes with the send. [onPendingSend] opens Pending Send from the
 * sent page's Pending Send row (#2764 T6).
 */
@Composable
internal fun AlgorandCancelFlow(
    start: AlgorandPaymentPlan,
    planAbove: (BigInteger) -> AlgorandPaymentPlan,
    copyOf: (AlgorandPaymentPlan) -> AlgorandCancelCopy,
    broadcast: suspend (PairedSignature<AlgorandSignedSend>) -> String,
    attempts: TxAttemptStore,
    sendConfirmed: suspend () -> Boolean,
    onExplorer: (String) -> Unit,
    onLeave: () -> Unit,
    backLabel: String,
    offline: String?,
    onLock: () -> Unit,
    newRequestId: () -> ByteArray = ::newCancelRequestId,
    stored: AlgorandSignedCancel? = null,
    storedCopy: AlgorandCancelCopy? = null,
    broadcastStored: suspend (AlgorandSignedCancel) -> String = { error("No cancel was stored with this send.") },
    refused: List<ByteArray> = emptyList(),
    onPendingSend: (() -> Unit)? = null,
    /** True when the paired Lensly announced that its signature responses may add map keys (pairing feature 2). */
    mayAddSignatureKeys: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val opening = remember { runCatching { AlgorandCancel.unlike(start, refused, planAbove) } }
    var cancel by remember { mutableStateOf(opening.getOrDefault(start)) }
    // Why no cancel unlike every refused one can be planned; the review keeps the cancel it opened with, and Cancel This Send stays off.
    var refusal by remember { mutableStateOf(opening.exceptionOrNull()?.let { AlgorandCancel.notice(it, PREPARE_FAILED) }) }
    var step by remember { mutableStateOf<AlgorandCancelStep>(if (stored != null && storedCopy != null) AlgorandCancelStep.Presigned else AlgorandCancelStep.Review) }
    var notice by remember { mutableStateOf<String?>(null) }
    var scan by remember { mutableStateOf(SignatureScan()) }
    val scanPump = rememberScanPump()
    var scanReading by remember { mutableStateOf<ReplyReading?>(null) }
    // True while the scan read a code that is not part of the reply being read: the scan page says so, with Start Scan Again (#3695).
    var scanNotPart by remember { mutableStateOf(false) }
    var scanBusy by remember { mutableStateOf(false) }

    fun startScan(showing: AlgorandCancelStep.Show) {
        scan = SignatureScan()
        scanReading = null
        scanNotPart = false
        notice = null
        step = AlgorandCancelStep.Scanning(showing.cancel, showing.requestId, showing.parts)
    }

    /** Start Scan Again: a new scan of the same reply, on the same page and step (#3695). */
    fun scanAgain() {
        scan = SignatureScan()
        scanReading = null
        notice = null
        scanNotPart = false
    }

    /** Checks Lensly's reply against the cancel and, when it is the cancel's signature, sends it at once. */
    fun applySignature(scanning: AlgorandCancelStep.Scanning, ur: UR) {
        scanBusy = true
        val owner = scan
        scope.launch {
            val checked = withContext(Dispatchers.Default) {
                runCatching { AlgorandSend.signed(scanning.cancel, scanning.requestId, ur, allowUnknownKeys = mayAddSignatureKeys) }
            }
            scanBusy = false
            // Back, Cancel or Start Scan Again while the reply was checked left this scan: its result is dropped (#3763).
            if (scan !== owner || step !== scanning) return@launch
            checked.fold(
                onFailure = { error ->
                    scan = SignatureScan()
                    scanReading = null
                    notice = AlgorandSend.ownerWords(error, SIGNATURE_FAILED)
                },
                onSuccess = { paired ->
                    var mayHaveLeft = false
                    val machine = SubmitMachine(
                        signed = paired,
                        broadcast = { signed ->
                            withContext(Dispatchers.IO) {
                                try {
                                    attempts.recordingAlgorandBroadcast(signed.value, AlgorandAssets.native, AttemptKind.CANCEL) {
                                        AlgorandCancel.broadcast(sendConfirmed) { broadcast(signed) }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    // The node's refusal of these bytes stays with the send, so no cancel planned again is them (#3294).
                                    mayHaveLeft = mayHaveLeft || outcomeUnknown(e)
                                    if (AlgorandCancel.refusedByNode(e, mayHaveLeft)) {
                                        attempts.keepRefusedCancel(scanning.cancel.sendId, AlgoSignedTxn.assemble(scanning.cancel.txnBytes, signed.value.signature))
                                    }
                                    throw e
                                }
                            }
                        },
                        describe = AlgorandCancel::failure,
                    )
                    step = AlgorandCancelStep.Sending(scanning.cancel, machine, copyOf(scanning.cancel), machine.signedAtMs)
                    machine.submit()
                },
            )
        }
    }

    /**
     * Sends the cancel Lensly signed with the send, as it is, and stores it once the network takes it or may hold it (#3422). The node's own refusal of
     * these bytes ([AlgorandCancel.nodeRefused]) drops them from the send's attempt, so Cancel never offers them again.
     */
    fun sendStored(kept: AlgorandSignedCancel, copy: AlgorandCancelCopy) {
        var mayHaveLeft = false
        val machine = SubmitMachine(
            signed = kept,
            broadcast = { now: AlgorandSignedCancel ->
                withContext(Dispatchers.IO) {
                    try {
                        attempts.recordingAlgorandBroadcast(now.send, AlgorandAssets.native, AttemptKind.CANCEL) {
                            AlgorandCancel.broadcast(sendConfirmed) { broadcastStored(now) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        mayHaveLeft = mayHaveLeft || outcomeUnknown(e)
                        if (AlgorandCancel.nodeRefused(e, mayHaveLeft)) attempts.dropStoredCancel(now.plan.sendId)
                        throw e
                    }
                }
            },
            describe = AlgorandCancel::storedFailure,
        )
        step = AlgorandCancelStep.Sending(kept.plan, machine, copy, kept.signedAtMs, stored = true)
        scope.launch { machine.submit() }
    }

    fun onSignatureText(scanning: AlgorandCancelStep.Scanning, text: String) {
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
        if (now is AlgorandCancelStep.Scanning) DebugBtcFixture.take()?.split(' ')?.forEach { onSignatureText(now, it) }
    }

    BackHandler {
        when (val now = step) {
            AlgorandCancelStep.Presigned, AlgorandCancelStep.Review -> onLeave()
            is AlgorandCancelStep.Show -> step = AlgorandCancelStep.Review
            is AlgorandCancelStep.Scanning -> step = AlgorandCancelStep.Show(now.cancel, now.requestId, now.parts)
            is AlgorandCancelStep.Sending -> if (now.machine.state.value !is SubmitState.Submitting) onLeave()
        }
    }

    when (val now = step) {
        AlgorandCancelStep.Presigned -> {
            val kept = checkNotNull(stored)
            val copy = checkNotNull(storedCopy)
            CancelReviewPage(
                copy = copy,
                onCancel = { sendStored(kept, copy) },
                onChangeFee = null,
                backLabel = backLabel,
                offline = offline,
                onBack = onLeave,
                onLock = onLock,
            )
        }
        AlgorandCancelStep.Review -> CancelReviewPage(
            copy = copyOf(cancel),
            onCancel = {
                val showing = cancel
                val requestId = newRequestId()
                runCatching { AlgorandSend.requestParts(showing, requestId) }
                    .onSuccess { parts ->
                        notice = null
                        step = AlgorandCancelStep.Show(showing, requestId, parts)
                    }
                    .onFailure { notice = REQUEST_FAILED }
            },
            // Algorand has no fee sheet: the cancel's fee is set when it is prepared (#2797).
            onChangeFee = null,
            backLabel = backLabel,
            offline = offline,
            onBack = onLeave,
            onLock = onLock,
            refusal = refusal,
        )
        is AlgorandCancelStep.Show -> SendShowPage(
            parts = now.parts,
            onNext = { startScan(now) },
            onCancel = { step = AlgorandCancelStep.Review },
            backLabel = backLabel,
            offline = offline,
            onBack = { step = AlgorandCancelStep.Review },
            onLock = onLock,
            heading = EvmCancelCopy.QR_HEADING,
            step = CANCEL_STEP_SIGN,
            steps = CANCEL_STEPS,
            shows = copyOf(now.cancel).lenslyShows,
            leaveLabel = GO_BACK,
        )
        is AlgorandCancelStep.Scanning -> SignatureScanScreen(
            reading = scanReading,
            notice = notice,
            onText = { text -> onSignatureText(now, text) },
            onBack = { step = AlgorandCancelStep.Show(now.cancel, now.requestId, now.parts) },
            onCancel = { step = AlgorandCancelStep.Show(now.cancel, now.requestId, now.parts) },
            backLabel = backLabel,
            onLock = onLock,
            body = CANCEL_SCAN_BODY,
            step = CANCEL_STEP_SIGN,
            steps = CANCEL_STEPS,
            leaveLabel = GO_BACK,
            onStartAgain = if (scanNotPart) ({ scanAgain() }) else null,
        )
        is AlgorandCancelStep.Sending -> {
            val state by now.machine.state.collectAsState()
            when (val sent = state) {
                // The cancel Lensly signed with the send keeps its review, every action off, while it is sent (#2806).
                SubmitState.Idle, SubmitState.Submitting -> if (now.stored) {
                    CancelReviewPage(copy = now.copy, onCancel = {}, onChangeFee = null, backLabel = backLabel, offline = null, onBack = {}, onLock = onLock, busy = true)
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
                is SubmitState.Failed -> if (sent.retryable || !AlgorandCancel.noLongerPending(sent.message)) {
                    // A failure with no Try Again on these bytes is the node's refusal of the stored cancel (#2806): Try Again opens a new cancel for Lensly
                    // to sign, at a fee that makes its bytes differ from the refused ones, or the page offers no Try Again when none can (Decision 2026-12-10).
                    val next = if (sent.retryable) {
                        null
                    } else {
                        AlgorandCancel.retryAfter(now.cancel, planAbove)?.let { runCatching { AlgorandCancel.unlike(it, refused, planAbove) }.getOrNull() }
                    }
                    SendFailedPage(
                        failed = sent,
                        amount = now.copy.cancelValue,
                        fromName = now.copy.ownName,
                        fromAddress = now.copy.ownAddress,
                        onTryAgain = when {
                            sent.retryable -> { { scope.launch { now.machine.submit() } } }
                            next != null -> {
                                {
                                    cancel = next
                                    refusal = null
                                    step = AlgorandCancelStep.Review
                                }
                            }
                            else -> null
                        },
                        onDone = onLeave,
                        backLabel = backLabel,
                        onLock = onLock,
                        notTaken = AlgorandCancelCopy.NOT_SENT,
                        notTakenHeading = AlgorandCancelCopy.NOT_SENT_HEADING,
                        startAgain = if (next != null) EvmCancelCopy.START_NEW else AlgorandCancel.OPEN_CANCEL_AGAIN,
                    )
                } else {
                    // A final failure ([AlgorandCancel.failure]) is a cancel past its last valid round, which is the send's, so the send has confirmed or
                    // can no longer confirm (#3157), or a refusal after an attempt of the send confirmed (#3193). The page offers no new try and no send again.
                    val confirmed = sent.message == AlgorandCancel.CONFIRMED
                    CancelNoLongerPendingPage(
                        body = if (confirmed) AlgorandCancel.CONFIRMED else AlgorandCancel.ROUND_PASSED,
                        whatHappened = if (confirmed) AlgorandCancel.NO_LONGER_SENDABLE else sent.message,
                        whatYouCanDo = AlgorandCancel.CHECK_ACTIVITY,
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
