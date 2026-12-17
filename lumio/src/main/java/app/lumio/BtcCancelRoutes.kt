package app.lumio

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
import app.lensly.app.BITCOIN_FAMILY
import app.lensly.app.VaultGate
import app.lensly.app.addressNotesOf
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.btc.BtcCancel
import app.lumio.btc.BtcPortfolio
import app.lumio.btc.BtcSend
import app.lumio.btc.BtcSendInput
import app.lumio.btc.BtcSendPlan
import app.lumio.btc.BtcSignedCancel
import app.lumio.btc.BtcSignedSend
import app.lumio.btc.btcText
import app.lumio.btc.indexerOf
import app.lumio.btc.networkId
import app.lumio.btc.settlement
import app.lumio.data.provider.FeeEstimates
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.refusedCancelsOf
import app.lumio.evm.SignatureScan
import app.lumio.evm.SignatureStep
import app.lumio.network.NetworkMode
import app.lumio.pair.PairedWallets
import app.lumio.pair.ownAccountsOf
import app.lumio.scan.rememberScanPump
import app.lumio.send.Landing
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import app.lumio.send.outcomeUnknown
import app.lumio.send.algorand.AlgorandCancel
import app.lumio.send.cancel.ReplacementFee
import app.lumio.send.sendAccountNameOf
import app.lumio.ui.scan.ReplyReading
import app.lumio.ui.send.BtcCancelCopy
import app.lumio.ui.send.CANCEL_SCAN_BODY
import app.lumio.ui.send.CANCEL_STEPS
import app.lumio.ui.send.CANCEL_STEP_SIGN
import app.lumio.ui.send.CancelNoLongerPendingPage
import app.lumio.ui.send.CancelReviewPage
import app.lumio.ui.send.CancelSentPage
import app.lumio.ui.send.EvmCancelCopy
import app.lumio.ui.send.FeeStop
import app.lumio.ui.send.GO_BACK
import app.lumio.ui.send.SendFailedPage
import app.lumio.ui.send.SendFeeRateSheet
import app.lumio.ui.send.SendReadingPage
import app.lumio.ui.send.SendShowPage
import app.lumio.ui.send.SignatureScanScreen
import app.lumio.ui.send.rememberSendOffline
import app.lumio.ui.send.stopRate
import app.lumio.wallets.WalletAccounts
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Transaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CANCEL_PREPARE_FAILED = "The send could not be prepared. Try again."
private const val CANCEL_REQUEST_FAILED = "The sign request could not be made. Try again."
private const val CANCEL_SIGNATURE_FAILED = "That code could not be used. Scan the signature again."
private const val CANCEL_NO_BROWSER = "No browser can open the explorer."

/** What the cancel route reads before its review opens: the cancel and what its review and fee sheet need, or why it could not be built. */
private sealed interface BtcCancelLoad {
    /**
     * [cancel] at the Fast stop raised to [leastRate], the replacement minimum; [planAt] plans it again at another rate. [store] is the open vault's
     * attempt store, and [confirmed] reads whether an attempt of the send has confirmed.
     */
    class Ready(
        val cancel: BtcSendPlan,
        val planAt: (Double) -> BtcSendPlan,
        val leastRate: Double,
        val suggestedRate: Double,
        val copyOf: (BtcSendPlan) -> BtcCancelCopy,
        val store: TxAttemptStore,
        val confirmed: suspend () -> Boolean,
        val stored: BtcSignedCancel?,
        val storedCopy: BtcCancelCopy?,
        val refused: List<ByteArray>,
    ) : BtcCancelLoad

    class Failed(val notice: String) : BtcCancelLoad
}

/**
 * The cancel of the pending Bitcoin send [sendId] from [account] of the wallet [walletId] (#2805 T4, flow A): the cancel review, Show This Cancel to
 * Lensly, the scan of Lensly's reply, which sends the cancel at once, and Your Cancel Is on Its Way. It reads the send's attempts from the open vault,
 * the account's coins and the network's fee estimate, and stores the broadcast as the send's next attempt, of kind CANCEL. Lumio holds no wallet key: it sends
 * only a signed answer that carries the cancel's own transaction, with every input signed. The fee starts at the Fast stop of the fee sheet, raised to the
 * replacement minimum over the send's attempts ([ReplacementFee.bitcoinCancelRate]).
 */
@Composable
internal fun BtcCancelRoute(
    navController: NavHostController,
    gate: VaultGate,
    walletId: String,
    account: AccountId,
    mode: NetworkMode,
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
    // The vault this cancel began under, so a lock and a decoy unlock during it cannot move its reads or its address reservation to the decoy's memo.
    val vault = remember(session) { (gate.sessionAttachment() as? LumioVault)?.takeIf { it.session === session } }
    // The load reads through readScheduler when a test gives one, else the app's scheduler.
    val scheduler = readScheduler ?: app.scheduler
    val load by produceState<BtcCancelLoad?>(initialValue = null, session, walletId, account, mode, sendId) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val open = checkNotNull(vault) { "No vault is open." }
                val wallets = PairedWallets.list(session)
                val wallet = wallets.firstOrNull { it.id == walletId } ?: error("No such wallet.")
                val index = WalletAccounts.indexOf(wallet, account) ?: error("No such account.")
                val selected = bitcoinAccountRef(session, walletId, index, mode)?.account ?: error("No such account.")
                val net = selected.network.networkId()
                val attempts = open.attempts.attempts(sendId)
                val confirmed: suspend () -> Boolean = { attempts.any { scheduler.settlement(net, it.txid, Priority.FOREGROUND) == Landing.LANDED } }
                val spendable = BtcSend.spendable(selected, scheduler, open.addressStatsOf(net), indexer = indexerOf(open.configs(), app.http))
                // No attempt's coins pending or unspent (#3457): the send confirmed, or a coin is spent. Only the first is said, and only when the network shows it.
                if (BtcCancel.coinsOf(spendable, attempts) == null) {
                    throw IllegalArgumentException(BtcCancel.notPendingWords(confirmed, CANCEL_PREPARE_FAILED))
                }
                val estimates = runCatching { scheduler.run(FeeEstimates(net), Priority.FOREGROUND) }.getOrNull()
                val suggested = BtcSend.feeSuggestion(estimates).satPerVb
                val planAt = { rate: Double -> BtcCancel.plan(selected, spendable, attempts, rate) }
                // The cancel's size does not change with its rate, so one plan gives the least rate and the size the Fast stop is raised for.
                val probe = planAt(BtcSendInput.feeRate("1"))
                val least = BtcCancel.leastRate(probe, attempts)
                val start = ReplacementFee.bitcoinCancelRate(stopRate(suggested, FeeStop.Fast), attempts, probe.vsize) ?: error("No rate replaces the send.")
                val own = sendAccountNameOf(wallet, wallet.bitcoinNames, index, wallet.bitcoinPlaceAt(index))
                // The cancels the node refused, which the review never shows again byte for byte (BtcCancelFlow, #3294).
                val refused = refusedCancelsOf(attempts)
                val cancel = planAt(start)
                val recipient = BtcCancel.sendOf(cancel, attempts)?.recipient.orEmpty()
                val notes = addressNotesOf(recipient, BITCOIN_FAMILY, ownAccountsOf(wallets), wallet.addressBook)
                val network = btcNetworkName(selected.network)
                val copyOf = { plan: BtcSendPlan -> BtcCancel.copyOf(plan, attempts, own, notes, network) }
                copyOf(cancel)
                // The cancel Lensly signed with the send (#2806), when Lumio uses it; its fee is low now when the Normal stop is above its rate.
                val stored = BtcCancel.stored(selected, spendable, attempts)
                val storedCopy = stored?.let {
                    runCatching { BtcCancel.copyOf(it.plan, attempts, own, notes, network, it.signedAtMs, stopRate(suggested, FeeStop.Normal)) }.getOrNull()
                }
                val kept = stored.takeIf { storedCopy != null }
                BtcCancelLoad.Ready(cancel, planAt, least, suggested, copyOf, open.attempts, confirmed, kept, storedCopy, refused)
            }.getOrElse { error -> BtcCancelLoad.Failed(BtcCancel.notice(error, CANCEL_PREPARE_FAILED)) }
        }
    }
    fun openExplorer(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, CANCEL_NO_BROWSER, Toast.LENGTH_SHORT).show()
        }
    }
    when (val now = load) {
        null, is BtcCancelLoad.Failed -> {
            BackHandler { navController.popBackStack() }
            SendReadingPage(
                title = EvmCancelCopy.TITLE,
                notice = (now as? BtcCancelLoad.Failed)?.notice,
                backLabel = backLabel,
                onBack = { navController.popBackStack() },
                onLock = onLock,
            )
        }
        is BtcCancelLoad.Ready -> BtcCancelFlow(
            start = now.cancel,
            planAt = now.planAt,
            leastRate = now.leastRate,
            suggestedRate = now.suggestedRate,
            copyOf = now.copyOf,
            broadcast = { signed ->
                val plan = signed.value.plan
                BtcCancel.send(plan.recipient, vault.addressStatsOf(plan.network.networkId())) { BtcSend.broadcast(app.scheduler, signed) }
            },
            attempts = now.store,
            sendConfirmed = now.confirmed,
            stored = now.stored,
            storedCopy = now.storedCopy,
            refused = now.refused,
            broadcastStored = { kept ->
                val plan = kept.plan
                BtcCancel.send(plan.recipient, vault.addressStatsOf(plan.network.networkId())) { BtcSend.broadcastTx(app.scheduler, plan.network, kept.tx) }
            },
            onExplorer = { txid -> openExplorer(BtcPortfolio.explorerTxUrl(now.cancel.network, txid)) },
            onLeave = { navController.popBackStack() },
            backLabel = backLabel,
            offline = offline,
            onLock = onLock,
            onPendingSend = {
                // Pending Send in place of the cancel: the one under it, when the cancel was opened from there, takes the new attempt on its next read.
                navController.navigate(LumioRoute.btcPendingSend(walletId, account, sendId)) {
                    popUpTo(LumioRoute.BTC_CANCEL) { inclusive = true }
                    launchSingleTop = true
                }
            },
        )
    }
}

/** Where the cancel stands: its review, its code for Lensly, the scan of Lensly's reply, and its broadcast, which starts the moment the reply is read. */
private sealed interface BtcCancelStep {
    data object Review : BtcCancelStep

    class Show(val cancel: BtcSendPlan, val parts: List<String>) : BtcCancelStep

    class Scanning(val cancel: BtcSendPlan, val parts: List<String>) : BtcCancelStep

    /** [machine] sends a cancel that Lensly signed at [signedAtMs]; [stored] is true for the cancel Lensly signed with the send (#2806). */
    class Sending(val machine: SubmitMachine<*, String>, val copy: BtcCancelCopy, val signedAtMs: Long, val stored: Boolean = false) : BtcCancelStep

    /** The review of the cancel Lensly signed with the send (#2806), which Lumio sends the moment the owner taps. */
    data object Presigned : BtcCancelStep
}

/**
 * The pages of a Bitcoin cancel, from its review to its sent page. [start] is the cancel as prepared, and the fee sheet plans it again through [planAt],
 * at no rate below [leastRate], the replacement minimum (Decision 2026-12-10, #2805 OPEN-2); its stops come from [suggestedRate]. [copyOf] gives the
 * words of a cancel. When the whole reply is read and it is the signed cancel ([BtcSend.signed]), [broadcast] runs at once, once: there is no Last Chance
 * and nothing to tap. Once the network takes it, it is stored in [attempts] as the send's next attempt, of kind CANCEL. When the network refuses it,
 * [sendConfirmed] reads whether an attempt of the send confirmed meanwhile ([BtcCancel.broadcast]); then the page says the send is no longer pending and
 * offers no Try Again. [onLeave] leaves the flow.
 *
 * [stored], the cancel Lensly signed with the send (#2806), opens first with its words [storedCopy]: Cancel This Send sends it at once through
 * [broadcastStored], with no Lensly trip. When its fee is low now, the review offers a new cancel signed on Lensly first, and Send the Signed Cancel Now
 * sends the stored one. The node's own refusal of the stored bytes drops them from the send's attempt, and Try Again opens a new cancel signed on Lensly.
 *
 * No cancel the review opens with, the fee sheet plans, or Try Again opens, is the transaction of [refused], the signed bytes of every cancel of the send
 * the node refused, or of the stored cancel once the node refused it in this flow: such a cancel pays more, 1 sat per step ([BtcCancel.unlike], #3294).
 * When that would leave its output below the dust limit, the review shows the dust words and keeps Cancel This Send off (Decision 2026-12-10). The
 * node's refusal of a cancel signed on Lensly here keeps its bytes with the send ([btcCancelMachine]).
 */
@Composable
internal fun BtcCancelFlow(
    start: BtcSendPlan,
    planAt: (Double) -> BtcSendPlan,
    leastRate: Double,
    suggestedRate: Double,
    copyOf: (BtcSendPlan) -> BtcCancelCopy,
    broadcast: suspend (PairedSignature<BtcSignedSend>) -> String,
    attempts: TxAttemptStore,
    sendConfirmed: suspend () -> Boolean,
    onExplorer: (String) -> Unit,
    onLeave: () -> Unit,
    backLabel: String,
    offline: String?,
    onLock: () -> Unit,
    stored: BtcSignedCancel? = null,
    storedCopy: BtcCancelCopy? = null,
    broadcastStored: suspend (BtcSignedCancel) -> String = { error("No cancel was stored with this send.") },
    refused: List<ByteArray> = emptyList(),
    onPendingSend: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val opening = remember { runCatching { BtcCancel.unlike(start, refused) } }
    var cancel by remember { mutableStateOf(opening.getOrDefault(start)) }
    // The signed bytes the node refused, which no cancel planned here may be: those of earlier refusals, then the stored cancel's once refused.
    var refusedBytes by remember { mutableStateOf(refused) }
    // Why the cancel cannot be planned, such as an output below the dust limit, at the rate the fee sheet applied or once it pays more than a refused
    // cancel; the review keeps the last cancel that could, or the one it opened with, and Cancel This Send stays off.
    var refusal by remember { mutableStateOf(opening.exceptionOrNull()?.let { BtcCancel.notice(it, CANCEL_PREPARE_FAILED) }) }
    var step by remember { mutableStateOf<BtcCancelStep>(if (stored != null && storedCopy != null) BtcCancelStep.Presigned else BtcCancelStep.Review) }
    var sheetOpen by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var scan by remember { mutableStateOf(SignatureScan()) }
    val scanPump = rememberScanPump()
    var scanReading by remember { mutableStateOf<ReplyReading?>(null) }
    // True while the scan read a code that is not part of the reply being read: the scan page says so, with Start Scan Again (#3695).
    var scanNotPart by remember { mutableStateOf(false) }
    var scanBusy by remember { mutableStateOf(false) }

    fun startScan(now: BtcCancelStep.Show) {
        scan = SignatureScan()
        scanReading = null
        scanNotPart = false
        notice = null
        step = BtcCancelStep.Scanning(now.cancel, now.parts)
    }

    /** Start Scan Again: a new scan of the same reply, on the same page and step (#3695). */
    fun scanAgain() {
        scan = SignatureScan()
        scanReading = null
        notice = null
        scanNotPart = false
    }

    /** Checks Lensly's reply against the cancel and, when it is the signed cancel, sends it at once. */
    fun applySignature(scanning: BtcCancelStep.Scanning, ur: UR) {
        scanBusy = true
        val owner = scan
        scope.launch {
            val checked = withContext(Dispatchers.Default) { runCatching { BtcSend.signed(scanning.cancel, ur) } }
            scanBusy = false
            // Back, Cancel or Start Scan Again while the reply was checked left this scan: its result is dropped (#3763).
            if (scan !== owner || step !== scanning) return@launch
            checked.fold(
                onFailure = { error ->
                    scan = SignatureScan()
                    scanReading = null
                    notice = if (error is IllegalArgumentException) error.message ?: CANCEL_SIGNATURE_FAILED else CANCEL_SIGNATURE_FAILED
                },
                onSuccess = { paired ->
                    val machine = btcCancelMachine(paired, scanning.cancel, Transaction.write(paired.value.tx), broadcast, sendConfirmed, attempts)
                    step = BtcCancelStep.Sending(machine, copyOf(scanning.cancel), machine.signedAtMs)
                    machine.submit()
                },
            )
        }
    }

    /** Sends the cancel Lensly signed with the send, as it is ([btcStoredCancelMachine]). */
    fun sendStored(kept: BtcSignedCancel, copy: BtcCancelCopy) {
        val machine = btcStoredCancelMachine(kept, broadcastStored, sendConfirmed, attempts)
        step = BtcCancelStep.Sending(machine, copy, kept.signedAtMs, stored = true)
        scope.launch { machine.submit() }
    }

    fun onSignatureText(scanning: BtcCancelStep.Scanning, text: String) {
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
                    notice = CANCEL_SIGNATURE_FAILED
                }
                SignatureStep.NotPart, SignatureStep.Ignored -> Unit
            }
        }
    }

    // A debug build can read a fixture in place of the camera, as the send does. Release builds have no fixture.
    LaunchedEffect(step) {
        val now = step
        if (now is BtcCancelStep.Scanning) DebugBtcFixture.take()?.split(' ')?.forEach { onSignatureText(now, it) }
    }

    BackHandler {
        when (val now = step) {
            BtcCancelStep.Presigned, BtcCancelStep.Review -> onLeave()
            is BtcCancelStep.Show -> step = BtcCancelStep.Review
            is BtcCancelStep.Scanning -> step = BtcCancelStep.Show(now.cancel, now.parts)
            is BtcCancelStep.Sending -> if (now.machine.state.value !is SubmitState.Submitting) onLeave()
        }
    }

    when (val now = step) {
        BtcCancelStep.Presigned -> {
            val kept = checkNotNull(stored)
            val copy = checkNotNull(storedCopy)
            CancelReviewPage(
                copy = copy,
                onCancel = { if (copy.low) step = BtcCancelStep.Review else sendStored(kept, copy) },
                onChangeFee = {},
                backLabel = backLabel,
                offline = offline,
                onBack = onLeave,
                onLock = onLock,
                onSendSigned = { sendStored(kept, copy) },
            )
        }
        BtcCancelStep.Review -> {
            CancelReviewPage(
                copy = copyOf(cancel),
                onCancel = {
                    val showing = cancel
                    runCatching { showing.parts() }
                        .onSuccess { parts ->
                            notice = null
                            step = BtcCancelStep.Show(showing, parts)
                        }
                        .onFailure { notice = CANCEL_REQUEST_FAILED }
                },
                onChangeFee = { sheetOpen = true },
                backLabel = backLabel,
                offline = offline,
                onBack = onLeave,
                onLock = onLock,
                overlayOpen = sheetOpen,
                refusal = refusal,
            )
            SendFeeRateSheet(
                visible = sheetOpen,
                suggestedRate = suggestedRate,
                rate = cancel.feeRateSatPerVb,
                networkFee = btcText(cancel.feeSats),
                timing = BTC_TIMING,
                onApply = { text ->
                    // The rate's own refusal is the sheet's words (BtcSendInput.feeRate); a refusal of the plan at that rate goes through BtcCancel.notice.
                    val typed = runCatching { BtcSendInput.feeRate(text, leastRate) }
                    typed.onFailure { error -> refusal = error.message ?: CANCEL_PREPARE_FAILED }
                    typed.onSuccess { rate ->
                        runCatching { BtcCancel.unlike(planAt(rate), refusedBytes) }
                            .onSuccess {
                                cancel = it
                                refusal = null
                            }
                            .onFailure { error -> refusal = BtcCancel.notice(error, CANCEL_PREPARE_FAILED) }
                    }
                },
                onClose = { sheetOpen = false },
                minimum = leastRate,
            )
        }
        is BtcCancelStep.Show -> SendShowPage(
            parts = now.parts,
            onNext = { startScan(now) },
            onCancel = { step = BtcCancelStep.Review },
            backLabel = backLabel,
            offline = offline,
            onBack = { step = BtcCancelStep.Review },
            onLock = onLock,
            heading = EvmCancelCopy.QR_HEADING,
            step = CANCEL_STEP_SIGN,
            steps = CANCEL_STEPS,
            shows = copyOf(now.cancel).lenslyShows,
            leaveLabel = GO_BACK,
        )
        is BtcCancelStep.Scanning -> SignatureScanScreen(
            reading = scanReading,
            notice = notice,
            onText = { text -> onSignatureText(now, text) },
            onBack = { step = BtcCancelStep.Show(now.cancel, now.parts) },
            onCancel = { step = BtcCancelStep.Show(now.cancel, now.parts) },
            backLabel = backLabel,
            onLock = onLock,
            body = CANCEL_SCAN_BODY,
            step = CANCEL_STEP_SIGN,
            steps = CANCEL_STEPS,
            leaveLabel = GO_BACK,
            onStartAgain = if (scanNotPart) ({ scanAgain() }) else null,
        )
        is BtcCancelStep.Sending -> BtcCancelSending(
            machine = now.machine,
            copy = now.copy,
            scanReading = scanReading,
            // A failure with no Try Again on these bytes is the node's refusal of the stored cancel: a new cancel is signed on Lensly.
            onTryAgain = {
                if (now.machine.state.value.let { it is SubmitState.Failed && !it.retryable }) {
                    // The node refused the stored cancel: the new cancel is never its transaction (#3294).
                    if (now.stored) stored?.let { refusedBytes = refusedBytes + Transaction.write(it.tx) }
                    runCatching { BtcCancel.unlike(cancel, refusedBytes) }
                        .onSuccess { cancel = it }
                        .onFailure { error -> refusal = BtcCancel.notice(error, CANCEL_PREPARE_FAILED) }
                    step = BtcCancelStep.Review
                } else {
                    scope.launch { now.machine.submit() }
                }
            },
            onExplorer = onExplorer,
            onLeave = onLeave,
            backLabel = backLabel,
            onLock = onLock,
            signedAtMs = now.signedAtMs,
            stored = now.stored,
            onPendingSend = onPendingSend,
        )
    }
}

/**
 * The submission of the signed cancel [signed] of [cancel], whose signed bytes are [raw]: one broadcast through [broadcast], at once, which, when the
 * server refuses it, reads whether an attempt of the send confirmed meanwhile ([BtcCancel.broadcast]). Once the network takes it, it is stored in
 * [attempts] as the send's next attempt, of kind CANCEL, with [raw]; so is a cancel whose broadcast had an unknown outcome, which the network may hold
 * (#3422). The node's own refusal ([BtcCancel.refusedByNode]) keeps [raw] with the send, so no cancel
 * planned again is those bytes (#3294). A failure reads as [BtcCancel.failure] says.
 */
internal fun <S> btcCancelMachine(
    signed: S,
    cancel: BtcSendPlan,
    raw: ByteArray,
    broadcast: suspend (S) -> String,
    sendConfirmed: suspend () -> Boolean,
    attempts: TxAttemptStore,
): SubmitMachine<S, String> {
    var mayHaveLeft = false
    return SubmitMachine(
        signed = signed,
        broadcast = { now ->
            withContext(Dispatchers.IO) {
                try {
                    attempts.recordingBtcBroadcast(cancel, Transaction.read(raw), AttemptKind.CANCEL) { BtcCancel.broadcast(sendConfirmed) { broadcast(now) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    mayHaveLeft = mayHaveLeft || outcomeUnknown(e)
                    if (BtcCancel.refusedByNode(e, mayHaveLeft)) attempts.keepRefusedCancel(cancel.sendId, raw)
                    throw e
                }
            }
        },
        describe = BtcCancel::failure,
    )
}

/**
 * The submission of [stored], the cancel Lensly signed with the send (#2806), as it is, at once: as [btcCancelMachine], and a refusal that is final for
 * these bytes ([BtcCancel.storedFailure]: the node's own refusal, with no unknown outcome before it) drops them from the send's attempt in [attempts], so
 * Cancel never offers them again.
 */
internal fun btcStoredCancelMachine(
    stored: BtcSignedCancel,
    broadcast: suspend (BtcSignedCancel) -> String,
    sendConfirmed: suspend () -> Boolean,
    attempts: TxAttemptStore,
): SubmitMachine<BtcSignedCancel, String> {
    var mayHaveLeft = false
    return SubmitMachine(
        signed = stored,
        broadcast = { now ->
            withContext(Dispatchers.IO) {
                try {
                    attempts.recordingBtcBroadcast(now.plan, now.tx, AttemptKind.CANCEL) { BtcCancel.broadcast(sendConfirmed) { broadcast(now) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    mayHaveLeft = mayHaveLeft || outcomeUnknown(e)
                    if (!BtcCancel.storedFailure(e, mayHaveLeft).retryable) attempts.dropStoredCancel(now.plan.sendId)
                    throw e
                }
            }
        },
        describe = BtcCancel::storedFailure,
    )
}

/**
 * The pages of a cancel being sent by [machine]: the scan page while it is sent, Your Cancel Is on Its Way once the network took it, and the failure
 * page. A refusal after an attempt of the send confirmed says the send is no longer pending and offers no Try Again; any other failure keeps Try Again
 * ([onTryAgain]), which sends the same signed cancel again, and never says that the send is unchanged.
 */
@Composable
internal fun BtcCancelSending(
    machine: SubmitMachine<*, String>,
    copy: BtcCancelCopy,
    scanReading: ReplyReading?,
    onTryAgain: () -> Unit,
    onExplorer: (String) -> Unit,
    onLeave: () -> Unit,
    backLabel: String,
    onLock: () -> Unit,
    signedAtMs: Long = machine.signedAtMs,
    stored: Boolean = false,
    onPendingSend: (() -> Unit)? = null,
) {
    val state by machine.state.collectAsState()
    when (val sent = state) {
        // The cancel Lensly signed with the send keeps its review, every action off, while it is sent (#2806).
        SubmitState.Idle, SubmitState.Submitting -> if (stored) {
            CancelReviewPage(copy = copy, onCancel = {}, onChangeFee = {}, backLabel = backLabel, offline = null, onBack = {}, onLock = onLock, busy = true)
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
            copy = copy,
            signedAtMs = signedAtMs,
            sentAtMs = sent.sentAtMs,
            explorerLabel = "View on Explorer",
            onExplorer = { onExplorer(sent.id) },
            onDone = onLeave,
            backLabel = backLabel,
            onLock = onLock,
            onPendingSend = onPendingSend,
        )
        is SubmitState.Failed -> if (sent.retryable || sent.message != BtcCancel.CONFIRMED) {
            // The cancel pays its coins back to the account, so only its fee can have left it: that is the amount the page names. A failure with no Try
            // Again on these bytes is the node's refusal of the stored cancel (#2806): Try Again opens a new cancel for Lensly to sign.
            SendFailedPage(
                failed = sent,
                amount = copy.cancelFee,
                fromName = copy.ownName,
                onTryAgain = onTryAgain,
                onDone = onLeave,
                backLabel = backLabel,
                onLock = onLock,
                notTakenHeading = EvmCancelCopy.NOT_SENT_HEADING,
                notTaken = EvmCancelCopy.NOT_SENT,
                startAgain = EvmCancelCopy.START_NEW,
            )
        } else {
            // A final failure is a refusal after an attempt of the send confirmed ([BtcCancel.SendConfirmed]): nothing is left to cancel.
            CancelNoLongerPendingPage(
                body = BtcCancel.CONFIRMED,
                whatHappened = AlgorandCancel.NO_LONGER_SENDABLE,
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
