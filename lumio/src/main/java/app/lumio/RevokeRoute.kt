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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import app.airvault.core.islands.PairedSignature
import app.lensly.DebugBtcFixture
import app.lensly.app.VaultGate
import app.lensly.app.export.partsOf
import app.lensly.core.ur.EthSignRequestEncoder
import app.lensly.core.vault.VaultSession
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.approvals.ApprovalAccount
import app.lumio.approvals.ApprovalKey
import app.lumio.approvals.EvmRevokeReads
import app.lumio.approvals.RevokeCopy
import app.lumio.approvals.RevokeReview
import app.lumio.approvals.RevokeState
import app.lumio.approvals.RevokeWatches
import app.lumio.approvals.SpenderSource
import app.lumio.approvals.UNKNOWN_SPENDER
import app.lumio.approvals.openAllowance
import app.lumio.approvals.reviewOf
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAttemptStore
import app.lumio.evm.EvmAdvanced
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmOwnPending
import app.lumio.evm.EvmReads
import app.lumio.evm.EvmRevoke
import app.lumio.evm.EvmSend
import app.lumio.evm.EvmSignedSend
import app.lumio.evm.OwnPendingCheck
import app.lumio.evm.PreparedSend
import app.lumio.evm.SendPreparation
import app.lumio.evm.SignatureScan
import app.lumio.evm.SignatureStep
import app.lumio.network.NetworkMode
import app.lumio.pair.PairedWallet
import app.lumio.pair.PairedWallets
import app.lumio.pair.ownAccountsOf
import app.lumio.pair.plainNames
import app.lumio.scan.rememberScanPump
import app.lumio.send.SubmitMachine
import app.lumio.send.cancel.EvmFee
import app.lumio.send.SubmitState
import app.lumio.tokens.Token
import app.lumio.transactions.evmNetwork
import app.lumio.ui.approvals.RevokeDroppedPage
import app.lumio.ui.approvals.RevokeFailedPage
import app.lumio.ui.approvals.RevokeMismatchPage
import app.lumio.ui.approvals.RevokeReviewPage
import app.lumio.ui.approvals.RevokeRevertedPage
import app.lumio.ui.approvals.RevokeSentPage
import app.lumio.ui.approvals.RevokeZeroPage
import app.lumio.ui.scan.ReplyReading
import app.lumio.ui.send.CANCEL_STEPS
import app.lumio.ui.send.CANCEL_STEP_SIGN
import app.lumio.ui.send.NoncesInUse
import app.lumio.ui.send.PendingNonce
import app.lumio.ui.send.SendConfirm
import app.lumio.ui.send.SendReadingPage
import app.lumio.ui.send.SendShowPage
import app.lumio.ui.send.SignatureScanScreen
import app.lumio.ui.send.rememberSendOffline
import com.sparrowwallet.hummingbird.UR
import java.security.SecureRandom
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.web3j.crypto.Keys

private const val REVOKE_REQUEST_ID_BYTES = 16
private const val NO_BROWSER = "No browser can open the explorer."
private const val REQUEST_FAILED = "The sign request could not be made. Try again."
private const val SIGNATURE_FAILED = "That code could not be used. Scan the signature again."

/** What the revoke route reads from the vault before its review: the words, the wallet's fingerprint, and how to read and send on the network. */
private class RevokeSetup(
    val copy: RevokeCopy,
    val fingerprint: Long,
    val load: suspend () -> RevokeReview,
    val reads: EvmReads,
    val chain: EvmChain,
    val from: String,
    /** True when the paired Lensly announced that its signature responses may add map keys (pairing feature 2). */
    val mayAddSignatureKeys: Boolean,
) {
    val network: NetworkId get() = NetworkId(Networks.evm(chain.chainId), chain.testnet)
}

/**
 * The revoke of the approval [key] (#2762 T6): it reads the account, the token and the spender's name as the Token Approvals screen does, then runs
 * [RevokeFlow] with the network's reads. A setup that cannot be read shows that the network is being read, then goes back.
 */
@Composable
internal fun RevokeRoute(navController: NavHostController, gate: VaultGate, mode: NetworkMode, key: ApprovalKey, onLock: () -> Unit) {
    val app = LocalContext.current.applicationContext as LumioApp
    val context = LocalContext.current
    val offline = rememberSendOffline(app)
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    // A lock closes the session while this route is still composed for its exit transition; nothing below may read it.
    if (session == null) return
    val vault = app.lumioVault()?.takeIf { it.session === session } ?: return
    val backLabel = navController.backLabel()
    val setup by produceState<Result<RevokeSetup>?>(initialValue = null, session, key) {
        value = withContext(Dispatchers.IO) { runCatching { revokeSetupOf(app, session, mode, key) } }
    }
    fun openExplorer(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, NO_BROWSER, Toast.LENGTH_SHORT).show()
        }
    }
    val ready = setup?.getOrNull()
    if (ready == null) {
        BackHandler { navController.popBackStack() }
        SendReadingPage(
            title = RevokeCopy.TITLE,
            notice = setup?.exceptionOrNull()?.let { "Lumio could not read this approval. Go back and check again." },
            backLabel = backLabel,
            onBack = { navController.popBackStack() },
            onLock = onLock,
        )
        return
    }
    RevokeFlow(
        copy = ready.copy,
        key = key,
        load = ready.load,
        fingerprint = ready.fingerprint,
        broadcast = { send, signed ->
            withContext(Dispatchers.IO) {
                recordedRevoke(send, EvmSend.txidOf(signed), vault.attempts, signed.value.raw) { EvmSend.broadcast(ready.reads, signed) }
            }
        },
        attempts = { withContext(Dispatchers.IO) { runCatching { vault.attempts.attemptsOf(ready.from) }.getOrDefault(emptyList()) } },
        ownPending = { send -> EvmOwnPending.replacesOwnPending(session, send) },
        watches = vault.revokes,
        watch = { send, txid -> vault.revokes.watch(key, ready.network, txid, EvmRevokeReads(ready.reads), send) },
        explorerUrl = { hash -> EvmSend.explorerLink(ready.chain, hash) },
        onExplorer = { hash -> EvmSend.explorerLink(ready.chain, hash)?.let(::openExplorer) },
        onLeave = { navController.popBackStack() },
        backLabel = backLabel,
        offline = offline,
        onLock = onLock,
        mayAddSignatureKeys = ready.mayAddSignatureKeys,
    )
}

/** Reads what the revoke of [key] needs from the vault. It reads the vault, so the caller runs it off the main thread. Throws when [key] names nothing Lumio holds. */
private fun revokeSetupOf(app: LumioApp, session: VaultSession, mode: NetworkMode, key: ApprovalKey): RevokeSetup {
    val setup = approvalsSetupOf(app.registry, app.defaultTokens, app.spenderNames, session, mode)
    val chain = setup.targets.first { it.chain.chainId == key.chainId }.chain
    val account = setup.accounts.first { it.address.lowercase() == key.owner }
    val token = checkNotNull(setup.tokens[key.chainId to key.token]) { "No such token." }
    val wallets = PairedWallets.list(session)
    val wallet = wallets.first { it.id == account.walletId }
    val index = checkNotNull(account.index) { "The account has no number." }
    val copy = revokeCopyOf(setup, wallets, key, chain, account, token)
    val spender = copy.spenderAddress
    val reads = app.evmReadsFor(session)
    val load = suspend {
        reviewOf(
            allowance = {
                // The allowance now, from an endpoint that holds the head: one behind it could read 0 from before the approval.
                // A Permit2 allowance past its expiration reads 0, as the list leaves it off (#3341).
                val head = reads.head(chain)
                EvmRevokeReads(reads).openAllowance(chain, token.contract, account.address, spender, key.permit2, head)
            },
            prepare = { EvmRevoke.prepare(reads, chain, account.address, index, token, spender, permit2 = key.permit2) },
        )
    }
    return RevokeSetup(copy, wallet.fingerprint, load, reads, chain, account.address, wallet.mayAddSignatureKeys)
}

/**
 * The words of the revoke of [key] by [account] of [token] on [chain], with the names [setup] and the own accounts of [wallets] hold: where the
 * spender's name comes from, whether the account's Display Name or the spender's name is not shown because it looks like part of an address (#3386),
 * and the contract of a token only the owner added (#3724).
 */
internal fun revokeCopyOf(setup: ApprovalsSetup, wallets: List<PairedWallet>, key: ApprovalKey, chain: EvmChain, account: ApprovalAccount, token: Token): RevokeCopy {
    val name = setup.spenderName(key.chainId, key.spender)
    val own = ownAccountsOf(wallets).plainNames().keys.map { it.lowercase() }.toSet()
    val source = when {
        name == null -> SpenderSource.UNKNOWN
        key.spender in own -> SpenderSource.OWN
        key.spender in setup.names -> SpenderSource.BOOK
        else -> SpenderSource.LIST
    }
    return RevokeCopy(
        symbol = token.symbol,
        tokenName = token.name,
        decimals = token.decimals,
        network = chain.name,
        chainId = chain.chainId,
        coin = chain.symbol,
        coinDecimals = chain.decimals,
        spender = name ?: UNKNOWN_SPENDER,
        source = source,
        spenderAddress = Keys.toChecksumAddress(key.spender),
        account = account.name,
        index = account.index,
        walletName = account.walletName,
        owner = account.address,
        permit2 = key.permit2,
        accountAddressLike = account.addressLikeName,
        spenderAddressLike = key.spender in setup.addressLike,
        customContract = Keys.toChecksumAddress(token.contract).takeIf { setup.isCustom(key.chainId, key.token) },
    )
}

/**
 * Records the broadcast of the revoke [send] (#2764). When the account's stored attempts hold a send at that nonce (a pending send Lumio stored), the
 * revoke is stored as that send's next attempt, of kind [AttemptKind.REVOKE] (ruling 2026-12-07). A revoke at any other nonce stores no attempt. No
 * revoke nonce is recorded in EvmSentNonces: a send's review would then name a revoke as "a send you made". [raw] is the signed bytes, kept so Pending
 * Send can send them again.
 */
internal suspend fun recordedRevoke(
    send: PreparedSend,
    txid: String,
    attempts: TxAttemptStore,
    raw: ByteArray,
    broadcast: suspend () -> String,
): String =
    EvmOwnPending.recordingBroadcast(
        record = {
            val sendId = slotSendIdOf(attempts.attemptsOf(send.from), send)
            if (sendId != null) {
                attempts.recordEvmBroadcast(send.inSlot(sendId, send.nonce, EvmFee(send.maxFeePerGas, send.maxPriorityFeePerGas)), txid, AttemptKind.REVOKE, raw = raw)
            }
        },
        broadcast = broadcast,
    )

/** Where the revoke stands: its review, its code for Lensly, the scan of Lensly's reply, a reply for another request, or its broadcast. */
private sealed interface RevokeStep {
    data object Loading : RevokeStep

    class Review(val review: RevokeReview) : RevokeStep

    class Show(val send: PreparedSend, val requestId: ByteArray, val parts: List<String>) : RevokeStep

    class Scanning(val send: PreparedSend, val requestId: ByteArray, val parts: List<String>) : RevokeStep

    class Mismatch(val send: PreparedSend, val requestId: ByteArray, val parts: List<String>) : RevokeStep

    class Sending(val send: PreparedSend, val machine: SubmitMachine<*, String>) : RevokeStep
}

/** The sign request Lensly reads for [send]: its payload is the revoke's own ([PreparedSend.payload]), and nothing else is in it. */
internal fun revokeRequestParts(send: PreparedSend, fingerprint: Long, requestId: ByteArray): List<String> =
    partsOf(EthSignRequestEncoder.encode(EvmSend.request(send, fingerprint, requestId)))

/**
 * The pages of a revoke (#2762 T6), from its review to its outcome. [load] reads the review ([RevokeReview]), again on each Try Again and Revoke Again.
 * Show to Lensly shows the sign request of the built revoke, whose payload is [PreparedSend.payload], and the scan of Lensly's reply sends it at once,
 * once, through [broadcast]: there is no Last Chance and nothing to tap. A reply that signs anything else is never sent. Once the network takes it,
 * [watch] follows it, and the sent page shows its state in [watches]: "Revoked" only after an allowance read of 0 after its receipt. A broadcast the
 * network did not take marks the approval's row on the list. [onLeave] leaves the flow; Cancel Revoke on the show, scan and mismatch pages calls it too,
 * so a cancel in Lumio returns to Token Approvals and never says Lensly refused (Decision 2026-12-10, #3337).
 */
@Composable
internal fun RevokeFlow(
    copy: RevokeCopy,
    key: ApprovalKey,
    load: suspend () -> RevokeReview,
    fingerprint: Long,
    broadcast: suspend (PreparedSend, PairedSignature<EvmSignedSend>) -> String,
    /** The account's broadcast attempts, read again with each prepared send. A revoke at a pending send's nonce is stored under that send (#2764). */
    attempts: suspend () -> List<SendAttempt>,
    /**
     * Whether the send replaces an own pending send, or the record of those sends cannot be read (EvmOwnPending): either needs the tick. No default, so no
     * caller drops the check by omission.
     */
    ownPending: (PreparedSend) -> OwnPendingCheck,
    watches: RevokeWatches,
    watch: (PreparedSend, String) -> Unit,
    explorerUrl: (String) -> String?,
    onExplorer: (String) -> Unit,
    onLeave: () -> Unit,
    backLabel: String,
    offline: String?,
    onLock: () -> Unit,
    newRequestId: () -> ByteArray = { ByteArray(REVOKE_REQUEST_ID_BYTES).also { SecureRandom().nextBytes(it) } },
    // Where Lensly's reply is checked; a test holds it to leave the scan while the check runs.
    replyCheck: CoroutineContext = Dispatchers.IO,
    /** True when the paired Lensly announced that its signature responses may add map keys (pairing feature 2). */
    mayAddSignatureKeys: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    var loads by remember { mutableIntStateOf(0) }
    var step by remember { mutableStateOf<RevokeStep>(RevokeStep.Loading) }
    var review by remember { mutableStateOf<RevokeReview?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var scan by remember { mutableStateOf(SignatureScan()) }
    val scanPump = rememberScanPump()
    var scanReading by remember { mutableStateOf<ReplyReading?>(null) }
    // True while the scan read a code that is not part of the reply being read: the scan page says so, with Start Scan Again (#3695).
    var scanNotPart by remember { mutableStateOf(false) }
    var scanBusy by remember { mutableStateOf(false) }
    // The fee and nonce sheet of the revoke (#2764): the revoke as read, then the owner's fee and nonce edits. Show to Lensly takes the edited send.
    val fee = remember { EvmAmountFee() }

    LaunchedEffect(loads) {
        step = RevokeStep.Loading
        val read = withContext(Dispatchers.IO) { load() }
        review = read
        fee.clear()
        (read as? RevokeReview.Ready)?.let { fee.onPrepared(SendPreparation.Ready(it.send)) }
        step = RevokeStep.Review(read)
    }

    fun again() {
        notice = null
        loads++
    }

    fun startScan(send: PreparedSend, requestId: ByteArray, parts: List<String>) {
        scan = SignatureScan()
        scanReading = null
        scanNotPart = false
        notice = null
        step = RevokeStep.Scanning(send, requestId, parts)
    }

    /** Start Scan Again: a new scan of the same reply, on the same page and step (#3695). */
    fun scanAgain() {
        scan = SignatureScan()
        scanReading = null
        notice = null
        scanNotPart = false
    }

    /** Checks Lensly's reply against the revoke and, when it is the revoke's signature, sends it at once. */
    fun applySignature(scanning: RevokeStep.Scanning, ur: UR) {
        scanBusy = true
        val owner = scan
        scope.launch {
            val checked = withContext(replyCheck) {
                runCatching { EvmSend.signed(scanning.send, scanning.requestId, ur, allowUnknownKeys = mayAddSignatureKeys) }
            }
            scanBusy = false
            // Back, Cancel or Start Scan Again while the reply was checked left this scan: its result is dropped (#3763).
            if (scan !== owner || step !== scanning) return@launch
            checked.fold(
                onFailure = { error ->
                    scan = SignatureScan()
                    scanReading = null
                    if (error is EvmSend.SignatureForAnotherSend) {
                        step = RevokeStep.Mismatch(scanning.send, scanning.requestId, scanning.parts)
                    } else {
                        notice = if (error is IllegalArgumentException) error.message ?: SIGNATURE_FAILED else SIGNATURE_FAILED
                    }
                },
                onSuccess = { paired ->
                    val machine = SubmitMachine(
                        signed = paired,
                        // The watch starts the moment the network takes it, so the sent page never shows an earlier revoke's state.
                        broadcast = { signed -> broadcast(scanning.send, signed).also { txid -> watch(scanning.send, txid) } },
                        describe = ::evmFailure,
                    )
                    step = RevokeStep.Sending(scanning.send, machine)
                    machine.submit()
                },
            )
        }
    }

    fun onSignatureText(scanning: RevokeStep.Scanning, text: String) {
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
        if (now is RevokeStep.Scanning) DebugBtcFixture.take()?.split(' ')?.forEach { onSignatureText(now, it) }
    }

    BackHandler {
        when (val now = step) {
            RevokeStep.Loading, is RevokeStep.Review -> onLeave()
            is RevokeStep.Show -> step = review?.let { RevokeStep.Review(it) } ?: RevokeStep.Loading
            is RevokeStep.Scanning -> step = RevokeStep.Show(now.send, now.requestId, now.parts)
            is RevokeStep.Mismatch -> startScan(now.send, now.requestId, now.parts)
            is RevokeStep.Sending -> if (now.machine.state.value !is SubmitState.Submitting) onLeave()
        }
    }

    when (val now = step) {
        RevokeStep.Loading -> SendReadingPage(title = RevokeCopy.TITLE, notice = null, backLabel = backLabel, onBack = onLeave, onLock = onLock)
        is RevokeStep.Review -> when (val read = now.review) {
            RevokeReview.Zero -> RevokeZeroPage(copy = copy, onBack = onLeave, backLabel = backLabel, onLock = onLock)
            else -> {
                val sendNow = fee.edited
                val attemptList by produceState(emptyList<SendAttempt>(), fee.suggested) { value = attempts() }
                val ownPendingNow by produceState<OwnPendingCheck?>(null, sendNow) {
                    value = sendNow?.let { s -> withContext(Dispatchers.IO) { runCatching { ownPending(s) }.getOrNull() } }
                }
                var ownTicked by remember(sendNow) { mutableStateOf(false) }
                var feeTickedFor by remember { mutableStateOf<PreparedSend?>(null) }
                val feeRow = sendNow?.let { s -> evmFeeConfirm(s, feeTickedFor) { ticked -> feeTickedFor = if (ticked) s else null } }
                val ownRow = sendNow?.let { s -> EvmOwnPending.revokeWarningOf(ownPendingNow, s.nonce) }?.let { text ->
                    SendConfirm(text, EvmOwnPending.TICK, EvmOwnPending.REVOKE_HINT, ownTicked) { ownTicked = it }
                }
                val canShow = sendNow != null && ownPendingNow != null && ownRow?.ticked != false && feeRow?.ticked != false
                val inUse = fee.suggested?.let { s ->
                    NoncesInUse(
                        copy.account,
                        copy.owner,
                        pendingNonceAttempts(attemptList, evmNetwork(s.chain), s.confirmedNonce, s.nonce).map { (nonce, attempt) ->
                            PendingNonce(nonce, evmPendingNonceLine(attempt, null, ZoneId.systemDefault()))
                        },
                    )
                }
                RevokeReviewPage(
                copy = copy,
                review = read,
                current = sendNow,
                // The nonce and fee warnings of the sheet, on the review as on a send's review, so a nonce edit shows before Lensly signs.
                warnings = sendNow?.let { s -> EvmAdvanced.warnings(fee.suggested ?: s, s) }.orEmpty(),
                onFee = { fee.sheetOpen = true },
                confirms = listOfNotNull(ownRow, feeRow),
                canShow = canShow,
                onShow = {
                    val send = fee.edited ?: return@RevokeReviewPage
                    val requestId = newRequestId()
                    runCatching { revokeRequestParts(send, fingerprint, requestId) }
                        .onSuccess { parts ->
                            notice = null
                            step = RevokeStep.Show(send, requestId, parts)
                        }
                        .onFailure { notice = REQUEST_FAILED }
                },
                onTryAgain = ::again,
                onCancel = onLeave,
                backLabel = backLabel,
                offline = offline,
                onLock = onLock,
                overlayOpen = fee.sheetOpen,
                notice = notice,
                )
                if (read is RevokeReview.Ready) EvmFeeSheet(fee = fee, timing = EVM_FEE_TIMING, attempts = attemptList, inUse = inUse)
            }
        }
        is RevokeStep.Show -> SendShowPage(
            parts = now.parts,
            onNext = { startScan(now.send, now.requestId, now.parts) },
            onCancel = onLeave,
            backLabel = backLabel,
            offline = offline,
            onBack = { step = RevokeStep.Review(review ?: return@SendShowPage) },
            onLock = onLock,
            step = CANCEL_STEP_SIGN,
            steps = CANCEL_STEPS,
            leaveLabel = RevokeCopy.CANCEL_REVOKE,
        )
        is RevokeStep.Scanning -> SignatureScanScreen(
            reading = scanReading,
            notice = notice,
            onText = { text -> onSignatureText(now, text) },
            onBack = { step = RevokeStep.Show(now.send, now.requestId, now.parts) },
            // Leaving pops the route, which changes no step: a new scan drops a reply check still running, which would otherwise send the revoke (#3769).
            onCancel = {
                scan = SignatureScan()
                onLeave()
            },
            backLabel = backLabel,
            onLock = onLock,
            body = RevokeCopy.SCAN_BODY,
            step = CANCEL_STEP_SIGN,
            steps = CANCEL_STEPS,
            leaveLabel = RevokeCopy.CANCEL_REVOKE,
            onStartAgain = if (scanNotPart) ({ scanAgain() }) else null,
        )
        is RevokeStep.Mismatch -> RevokeMismatchPage(
            copy = copy,
            onScanAgain = { startScan(now.send, now.requestId, now.parts) },
            onCancel = onLeave,
            onBack = { startScan(now.send, now.requestId, now.parts) },
            backLabel = backLabel,
            onLock = onLock,
        )
        is RevokeStep.Sending -> {
            val sent by now.machine.state.collectAsState()
            when (val state = sent) {
                SubmitState.Idle, SubmitState.Submitting -> SignatureScanScreen(
                    reading = scanReading,
                    notice = null,
                    onText = {},
                    onBack = {},
                    onCancel = {},
                    backLabel = backLabel,
                    onLock = onLock,
                    body = RevokeCopy.SCAN_BODY,
                    step = CANCEL_STEP_SIGN,
                    steps = CANCEL_STEPS,
                    leaveLabel = RevokeCopy.CANCEL_REVOKE,
                )
                is SubmitState.Sent -> {
                    val states by watches.states.collectAsState()
                    val explorerLabel = explorerUrl(state.id)?.let { "View on Explorer" }
                    when (val revoke = states[key] ?: RevokeState.Pending) {
                        RevokeState.Reverted -> RevokeRevertedPage(copy, explorerLabel, { onExplorer(state.id) }, onLeave, backLabel, onLock)
                        RevokeState.Dropped -> RevokeDroppedPage(copy, now.send.nonce, explorerLabel, { onExplorer(state.id) }, onLeave, backLabel, onLock)
                        else -> RevokeSentPage(
                            copy = copy,
                            state = revoke,
                            signedAtMs = now.machine.signedAtMs,
                            sentAtMs = state.sentAtMs,
                            explorerLabel = explorerLabel,
                            onExplorer = { onExplorer(state.id) },
                            onDone = onLeave,
                            onRevokeAgain = ::again,
                            backLabel = backLabel,
                            onLock = onLock,
                        )
                    }
                }
                is SubmitState.Failed -> {
                    // Only a failure with a known outcome says the network did not take it; after an unknown one the revoke may be on its way, and its
                    // row says it is not confirmed (Decision 2026-12-10).
                    LaunchedEffect(state) { if (state.unknown) watches.unknown(key) else watches.notTaken(key) }
                    RevokeFailedPage(
                        failed = state,
                        copy = copy,
                        onTryAgain = { scope.launch { now.machine.submit() } },
                        onBack = onLeave,
                        backLabel = backLabel,
                        onLock = onLock,
                    )
                }
            }
        }
    }
}
