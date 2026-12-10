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
import app.lensly.DebugBtcFixture
import app.lensly.app.ALGORAND_FAMILY
import app.lensly.app.VaultGate
import app.lensly.app.addressNotesOf
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.backLabel
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.TxAttemptStore
import app.lumio.evm.SignatureScan
import app.lumio.evm.SignatureStep
import app.lumio.network.NetworkMode
import app.lumio.notesName
import app.lumio.pair.PairedWallets
import app.lumio.pair.ownAccountsOf
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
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
import java.security.SecureRandom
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
    /** [store] is the open vault's attempt store, where the broadcast is stored; [confirmed] reads whether an attempt of the send has confirmed. */
    class Ready(val cancel: AlgorandPaymentPlan, val copy: AlgorandCancelCopy, val store: TxAttemptStore, val confirmed: suspend () -> Boolean) : AlgorandCancelLoad

    class Failed(val notice: String) : AlgorandCancelLoad
}

/**
 * The cancel of the pending Algorand send [sendId] from [account] of the wallet [walletId] (#2797, flow A): the cancel review, Show This Cancel to
 * Lensly, the scan of Lensly's reply, which sends the cancel at once, and Your Cancel Is on Its Way. It reads the send's attempts from the open vault and
 * the network's funds and landing, and stores the broadcast as the send's next attempt, of kind CANCEL. Lumio holds no key: it sends only a signature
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
                val cancel = AlgorandCancel.prepare(scheduler, slotAccount, attempts)
                val recipient = attempts.firstOrNull { it.kind == AttemptKind.SEND }?.recipient.orEmpty()
                val notes = addressNotesOf(recipient, ALGORAND_FAMILY, ownAccountsOf(wallets), wallet.addressBook)
                val recipientName = notes?.let(::notesName)?.takeIf { it.isNotEmpty() }
                val copy = AlgorandCancel.copyOf(cancel, attempts, sendAccountNameOf(wallet, wallet.algorandNames, index), recipientName, networkLabel)
                val reads = AlgorandCancel.landingReads(scheduler, network, attempts)
                AlgorandCancelLoad.Ready(cancel, copy, vault.attempts) { AlgorandCancel.anyConfirmed(attempts, reads) }
            }.getOrElse { error -> AlgorandCancelLoad.Failed(AlgorandSend.ownerWords(error, PREPARE_FAILED)) }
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
            cancel = now.cancel,
            copy = now.copy,
            broadcast = { signed -> algorandBroadcast(scheduler, signed) },
            attempts = now.store,
            sendConfirmed = now.confirmed,
            onExplorer = { txid -> openExplorer(AlgorandSend.explorerUrl(now.cancel.network, txid)) },
            onLeave = { navController.popBackStack() },
            backLabel = backLabel,
            offline = offline,
            onLock = onLock,
            newRequestId = newRequestId,
        )
    }
}

private fun newCancelRequestId(): ByteArray = ByteArray(REQUEST_ID_BYTES).also { SecureRandom().nextBytes(it) }

/** Where the cancel stands: its review, its code for Lensly, the scan of Lensly's reply, and its broadcast, which starts the moment the reply is read. */
private sealed interface AlgorandCancelStep {
    data object Review : AlgorandCancelStep

    class Show(val requestId: ByteArray, val parts: List<String>) : AlgorandCancelStep

    class Scanning(val requestId: ByteArray, val parts: List<String>) : AlgorandCancelStep

    class Sending(val machine: SubmitMachine<PairedSignature<AlgorandSignedSend>, String>) : AlgorandCancelStep
}

/**
 * The pages of an Algorand cancel, from its review to its sent page. [cancel] is the cancel as prepared, and nothing on the pages changes it. [copy] is
 * its words, and [newRequestId] makes the request's ID. When the whole reply is read and it is a signature of the cancel from the account that sends,
 * [broadcast] runs at once, once: there is no Last Chance and nothing to tap. Once the network takes it, it is stored in [attempts] as the send's next
 * attempt, of kind CANCEL. When the network refuses it, [sendConfirmed] reads whether an attempt of the send confirmed meanwhile ([AlgorandCancel.broadcast]).
 * A failure reads as [AlgorandCancel.failure] says. [onLeave] leaves the flow.
 */
@Composable
internal fun AlgorandCancelFlow(
    cancel: AlgorandPaymentPlan,
    copy: AlgorandCancelCopy,
    broadcast: suspend (PairedSignature<AlgorandSignedSend>) -> String,
    attempts: TxAttemptStore,
    sendConfirmed: suspend () -> Boolean,
    onExplorer: (String) -> Unit,
    onLeave: () -> Unit,
    backLabel: String,
    offline: String?,
    onLock: () -> Unit,
    newRequestId: () -> ByteArray = ::newCancelRequestId,
) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<AlgorandCancelStep>(AlgorandCancelStep.Review) }
    var notice by remember { mutableStateOf<String?>(null) }
    var scan by remember { mutableStateOf(SignatureScan()) }
    var scanReading by remember { mutableStateOf<ReplyReading?>(null) }
    var scanBusy by remember { mutableStateOf(false) }

    fun startScan(requestId: ByteArray, parts: List<String>) {
        scan = SignatureScan()
        scanReading = null
        notice = null
        step = AlgorandCancelStep.Scanning(requestId, parts)
    }

    /** Checks Lensly's reply against the cancel and, when it is the cancel's signature, sends it at once. */
    fun applySignature(scanning: AlgorandCancelStep.Scanning, ur: UR) {
        scanBusy = true
        scope.launch {
            val checked = withContext(Dispatchers.Default) { runCatching { AlgorandSend.signed(cancel, scanning.requestId, ur) } }
            scanBusy = false
            checked.fold(
                onFailure = { error ->
                    scan = SignatureScan()
                    scanReading = null
                    notice = AlgorandSend.ownerWords(error, SIGNATURE_FAILED)
                },
                onSuccess = { paired ->
                    val machine = SubmitMachine(
                        signed = paired,
                        broadcast = { signed ->
                            withContext(Dispatchers.IO) {
                                AlgorandCancel.broadcast(sendConfirmed) { broadcast(signed) }
                                    .also { txid -> attempts.recordAlgorandBroadcast(cancel, AlgorandAssets.native, txid, AttemptKind.CANCEL) }
                            }
                        },
                        describe = AlgorandCancel::failure,
                    )
                    step = AlgorandCancelStep.Sending(machine)
                    machine.submit()
                },
            )
        }
    }

    fun onSignatureText(scanning: AlgorandCancelStep.Scanning, text: String) {
        if (scanBusy) return
        when (val result = scan.onText(text)) {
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
            SignatureStep.Ignored -> Unit
        }
    }

    // A debug build can read a fixture in place of the camera, as the send does. Release builds have no fixture.
    LaunchedEffect(step) {
        val now = step
        if (now is AlgorandCancelStep.Scanning) DebugBtcFixture.take()?.split(' ')?.forEach { onSignatureText(now, it) }
    }

    BackHandler {
        when (val now = step) {
            AlgorandCancelStep.Review -> onLeave()
            is AlgorandCancelStep.Show -> step = AlgorandCancelStep.Review
            is AlgorandCancelStep.Scanning -> step = AlgorandCancelStep.Show(now.requestId, now.parts)
            is AlgorandCancelStep.Sending -> if (now.machine.state.value !is SubmitState.Submitting) onLeave()
        }
    }

    when (val now = step) {
        AlgorandCancelStep.Review -> CancelReviewPage(
            copy = copy,
            onCancel = {
                val requestId = newRequestId()
                runCatching { AlgorandSend.requestParts(cancel, requestId) }
                    .onSuccess { parts ->
                        notice = null
                        step = AlgorandCancelStep.Show(requestId, parts)
                    }
                    .onFailure { notice = REQUEST_FAILED }
            },
            // Algorand has no fee sheet: the cancel's fee is set when it is prepared (#2797).
            onChangeFee = null,
            backLabel = backLabel,
            offline = offline,
            onBack = onLeave,
            onLock = onLock,
        )
        is AlgorandCancelStep.Show -> SendShowPage(
            parts = now.parts,
            onNext = { startScan(now.requestId, now.parts) },
            onCancel = { step = AlgorandCancelStep.Review },
            backLabel = backLabel,
            offline = offline,
            onBack = { step = AlgorandCancelStep.Review },
            onLock = onLock,
            heading = EvmCancelCopy.QR_HEADING,
            step = CANCEL_STEP_SIGN,
            steps = CANCEL_STEPS,
            shows = copy.lenslyShows,
            leaveLabel = GO_BACK,
        )
        is AlgorandCancelStep.Scanning -> SignatureScanScreen(
            reading = scanReading,
            notice = notice,
            onText = { text -> onSignatureText(now, text) },
            onBack = { step = AlgorandCancelStep.Show(now.requestId, now.parts) },
            onCancel = { step = AlgorandCancelStep.Show(now.requestId, now.parts) },
            backLabel = backLabel,
            onLock = onLock,
            body = CANCEL_SCAN_BODY,
            step = CANCEL_STEP_SIGN,
            steps = CANCEL_STEPS,
            leaveLabel = GO_BACK,
        )
        is AlgorandCancelStep.Sending -> {
            val state by now.machine.state.collectAsState()
            when (val sent = state) {
                SubmitState.Idle, SubmitState.Submitting -> SignatureScanScreen(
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
                is SubmitState.Sent -> CancelSentPage(
                    copy = copy,
                    signedAtMs = now.machine.signedAtMs,
                    sentAtMs = sent.sentAtMs,
                    explorerLabel = "View on Explorer",
                    onExplorer = { onExplorer(sent.id) },
                    onDone = onLeave,
                    backLabel = backLabel,
                    onLock = onLock,
                )
                is SubmitState.Failed -> if (sent.retryable) {
                    SendFailedPage(
                        failed = sent,
                        amount = copy.cancelValue,
                        fromName = copy.ownName,
                        onTryAgain = { scope.launch { now.machine.submit() } },
                        onDone = onLeave,
                        backLabel = backLabel,
                        onLock = onLock,
                        notTaken = AlgorandCancelCopy.NOT_SENT,
                        notTakenHeading = AlgorandCancelCopy.NOT_SENT_HEADING,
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
                        fromName = copy.ownName,
                        onDone = onLeave,
                        backLabel = backLabel,
                        onLock = onLock,
                    )
                }
            }
        }
    }
}
