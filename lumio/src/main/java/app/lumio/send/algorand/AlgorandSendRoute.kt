package app.lumio.send.algorand

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.core.net.toUri
import androidx.navigation.NavHostController
import app.airvault.core.islands.PairedSignature
import app.airvault.core.model.AddressGroups
import app.airvault.core.model.AccountId
import app.lensly.DebugBtcFixture
import app.lensly.app.ALGORAND_FAMILY
import app.lensly.app.AddressNotes
import app.lensly.app.VaultGate
import app.lensly.app.addressNotesOf
import app.lensly.app.isolated
import app.lensly.app.placeMark
import app.lensly.app.withAddressLikeReason
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.ui.components.groupAddress
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.LocalSendStartKey
import app.lumio.LumioApp
import app.lumio.LumioRoute
import app.lumio.LumioVault
import app.lumio.FIRST_TIME
import app.lumio.PENDING_UNREADABLE
import app.lumio.backLabel
import app.lumio.headingWithRecipient
import app.lumio.recipientOf
import app.lumio.scan.rememberScanPump
import app.lumio.transactions.AlgorandPendingSend
import app.lumio.transactions.AlgorandReplace
import app.lumio.transactions.EvmReplace
import app.lumio.ui.send.GO_BACK
import app.lumio.ui.send.ReplaceEditPage
import app.lumio.ui.send.ReplaceReviewPage
import app.lumio.chains.ChainHoldings
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.AsaHolding
import app.lumio.data.provider.AsaHoldings
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.TXN_EXPIRED_MESSAGE
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.provider.algorand.AlgorandFormat
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.data.tx.TxStore
import app.lumio.data.tx.txIdOf
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.afterBroadcast
import app.lumio.data.tx.recordBroadcast
import app.lumio.evm.EvmOwnPending
import app.lumio.evm.SignatureScan
import app.lumio.evm.SignatureStep
import app.lumio.network.NetworkMode
import app.lumio.notesDetail
import app.lumio.nameDropped
import app.lumio.notesName
import app.lumio.isFirstTime
import app.lumio.addressBookConfirm
import app.lumio.lookalikeWarnings
import app.lumio.nameOrAddress
import app.lumio.nameWithEnds
import app.lumio.onVault
import app.lumio.pair.PairedWallet
import app.lumio.pair.PairedWallets
import app.lumio.pair.ownAccountsOf
import app.lumio.rememberTransactions
import app.lumio.send.ArrivalWatch
import app.lumio.send.FeeCheck
import app.lumio.send.Landing
import app.lumio.send.NO_LONGER_SENDABLE
import app.lumio.send.SubmitFailure
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import app.lumio.send.algorandOwnChoices
import app.lumio.send.cancel.ReplacementFee
import app.lumio.send.notSentWords
import app.lumio.send.sendAccountNameOf
import app.lumio.send.sendHeading
import app.lumio.ui.send.AlgorandLeaseSheet
import app.lumio.ui.send.PendingLeaseRow
import app.lumio.ui.send.RecipientScanScreen
import app.lumio.ui.send.leaseNote
import app.lumio.ui.send.namedWithAddress
import app.lumio.ui.send.SendAmountPage
import app.lumio.ui.send.SendChangeRecipientDialog
import app.lumio.ui.send.sendChoice
import app.lumio.ui.send.SendConfirm
import app.lumio.ui.send.SendDeclinedPage
import app.lumio.ui.send.SendOption
import app.lumio.ui.send.SendOptionSheet
import app.lumio.ui.send.SendReadingPage
import app.lumio.ui.send.SendRecipientPage
import app.lumio.ui.send.OPT_IN_HINT
import app.lumio.ui.send.SAME_AMOUNT_HINT
import app.lumio.ui.send.SAME_AS_PENDING
import app.lumio.ui.send.SlotAttempt
import app.lumio.ui.send.SlotAttempts
import app.lumio.ui.send.SlotCard
import app.lumio.ui.kit.hashLineText
import app.lumio.ui.send.SendReviewPage
import app.lumio.ui.send.SendShowPage
import app.lumio.ui.scan.ReplyReading
import app.lumio.ui.send.SignatureScanScreen
import app.lumio.ui.send.DroppedSend
import app.lumio.ui.send.SignedSendSteps
import app.lumio.ui.send.SummaryRow
import app.lumio.ui.send.alsoSignedRow
import app.lumio.ui.send.rememberSendOffline
import app.lumio.wallets.WalletAccounts
import com.sparrowwallet.hummingbird.UR
import java.math.BigInteger
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The steps of an Algorand send, in the order the owner goes through them: Recipient, Amount, Review, Lensly Signs, the scan of Lensly's reply, and the
 * signed transaction. An opt-in starts at [Reading], while its asset is read, and then opens its review. Cancel Send before the reply is scanned goes to
 * [Declined], which sends nothing.
 */
internal sealed interface AlgorandSendStep {
    data object Recipient : AlgorandSendStep

    /** An opt-in while its asset is read from the network, before its review opens. */
    data object Reading : AlgorandSendStep

    /** The camera reads a recipient address. */
    data object ScanRecipient : AlgorandSendStep

    data object Amount : AlgorandSendStep

    /** Replace Send (#2764 T6): the replacement of a pending send, prefilled from it, with its recipient and amount to change. */
    data object ReplaceEdit : AlgorandSendStep

    class Review(val plan: AlgorandSendPlan) : AlgorandSendStep

    /** [cancel] is the cancel Lensly signs with the send, which [parts] carries (#2806), or null when the request carries none. */
    class Request(val plan: AlgorandSendPlan, val requestId: ByteArray, val parts: List<String>, val cancel: AlgorandPaymentPlan? = null) : AlgorandSendStep

    class Scanning(val plan: AlgorandSendPlan, val requestId: ByteArray, val parts: List<String>, val cancel: AlgorandPaymentPlan? = null) : AlgorandSendStep

    /** The owner ended the send before Lensly's signature was scanned, so nothing reached Lumio. */
    class Declined(val plan: AlgorandSendPlan) : AlgorandSendStep

    /** The signed transaction, held in memory until the owner sends it. Leaving the page discards it. */
    class Submit(val plan: AlgorandSendPlan, val requestId: ByteArray, val parts: List<String>, val machine: SubmitMachine<*, String>) : AlgorandSendStep
}

private const val RECIPIENT_HINT = "Point the camera at an Algorand address."
private const val RECIPIENT_REFUSED = "That code is not an Algorand address. Point the camera at an address."
private const val SCAN_READ = "Signature read. Check the transaction, then send it."
private const val PREPARE_FAILED = "The send could not be prepared. Try again."
private const val REQUEST_FAILED = "The sign request could not be made. Try again."
private const val SIGNATURE_FAILED = "That code could not be used. Scan the signature again."
private const val BROADCAST_FAILED = "The network did not accept the transaction. Check the balance, then try again."
private const val EXPIRED = "The transaction expired before the network received it."

/**
 * The words of a failed Algorand submission. A refusal by the node keeps [BROADCAST_FAILED]. An answer that cannot be read is a [ProviderError.Fatal]
 * too, but the node may have taken the transaction, so it gets its own words, which agree with the page's "couldn't confirm" heading. A transaction
 * past its last valid round ([AlgorandSendExpired]) can never be accepted: it gets [EXPIRED], and the screen offers no retry of the same bytes. After an
 * [unknown] outcome an earlier broadcast may have reached the network, so that expiry gets [NO_LONGER_SENDABLE], which does not say the network never
 * received it (#3141), and a refusal gets [notSentWords] (#3145).
 */
internal fun algorandFailure(error: Throwable, unknown: Boolean): SubmitFailure = when {
    error is AlgorandSendExpired -> SubmitFailure(if (unknown) NO_LONGER_SENDABLE else EXPIRED, retryable = false)
    error is ProviderError.Fatal && error !is ProviderError.Unreadable -> SubmitFailure(notSentWords(BROADCAST_FAILED, unknown))
    else -> SubmitFailure(AlgorandSend.ownerWords(error, notSentWords(BROADCAST_FAILED, unknown)))
}

/**
 * The submission of the signed Algorand send [signed]. Each broadcast first reads the round of the network, so a transaction past its last valid round
 * is not sent and fails with no retry ([algorandFailure]). A refusal by the node is read as that expiry by [refusedAsExpired].
 * [recording] runs each broadcast and stores it ([recordingAlgorandBroadcast]): once the network took it, or may hold it after an unknown outcome (#3422).
 */
internal fun algorandSubmit(
    scheduler: Scheduler,
    signed: PairedSignature<AlgorandSignedSend>,
    recording: suspend (broadcast: suspend () -> String) -> String,
): SubmitMachine<PairedSignature<AlgorandSignedSend>, String> = SubmitMachine(
    signed = signed,
    broadcast = { sent -> withContext(Dispatchers.IO) { recording { algorandBroadcast(scheduler, sent) } } },
    describe = ::algorandFailure,
)

/**
 * One broadcast of the signed Algorand transaction [sent], which first reads the round of the network: a transaction past its last valid round is not
 * sent and throws [AlgorandSendExpired], and so does a refusal that [refusedAsExpired] reads as that expiry. Returns the transaction ID.
 */
internal suspend fun algorandBroadcast(scheduler: Scheduler, sent: PairedSignature<AlgorandSignedSend>): String = algorandBroadcastSigned(scheduler, sent.value)

/**
 * [algorandBroadcast] of [send], a transaction whose signature Lumio checked against the account's key. Only [algorandBroadcast] and the cancel Lensly
 * signed with a send, checked again when it is read back from the send's attempt ([AlgorandCancel.stored], #2806), call it.
 */
internal suspend fun algorandBroadcastSigned(scheduler: Scheduler, send: AlgorandSignedSend): String {
    // A transaction past its last valid round is not sent: the owner is told so, and the send is started again.
    AlgorandSend.requireUnexpired(scheduler, send.plan)
    return try {
        AlgorandSend.broadcastSigned(scheduler, send)
    } catch (e: ProviderError.Fatal) {
        // An answer that cannot be read is no refusal: the network may hold the transaction.
        if (e !is ProviderError.Unreadable && refusedAsExpired(scheduler, send.plan, e)) throw AlgorandSendExpired(e)
        throw e
    }
}

/**
 * True when [refusal], a node's refusal of [plan]'s transaction, is its expiry: a node a round ahead of the first read refuses a transaction whose window
 * has just closed. The round is read again, and a read that fails is tried once more. When the round still cannot be read, the refusal is the expiry
 * only when the node said the transaction is past its last valid round ([TXN_EXPIRED_MESSAGE]).
 */
private suspend fun refusedAsExpired(scheduler: Scheduler, plan: AlgorandSendPlan, refusal: ProviderError.Fatal): Boolean {
    repeat(ROUND_READS) {
        try {
            AlgorandSend.requireUnexpired(scheduler, plan)
            return false
        } catch (e: AlgorandSendExpired) {
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The round was not read: read it again, or go by the words of the node.
        }
    }
    return refusal.message == TXN_EXPIRED_MESSAGE
}

private const val ROUND_READS = 2

/**
 * The step that leaves a submit which did not send. A failure that is not retryable is a transaction the network can no longer accept
 * ([AlgorandSendExpired]): it is not reviewed again, and the send starts again from its form ([AlgorandSendStep.Amount]), whose review plans from the
 * round the network is at now. Every other failure, and a page left before Send Now, goes back to the review of the same plan.
 */
internal fun unsentExit(current: AlgorandSendStep.Submit): AlgorandSendStep =
    if ((current.machine.state.value as? SubmitState.Failed)?.retryable == false) AlgorandSendStep.Amount else AlgorandSendStep.Review(current.plan)

private const val READ_FAILED = "The Algorand network could not be read. Try again."
private const val PENDING_TEXT = "Waiting for the network to confirm the transaction."
private const val NO_BROWSER = "No browser can open the explorer."
private const val REQUEST_ID_BYTES = 16
private const val SETTLE_MS = 700L
private const val COIN_READING = "Reading the asset to send."
private const val COIN_NOT_OFFERED = "This asset cannot be sent from here."

/**
 * An Algorand send from one account of a paired wallet: the recipient, the amount, the review, the request that Lensly signs, the scan of its signature,
 * and the transaction that is sent, whose status is read from the pool after it. The account is fixed by the caller, and the network is the side the
 * owner chose. The coins are ALGO and the assets the account holds, and the send starts on the coin with the key [startKey]: it holds the recipient page
 * until that coin is offered, so it never starts on another coin. With [optInAssetId] the route opens the opt-in of that asset instead: its review
 * comes first, and the signing and the sending are the same. Lumio holds no wallet key. The network is read through [readScheduler] when it is given (tests
 * pass one on a local server), else through the app's scheduler of the session, and [newRequestId] makes the ID of each sign request.
 *
 * The Amount page's Network Fee row opens the Lease sheet (Decision 2026-12-10, #2797 OPEN-3) while a send of the account holds a lease it can take.
 * A send placed in a pending send's lease takes that send's lease and valid rounds, pays the cancel's fee (Decision 2026-12-10) and is stored as the
 * pending send's next attempt, of the kind REPLACE.
 *
 * With [replaceSendId] it is Replace Send of that pending send (#2764 T6; frames redit-algo, rreview-algo): it starts on Replace Send, prefilled from the
 * send's last attempt that is not a cancel, and the replacement is always placed in that send's lease, at the cancel's fee. A send that confirmed, or
 * whose last valid round has passed, is offered no replacement.
 */
@Composable
internal fun AlgorandSendRoute(
    navController: NavHostController,
    gate: VaultGate,
    mode: NetworkMode,
    walletId: String,
    account: AccountId,
    onLock: () -> Unit,
    optInAssetId: ULong? = null,
    startKey: String = AlgorandAssets.ALGO_KEY,
    readScheduler: Scheduler? = null,
    newRequestId: () -> ByteArray = ::newSendRequestId,
    replaceSendId: String? = null,
) {
    LocalSendStartKey.current?.invoke("algorand", startKey)
    val app = LocalContext.current.applicationContext as LumioApp
    val transactions = rememberTransactions(app)
    val context = LocalContext.current
    val offline = rememberSendOffline(app)
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    if (session == null) return
    val vault = remember(session) { (gate.sessionAttachment() as? LumioVault)?.takeIf { it.session === session } }
    val scope = rememberCoroutineScope()
    val wallets by produceState<List<PairedWallet>>(initialValue = emptyList(), session) {
        value = onVault(emptyList()) { PairedWallets.list(session) }
    }
    val (wallet, accountIndex) = loadAlgorandSend(wallets, walletId, account) ?: return
    val own = remember(wallets) { ownAccountsOf(wallets) }
    val signer = wallet.algorand[accountIndex]
    val address = AlgorandAccount.addressOf(signer)
    val network = if (mode.holds(ALGORAND_TESTNET.testnet)) ALGORAND_TESTNET else ALGORAND_MAINNET
    val networkLabel = if (network.testnet) "Algorand Testnet" else "Algorand Mainnet"
    val accountName = sendAccountNameOf(wallet, wallet.algorandNames, accountIndex)
    val fromName = accountName.label
    val scheduler = readScheduler ?: app.nativeSchedulerFor(session)

    var step by remember {
        mutableStateOf(
            when {
                replaceSendId != null -> AlgorandSendStep.ReplaceEdit
                optInAssetId == null -> AlgorandSendStep.Recipient
                else -> AlgorandSendStep.Reading
            },
        )
    }
    var recipient by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    // The coin the send moves, by its key: ALGO, or the ID of an asset. It is saved, so that a rotation keeps the owner's choice.
    var selectedKey by rememberSaveable { mutableStateOf(startKey) }
    var assets by remember { mutableStateOf(listOf(AlgorandAssets.native)) }
    var assetSheet by remember { mutableStateOf(false) }
    var changeRecipient by remember { mutableStateOf(false) }
    var funds by remember { mutableStateOf<AlgorandFunds?>(null) }
    // Counts the openings of the Amount page from the recipient page: each one reads the funds again.
    var amountOpens by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    // The amount the last review refused. While the page holds it, the line under the amount shows the review's refusal, not the local check
    // against the fresh Use Max that the review's read brings.
    var refusedAmount by remember { mutableStateOf<String?>(null) }
    var recipientStatus by remember { mutableStateOf(RECIPIENT_HINT) }
    var scan by remember { mutableStateOf(SignatureScan()) }
    val scanPump = rememberScanPump()
    var scanReading by remember { mutableStateOf<ReplyReading?>(null) }
    // True while the scan read a code that is not part of the reply being read: the scan page says so, with Start Scan Again (#3695).
    var scanNotPart by remember { mutableStateOf(false) }
    var scanNotice by remember { mutableStateOf<String?>(null) }
    var scanBusy by remember { mutableStateOf(false) }
    // The pending sends whose lease this send can take, as read when the Amount page opened, and the one the owner chose in the Lease sheet: its send
    // ID, or null for a new lease.
    var leaseSends by remember { mutableStateOf<List<List<SendAttempt>>>(emptyList()) }
    var leaseSendId by rememberSaveable { mutableStateOf<String?>(null) }
    var leaseSheet by remember { mutableStateOf(false) }
    // The attempts of the pending send the last review placed this send in, and where each stood at that review's read (#3320).
    var reviewedSlot by remember { mutableStateOf<Pair<List<SendAttempt>, Map<Int, AlgorandSlot.AttemptLanding>>?>(null) }
    // Replace Send (#2764 T6): the attempts of the send it replaces, oldest first, why no replacement of it is offered once that is known, and whether
    // the form has started from the send.
    var replaceAttempts by remember { mutableStateOf<List<SendAttempt>?>(null) }
    var replaceGone by remember { mutableStateOf<String?>(null) }
    var replaceStart by rememberSaveable { mutableStateOf(false) }
    val slotAccount = AlgorandSlot.Account(network, address, signer, wallet.fingerprint, accountIndex)

    /**
     * Offers the sends of [stored] whose lease this send can take with the network at [lastRound]. A chosen send no longer offered has passed its last
     * valid round, so it can never confirm: the new send takes a new lease.
     */
    fun offerLeaseSends(stored: List<SendAttempt>, lastRound: Long) {
        leaseSends = AlgorandSlot.leaseSendsOf(stored, network, address, lastRound)
        if (leaseSends.none { it.first().sendId == leaseSendId }) leaseSendId = null
    }

    // The chosen coin is offered once the account's assets are read. Until then, and for an asset that the send does not offer, the send goes no further.
    val coinOffered = assets.any { it.key == selectedKey }
    val selected = assets.firstOrNull { it.key == selectedKey } ?: AlgorandAssets.native
    val loaded = funds
    val to: ByteArray? = runCatching { AlgorandSend.recipientKey(recipient) }.getOrNull()
    val isAlgo = selected.assetId == null
    val leaseSend = leaseSends.firstOrNull { it.first().sendId == leaseSendId }
    val leaseNotes = { to: String -> addressNotesOf(to, ALGORAND_FAMILY, own, wallet.addressBook) }
    // The pending send whose lease this send takes: the one Replace Send replaces, else the one chosen in the Lease sheet.
    val slotSend = if (replaceSendId != null) replaceAttempts else leaseSend
    // The send ID a plan in a pending send's lease is planned under: only such a plan is stored as that send's REPLACE attempt.
    val slotSendId = replaceSendId ?: leaseSendId
    val values = algorandAmountValues(loaded, signer, to, amount, selected, slotSend?.let { send -> loaded?.let { read -> to?.let { algorandSlotFee(send, slotAccount, read, it) } } })
    val feeEstimate = values.fee
    val maxUnits = values.max
    val amountError = amountError(amount, selected, maxUnits)
    val canReview = loaded != null && !busy && to != null && amount.isNotBlank() && amountError == null

    // The balance, the parameters and the coins are read when the recipient page opens, and the balance and the parameters again when the Amount page
    // opens from it, so that the Amount page never works from a read older than itself. A review stores the read its plan used (see review). A failed
    // read keeps the page, with the words why.
    LaunchedEffect(step is AlgorandSendStep.Recipient, amountOpens) {
        val opened = step
        if (opened != AlgorandSendStep.Recipient && opened != AlgorandSendStep.Amount) return@LaunchedEffect
        funds = null
        if (opened == AlgorandSendStep.Amount) {
            runCatching { withContext(Dispatchers.IO) { AlgorandSend.funds(scheduler, network, address) } }
                .onSuccess { read ->
                    funds = read
                    notice = null
                    // A failed read of the stored attempts keeps the sends read before: the review reads the chosen send's attempts again.
                    val stored = withContext(Dispatchers.IO) { runCatching { vault?.attempts?.attemptsOf(address) }.getOrNull() }
                    if (stored != null) offerLeaseSends(stored, read.params.lastRound)
                }
                .onFailure { notice = AlgorandSend.ownerWords(it, READ_FAILED) }
            return@LaunchedEffect
        }
        runCatching {
            withContext(Dispatchers.IO) {
                val read = AlgorandSend.funds(scheduler, network, address)
                val infos = AlgorandAssets.infoIds(read.holdings).associateWith { ChainHoldings.info(scheduler, network, it) }
                read to AlgorandAssets.choices(read.holdings, infos)
            }
        }
            .onSuccess { (read, choices) ->
                funds = read
                assets = choices
            }
            .onFailure { notice = AlgorandSend.ownerWords(it, READ_FAILED) }
    }

    // An opt-in reads the balance and the asset's name and decimals, then opens its review. A failed read keeps the screen, with the words why.
    LaunchedEffect(optInAssetId) {
        val id = optInAssetId ?: return@LaunchedEffect
        if (vault == null) {
            notice = PREPARE_FAILED
            return@LaunchedEffect
        }
        runCatching {
            withContext(Dispatchers.IO) {
                val read = AlgorandSend.funds(scheduler, network, address)
                val info = ChainHoldings.info(scheduler, network, id)
                val asset = AlgorandAssets.asset(id, info)
                val plan = AlgorandAssets.plan(asset, network, read, wallet.fingerprint, accountIndex, signer, signer, BigInteger.ZERO, recipientOptedIn = false)
                Triple(read, asset, plan)
            }
        }
            .onSuccess { (read, asset, plan) ->
                funds = read
                assets = listOf(AlgorandAssets.native, asset)
                selectedKey = asset.key
                notice = null
                step = AlgorandSendStep.Review(plan)
                // The opt-in can take a pending send's lease from its review's Network Fee row (#3465). A failed read of the stored attempts offers none.
                // The review is planned in a new lease, so a lease choice restored after the activity was recreated is dropped: the sheet shows New Lease.
                leaseSendId = null
                val stored = withContext(Dispatchers.IO) { runCatching { vault.attempts.attemptsOf(address) }.getOrNull() }
                if (stored != null) offerLeaseSends(stored, read.params.lastRound)
            }
            .onFailure { notice = AlgorandSend.ownerWords(it, PREPARE_FAILED) }
    }

    // Replace Send reads the send's attempts, the funds and the coins each time it opens, and where each attempt stands: a send that confirmed, or whose
    // last valid round has passed, is offered no replacement. The form starts from the send's last attempt that is not a cancel. A failed read keeps
    // the page, with the words why, so it never stays on "Reading the network".
    LaunchedEffect(step == AlgorandSendStep.ReplaceEdit) {
        val sendId = replaceSendId ?: return@LaunchedEffect
        if (step != AlgorandSendStep.ReplaceEdit || replaceGone != null) return@LaunchedEffect
        val read = withContext(Dispatchers.IO) {
            runCatching { vault?.attempts?.attempts(sendId) }.getOrNull()?.filter { it.account == address && it.chain == TxStore.networkKey(network) }
        }
        val place = read?.let { runCatching { AlgorandReplace.baseOf(it) }.getOrNull() }
        // An opt-in moves no amount, so nothing replaces it (its cancel is not offered either, #2797).
        if (read == null || place == null || read[place].amount?.signum() != 1) {
            replaceGone = PENDING_UNREADABLE
            return@LaunchedEffect
        }
        replaceAttempts = read
        if (!replaceStart) {
            val base = read[place]
            val asset = base.asset!!
            recipient = base.recipient!!
            selectedKey = asset.contract ?: AlgorandAssets.ALGO_KEY
            amount = AlgorandAssets.text(base.amount!!, asset.decimals)
            replaceStart = true
        }
        runCatching {
            withContext(Dispatchers.IO) {
                val now = AlgorandSend.funds(scheduler, network, address)
                val infos = AlgorandAssets.infoIds(now.holdings).associateWith { ChainHoldings.info(scheduler, network, it) }
                // More than one attempt read as confirmed, which one lease cannot hold, is read as confirmed: no replacement is offered.
                val confirmed = try {
                    AlgorandCancel.anyConfirmed(read, AlgorandCancel.landingReads(scheduler, network, read))
                } catch (e: IllegalStateException) {
                    true
                }
                Triple(now, AlgorandAssets.choices(now.holdings, infos), confirmed)
            }
        }.onSuccess { (now, choices, confirmed) ->
            when {
                confirmed -> replaceGone = AlgorandCancel.CONFIRMED
                AlgorandSend.expired(now.params.lastRound, AlgorandPendingSend.slotOf(read).lastValid.toULong()) -> replaceGone = AlgorandPendingSend.ROUND_PASSED
                else -> {
                    funds = now
                    assets = choices
                    notice = null
                }
            }
        }.onFailure { if (it !is CancellationException) notice = AlgorandSend.ownerWords(it, READ_FAILED) }
    }
    // What the form held when a Change on Replace Send left it, so Back from the Recipient or Amount step leaves the replacement as it was.
    var replaceKept by remember { mutableStateOf<Pair<String, String>?>(null) }
    fun leaveReplace(next: AlgorandSendStep) {
        replaceKept = recipient to amount
        notice = null
        if (next == AlgorandSendStep.Amount) amountOpens++
        step = next
    }
    fun backToReplace() {
        replaceKept?.let { (keptRecipient, keptAmount) ->
            recipient = keptRecipient
            amount = keptAmount
        }
        notice = null
        step = AlgorandSendStep.ReplaceEdit
    }

    /** Back to the start of the flow: the recipient of a send, or the Add asset page that an opt-in opened from. */
    fun backToStart() {
        notice = null
        if (optInAssetId == null) step = AlgorandSendStep.Amount else navController.popBackStack()
    }

    /**
     * The plan of the send of a held coin: a payment of ALGO, or a transfer of the asset. The plan is made from the funds read now, not from
     * the read the Amount page took when it opened, so a form left open past the validity window does not plan a transaction the network refuses.
     * The funds of that read replace the page's, whether the plan is made or refused, so the page then shows the fee, Use Max and leftover of the
     * read the plan used.
     */
    fun review() {
        if (loaded == null) return
        if (vault == null) {
            notice = PREPARE_FAILED
            return
        }
        val asset = selected
        val reviewed = amount
        // The send the page shows as chosen, so the plan pays the fee the page shows. A choice restored after the activity was recreated, that a failed
        // read of the stored attempts left unshown, plans a new lease.
        val replaced = replaceSendId ?: leaseSend?.first()?.sendId
        busy = true
        notice = null
        reviewedSlot = null
        scope.launch {
            val name = nameOrAddress(addressNotesOf(recipient, ALGORAND_FAMILY, own, wallet.addressBook), recipient)
            var replacing: List<SendAttempt>? = null
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    // The chosen send's attempts are read from the store now, not from the Amount page's read.
                    replacing = replaced?.let { id -> vault.attempts.attempts(id).filter { it.account == address && it.chain == TxStore.networkKey(network) } }
                    reviewPlan(scheduler, network, address, asset, recipient, amount, wallet.fingerprint, accountIndex, signer, name, replacing)
                }
            }
            busy = false
            outcome.onSuccess { read ->
                reviewedSlot = replacing?.let { attempts -> read.slot?.let { attempts to it } }
                if (replaceSendId != null) replacing?.let { replaceAttempts = it }
                funds = read.funds
                // The page's lease sends follow the same read, so a send the review found past its last valid round is no longer offered or chosen.
                offerLeaseSends(leaseSends.flatten(), read.funds.params.lastRound)
            }
            outcome.mapCatching { read -> read.plan.getOrThrow() }.fold(
                onSuccess = { plan ->
                    notice = null
                    step = AlgorandSendStep.Review(plan)
                },
                onFailure = { error ->
                    notice = AlgorandSend.ownerWords(error, PREPARE_FAILED)
                    refusedAmount = reviewed
                    // A replaced send with an attempt that confirmed is no longer pending: Replace Send shows why, and offers no replacement of it again.
                    if (replaceSendId != null && error.message == AlgorandCancel.CONFIRMED) replaceGone = AlgorandCancel.CONFIRMED
                },
            )
        }
    }

    /**
     * Plans the opt-in [current] again, from the funds read now, in the lease of the pending send [chosen] in the Lease sheet, or in a new lease for null
     * (#3465), as [review] plans a send: in a pending send's lease it takes that send's lease and valid rounds and pays the cancel's fee (Decision
     * 2026-12-10). A plan that cannot be made keeps the review of [current] and the lease the sheet shows, with the words why.
     */
    fun reviewOptIn(current: AsaSendPlan, chosen: String?) {
        val store = vault ?: return
        val asset = selected
        busy = true
        notice = null
        scope.launch {
            var replacing: List<SendAttempt>? = null
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    replacing = chosen?.let { id -> store.attempts.attempts(id).filter { it.account == address && it.chain == TxStore.networkKey(network) } }
                    optInReviewPlan(scheduler, network, address, asset, wallet.fingerprint, accountIndex, signer, replacing)
                }
            }
            busy = false
            outcome.onSuccess { read ->
                funds = read.funds
                offerLeaseSends(leaseSends.flatten(), read.funds.params.lastRound)
            }
            outcome.mapCatching { read -> read.plan.getOrThrow() to read.slot }.fold(
                onSuccess = { (plan, landing) ->
                    reviewedSlot = replacing?.let { attempts -> landing?.let { attempts to it } }
                    leaseSendId = chosen
                    step = AlgorandSendStep.Review(plan)
                },
                onFailure = { error -> notice = AlgorandSend.ownerWords(error, PREPARE_FAILED) },
            )
        }
    }

    /** Leaves a submit that did not send, for the step [unsentExit] picks. The send starts again through [backToStart], so an opt-in leaves the route. */
    fun leaveUnsent(current: AlgorandSendStep.Submit) {
        when (val next = unsentExit(current)) {
            AlgorandSendStep.Amount -> backToStart()
            else -> {
                notice = null
                step = next
            }
        }
    }

    fun confirm(plan: AlgorandSendPlan, cancel: AlgorandPaymentPlan?) {
        val requestId = newRequestId()
        runCatching { AlgorandSend.requestParts(plan, requestId, cancel) }
            .onSuccess { parts ->
                notice = null
                step = AlgorandSendStep.Request(plan, requestId, parts, cancel)
            }
            .onFailure { notice = REQUEST_FAILED }
    }

    /** A scanned recipient fills To. A code that is not an Algorand address keeps the camera on, with the words why. */
    fun onRecipientText(text: String) {
        val trimmed = text.trim()
        if (AlgorandSend.recipientError(trimmed) == null) {
            recipient = trimmed
            recipientStatus = RECIPIENT_HINT
            step = AlgorandSendStep.Recipient
        } else {
            recipientStatus = RECIPIENT_REFUSED
        }
    }

    fun startScan(current: AlgorandSendStep.Request) {
        scan = SignatureScan()
        scanReading = null
        scanNotPart = false
        scanNotice = null
        notice = null
        step = AlgorandSendStep.Scanning(current.plan, current.requestId, current.parts, current.cancel)
    }

    /** Start Scan Again: a new scan of the same reply, on the same page and step (#3695). */
    fun scanAgain() {
        scan = SignatureScan()
        scanReading = null
        scanNotice = null
        scanNotPart = false
    }

    /** The signature is checked before anything is held. A refused signature keeps the scan open, with the words why. */
    fun applySignature(current: AlgorandSendStep.Scanning, ur: UR) {
        val store = vault ?: run {
            scanNotice = PREPARE_FAILED
            return
        }
        scanBusy = true
        scanNotice = SCAN_READ
        val owner = scan
        scope.launch {
            val signed = withContext(Dispatchers.Default) {
                runCatching {
                    AlgorandSend.signed(current.plan, current.requestId, ur, wallet.mayAddSignatureKeys) to
                        AlgorandCancel.signedCancel(current.cancel, current.requestId, ur, System.currentTimeMillis(), wallet.mayAddSignatureKeys)
                }
            }
            scanBusy = false
            // Back, Cancel or Start Scan Again while the reply was checked left this scan: its result is dropped (#3763).
            if (scan !== owner || step !== current) return@launch
            signed.fold(
                onFailure = { error ->
                    scan = SignatureScan()
                    scanReading = null
                    scanNotice = AlgorandSend.ownerWords(error, SIGNATURE_FAILED)
                },
                onSuccess = { (paired, cancel) ->
                    val attempts = store.attempts
                    // A plan in a pending send's lease is planned under that send's ID, which a new send's random ID never is.
                    val kind = if (current.plan.sendId == slotSendId) AttemptKind.REPLACE else AttemptKind.SEND
                    val machine = algorandSubmit(scheduler, paired) { send ->
                        attempts.recordingAlgorandBroadcast(paired.value, selected, kind, presigned = cancel, broadcast = send)
                            .also { txid -> store.txs.recordAlgorandPending(current.plan, selected, txid) }
                    }
                    notice = null
                    step = AlgorandSendStep.Submit(current.plan, current.requestId, current.parts, machine)
                },
            )
        }
    }

    fun onSignatureText(current: AlgorandSendStep.Scanning, text: String) {
        if (scanBusy) return
        val owner = scan
        // A step applies only while this scan page and this scan still show: Back or Cancel during a decode drops it (#3751).
        scanPump.submit(text, isCurrent = { scan === owner && step === current }, decode = { owner.onText(it) }) { result ->
            // A taken part clears the not-part line, as a new code does on Lensly; Ignored changes nothing.
            if (result != SignatureStep.Ignored) scanNotPart = result == SignatureStep.NotPart
            when (result) {
                is SignatureStep.Reading -> {
                    scanReading = ReplyReading(result.received, result.expected)
                }
                is SignatureStep.Complete -> applySignature(current, result.ur)
                SignatureStep.Refused -> {
                    scan = SignatureScan()
                    scanReading = null
                    scanNotice = SIGNATURE_FAILED
                }
                SignatureStep.NotPart, SignatureStep.Ignored -> Unit
            }
        }
    }

    // A debug build can read a fixture in place of the camera, as the other sends do. Release builds have no fixture.
    LaunchedEffect(step) {
        val now = step
        if (now is AlgorandSendStep.Scanning) DebugBtcFixture.take()?.split(' ')?.forEach { onSignatureText(now, it) }
    }

    fun openExplorer(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, NO_BROWSER, Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler {
        when (val current = step) {
            AlgorandSendStep.Recipient -> if (replaceSendId != null) backToReplace() else navController.popBackStack()
            AlgorandSendStep.Reading -> navController.popBackStack()
            AlgorandSendStep.ScanRecipient -> step = AlgorandSendStep.Recipient
            AlgorandSendStep.Amount -> if (replaceSendId != null) backToReplace() else step = AlgorandSendStep.Recipient
            AlgorandSendStep.ReplaceEdit -> navController.popBackStack()
            is AlgorandSendStep.Review -> if (replaceSendId != null) {
                notice = null
                step = AlgorandSendStep.ReplaceEdit
            } else {
                backToStart()
            }
            is AlgorandSendStep.Request -> {
                notice = null
                step = AlgorandSendStep.Review(current.plan)
            }
            is AlgorandSendStep.Scanning -> step = AlgorandSendStep.Request(current.plan, current.requestId, current.parts, current.cancel)
            is AlgorandSendStep.Declined -> navController.popBackStack()
            is AlgorandSendStep.Submit -> when (current.machine.state.value) {
                SubmitState.Submitting -> Unit
                is SubmitState.Sent -> navController.popBackStack()
                else -> leaveUnsent(current)
            }
        }
    }

    val backLabel = navController.backLabel()
    // The cancel the request carries, only when the paired Lensly announced that it signs one (#2806), planned from the read the send's plan used.
    // The review's row and the request take this one object (#3810).
    val reviewed = (step as? AlgorandSendStep.Review)?.plan
    val shownCancel = remember(reviewed, loaded, wallet.signsCancel, slotSendId) {
        reviewed?.let { algorandRequestCancel(it, loaded, wallet.signsCancel, replaces = replaceSendId != null || it.sendId == slotSendId) }
    }
    val alsoSigned = shownCancel?.let { alsoSignedRow(AlgorandFormat.amount(it.fee)) }
    when (val current = step) {
        AlgorandSendStep.Reading -> SendReadingPage(
            title = "Opt In to Asset",
            notice = notice,
            backLabel = backLabel,
            onBack = { navController.popBackStack() },
            onLock = onLock,
        )
        AlgorandSendStep.Recipient -> {
            // The error waits until the owner pauses, so it never shows while the first characters are typed.
            var settled by remember { mutableStateOf("") }
            LaunchedEffect(recipient) {
                delay(SETTLE_MS)
                settled = recipient
            }
            val invalid = settled.isNotBlank() && AlgorandSend.recipientError(settled) != null
            SendRecipientPage(
                value = recipient,
                onValueChange = {
                    recipient = it.trim()
                    notice = null
                },
                error = if (invalid) AlgorandSend.recipientError(settled) else null,
                hint = if (coinOffered) null else notice ?: if (funds != null) COIN_NOT_OFFERED else COIN_READING,
                canContinue = coinOffered && recipient.isNotBlank() && AlgorandSend.recipientError(recipient) == null,
                accounts = algorandOwnChoices(wallet, address),
                addressBook = wallet.addressBook
                    .filter { AlgorandSend.recipientError(it.address) == null }
                    .map { it.sendChoice() },
                onPick = { choice -> recipient = choice.address },
                onScan = {
                    recipientStatus = RECIPIENT_HINT
                    step = AlgorandSendStep.ScanRecipient
                },
                onContinue = {
                    if (replaceSendId != null) {
                        step = AlgorandSendStep.ReplaceEdit
                    } else {
                        amountOpens++
                        step = AlgorandSendStep.Amount
                    }
                },
                backLabel = backLabel,
                offline = offline,
                onBack = { if (replaceSendId != null) backToReplace() else navController.popBackStack() },
                onLock = onLock,
            )
        }
        AlgorandSendStep.ScanRecipient -> RecipientScanScreen(
            status = recipientStatus,
            onText = ::onRecipientText,
            onCancel = { step = AlgorandSendStep.Recipient },
            onStatusHidden = { recipientStatus = RECIPIENT_HINT },
        )
        AlgorandSendStep.Amount -> {
            val notes = remember(recipient, own, wallet.addressBook) { addressNotesOf(recipient, ALGORAND_FAMILY, own, wallet.addressBook) }
            val toName = nameOrAddress(notes, recipient)
            val fee = feeEstimate
            val keep = loaded?.let { AlgorandSend.algoText(it.minimum) }
            SendAmountPage(
                symbol = selected.symbol,
                toTitle = toName,
                toDetail = notes?.let(::notesDetail).orEmpty(),
                toAddress = recipient,
                fromTitle = fromName,
                fromDetail = accountName.line(values.balance ?: "Reading the network"),
                asset = selected.symbol.takeIf { assets.size > 1 },
                onAsset = if (assets.size > 1) { { assetSheet = true } } else null,
                amount = amount,
                onAmount = { amount = it },
                amountError = if (amount == refusedAmount) notice ?: amountError else amountError ?: notice,
                leaves = values.leaves,
                onUseMax = if (maxUnits != null && maxUnits.signum() > 0) {
                    { amount = AlgorandAssets.text(maxUnits, selected.decimals) }
                } else {
                    null
                },
                networkName = networkLabel,
                feeText = if (isAlgo) fee?.let { AlgorandFormat.amount(it) } ?: "Reading the network" else "Shown on review",
                // Replace Send keeps the send's lease, so its Amount step offers no other.
                onFee = if (replaceSendId == null && leaseSends.isNotEmpty() && loaded != null) { { leaseSheet = true } } else null,
                note = keep?.let { "$it ALGO stays reserved" },
                canReview = canReview,
                // In Replace Send the Amount step is one of its Changes, so it goes back to Replace Send, which reviews the replacement.
                onReview = {
                    if (replaceSendId != null) {
                        notice = null
                        step = AlgorandSendStep.ReplaceEdit
                    } else {
                        review()
                    }
                },
                onChangeRecipient = { changeRecipient = true },
                backLabel = backLabel,
                offline = offline,
                onBack = { if (replaceSendId != null) backToReplace() else step = AlgorandSendStep.Recipient },
                onLock = onLock,
                overlayOpen = assetSheet || leaseSheet,
            )
            if (assets.size > 1) {
                SendOptionSheet(
                    visible = assetSheet,
                    heading = "Asset",
                    options = assets.map { SendOption(title = it.symbol, detail = assetDetail(it)) },
                    onPick = { index ->
                        selectedKey = assets[index].key
                        assetSheet = false
                    },
                    onClose = { assetSheet = false },
                )
            }
            loaded?.let { read ->
                AlgorandLeaseChoice(leaseSheet, leaseSends, read.params.lastRound, leaseNotes, leaseSendId, onApply = { chosen -> leaseSendId = chosen }) {
                    leaseSheet = false
                }
            }
            if (changeRecipient) {
                SendChangeRecipientDialog(
                    keepLabel = toName,
                    onChange = {
                        changeRecipient = false
                        recipient = ""
                        step = AlgorandSendStep.Recipient
                    },
                    onKeep = { changeRecipient = false },
                )
            }
        }
        AlgorandSendStep.ReplaceEdit -> {
            val sendAttempts = replaceAttempts
            val notes = remember(recipient, own, wallet.addressBook) { addressNotesOf(recipient, ALGORAND_FAMILY, own, wallet.addressBook) }
            val ready = replaceGone == null && replaceStart && coinOffered && sendAttempts != null && loaded != null
            // The page shows the replacement only in the send's own lease and rounds, at the fee it is planned with: the cancel's (Decision 2026-12-10).
            val view = if (ready && sendAttempts != null && loaded != null) {
                runCatching {
                    val units = AlgorandAssets.units(amount, selected.decimals, selected.symbol)
                    val key = AlgorandSend.recipientKey(recipient)
                    val (name, line) = recipientOf(notes)
                    val shown = AlgorandReplace.Replacement(
                        recipient = recipient,
                        amount = units,
                        symbol = selected.symbol,
                        decimals = selected.decimals,
                        assetId = selected.assetId?.toString(),
                        fee = algorandReplaceFee(sendAttempts, slotAccount, loaded, selected, key, units),
                        slot = AlgorandPendingSend.slotOf(sendAttempts),
                    )
                    AlgorandReplace.viewOf(sendAttempts, shown, networkLabel, review = false, name, line, AlgorandPendingSend.rowsOf(sendAttempts))
                }.getOrNull()
            } else {
                null
            }
            if (view == null) {
                SendReadingPage(
                    title = EvmReplace.TITLE,
                    // A replacement the page cannot show, once everything is read, is said, so the page never stays on "Reading the network".
                    notice = replaceGone ?: notice ?: when {
                        ready -> PENDING_UNREADABLE
                        replaceStart && funds != null && !coinOffered -> COIN_NOT_OFFERED
                        else -> null
                    },
                    backLabel = backLabel,
                    onBack = { navController.popBackStack() },
                    onLock = onLock,
                )
            } else {
                ReplaceEditPage(
                    view = view,
                    onChangeRecipient = { changeRecipient = true },
                    onChangeAmount = { leaveReplace(AlgorandSendStep.Amount) },
                    // Algorand has no fee sheet: the replacement pays the cancel's fee (#2797), so the fee offers no Change.
                    onChangeFee = null,
                    onReview = ::review,
                    canReview = !busy,
                    onExplorer = { txid -> openExplorer(AlgorandSend.explorerUrl(network, txid)) },
                    backLabel = backLabel,
                    offline = offline,
                    onBack = { navController.popBackStack() },
                    onLock = onLock,
                    notice = notice,
                )
            }
            if (changeRecipient) {
                SendChangeRecipientDialog(
                    keepLabel = nameOrAddress(notes, recipient),
                    onChange = {
                        changeRecipient = false
                        leaveReplace(AlgorandSendStep.Recipient)
                        recipient = ""
                    },
                    onKeep = { changeRecipient = false },
                )
            }
        }
        is AlgorandSendStep.Review -> if (replaceSendId != null) {
            val notes = remember(current.plan.toAddress, own, wallet.addressBook) {
                addressNotesOf(current.plan.toAddress, ALGORAND_FAMILY, own, wallet.addressBook)
            }
            val balance = loaded?.balance
            var feeTickedFor by remember { mutableStateOf<AlgorandSendPlan?>(null) }
            val feeRow = balance?.let { algorandFeeConfirm(current.plan, it, feeTickedFor) { ticked -> feeTickedFor = if (ticked) current.plan else null } }
            var bookTicked by remember(current.plan) { mutableStateOf(false) }
            val bookRow = addressBookConfirm(wallet, bookTicked) { bookTicked = it }
            val canShow = balance != null && feeRow?.ticked != false && bookRow?.ticked != false
            val sendAttempts = replaceAttempts
            val view = remember(current.plan, sendAttempts, notes) {
                sendAttempts?.let { attempts ->
                    runCatching {
                        val (name, line) = recipientOf(notes)
                        AlgorandReplace.viewOf(attempts, algorandReplacementOf(current.plan, selected), networkLabel, review = true, name, line, AlgorandPendingSend.rowsOf(attempts))
                    }.getOrNull()
                }
            }
            if (view == null) {
                SendReadingPage(
                    title = EvmReplace.REVIEW_TITLE,
                    notice = PENDING_UNREADABLE,
                    backLabel = backLabel,
                    onBack = { step = AlgorandSendStep.ReplaceEdit },
                    onLock = onLock,
                )
            } else {
                val name = view.recipientName?.let { AnnotatedString(isolated(it)) } ?: nameWithEnds(null, current.plan.toAddress)
                val firstTime = if (view.changedTo != null && isFirstTime(notes)) listOf(FIRST_TIME) else emptyList()
                ReplaceReviewPage(
                    view = view,
                    heading = headingWithRecipient(view.heading, name),
                    warnings = firstTime + lookalikeWarnings(notes),
                    confirms = listOfNotNull(bookRow, feeRow),
                    canShow = canShow,
                    onShow = { if (canShow) confirm(current.plan, shownCancel) },
                    onExplorer = { txid -> openExplorer(AlgorandSend.explorerUrl(network, txid)) },
                    backLabel = backLabel,
                    offline = offline,
                    onBack = {
                        notice = null
                        step = AlgorandSendStep.ReplaceEdit
                    },
                    onLock = onLock,
                    notice = notice,
                )
            }
        } else {
            val optIn = current.plan is AsaSendPlan && current.plan.isOptIn
            val notes = remember(optIn, current.plan.toAddress, own, wallet.addressBook) {
                if (optIn) null else addressNotesOf(current.plan.toAddress, ALGORAND_FAMILY, own, wallet.addressBook)
            }
            val toName = if (optIn) fromName else nameOrAddress(notes, current.plan.toAddress)
            val toAddress = if (optIn) current.plan.fromAddress else current.plan.toAddress
            // The balance of the read the plan used. A review never opens before its read, but without one Show to Lensly stays off.
            val balance = loaded?.balance
            var feeTickedFor by remember { mutableStateOf<AlgorandSendPlan?>(null) }
            val feeRow = balance?.let { algorandFeeConfirm(current.plan, it, feeTickedFor) { ticked -> feeTickedFor = if (ticked) current.plan else null } }
            // An opt-in sends to its own account, which no Address Book check is for.
            var bookTicked by remember(current.plan) { mutableStateOf(false) }
            val bookRow = if (optIn) null else addressBookConfirm(wallet, bookTicked) { bookTicked = it }
            val canShow = balance != null && feeRow?.ticked != false && bookRow?.ticked != false && !busy
            // An opt-in has no Amount page: its review's Network Fee row opens the Lease sheet while a pending send's lease can be taken (#3465,
            // Decision 2026-12-10, #2797 OPEN-3).
            val optInLease = optIn && leaseSends.isNotEmpty() && loaded != null
            // A send placed in a pending send's lease is planned under that send's ID: only then does the review show the card, rows and attempts.
            val slot = remember(reviewedSlot, current.plan, own, wallet.addressBook) {
                algorandSlotReviewOf(reviewedSlot, current.plan.sendId, ZoneId.systemDefault()) { to -> addressNotesOf(to, ALGORAND_FAMILY, own, wallet.addressBook) }
            }
            SendReviewPage(
                heading = algorandReviewHeading(current.plan, selected, notes),
                toTitle = toName,
                toIndex = if (optIn) null else notes?.internal?.placeMark(),
                toDetail = if (optIn) accountName.line("Your account") else notes?.let(::notesDetail).orEmpty(),
                toAddress = toAddress,
                validLine = "Address is valid on $networkLabel",
                firstTime = if (!optIn && isFirstTime(notes)) "First time sending here. Compare every group with where you got it." else null,
                rows = algorandRows(current.plan, selected.symbol, selected.decimals, networkLabel, slot, onFee = if (optInLease) { { leaseSheet = true } } else null) {
                    // Change on the Lease row opens the Lease sheet over the Amount page, where the send is planned again (Decision 2026-12-10); an opt-in
                    // has no Amount page, so its sheet opens over the review, which plans it again (#3465).
                    notice = null
                    if (!optIn) step = AlgorandSendStep.Amount
                    leaseSheet = true
                } + listOfNotNull(alsoSigned),
                warnings = lookalikeWarnings(notes),
                notice = notice,
                onShow = { if (canShow) confirm(current.plan, shownCancel) },
                onEdit = { backToStart() },
                confirms = listOfNotNull(bookRow, feeRow),
                canShow = canShow,
                backLabel = backLabel,
                offline = offline,
                onBack = { backToStart() },
                onLock = onLock,
                overlayOpen = optIn && leaseSheet,
                lenslyShows = algorandReviewHint(current.plan),
                replaces = slot?.card,
                slotAttempts = slot?.attempts,
            )
            val optInPlan = current.plan as? AsaSendPlan
            if (optIn && optInPlan != null) {
                loaded?.let { read ->
                    AlgorandLeaseChoice(leaseSheet, leaseSends, read.params.lastRound, leaseNotes, leaseSendId, onApply = { chosen ->
                        if (chosen != leaseSendId) reviewOptIn(optInPlan, chosen)
                    }) { leaseSheet = false }
                }
            }
        }
        is AlgorandSendStep.Request -> SendShowPage(
            parts = current.parts,
            onNext = { startScan(current) },
            // Replace Send leaves the code for its review: the send it replaces stays pending, so nothing is declined.
            onCancel = { step = if (replaceSendId != null) AlgorandSendStep.Review(current.plan) else AlgorandSendStep.Declined(current.plan) },
            leaveLabel = if (replaceSendId != null) GO_BACK else "Cancel Send",
            backLabel = backLabel,
            offline = offline,
            onBack = {
                notice = null
                step = AlgorandSendStep.Review(current.plan)
            },
            onLock = onLock,
        )
        is AlgorandSendStep.Scanning -> SignatureScanScreen(
            reading = scanReading,
            notice = scanNotice,
            onText = { text -> onSignatureText(current, text) },
            onBack = { step = AlgorandSendStep.Request(current.plan, current.requestId, current.parts, current.cancel) },
            onCancel = { step = if (replaceSendId != null) AlgorandSendStep.Review(current.plan) else AlgorandSendStep.Declined(current.plan) },
            leaveLabel = if (replaceSendId != null) GO_BACK else "Cancel Send",
            backLabel = backLabel,
            onLock = onLock,
            onStartAgain = if (scanNotPart) ({ scanAgain() }) else null,
        )
        is AlgorandSendStep.Declined -> SendDeclinedPage(
            amount = AlgorandAssets.amountText(current.plan, selected.symbol, selected.decimals),
            fromName = fromName,
            backLabel = backLabel,
            onBack = { navController.popBackStack() },
            onLock = onLock,
            fromAddress = current.plan.fromAddress,
        )
        is AlgorandSendStep.Submit -> SignedSendSteps(
            machine = current.machine,
            headline = "Your ${selected.symbol} Is on Its Way",
            amount = AlgorandAssets.amountText(current.plan, selected.symbol, selected.decimals),
            recipient = if (current.plan is AsaSendPlan && current.plan.isOptIn) namedWithAddress(fromName, current.plan.fromAddress) else groupAddress(current.plan.toAddress),
            address = current.plan.toAddress,
            network = networkLabel,
            timing = PENDING_TEXT,
            fromName = fromName,
            fromAddress = current.plan.fromAddress,
            arrival = app.arrivalsOf(session)?.let { arrivals ->
                ArrivalWatch(
                    arrivals = arrivals,
                    network = current.plan.network,
                    arrivedHeadline = if (current.plan is AsaSendPlan && current.plan.isOptIn) null else "Your ${selected.symbol} Has Arrived",
                    read = { txid ->
                        AlgorandSend.landing(scheduler, current.plan.network, txid, current.plan.lastValid)
                            .also { if (it == Landing.LANDED) vault?.txs.recordAlgorandLanded(current.plan, txid) }
                    },
                )
            },
            explorerUrl = { txid -> AlgorandSend.explorerUrl(current.plan.network, txid) },
            onExplorer = { txid -> openExplorer(AlgorandSend.explorerUrl(current.plan.network, txid)) },
            onSent = {},
            onStop = { navController.popBackStack() },
            onDone = { navController.popBackStack() },
            onReview = { leaveUnsent(current) },
            lastChanceSeconds = transactions.lastChanceSeconds,
            backLabel = backLabel,
            offline = offline,
            onLock = onLock,
            onCancel = { algorandCancelRouteOf(walletId, account, current.plan)?.let { navController.navigate(it) } },
            // A send placed in a pending send's lease is planned under that send's ID, so Pending Send opens under the plan's ID (#2764 T6).
            onPendingSend = algorandPendingRouteOf(walletId, account, current.plan)?.let { route -> { navController.navigate(route) } },
            droppedWords = if (current.plan is AsaSendPlan && current.plan.isOptIn) DroppedSend.OPT_IN else DroppedSend.SEND,
        )
    }
}

/**
 * The route that the Cancel This Send row of the sent screen of [plan] opens: the Algorand cancel of its send, from [account] of the wallet [walletId].
 * Null for an opt-in, whose row keeps no action: its cancel would read as a send of 0 of the asset (#2797).
 */
internal fun algorandCancelRouteOf(walletId: String, account: AccountId, plan: AlgorandSendPlan): String? =
    if (plan is AsaSendPlan && plan.isOptIn) null else LumioRoute.algorandCancel(walletId, account, plan.sendId)

/**
 * The route that the Pending Send row of the sent screen of [plan] opens: Pending Send of its send, from [account] of the wallet [walletId] (#2764 T6).
 * Null for an opt-in, which moves no amount and has no cancel or replacement.
 */
internal fun algorandPendingRouteOf(walletId: String, account: AccountId, plan: AlgorandSendPlan): String? =
    if (plan is AsaSendPlan && plan.isOptIn) null else LumioRoute.algorandPendingSend(walletId, account, plan.sendId)

/** What Replace Send shows of [plan], a send of [shown] placed in a pending send's lease: its recipient, amount, fee, lease and rounds. */
internal fun algorandReplacementOf(plan: AlgorandSendPlan, shown: AlgorandAsset): AlgorandReplace.Replacement = AlgorandReplace.Replacement(
    recipient = plan.toAddress,
    amount = plan.amount,
    symbol = shown.symbol,
    decimals = shown.decimals,
    assetId = (plan as? AsaSendPlan)?.assetId?.toString(),
    fee = plan.fee,
    slot = AlgorandSend.attemptSlot(plan),
    baseUnits = AlgorandAssets.baseUnitsText(plan),
)

/**
 * The fee Replace Send shows for a send of [units] of [asset] to [to] from [account], placed in the lease of the pending send whose broadcasts are
 * [send], at [funds]: the fee [algorandReplacePlan] plans it with, the cancel's fee raised to the network's fee for its own size. Throws
 * IllegalArgumentException when the lease cannot be taken.
 */
internal fun algorandReplaceFee(
    send: List<SendAttempt>,
    account: AlgorandSlot.Account,
    funds: AlgorandFunds,
    asset: AlgorandAsset,
    to: ByteArray,
    units: BigInteger,
): BigInteger {
    // The recipient's opt-in is read at review; it does not change the transfer's size, so the fee is the same either way.
    val slotAsset = asset.assetId?.let { id -> AlgorandSlot.Asset(id, asset.held ?: BigInteger.ZERO, recipientOptedIn = true) }
    return AlgorandSlot.replaceFeeOf(send, account, funds, to, units, slotAsset, ReplacementFee.algorandCancelFee(funds.params.minFee, send))
}

/**
 * The wallet of the send and the place of its account in that wallet, read from the [wallets] the vault holds. Null when the wallet is not there or holds
 * no account at that address, so the send loads nothing.
 */
@VisibleForTesting
internal fun loadAlgorandSend(wallets: List<PairedWallet>, walletId: String, account: AccountId): Pair<PairedWallet, Int>? {
    val wallet = wallets.firstOrNull { it.id == walletId } ?: return null
    val accountIndex = WalletAccounts.indexOf(wallet, account) ?: return null
    return wallet to accountIndex
}

/**
 * The assets that [address] has opted in to, zero balances included, so that an opted-in asset is never offered an opt-in. An address the network does not
 * know has opted in to none.
 */
internal suspend fun optedInAssets(scheduler: Scheduler, network: NetworkId, address: String): List<AsaHolding> = try {
    scheduler.run(AsaHoldings(network, address), Priority.FOREGROUND)
} catch (e: ProviderError.NotFound) {
    emptyList()
}

/**
 * The plan of a send of [units] of [asset] to [to] from [account], placed in the lease of the pending send whose broadcasts are [attempts] (#2797): it
 * takes the send's lease and valid rounds and is planned under its ID ([AlgorandSlot.replaceOf]), at the cancel's fee (Decision 2026-12-10,
 * [ReplacementFee.algorandCancelFee]) raised to the network's fee for its own size ([AlgorandSlot.replaceFeeOf]). [reads] says where one transaction ID
 * stands: a send with an attempt that reads as confirmed is refused first, with [AlgorandCancel.CONFIRMED]. Throws IllegalArgumentException with the
 * words why, as [AlgorandSlot.replaceOf] does.
 */
internal suspend fun algorandReplacePlan(
    attempts: List<SendAttempt>,
    account: AlgorandSlot.Account,
    funds: AlgorandFunds,
    asset: AlgorandAsset,
    to: ByteArray,
    units: BigInteger,
    recipientOptedIn: Boolean,
    reads: suspend (String) -> Landing,
): AlgorandSendPlan =
    algorandReplacePlan(attempts, account, funds, asset, to, units, recipientOptedIn, AlgorandSlot.landingOf(attempts, funds.params.lastRound, everyBroadcastStored = false, reads))

/** [algorandReplacePlan] with the send's attempts already read: [landing] is where each attempt stands ([AlgorandSlot.landingOf]). */
internal fun algorandReplacePlan(
    attempts: List<SendAttempt>,
    account: AlgorandSlot.Account,
    funds: AlgorandFunds,
    asset: AlgorandAsset,
    to: ByteArray,
    units: BigInteger,
    recipientOptedIn: Boolean,
    landing: Map<Int, AlgorandSlot.AttemptLanding>,
): AlgorandSendPlan {
    require(AlgorandSlot.AttemptLanding.CONFIRMED !in landing.values) { AlgorandCancel.CONFIRMED }
    val slotAsset = asset.assetId?.let { id -> AlgorandSlot.Asset(id, requireNotNull(asset.held) { AsaSend.NOT_HELD }, recipientOptedIn) }
    val fee = AlgorandSlot.replaceFeeOf(attempts, account, funds, to, units, slotAsset, ReplacementFee.algorandCancelFee(funds.params.minFee, attempts))
    return AlgorandSlot.replaceOf(attempts, account, funds, to, units, slotAsset, fee)
}

/**
 * The fee of an ALGO payment of an amount from [account] to [to], placed in the lease of the pending send whose broadcasts are [send], at [funds]: the
 * fee [algorandReplacePlan] plans it with. Throws IllegalArgumentException when the lease cannot be taken.
 */
internal fun algorandSlotFee(send: List<SendAttempt>, account: AlgorandSlot.Account, funds: AlgorandFunds, to: ByteArray): (BigInteger) -> BigInteger = { units ->
    AlgorandSlot.replaceFeeOf(send, account, funds, to, units, null, ReplacementFee.algorandCancelFee(funds.params.minFee, send))
}

/**
 * What the review of a send placed in the lease of the pending send whose broadcasts are [send] shows of that send (approved frame us-review-algo,
 * #3320): the [card], the [lease] and [rounds] rows, and the [attempts] already sent with the lease.
 */
internal class AlgorandSlotReview(val card: SlotCard, val lease: String, val rounds: String, val attempts: SlotAttempts)

/**
 * The [AlgorandSlotReview] of the pending send whose attempts and landings the review read ([reviewed]), or null when the reviewed plan's [sendId] is
 * not that send's: only a send placed in the pending send's lease is planned under its ID, so a send with a new lease shows no card, rows or list.
 */
internal fun algorandSlotReviewOf(
    reviewed: Pair<List<SendAttempt>, Map<Int, AlgorandSlot.AttemptLanding>>?,
    sendId: String,
    zone: ZoneId,
    notes: (String) -> AddressNotes?,
): AlgorandSlotReview? =
    reviewed?.takeIf { (attempts, _) -> attempts.first().sendId == sendId }?.let { (attempts, landing) -> algorandSlotReview(attempts, landing, zone, notes) }

/**
 * The [AlgorandSlotReview] of the pending send whose broadcasts are [send], each standing as [landing] says at the review's read. The card names the
 * send's newest attempt that is not a cancel, the transaction the new send competes with (as #3253 decided for cancels): its amount, its recipient by
 * the name its [notes] give ([notesName]) or else the short form of the address, its fee and the time it was sent in [zone]. When a name before the one
 * shown looks like part of an address ([nameDropped]), the card's line and the line of each attempt that names the recipient say why first (#3444). With more than one attempt the card counts every signed
 * one and names no amount that reaches a recipient, since any of them can be the one that confirms.
 * Only an attempt the read finds pending is marked "Pending" with the round it can confirm until. A part an attempt does not hold is left out.
 */
internal fun algorandSlotReview(send: List<SendAttempt>, landing: Map<Int, AlgorandSlot.AttemptLanding>, zone: ZoneId, notes: (String) -> AddressNotes?): AlgorandSlotReview {
    val slot = send.first().slot as AttemptSlot.Algorand
    val lease = checkNotNull(slot.lease) { "This send has no lease." }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    val until = roundText(slot.lastValid)
    val newest = AlgorandCancel.sendOf(send) ?: send.maxBy { it.index }
    val what = slotAmountOf(newest)
    val to = slotRecipientOf(newest, notes)
    val title = listOfNotNull("Send", what, to?.let { "to $it" }).joinToString(" ")
    val reaches = if (what != null && to != null) ", and $what reaches $to." else "."
    val card = SlotCard(
        eyebrow = "REPLACES YOUR PENDING SEND · SAME LEASE",
        title = title,
        line = withAddressLikeReason("Attempt ${newest.index + 1} · Fee ${AlgorandFormat.amount(newest.plannedFee)} · sent ${clockOf(newest, zone)}", recipientDropped(newest, notes)),
        sentence = if (send.size == 1) {
            "Both are signed. Only one can confirm, until round $until. If your send confirms first, this one is refused and costs nothing$reaches"
        } else {
            "All ${send.size + 1} are signed. Only one can confirm, until round $until. If one of the others confirms first, this one is refused and costs nothing."
        },
    )
    val attempts = send.map { attempt ->
        val pending = landing[attempt.index] == AlgorandSlot.AttemptLanding.PENDING
        val line = listOfNotNull(slotAmountOf(attempt), slotRecipientOf(attempt, notes)?.let { "to $it" }).joinToString(" ")
        SlotAttempt(
            number = attempt.index + 1,
            kind = if (attempt.kind == AttemptKind.CANCEL) "Cancel" else "Send",
            lines = listOfNotNull(
                line.takeIf { it.isNotEmpty() }?.let { withAddressLikeReason(it, recipientDropped(attempt, notes)) },
                "Fee ${AlgorandFormat.amount(attempt.plannedFee)}",
                "Sent ${clockOf(attempt, zone)} · ${hashLineText(attempt.txid)}",
            ),
            pending = pending,
            until = if (pending) "Can confirm until round $until." else null,
        )
    }
    return AlgorandSlotReview(
        card = card,
        lease = "${AlgorandCancel.leaseStartOf(lease)} …",
        rounds = "${roundText(slot.firstValid)} – $until",
        attempts = SlotAttempts("ALREADY SENT WITH THIS LEASE · ${send.size}", attempts),
    )
}

/** The amount and asset of [attempt], as "250 ALGO", or null when it holds neither. */
private fun slotAmountOf(attempt: SendAttempt): String? {
    val amount = attempt.amount ?: return null
    val asset = attempt.asset ?: return null
    return "${AlgorandAssets.text(amount, asset.decimals)} ${asset.symbol}"
}

/** The recipient of [attempt] by the name its [notes] give ([notesName]), isolated, or else the short form of its address. */
private fun slotRecipientOf(attempt: SendAttempt, notes: (String) -> AddressNotes?): String? =
    attempt.recipient?.let { to -> notes(to)?.let(::notesName)?.takeIf { it.isNotEmpty() }?.let(::isolated) ?: AddressGroups.compact(to) }

/** Whether [attempt] names a recipient whose name before the one shown looks like part of an address ([nameDropped], #3444). */
private fun recipientDropped(attempt: SendAttempt, notes: (String) -> AddressNotes?): Boolean = nameDropped(attempt.recipient?.let(notes))

private fun clockOf(attempt: SendAttempt, zone: ZoneId): String = PENDING_CLOCK.format(Instant.ofEpochMilli(attempt.sentAtMs).atZone(zone))

/**
 * The Lease sheet's row of the pending send whose broadcasts are [send] ([AlgorandSlot.leaseSendsOf]), with the network at [lastRound]: the line
 * ([pendingLeaseLine]) of its newest attempt that is not a cancel ([AlgorandCancel.sendOf], as the cancel review names it, #3360), its recipient named
 * by [names], the start of its lease, its valid rounds, and the sentence on its last valid round, with about how many minutes remain until it at
 * [ROUND_SECONDS] a round.
 */
internal fun pendingLeaseRow(send: List<SendAttempt>, lastRound: Long, zone: ZoneId, notes: (String) -> AddressNotes?): PendingLeaseRow {
    val first = send.first()
    val slot = first.slot as AttemptSlot.Algorand
    val lease = checkNotNull(slot.lease) { "This send has no lease." }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    val minutes = Math.round((slot.lastValid - lastRound) * ROUND_SECONDS / SECONDS_PER_MINUTE).coerceAtLeast(1L)
    return PendingLeaseRow(
        sendId = checkNotNull(first.sendId),
        line = (AlgorandCancel.sendOf(send) ?: first).let { shown -> pendingLeaseLine(shown, shown.recipient?.let(notes), zone) },
        lease = "${AlgorandCancel.leaseStartOf(lease)} …",
        rounds = "${roundText(slot.firstValid)} – ${roundText(slot.lastValid)}",
        note = leaseNote(roundText(slot.lastValid), minutes),
    )
}

/**
 * The line of a pending send in the Lease sheet: its amount and asset, to the name its recipient's [notes] give ([notesName]) or else the short form of
 * its recipient, and the time [attempt] was sent in [zone], as "250 ALGO to Lena Park · sent 14:02". A part the attempt does not hold is left out. When a
 * name before the one shown looks like part of an address ([nameDropped]), the line says why first (#3444).
 */
internal fun pendingLeaseLine(attempt: SendAttempt, notes: AddressNotes?, zone: ZoneId): String {
    val name = notes?.let(::notesName)?.takeIf { it.isNotEmpty() }
    val sent = "sent ${PENDING_CLOCK.format(Instant.ofEpochMilli(attempt.sentAtMs).atZone(zone))}"
    val amount = attempt.amount
    val asset = attempt.asset
    val what = if (amount != null && asset != null) "${AlgorandAssets.text(amount, asset.decimals)} ${asset.symbol}" else null
    val to = attempt.recipient?.let { "to ${name?.let(::isolated) ?: AddressGroups.compact(it)}" }
    val head = listOfNotNull(what, to).joinToString(" ")
    return withAddressLikeReason(if (head.isEmpty()) sent else "$head · $sent", nameDropped(notes))
}

/** A round number as the Lease sheet shows it, in groups of three: "47,812,340". */
private fun roundText(round: Long): String = "%,d".format(Locale.US, round)

private val PENDING_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

/** The time of an Algorand round, in seconds, as the approved designs of #2764 estimate times (2.82 s, dev.algorand.co; spec-round2.md, decision 6). */
internal const val ROUND_SECONDS = 2.82
private const val SECONDS_PER_MINUTE = 60.0

/**
 * The cancel Lensly signs together with [plan] (#2806, [AlgorandCancel.presigned]), planned from [funds], the read the plan used, or null for none. A
 * send placed in a pending send's lease ([replaces]) asks for none: the send it joins has more than its first attempt, and Cancel never uses the stored
 * cancel of such a send ([AlgorandCancel.stored]); it builds the cancel then.
 */
internal fun algorandRequestCancel(plan: AlgorandSendPlan, funds: AlgorandFunds?, signsCancel: Boolean, replaces: Boolean): AlgorandPaymentPlan? =
    if (replaces) null else funds?.let { AlgorandCancel.presigned(plan, it, signsCancel) }

/** A new ID for a sign request: random, so a reply to another request is refused. */
private fun newSendRequestId(): ByteArray = ByteArray(REQUEST_ID_BYTES).also { SecureRandom().nextBytes(it) }

/**
 * The Lease sheet ([AlgorandLeaseSheet]) of the pending sends [leaseSends] whose lease a new transaction can take, with the network at [lastRound], each
 * recipient named by [notes], and [chosen], the send whose lease is taken, or null for a new lease.
 */
@Composable
private fun AlgorandLeaseChoice(
    visible: Boolean,
    leaseSends: List<List<SendAttempt>>,
    lastRound: Long,
    notes: (String) -> AddressNotes?,
    chosen: String?,
    onApply: (String?) -> Unit,
    onClose: () -> Unit,
) {
    val rows = leaseSends.map { send -> pendingLeaseRow(send, lastRound, ZoneId.systemDefault(), notes) }
    AlgorandLeaseSheet(visible = visible, pending = rows, chosen = chosen, onApply = onApply, onClose = onClose)
}

/**
 * The plan of the opt-in of [address] to [asset], from the funds read now (#3465): in a new lease, or with [replacing], the stored attempts of a pending
 * send, in that send's lease ([algorandOptInPlan]), after reading where each attempt stands.
 */
internal suspend fun optInReviewPlan(
    scheduler: Scheduler,
    network: NetworkId,
    address: String,
    asset: AlgorandAsset,
    fingerprint: Long,
    accountIndex: Int,
    signer: ByteArray,
    replacing: List<SendAttempt>?,
): AlgorandReviewRead {
    val assetId = requireNotNull(asset.assetId) { "ALGO needs no opt-in." }
    val funds = AlgorandSend.funds(scheduler, network, address)
    var slot: Map<Int, AlgorandSlot.AttemptLanding>? = null
    val plan = runCatching {
        if (replacing == null) {
            AsaSend.optIn(network, funds, fingerprint, accountIndex, signer, assetId)
        } else {
            val account = AlgorandSlot.Account(network, address, signer, fingerprint, accountIndex)
            val landing = AlgorandSlot.landingOf(replacing, funds.params.lastRound, everyBroadcastStored = false, AlgorandCancel.landingReads(scheduler, network, replacing))
            slot = landing
            algorandOptInPlan(replacing, account, funds, assetId, landing)
        }
    }
    plan.exceptionOrNull()?.let { if (it is CancellationException) throw it }
    return AlgorandReviewRead(funds, plan, slot)
}

/**
 * The opt-in of [account] to [assetId] placed in the lease of the pending send whose broadcasts are [attempts], each standing as [landing] says
 * (#3465): it takes the send's lease and valid rounds and is planned under its ID ([AlgorandSlot.optInOf]), at the cancel's fee (Decision 2026-12-10,
 * [ReplacementFee.algorandCancelFee]) raised to the network's fee for its own size ([AlgorandSlot.replaceFeeOf]). A send with an attempt that reads as
 * confirmed is refused first, with [AlgorandCancel.CONFIRMED]. Throws IllegalArgumentException with the words why.
 */
internal fun algorandOptInPlan(
    attempts: List<SendAttempt>,
    account: AlgorandSlot.Account,
    funds: AlgorandFunds,
    assetId: ULong,
    landing: Map<Int, AlgorandSlot.AttemptLanding>,
): AsaSendPlan {
    require(AlgorandSlot.AttemptLanding.CONFIRMED !in landing.values) { AlgorandCancel.CONFIRMED }
    val optIn = AlgorandSlot.Asset(assetId, BigInteger.ZERO, recipientOptedIn = false)
    val fee = AlgorandSlot.replaceFeeOf(attempts, account, funds, account.signer, BigInteger.ZERO, optIn, ReplacementFee.algorandCancelFee(funds.params.minFee, attempts))
    return AlgorandSlot.optInOf(attempts, account, funds, assetId, fee)
}

/** What a review read: the funds of the account at review, and the plan made from them, or the reason there is none. */
internal class AlgorandReviewRead(val funds: AlgorandFunds, val plan: Result<AlgorandSendPlan>, val slot: Map<Int, AlgorandSlot.AttemptLanding>? = null)

/**
 * The plan of a send of [asset] to [recipient] for [amount], from the funds of [address] read now: the balance, the parameters of the next
 * transaction and the recipient's opt-in. Nothing is taken from the form's read, so the validity window and the balance checks use the network
 * as it is at review. The funds read are returned with the plan, or with the refusal when the balance cannot cover the send, so the Amount page
 * can show the read the plan used. With [replacing], the stored attempts of a pending send, the send is placed in that send's lease
 * ([algorandReplacePlan]).
 * @throws IllegalArgumentException when the recipient or the amount is not valid.
 */
internal suspend fun reviewPlan(
    scheduler: Scheduler,
    network: NetworkId,
    address: String,
    asset: AlgorandAsset,
    recipient: String,
    amount: String,
    fingerprint: Long,
    accountIndex: Int,
    signer: ByteArray,
    recipientName: String = recipient,
    replacing: List<SendAttempt>? = null,
): AlgorandReviewRead {
    val key = AlgorandSend.recipientKey(recipient)
    // The decimals that scale the amount are read again, so a wrong or changed answer refuses the send rather than signing other base units (#3774). A
    // send in a pending send's lease also keeps the decimals that send of the same asset was planned with: Replace Send fills its amount with them (#3780).
    val stored = replacing?.let { attempts -> runCatching { attempts[AlgorandReplace.baseOf(attempts)].asset }.getOrNull() }
        ?.takeIf { asset.assetId != null && it.contract == asset.assetId.toString() }?.decimals
    if (asset.assetId != null && asset.held != null) {
        AlgorandAssets.confirmDecimals(asset, network, ChainHoldings.info(scheduler, network, asset.assetId, fresh = true), stored)
    }
    val units = AlgorandAssets.units(amount, asset.decimals, asset.symbol)
    val funds = AlgorandSend.funds(scheduler, network, address)
    var slot: Map<Int, AlgorandSlot.AttemptLanding>? = null
    val plan = runCatching {
        val recipientOptedIn = asset.assetId?.let { id ->
            AlgorandAssets.optedIn(id, optedInAssets(scheduler, network, AlgorandAccount.addressOf(key)))
        } ?: true
        require(recipientOptedIn) { "$recipientName can't receive ${asset.symbol} yet. They must opt in first." }
        if (replacing == null) {
            AlgorandAssets.plan(asset, network, funds, fingerprint, accountIndex, signer, key, units, recipientOptedIn)
        } else {
            val account = AlgorandSlot.Account(network, address, signer, fingerprint, accountIndex)
            val landing = AlgorandSlot.landingOf(replacing, funds.params.lastRound, everyBroadcastStored = false, AlgorandCancel.landingReads(scheduler, network, replacing))
            slot = landing
            algorandReplacePlan(replacing, account, funds, asset, key, units, recipientOptedIn, landing)
        }
    }
    plan.exceptionOrNull()?.let { if (it is CancellationException) throw it }
    return AlgorandReviewRead(funds, plan, slot)
}

/**
 * The fee confirm of [plan] on the Review page (#1895), or null when its Network Fee needs no tick against [balance], the ALGO balance in microAlgos
 * ([FeeCheck]). Only an ALGO payment is checked against its amount; an asset transfer or opt-in moves another unit. The box is ticked only for the
 * plan [tickedFor] names, so a new plan, with its own fee, clears it.
 */
internal fun algorandFeeConfirm(plan: AlgorandSendPlan, balance: BigInteger, tickedFor: AlgorandSendPlan?, onTick: (Boolean) -> Unit): SendConfirm? {
    val finding = FeeCheck.check(plan.fee, balance, plan.amount.takeIf { plan is AlgorandPaymentPlan }) ?: return null
    val text = FeeCheck.warning("The fee is ${AlgorandFormat.amount(plan.fee)}.", finding, AlgorandFormat.amount(plan.amount), "ALGO")
    return SendConfirm(text, FeeCheck.TICK, FeeCheck.HINT, ticked = tickedFor === plan, onTick = onTick)
}

/**
 * The rows under the recipient on the Review page: the amount, with its base units for an asset the verified list does not hold (#3774), or the
 * asset of an opt-in, then the fee, which [onFee] opens when it is given, the network and the sender. A send in a pending send's lease ([slot]) also
 * shows the Lease, with Change ([onLease]), and the Valid Rounds, each the same as the pending send's.
 */
internal fun algorandRows(
    plan: AlgorandSendPlan,
    symbol: String,
    decimals: Int,
    networkLabel: String,
    slot: AlgorandSlotReview? = null,
    onFee: (() -> Unit)? = null,
    onLease: () -> Unit = {},
): List<SummaryRow> = buildList {
    if (plan is AsaSendPlan && plan.isOptIn) {
        add(SummaryRow("Asset", symbol))
    } else {
        add(SummaryRow("Amount", AlgorandAssets.amountText(plan, symbol, decimals)))
        AlgorandAssets.baseUnitsText(plan)?.let { add(SummaryRow("Base Units", it)) }
        // A symbol does not identify an asset, so the review names it by its ID, as Lensly's does (#4179).
        if (plan is AsaSendPlan) add(SummaryRow("Asset ID", plan.assetId.toString()))
    }
    add(SummaryRow("Network Fee", AlgorandFormat.amount(plan.fee), onClick = onFee))
    slot?.let {
        add(SummaryRow("Lease", it.lease, detail = SAME_AS_PENDING, onChange = onLease))
        add(SummaryRow("Valid Rounds", it.rounds, detail = SAME_AS_PENDING))
    }
    add(SummaryRow("Network", networkLabel))
    add(SummaryRow("From", groupAddress(plan.fromAddress)))
}

/** The balance the Amount page shows for [asset]: ALGO's balance, or the asset's held amount. Null until the network has been read, or when the asset is not held. */
private fun balanceText(funds: AlgorandFunds?, asset: AlgorandAsset): String? = when {
    funds == null -> null
    asset.assetId == null -> "${AlgorandFormat.amount(funds.balance)} available"
    else -> asset.held?.let { "${AlgorandAssets.text(it, asset.decimals)} ${asset.symbol} available" }
}

/**
 * What the Amount page shows from [funds] for a send of [amount] in [selected] to [to]: the fee of an ALGO send ([fee]), the most that can be sent,
 * which Use Max fills ([max]), what an ALGO send leaves after its fee ([leaves]), and the balance line ([balance]). Each is null until the funds are
 * read, or when it does not apply. An asset's most is what the account holds, never more than a transaction carries.
 */
internal class AlgorandAmountValues(val fee: BigInteger?, val max: BigInteger?, val leaves: String?, val balance: String?)

/**
 * The values of the Amount page, all from the one read [funds], so the fee, Use Max and leftover never mix two reads. [slotFee], when the send is placed
 * in a pending send's lease, is the fee of an ALGO payment of an amount there ([algorandSlotFee]); else the fee is the network's for a new send.
 */
internal fun algorandAmountValues(
    funds: AlgorandFunds?,
    signer: ByteArray,
    to: ByteArray?,
    amount: String,
    selected: AlgorandAsset,
    slotFee: ((BigInteger) -> BigInteger)? = null,
): AlgorandAmountValues {
    val isAlgo = selected.assetId == null
    val fee = if (funds != null && to != null && isAlgo) {
        runCatching { slotFee?.invoke(typedOrOne(amount)) ?: algorandAmountFee(funds, signer, to, amount) }.getOrNull()
    } else {
        null
    }
    val max = when {
        funds == null -> null
        isAlgo && slotFee != null -> runCatching { AlgorandSend.maxSendable(funds, slotFee) }.getOrNull()
        isAlgo -> to?.let { AlgorandSend.maxSendable(funds, signer, it) }
        else -> selected.held?.min(AlgorandSend.SIGNED_LIMIT)
    }
    val leaves = if (funds != null && fee != null) {
        runCatching { AlgorandAssets.units(amount, selected.decimals, selected.symbol) }.getOrNull()
            ?.let { typed -> (funds.balance - typed - fee).takeIf { it.signum() >= 0 } }
            ?.let { "Leaves ${AlgorandFormat.amount(it)} after the fee" }
    } else {
        null
    }
    return AlgorandAmountValues(fee, max, leaves, balanceText(funds, selected))
}

/** The balance an asset row of the Amount page shows, or that it is the native coin. */
private fun assetDetail(asset: AlgorandAsset): String = when (val held = asset.held) {
    null -> if (asset.assetId == null) "Native Coin" else "No balance on this address"
    else -> "Balance ${AlgorandAssets.text(held, asset.decimals)} ${asset.symbol}"
}

/**
 * The fee the Amount page shows for an ALGO send of the amount typed as [amount]: the fee of that amount, which the signed transaction carries, since
 * the size of the transaction and so its fee grow with the amount. The amount is read as the review reads it, with [AlgorandAssets.units], so the fee
 * shown is the fee of the plan that is signed. Before an amount is typed, and for text that does not parse, the fee of 1 microAlgo is shown.
 */
@VisibleForTesting
internal fun algorandAmountFee(funds: AlgorandFunds, signer: ByteArray, to: ByteArray, amount: String): BigInteger =
    AlgorandSend.estimateFee(funds, signer, to, typedOrOne(amount))

/** The microAlgos [amount] names, read as the review reads it, or 1 before an amount is typed and for text that does not parse. */
private fun typedOrOne(amount: String): BigInteger =
    runCatching { AlgorandAssets.units(amount, AlgorandAssets.native.decimals, AlgorandAssets.native.symbol) }.getOrDefault(BigInteger.ONE)

/** The reason [text] cannot be sent in [asset], given the most that can be: null when it can, or when nothing is typed yet. */
internal fun amountError(text: String, asset: AlgorandAsset, max: BigInteger?): String? {
    if (text.isBlank()) return null
    val units = runCatching { AlgorandAssets.units(text, asset.decimals, asset.symbol) }.getOrElse { return it.message ?: "Enter an amount in ${asset.symbol}." }
    if (max != null && units > max) return "More than your available ${AlgorandAssets.text(max, asset.decimals)} ${asset.symbol}"
    return null
}

/**
 * Stores the broadcast of an Algorand send: its lease and valid rounds as the slot, and what it moves and to whom. An asset transfer's asset is the asset,
 * by its ID, named as [shown] names it; it is left out when [shown] is another coin than the one the plan moves. [kind] is the attempt's kind: a send,
 * or a cancel or a replacement placed in the send's slot. [presigned], the cancel Lensly signed with the send, is kept in the attempt and not broadcast
 * (#2806). [raw], the signed bytes of the attempt, is kept so Pending Send can send them again once no provider holds them (#3422). A send that already
 * holds an attempt of [txid] (a retry of the same bytes after an unknown outcome) keeps that one.
 */
internal suspend fun TxAttemptStore.recordAlgorandBroadcast(
    plan: AlgorandSendPlan,
    shown: AlgorandAsset,
    txid: String,
    kind: AttemptKind = AttemptKind.SEND,
    presigned: AlgorandSignedCancel? = null,
    raw: ByteArray? = null,
) {
    afterBroadcast {
        if (attempts(plan.sendId).any { it.txid == txid }) return@afterBroadcast
        val slot = AlgorandSend.attemptSlot(plan)
        val asset = algorandTxAssetOf(plan, shown)
        recordBroadcast(
            plan.sendId, plan.fromAddress, plan.network, txid, plan.fee, slot, kind,
            amount = plan.amount, asset = asset, recipient = plan.toAddress, feeDetail = AttemptFeeDetail.Algorand,
            presignedCancel = presigned?.let(AlgorandCancel::presignedCancelOf), raw = raw,
        )
    }
}

/**
 * Sends [sent], a signed Algorand transaction, with [broadcast], and stores it as [recordAlgorandBroadcast] does, under the ID of its own bytes and with
 * them, once the network took it or may hold it after an unknown outcome, as an EVM send is stored ([EvmOwnPending.recordingBroadcast], #3422): a later
 * cancel or replacement then counts it, and Pending Send can send it again. A refusal stores nothing, and so does a broadcast that never left.
 */
internal suspend fun TxAttemptStore.recordingAlgorandBroadcast(
    sent: AlgorandSignedSend,
    shown: AlgorandAsset,
    kind: AttemptKind = AttemptKind.SEND,
    presigned: AlgorandSignedCancel? = null,
    broadcast: suspend () -> String,
): String = EvmOwnPending.recordingBroadcast(
    record = {
        val txid = AlgoSignedTxn.txid(sent.plan.txnBytes)
        recordAlgorandBroadcast(sent.plan, shown, txid, kind, presigned, AlgoSignedTxn.assemble(sent.plan.txnBytes, sent.signature))
    },
    broadcast = broadcast,
)

/** What [plan] moves, as a row names it: the asset [shown] names when it is the plan's, or ALGO; null when [shown] is another coin than the plan's. */
private fun algorandTxAssetOf(plan: AlgorandSendPlan, shown: AlgorandAsset): TxAsset? = when (plan) {
    is AsaSendPlan -> shown.takeIf { it.assetId == plan.assetId }
        ?.let { TxAsset(contract = plan.assetId.toString(), symbol = it.symbol, name = it.symbol, decimals = it.decimals) }
    else -> TxAsset(contract = null, symbol = AlgorandAssets.native.symbol, name = "Algorand", decimals = AlgorandAssets.native.decimals)
}

/**
 * Writes the pending row of the Algorand send [txid] of [plan] once the network takes it, as [recordEvmPending] does on EVM, so the Activity tab and the
 * transaction page show it, with its Pending Send card, before the indexer lists it. The row's id is the one the history gives the confirmed transaction,
 * so the history's row replaces it; the history also ends it Not Sent once the indexer has read past its last valid round. A row that is no longer
 * pending is left as it is. History only: a failure to store it is dropped.
 */
internal suspend fun TxStore?.recordAlgorandPending(plan: AlgorandSendPlan, shown: AlgorandAsset, txid: String, nowMs: Long = System.currentTimeMillis()) {
    val store = this ?: return
    afterBroadcast {
        val asset = algorandTxAssetOf(plan, shown) ?: return@afterBroadcast
        val id = txIdOf(plan.network, txid)
        if (store.tx(plan.fromAddress, id)?.let { it.status != TxStatus.PENDING } == true) return@afterBroadcast
        val self = plan.toAddress == plan.fromAddress
        val row = LumioTx(
            id = id,
            network = plan.network,
            account = plan.fromAddress,
            hash = txid,
            timestampMs = nowMs,
            asset = asset,
            amount = plan.amount,
            direction = if (self) TxDirection.SELF else TxDirection.OUT,
            fee = null,
            counterparty = if (self) null else plan.toAddress,
            status = TxStatus.PENDING,
            confirmations = 0L,
            inputData = null,
            memo = null,
        )
        store.put(listOf(row))
    }
}

/**
 * Ends the pending row of the Algorand send [txid] of [plan] once the send's watch sees it confirmed: confirmed, with the fee the plan pays, and not
 * final yet (no confirmations), so the history's row, which names its round, replaces it. A row that is not pending is left as it is.
 */
internal suspend fun TxStore?.recordAlgorandLanded(plan: AlgorandSendPlan, txid: String) {
    val store = this ?: return
    afterBroadcast {
        val id = txIdOf(plan.network, txid)
        val row = store.tx(plan.fromAddress, id)?.takeIf { it.status == TxStatus.PENDING } ?: return@afterBroadcast
        store.put(listOf(row.copy(status = TxStatus.CONFIRMED, fee = plan.fee, confirmations = 0L)))
    }
}

/** The hint above Show to Lensly on the review of [plan]: what Lensly's review of it shows next, the asset and fee of an opt-in (#3280). */
internal fun algorandReviewHint(plan: AlgorandSendPlan): String = if (plan is AsaSendPlan && plan.isOptIn) OPT_IN_HINT else SAME_AMOUNT_HINT

/**
 * The heading of an Algorand review: the opt-in question for [asset], or the send of its amount to the recipient [notes] name, with no sending
 * account ([sendHeading]).
 */
internal fun algorandReviewHeading(plan: AlgorandSendPlan, asset: AlgorandAsset, notes: AddressNotes?): AnnotatedString =
    if (plan is AsaSendPlan && plan.isOptIn) {
        AnnotatedString("Opt In to ${asset.symbol} (ASA ${asset.assetId})?")
    } else {
        sendHeading(AlgorandAssets.amountText(plan, asset.symbol, asset.decimals), nameWithEnds(notes, plan.toAddress))
    }
