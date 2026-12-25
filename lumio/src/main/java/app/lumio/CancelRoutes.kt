package app.lumio

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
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
import androidx.navigation.NavHostController
import app.airvault.core.islands.PairedSignature
import app.airvault.core.model.AccountId
import app.lensly.DebugBtcFixture
import app.lensly.app.AddressNotes
import app.lensly.app.EVM_FAMILY
import app.lensly.app.VaultGate
import app.lensly.app.addressKeyOf
import app.lensly.app.addressNotesOf
import app.lensly.app.export.partsOf
import app.lensly.app.placeMark
import app.lensly.core.ur.EthSignRequestEncoder
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAttemptStore
import app.lumio.evm.EvmAdvanced
import app.lumio.evm.EvmCancel
import app.lumio.evm.EvmFormat
import app.lumio.evm.EvmOwnPending
import app.lumio.evm.EvmReads
import app.lumio.evm.EvmSend
import app.lumio.evm.EvmSignedSend
import app.lumio.evm.PreparedSend
import app.lumio.evm.RpcFailure
import app.lumio.evm.SignatureScan
import app.lumio.evm.SignatureStep
import app.lumio.evm.NonceUsed
import app.lumio.evm.StoredCancel
import app.lumio.data.sched.Priority
import app.lumio.data.provider.NotSent
import app.lumio.data.provider.ProviderError
import app.lumio.scan.rememberScanPump
import app.lumio.ui.send.clockOf
import app.lumio.network.NetworkMode
import app.lumio.send.SubmitFailure
import app.lumio.send.cancel.EvmFee
import app.lumio.send.cancel.newestSendOf
import app.lumio.send.cancel.othersStopped
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import app.lumio.send.causes
import app.lumio.send.notSentWords
import app.lumio.send.outcomeUnknown
import app.lumio.ui.scan.ReplyReading
import app.lumio.ui.send.CANCEL_SCAN_BODY
import app.lumio.ui.send.CANCEL_STEPS
import app.lumio.ui.send.CANCEL_STEP_SIGN
import app.lumio.ui.send.CancelNonceUsedPage
import app.lumio.ui.send.CancelReviewPage
import app.lumio.ui.send.CancelSentPage
import app.lumio.ui.send.EvmCancelCopy
import app.lumio.ui.send.GO_BACK
import app.lumio.ui.send.SendFailedPage
import app.lumio.ui.send.SendFeeSheet
import app.lumio.ui.send.SendReadingPage
import app.lumio.ui.send.SendShowPage
import app.lumio.ui.send.SignatureScanScreen
import app.lumio.ui.send.rememberSendOffline
import app.lensly.core.registry.Amounts
import java.math.BigInteger
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PREPARE_FAILED = "The send could not be prepared. Try again."
private const val REQUEST_FAILED = "The sign request could not be made. Try again."
private const val SIGNATURE_FAILED = "That code could not be used. Scan the signature again."
private const val BROADCAST_FAILED = "The transaction could not be sent. Check the balance, then try again."

/**
 * The words of a failed send of the cancel Lensly signed with the send (#2806): those of [cancelFailure]. Only the node's own refusal of these bytes is
 * final: a JSON-RPC error answered to their broadcast ([ProviderError.JsonRpcError]), with no unknown outcome before it, such as a gas limit below what
 * it charges (#3162). The node refuses the same bytes again, so Try Again opens a new cancel signed on Lensly. Every other failure says nothing final
 * about the bytes and keeps Try Again on them: an endpoint that could not be reached, a provider that refused the request (a rejected key, a chain it
 * does not serve), a balance that can still change, and a failed read before the broadcast, which is marked [NotSent] ([EvmCancel.sendStored]).
 */
internal fun storedCancelFailure(error: Throwable, unknown: Boolean): SubmitFailure =
    SubmitFailure(cancelFailure(error, unknown).message, retryable = !evmNodeRefused(error, unknown))

/** True when [error] is the node's own refusal of the broadcast bytes: a JSON-RPC error answered to their broadcast, with no [unknown] outcome before it. */
internal fun evmNodeRefused(error: Throwable, unknown: Boolean): Boolean =
    !unknown && causes(error).takeWhile { it !is NotSent }.any { it is ProviderError.JsonRpcError }

/**
 * Sends the cancel [raw] of [cancel]'s send with [broadcast], and stores it as a CANCEL attempt of the send, with its bytes, once the network took it or
 * may hold it after an unknown outcome, as an EVM send is stored ([EvmOwnPending.recordingBroadcast], #3409): a later cancel or replacement then pays
 * more than it. A refusal stores nothing.
 */
internal suspend fun TxAttemptStore.recordingCancel(cancel: PreparedSend, raw: ByteArray, broadcast: suspend () -> String): String {
    val txid = EvmSend.txidOf(raw)
    return EvmOwnPending.recordingBroadcast(
        record = { withContext(Dispatchers.IO) { recordEvmBroadcast(cancel, txid, AttemptKind.CANCEL, raw = raw) } },
        broadcast = broadcast,
    )
}

/** Drops the refused cancel Lensly signed with the send [sendId] from its attempt (#3174). A failure to write is not raised: the refusal still shows. */
internal suspend fun TxAttemptStore.dropStoredCancel(sendId: String) {
    try {
        dropPresignedCancel(sendId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The page still shows the refusal, and an endpoint refuses the same bytes again if Cancel offers them.
    }
}

/**
 * Keeps [raw], the signed bytes of a cancel of the send [sendId] that the node refused, with the send's attempt, so no cancel planned again is those bytes
 * (#3294). A failure to write is not raised: the refusal still shows.
 */
internal suspend fun TxAttemptStore.keepRefusedCancel(sendId: String, raw: ByteArray) {
    try {
        addRefusedCancel(sendId, raw)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The page still shows the refusal; a cancel planned again may then be these bytes, which the node refuses again.
    }
}

/** True when the account's confirmed transaction count, read by [confirmedNonce], is above [nonce]; false when it cannot be read. */
private suspend fun nonceUsed(nonce: Long, confirmedNonce: suspend () -> Long): Boolean = try {
    confirmedNonce() > nonce
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    false
}

/**
 * The words of a failed cancel submission: an invalid input or an endpoint's failure in its own words, else [BROADCAST_FAILED]; after an [unknown]
 * outcome the fallback never says that the network did not take the transaction ([notSentWords]).
 */
internal fun cancelFailure(error: Throwable, unknown: Boolean): SubmitFailure {
    val fallback = notSentWords(BROADCAST_FAILED, unknown)
    return SubmitFailure(if (error is IllegalArgumentException || error is RpcFailure) error.message ?: fallback else fallback)
}
private const val NO_BROWSER = "No browser can open the explorer."
private const val REQUEST_ID_BYTES = 16

/** What the cancel route reads before its review opens: the cancel and its words, or why it could not be built. */
private sealed interface CancelLoad {
    class Ready(
        val cancel: PreparedSend,
        val least: EvmFee,
        val fingerprint: Long,
        val copyOf: (PreparedSend) -> EvmCancelCopy,
        val stored: StoredCancel?,
        val storedCopy: EvmCancelCopy?,
        val attempts: TxAttemptStore,
        val refused: List<ByteArray>,
        /** True when the paired Lensly announced that its signature responses may add map keys (pairing feature 2). */
        val mayAddSignatureKeys: Boolean,
    ) : CancelLoad

    class Failed(val notice: String) : CancelLoad

    /**
     * A confirmed transaction uses the send's nonce: the route builds no cancel, and Pending Send opens in its place, which says so (PR #3363 review).
     * A cancel already out does not stop a new one: it pays more than every attempt at the nonce, that cancel included (#3389, Decision 2026-12-10).
     */
    data object PendingSendInstead : CancelLoad
}

/**
 * The cancel of the pending EVM send [sendId] from [account] of the wallet [walletId], on the network [chainId] (#2805, flow A): the cancel review, Show
 * This Cancel to Lensly, the scan of Lensly's reply, which sends the cancel at once, and Your Cancel Is on Its Way. It reads the send's attempts from the
 * open vault and the network's fee, and stores the broadcast as the send's next attempt, of kind CANCEL. Lumio holds no wallet key: it sends only a signature
 * that answers its own request from the account that sends. When Lensly signed a cancel with the send and Lumio can use it ([EvmCancel.stored], #2806),
 * the review sends that one the moment the owner taps, with no trip to Lensly. Once a confirmed transaction uses the send's nonce, it builds no cancel
 * and opens Pending Send in its place (Your Send Is No Longer Pending), whichever row opened it. While a cancel of the send is out, it builds a new cancel
 * at a fee above every attempt of the account at the nonce, that cancel included (#3389, #3398).
 */
@Composable
internal fun CancelRoute(
    navController: NavHostController,
    gate: VaultGate,
    walletId: String,
    account: AccountId,
    mode: NetworkMode,
    chainId: Long,
    sendId: String,
    onLock: () -> Unit,
    evmReads: EvmReads? = null,
    newRequestId: () -> ByteArray = { ByteArray(REQUEST_ID_BYTES).also { SecureRandom().nextBytes(it) } },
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
    val reads by lazy { evmReads ?: app.evmReadsFor(session) }
    val load by produceState<CancelLoad?>(initialValue = null, session, walletId, account, chainId, sendId) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val ready = (loadSend(app, session, walletId, account, mode) as? SendLoad.Ready)?.context ?: error("No such account.")
                val chain = (ready.chains + ready.otherSide).first { it.chainId == chainId }
                val vault = checkNotNull((gate.sessionAttachment() as? LumioVault)?.takeIf { it.session === session })
                val attempts = vault.attempts.attempts(sendId)
                val nonce = (attempts.firstOrNull()?.slot as? AttemptSlot.Evm)?.nonce
                if (nonce != null && nonceUsed(reads, chain, ready.from, nonce)) return@runCatching CancelLoad.PendingSendInstead
                val account = vault.attempts.attemptsOf(ready.from)
                val loaded = EvmCancel.load(reads, chain, ready.from, ready.index, sendId, attempts, account)
                val pending = EvmCancel.atNonce(attempts, account).size
                val othersStopped = othersStopped(attempts)
                val cancel = loaded.fresh
                val fromName = fromNameOf(ready)
                val ownLine = ready.accounts[addressKeyOf(ready.from)]?.placeMark()?.let { "$fromName $it" } ?: fromName
                val send = checkNotNull(newestSendOf(attempts)) { "This send has no attempt." }
                val notes = addressNotesOf(send.recipient.orEmpty(), EVM_FAMILY, ready.accounts, ready.wallet.addressBook)
                val copyOf = { now: PreparedSend -> evmCancelCopyOf(now, send, fromName, ownLine, notes, pending = pending, othersStopped = othersStopped) }
                copyOf(cancel)
                val stored = loaded.stored
                val storedCopy = stored?.let { evmCancelCopyOf(it.cancel, send, fromName, ownLine, notes, it.signedAtMs, loaded.blocksTake, pending, othersStopped) }
                CancelLoad.Ready(cancel, loaded.least, ready.wallet.fingerprint, copyOf, stored, storedCopy, vault.attempts, loaded.refused, ready.wallet.mayAddSignatureKeys)
            }.getOrElse { error -> CancelLoad.Failed(if (error is RpcFailure) error.message ?: PREPARE_FAILED else PREPARE_FAILED) }
        }
    }
    fun openExplorer(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, NO_BROWSER, Toast.LENGTH_SHORT).show()
        }
    }
    fun openPendingSend() {
        // Pending Send in place of the cancel: the one under it, when the cancel was opened from there, takes the new attempt on its next read.
        navController.navigate(LumioRoute.pendingSend(walletId, account, chainId, sendId)) {
            popUpTo(LumioRoute.CANCEL) { inclusive = true }
            launchSingleTop = true
        }
    }
    if (load == CancelLoad.PendingSendInstead) LaunchedEffect(Unit) { openPendingSend() }
    when (val now = load) {
        null, CancelLoad.PendingSendInstead, is CancelLoad.Failed -> {
            BackHandler { navController.popBackStack() }
            SendReadingPage(
                title = EvmCancelCopy.TITLE,
                notice = (now as? CancelLoad.Failed)?.notice,
                backLabel = backLabel,
                onBack = { navController.popBackStack() },
                onLock = onLock,
            )
        }
        is CancelLoad.Ready -> EvmCancelFlow(
            start = now.cancel,
            least = now.least,
            copyOf = now.copyOf,
            fingerprint = now.fingerprint,
            broadcast = { signed -> withContext(Dispatchers.IO) { EvmSend.broadcast(reads, signed) } },
            stored = now.stored,
            storedCopy = now.storedCopy,
            refused = now.refused,
            broadcastStored = { kept ->
                withContext(Dispatchers.IO) {
                    val chain = kept.cancel.chain
                    EvmCancel.sendStored(
                        kept,
                        confirmedNonce = { reads.nonce(chain, kept.cancel.from, pending = false, Priority.FOREGROUND) },
                        broadcast = { raw -> reads.broadcast(chain, raw) },
                    )
                }
            },
            confirmedNonce = {
                withContext(Dispatchers.IO) { reads.nonce(now.cancel.chain, now.cancel.from, pending = false, Priority.FOREGROUND) }
            },
            attempts = now.attempts,
            newRequestId = newRequestId,
            explorerUrl = { hash -> EvmSend.explorerLink(now.cancel.chain, hash) },
            onExplorer = { hash -> EvmSend.explorerLink(now.cancel.chain, hash)?.let(::openExplorer) },
            onLeave = { navController.popBackStack() },
            backLabel = backLabel,
            offline = offline,
            onLock = onLock,
            mayAddSignatureKeys = now.mayAddSignatureKeys,
            onPendingSend = ::openPendingSend,
        )
    }
}

/**
 * The words of the cancel [cancel] of the send whose newest attempt with the send's terms is [send] ([newestSendOf], #3773): the send's amount,
 * recipient and fee, and the cancel's fee, against the send's. [fromName] names the sending account, and [ownLine] adds its place. [recipientNotes]
 * is what the device and the Address Book say of the recipient ([notesName], [nameDropped]), null when nothing names it. For the cancel Lensly signed
 * with the send (#2806), [signedAtMs] is when Lumio read Lensly's reply, and [blocksTake] what blocks take per gas now, which marks its fee low when
 * above its cap ([EvmCancel.isLow]). [pending] is the number of transactions already sent at the send's nonce ([EvmCancel.atNonce]).
 * [othersStopped] says the send has more than one attempt that is not a cancel ([app.lumio.send.cancel.othersStopped]).
 * Throws IllegalArgumentException when the attempt does not hold what the review shows (an attempt stored before it was kept).
 */
internal fun evmCancelCopyOf(
    cancel: PreparedSend,
    send: SendAttempt,
    fromName: String,
    ownLine: String,
    recipientNotes: AddressNotes?,
    signedAtMs: Long? = null,
    blocksTake: BigInteger? = null,
    pending: Int = 1,
    othersStopped: Boolean = false,
): EvmCancelCopy {
    val chain = cancel.chain
    val asset = requireNotNull(send.asset) { "The send does not hold its asset." }
    val amount = requireNotNull(send.amount) { "The send does not hold its amount." }
    val sendCap = requireNotNull(send.maxFeePerGas) { "The send does not hold its fee." }
    return EvmCancelCopy(
        amount = "${groupedAmount(amount, asset.decimals)} ${asset.symbol}",
        token = asset.contract?.let { asset.symbol },
        native = chain.symbol,
        attempt = send.index + 1,
        sendMaxFee = EvmFormat.amount(send.plannedFee, chain.decimals, chain.symbol),
        sendGwei = EvmAdvanced.gwei(sendCap),
        recipient = requireNotNull(send.recipient) { "The send does not hold its recipient." },
        recipientName = recipientNotes?.let(::notesName)?.takeIf { it.isNotEmpty() },
        nonce = cancel.nonce,
        ownName = fromName,
        ownLine = ownLine,
        ownAddress = cancel.to,
        cancelFee = EvmFormat.amount(cancel.maxFeeWei, chain.decimals, chain.symbol),
        cancelGwei = EvmAdvanced.gwei(cancel.maxFeePerGas),
        above = cancel.maxFeePerGas > sendCap,
        network = chain.name,
        signedAt = signedAtMs?.let { clockOf(it) },
        blocksGwei = blocksTake?.takeIf { signedAtMs != null && EvmCancel.isLow(cancel, it) }?.let(EvmAdvanced::gwei),
        pending = pending,
        othersStopped = othersStopped,
        nameDropped = nameDropped(recipientNotes),
    )
}

/** [amount] in units of [decimals] decimal places, exact, with its whole part in groups of three, as the frames write it: "25,000". */
internal fun groupedAmount(amount: BigInteger, decimals: Int): String {
    val plain = Amounts.format(amount, decimals)
    val whole = plain.substringBefore('.')
    return whole.reversed().chunked(3).joinToString(",").reversed() + plain.substring(whole.length)
}

/**
 * Where the cancel stands: the review of the cancel Lensly signed with the send, the review of a new cancel, its code for Lensly, the scan of Lensly's
 * reply, and its broadcast, which starts the moment the reply is read or the stored cancel is tapped.
 */
private sealed interface CancelStep {
    data object Presigned : CancelStep

    data object Review : CancelStep

    class Show(val requestId: ByteArray, val parts: List<String>) : CancelStep

    class Scanning(val requestId: ByteArray, val parts: List<String>) : CancelStep

    /** The send's nonce is already used by a confirmed transaction ([NonceUsed]): nothing was sent, and nothing is left to cancel. */
    class Used(val words: String, val copy: EvmCancelCopy) : CancelStep

    /** [machine] sends [cancel], which Lensly signed at [signedAtMs]; [stored] is true for the cancel Lensly signed with the send. */
    class Sending(val cancel: PreparedSend, val machine: SubmitMachine<*, String>, val signedAtMs: Long, val copy: EvmCancelCopy, val stored: Boolean) : CancelStep
}

/**
 * The pages of an EVM cancel, from its review to its sent page. [start] is the cancel as prepared, and the fee sheet changes only its fees, never below
 * [least], the replacement minimum over the send's pending attempts (Decision 2026-12-10, #2805 OPEN-2). [copyOf]
 * gives the words of a cancel, [fingerprint] is the wallet's for the sign request, and [newRequestId] makes the request's ID. When the whole reply is
 * read and it is a signature of the cancel from the account that sends, [broadcast] runs at once, once: there is no Last Chance and nothing to tap.
 * Once the network takes it, it is stored in [attempts] as the send's next attempt, of kind CANCEL. [onLeave] leaves the flow. After a failure, a
 * confirmed transaction count ([confirmedNonce]) above the send's nonce shows the page of a send that is no longer pending (#3175).
 *
 * With [stored], the cancel Lensly signed with the send (#2806), the flow opens on its review ([storedCopy]), and a tap sends it at once through
 * [broadcastStored], with no trip to Lensly; it is stored the same way. When its fee is low now, the review offers a new cancel first. The node's refusal
 * of the stored cancel is never retried with the same bytes ([storedCancelFailure]): Try Again opens the review of a new cancel signed on Lensly.
 *
 * No cancel the review shows is the transaction of [refused], the signed bytes of every cancel of the send the node refused, or of the stored cancel
 * once the node refused it in this flow: the cancel the review opens with, a fee the sheet applies, or the cancel Try Again opens, that would be one of
 * them has a higher fee cap, 1 wei per step ([EvmCancel.unlike], #3294). The node's refusal of a cancel signed on Lensly here keeps its bytes with the send.
 * [onPendingSend] opens Pending Send from the sent page's Pending Send row (#2764).
 */
@Composable
internal fun EvmCancelFlow(
    start: PreparedSend,
    least: EvmFee,
    copyOf: (PreparedSend) -> EvmCancelCopy,
    fingerprint: Long,
    broadcast: suspend (PairedSignature<EvmSignedSend>) -> String,
    confirmedNonce: suspend () -> Long,
    attempts: TxAttemptStore,
    explorerUrl: (String) -> String?,
    onExplorer: (String) -> Unit,
    onLeave: () -> Unit,
    backLabel: String,
    offline: String?,
    onLock: () -> Unit,
    newRequestId: () -> ByteArray = { ByteArray(REQUEST_ID_BYTES).also { SecureRandom().nextBytes(it) } },
    stored: StoredCancel? = null,
    storedCopy: EvmCancelCopy? = null,
    broadcastStored: suspend (StoredCancel) -> String = { error("No cancel was stored with this send.") },
    refused: List<ByteArray> = emptyList(),
    onPendingSend: (() -> Unit)? = null,
    /** True when the paired Lensly announced that its signature responses may add map keys (pairing feature 2). */
    mayAddSignatureKeys: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    var cancel by remember { mutableStateOf(EvmCancel.unlike(start, refused)) }
    // The signed bytes the node refused, which no cancel the review shows may be: those of earlier refusals, then the stored cancel's once refused.
    var refusedBytes by remember { mutableStateOf(refused) }
    var step by remember { mutableStateOf<CancelStep>(if (stored != null && storedCopy != null) CancelStep.Presigned else CancelStep.Review) }
    var sheetOpen by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var scan by remember { mutableStateOf(SignatureScan()) }
    val scanPump = rememberScanPump()
    var scanReading by remember { mutableStateOf<ReplyReading?>(null) }
    // True while the scan read a code that is not part of the reply being read: the scan page says so, with Start Scan Again (#3695).
    var scanNotPart by remember { mutableStateOf(false) }
    var scanBusy by remember { mutableStateOf(false) }

    fun startScan(requestId: ByteArray, parts: List<String>) {
        scan = SignatureScan()
        scanReading = null
        scanNotPart = false
        notice = null
        step = CancelStep.Scanning(requestId, parts)
    }

    /** Start Scan Again: a new scan of the same reply, on the same page and step (#3695). */
    fun scanAgain() {
        scan = SignatureScan()
        scanReading = null
        notice = null
        scanNotPart = false
    }

    /**
     * [send], which sends a cancel at the send's nonce [nonce], with the flow's page for a used nonce: the send is no longer pending, so the page never
     * says it is unchanged and offers no new cancel at that nonce (#3173). It shows on [NonceUsed], and after a failure of every try with a known outcome
     * when the account's confirmed transaction count ([confirmedNonce]) is above [nonce] (#3175): the send, or another transaction in its place,
     * confirmed before the cancel reached the network. After an unknown outcome the cancel itself may be what confirmed, so the failure page stays,
     * also when a later try finds the nonce used ([NonceUsed]).
     */
    fun <S> checkingNonce(nonce: Long, copy: EvmCancelCopy, send: suspend (S) -> String): suspend (S) -> String {
        var mayHaveLeft = false
        return { signed ->
            try {
                send(signed)
            } catch (e: NonceUsed) {
                if (!mayHaveLeft) step = CancelStep.Used(e.message.orEmpty(), copy)
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mayHaveLeft = mayHaveLeft || outcomeUnknown(e)
                if (!mayHaveLeft && nonceUsed(nonce, confirmedNonce)) step = CancelStep.Used(NonceUsed(nonce).message.orEmpty(), copy)
                throw e
            }
        }
    }

    /** Checks Lensly's reply against the cancel and, when it is the cancel's signature, sends it at once. */
    fun applySignature(scanning: CancelStep.Scanning, ur: com.sparrowwallet.hummingbird.UR) {
        scanBusy = true
        val signing = cancel
        val owner = scan
        scope.launch {
            val checked = withContext(Dispatchers.IO) { runCatching { EvmSend.signed(signing, scanning.requestId, ur, allowUnknownKeys = mayAddSignatureKeys) } }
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
                    val send = checkingNonce(signing.nonce, copyOf(signing), broadcast)
                    var mayHaveLeft = false
                    val machine = SubmitMachine(
                        signed = paired,
                        broadcast = { signed ->
                            try {
                                attempts.recordingCancel(signed.value.send, signed.value.raw) { send(signed) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // The node's refusal of these bytes stays with the send, so no cancel planned again is them (#3294).
                                mayHaveLeft = mayHaveLeft || outcomeUnknown(e)
                                if (evmNodeRefused(e, mayHaveLeft)) withContext(Dispatchers.IO) { attempts.keepRefusedCancel(signed.value.send.sendId, signed.value.raw) }
                                throw e
                            }
                        },
                        describe = ::cancelFailure,
                    )
                    step = CancelStep.Sending(signing, machine, machine.signedAtMs, copyOf(signing), stored = false)
                    machine.submit()
                },
            )
        }
    }

    /**
     * Sends the cancel Lensly signed with the send, as it is, and stores it once the network takes it or may hold it (#3409). A refusal that is final for these bytes
     * ([storedCancelFailure]) drops them from the send's attempt, so Cancel never offers them again (#3174).
     */
    fun sendStored(kept: StoredCancel, copy: EvmCancelCopy) {
        val send = checkingNonce(kept.cancel.nonce, copy, broadcastStored)
        var mayHaveLeft = false
        val machine = SubmitMachine(
            signed = kept,
            broadcast = { signed: StoredCancel ->
                try {
                    attempts.recordingCancel(signed.cancel, signed.raw) { send(signed) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    mayHaveLeft = mayHaveLeft || outcomeUnknown(e)
                    if (!storedCancelFailure(e, mayHaveLeft).retryable) withContext(Dispatchers.IO) { attempts.dropStoredCancel(signed.cancel.sendId) }
                    throw e
                }
            },
            describe = ::storedCancelFailure,
        )
        step = CancelStep.Sending(kept.cancel, machine, kept.signedAtMs, copy, stored = true)
        scope.launch { machine.submit() }
    }

    fun onSignatureText(scanning: CancelStep.Scanning, text: String) {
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
        if (now is CancelStep.Scanning) DebugBtcFixture.take()?.split(' ')?.forEach { onSignatureText(now, it) }
    }

    BackHandler {
        when (val now = step) {
            CancelStep.Presigned, CancelStep.Review, is CancelStep.Used -> onLeave()
            is CancelStep.Show -> step = CancelStep.Review
            is CancelStep.Scanning -> step = CancelStep.Show(now.requestId, now.parts)
            is CancelStep.Sending -> if (now.machine.state.value !is SubmitState.Submitting) onLeave()
        }
    }

    when (val now = step) {
        CancelStep.Presigned -> {
            val kept = checkNotNull(stored)
            val copy = checkNotNull(storedCopy)
            CancelReviewPage(
                copy = copy,
                onCancel = { if (copy.low) step = CancelStep.Review else sendStored(kept, copy) },
                onChangeFee = {},
                backLabel = backLabel,
                offline = offline,
                onBack = onLeave,
                onLock = onLock,
                onSendSigned = { sendStored(kept, copy) },
            )
        }
        CancelStep.Review -> {
            CancelReviewPage(
                copy = copyOf(cancel),
                onCancel = {
                    val requestId = newRequestId()
                    runCatching { partsOf(EthSignRequestEncoder.encode(EvmSend.request(cancel, fingerprint, requestId))) }
                        .onSuccess { parts ->
                            notice = null
                            step = CancelStep.Show(requestId, parts)
                        }
                        .onFailure { notice = REQUEST_FAILED }
                },
                onChangeFee = { sheetOpen = true },
                backLabel = backLabel,
                offline = offline,
                onBack = onLeave,
                onLock = onLock,
                overlayOpen = sheetOpen,
                refusal = EvmCancel.refusal(cancel),
            )
            SendFeeSheet(
                visible = sheetOpen,
                suggested = start,
                current = cancel,
                timing = EVM_FEE_TIMING,
                least = { least },
                onApply = { edited -> cancel = EvmCancel.unlike(EvmCancel.withFees(cancel, edited), refusedBytes) },
                onClose = { sheetOpen = false },
            )
        }
        is CancelStep.Show -> SendShowPage(
            parts = now.parts,
            onNext = { startScan(now.requestId, now.parts) },
            onCancel = { step = CancelStep.Review },
            backLabel = backLabel,
            offline = offline,
            onBack = { step = CancelStep.Review },
            onLock = onLock,
            heading = EvmCancelCopy.QR_HEADING,
            step = CANCEL_STEP_SIGN,
            steps = CANCEL_STEPS,
            shows = copyOf(cancel).lenslyShows,
            leaveLabel = GO_BACK,
        )
        is CancelStep.Scanning -> SignatureScanScreen(
            reading = scanReading,
            notice = notice,
            onText = { text -> onSignatureText(now, text) },
            onBack = { step = CancelStep.Show(now.requestId, now.parts) },
            onCancel = { step = CancelStep.Show(now.requestId, now.parts) },
            backLabel = backLabel,
            onLock = onLock,
            body = CANCEL_SCAN_BODY,
            step = CANCEL_STEP_SIGN,
            steps = CANCEL_STEPS,
            leaveLabel = GO_BACK,
            onStartAgain = if (scanNotPart) ({ scanAgain() }) else null,
        )
        is CancelStep.Sending -> {
            val state by now.machine.state.collectAsState()
            val copy = now.copy
            when (val sent = state) {
                SubmitState.Idle, SubmitState.Submitting -> if (now.stored) {
                    CancelReviewPage(
                        copy = copy,
                        onCancel = {},
                        onChangeFee = {},
                        backLabel = backLabel,
                        offline = offline,
                        onBack = {},
                        onLock = onLock,
                        busy = true,
                    )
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
                    signedAtMs = now.signedAtMs,
                    sentAtMs = sent.sentAtMs,
                    explorerLabel = explorerUrl(sent.id)?.let { "View on Explorer" },
                    onExplorer = { onExplorer(sent.id) },
                    onDone = onLeave,
                    backLabel = backLabel,
                    onLock = onLock,
                    onPendingSend = onPendingSend,
                )
                is SubmitState.Failed -> SendFailedPage(
                    failed = sent,
                    amount = copy.cancelValue,
                    fromName = copy.ownName,
                    fromAddress = copy.ownAddress,
                    onTryAgain = {
                        if (sent.retryable) {
                            scope.launch { now.machine.submit() }
                        } else {
                            // The node refused the stored cancel: the new cancel is never its transaction (#3294).
                            if (now.stored) stored?.let { refusedBytes = refusedBytes + it.raw }
                            cancel = EvmCancel.unlike(cancel, refusedBytes)
                            step = CancelStep.Review
                        }
                    },
                    onDone = onLeave,
                    backLabel = backLabel,
                    onLock = onLock,
                    notTakenHeading = EvmCancelCopy.NOT_SENT_HEADING,
                    notTaken = EvmCancelCopy.NOT_SENT,
                    startAgain = EvmCancelCopy.START_NEW,
                )
            }
        }
        is CancelStep.Used -> CancelNonceUsedPage(words = now.words, fromName = now.copy.ownName, onDone = onLeave, backLabel = backLabel, onLock = onLock)
    }
}
