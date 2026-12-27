package app.lumio.send.solana

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import app.airvault.core.model.AccountId
import app.airvault.core.model.AddressGroups
import app.lensly.DebugBtcFixture
import app.lensly.app.AddressNotes
import app.lensly.app.SOLANA_FAMILY
import app.lensly.app.VaultGate
import app.lensly.app.addressNotesOf
import app.lensly.app.isolated
import app.lensly.app.placeMark
import app.lensly.app.withAddressLikeReason
import app.lensly.core.solana.SolanaNonce
import app.lensly.core.solana.SolanaTokenAccounts
import app.lensly.core.wallet.toHex
import app.lensly.ui.components.groupAddress
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.FIRST_TIME
import app.lumio.LocalSendStartKey
import app.lumio.PENDING_UNREADABLE
import app.lumio.headingWithRecipient
import app.lumio.recipientOf
import app.lumio.scan.rememberScanPump
import app.lumio.transactions.EvmPendingSend
import app.lumio.transactions.EvmReplace
import app.lumio.transactions.ReplaceView
import app.lumio.transactions.SolanaPendingSend
import app.lumio.transactions.SolanaReplace
import app.lumio.ui.send.GO_BACK
import app.lumio.ui.send.ReplaceEditPage
import app.lumio.ui.send.ReplaceReviewPage
import app.lumio.ui.send.SendReadingPage
import app.lumio.LumioApp
import app.lumio.LumioRoute
import app.lumio.LumioVault
import app.lumio.backLabel
import app.lumio.chains.ChainHoldings
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.RentExemptMinimum
import app.lumio.data.provider.SolanaAccountRead
import app.lumio.data.provider.SplTokenBalances
import app.lumio.data.provider.solana.SOLANA_DEVNET
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.data.rpc.JsonRpc
import app.lumio.data.sched.Priority
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxStore
import app.lumio.data.tx.afterBroadcast
import app.lumio.data.tx.recordBroadcast
import app.lumio.evm.EvmOwnPending
import app.lumio.evm.SignatureScan
import app.lumio.evm.SignatureStep
import app.lumio.network.NetworkMode
import app.lumio.notesDetail
import app.lumio.isFirstTime
import app.lumio.addressBookConfirm
import app.lumio.lookalikeWarnings
import app.lumio.nameDropped
import app.lumio.nameOrAddress
import app.lumio.nameWithEnds
import app.lumio.notesName
import app.lumio.onVault
import app.lumio.pair.PairedWallet
import app.lumio.pair.PairedWallets
import app.lumio.pair.ownAccountsOf
import app.lumio.rememberTransactions
import app.lumio.send.ArrivalWatch
import app.lumio.send.Landing
import app.lumio.send.NO_LONGER_SENDABLE
import app.lumio.send.SubmitFailure
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import app.lumio.send.notSentWords
import app.lumio.send.sendAccountNameOf
import app.lumio.send.sendHeading
import app.lumio.send.solanaOwnChoices
import app.lumio.ui.send.RECIPIENT_SCAN_HINT
import app.lumio.ui.send.RecipientScanScreen
import app.lumio.ui.send.SendAmountPage
import app.lumio.ui.send.SendChangeRecipientDialog
import app.lumio.ui.send.sendChoice
import app.lumio.ui.send.SendDeclinedPage
import app.lumio.ui.send.SendOption
import app.lumio.ui.send.SendOptionSheet
import app.lumio.ui.send.SendRecipientPage
import app.lumio.ui.send.SAME_AMOUNT_HINT
import app.lumio.ui.send.TOKEN_SEND_HINT
import app.lumio.ui.send.SendReviewPage
import app.lumio.ui.send.SendShowPage
import app.lumio.ui.scan.ReplyReading
import app.lumio.ui.send.SignatureScanScreen
import app.lumio.ui.send.DroppedSend
import app.lumio.ui.send.SignedSendSteps
import app.lumio.ui.send.PendingNonceRow
import app.lumio.ui.send.SolanaFeeSheet
import app.lumio.ui.send.SummaryRow
import app.lumio.ui.send.alsoSignedRow
import app.lumio.ui.send.rememberSendOffline
import app.lumio.wallets.WalletAccounts
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Base58
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The steps of a Solana send, in the order the owner goes through them. */
internal sealed interface SolanaSendStep {
    data object Recipient : SolanaSendStep

    /** The camera reads a recipient: an address, or a `solana:` link that holds one. */
    data object ScanRecipient : SolanaSendStep

    data object Amount : SolanaSendStep

    /** Replace Send (#2764 T5): the replacement of a pending send, prefilled from it, with its recipient, amount and fee to change. */
    data object ReplaceEdit : SolanaSendStep

    /** The plan of the send. [newTokenAccountRent] is the rent the recipient's new token account takes, or 0 when the account exists already. */
    class Review(val plan: SolanaSendPlan, val newTokenAccountRent: Long = 0L) : SolanaSendStep

    /** The one-time setup of offline signing: the nonce account to create, and the rent paid into it. Shown before Lensly signs the setup. */
    class SetupReview(val nonceAccount: String, val rentLamports: Long) : SolanaSendStep

    /**
     * A request for Lensly to sign, as shown. [plan] and [parts] stay as they are while it is on screen: Lensly's answer is checked against the request ID
     * of [plan], so a request that changed under the owner would refuse the answer to the one they scanned. [setup] is true for the one-time setup.
     * [cancel] is the cancel Lensly signs with the send, which [parts] carries (#2806), or null when the request carries none.
     */
    class Request(val plan: SolanaSendPlan, val parts: List<String>, val setup: Boolean = false, val cancel: SolanaSendPlan? = null) : SolanaSendStep

    class Scanning(val plan: SolanaSendPlan, val parts: List<String>, val setup: Boolean = false, val cancel: SolanaSendPlan? = null) : SolanaSendStep

    /** The owner ended the send before Lensly's signature was scanned, so nothing reached Lumio. */
    class Declined(val plan: SolanaSendPlan) : SolanaSendStep

    /** The signed transaction, held in memory until the owner submits it. Leaving the screen discards it. [setup] is true for the one-time setup. */
    class Submit(
        val plan: SolanaSendPlan,
        val parts: List<String>,
        val machine: SubmitMachine<*, String>,
        val setup: Boolean = false,
        val cancel: SolanaSendPlan? = null,
    ) : SolanaSendStep
}

private const val RECIPIENT_HINT = "Point the camera at a Solana address or a solana: link."
private const val SCAN_READ = "Signature read. Check the transaction, then send it."
private const val PREPARE_FAILED = "The send could not be prepared. Try again."
private const val REQUEST_FAILED = "The sign request could not be made. Try again."
private const val SIGNATURE_FAILED = "That code could not be used. Scan the signature again."
private const val BROADCAST_FAILED = "The transaction could not be sent. Check the balance, then try again."
private const val NETWORK_FAILED = "The Solana network could not be read. Try again."
private const val NO_BROWSER = "No browser can open the explorer."
internal const val SETUP_SIGN_TEXT = "One-time setup. Sign and scan back within about a minute."
private const val SETUP_DONE = "Offline signing is set up. Review the send again to sign it."
private const val SETUP_PENDING = "The setup is not confirmed yet. Review the send again in a minute."
private const val SETUP_FAILED = "The setup did not go through. Start it again from the send."
private const val SETTLE_MS = 700L
private const val COIN_READING = "Reading the coin to send."
private const val COIN_NOT_OFFERED = "This token cannot be sent from here."

/**
 * A Solana send from one paired account, which is fixed: the recipient, the amount, the review, the request that Lensly signs, the scan of its answer, and
 * the transaction that is sent, whose status is read after it. [walletId] and [accountId] name the account of the wallet, and [mode] picks the devnet or
 * mainnet-beta side. The coin is SOL, or an SPL token of the account, and the send starts on the coin with the key [startKey]: it holds the recipient page
 * until that coin is offered, so it never starts on another coin. Lumio holds no wallet key. It builds the transfer from public reads, and it broadcasts only
 * a signature that Lensly made for that message, after the signature has been checked against the account's public key.
 *
 * With [replaceSendId] it is Replace Send of that pending send (#2764 T5; frames redit-sol, rreview-sol): it starts on Replace Send, prefilled from the
 * send's last attempt that is not a cancel, and a replacement is planned only at the nonce value the send's attempts name, so it can never go out as a
 * send of its own at a newer nonce. Its broadcast is stored as the send's next attempt, of the kind REPLACE.
 */
@Composable
internal fun SolanaSendRoute(
    navController: NavHostController,
    gate: VaultGate,
    walletId: String,
    accountId: AccountId,
    mode: NetworkMode,
    onLock: () -> Unit,
    startKey: String = SolanaAssets.SOL_KEY,
    io: CoroutineContext = Dispatchers.IO,
    replaceSendId: String? = null,
) {
    LocalSendStartKey.current?.invoke("solana", startKey)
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
    val scheduler = remember(session) { app.nativeSchedulerFor(session) }
    val network = if (mode == NetworkMode.TESTNET) SOLANA_DEVNET else SOLANA_MAINNET
    // The paired wallet, whose accounts and Address Book the recipient page offers and whose Address Book the send names its recipients from.
    val wallets by produceState<List<PairedWallet>>(initialValue = emptyList(), session) {
        value = onVault(emptyList()) { PairedWallets.list(session) }
    }
    val paired = wallets.firstOrNull { it.id == walletId }
    // The account N of the wallet, from the public key the pairing holds. Its private key stays with Lensly. It comes from the same read as [paired],
    // so the send never waits on a second read that may fail (#3159 review).
    val account = remember(wallets, walletId, accountId) { loadSolanaSend(wallets, walletId, accountId) }
    val addressBook = paired?.addressBook.orEmpty()
    val own = remember(wallets) { ownAccountsOf(wallets) }

    var step by remember { mutableStateOf<SolanaSendStep>(if (replaceSendId != null) SolanaSendStep.ReplaceEdit else SolanaSendStep.Recipient) }
    var recipient by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    // The coin the send moves, by its key: SOL, or the mint of a token. It is saved, so that a rotation keeps the owner's choice.
    var selectedKey by rememberSaveable { mutableStateOf(startKey) }
    var assets by remember { mutableStateOf(listOf(SolanaAssets.native)) }
    var coinsRead by remember { mutableStateOf(false) }
    var assetSheet by remember { mutableStateOf(false) }
    var changeRecipient by remember { mutableStateOf(false) }
    var balance by remember { mutableStateOf<BigInteger?>(null) }
    // The rent of the one-time setup while the account has no nonce account, or null once it has one. Use Max keeps it back from the balance.
    var setupRent by remember { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var recipientStatus by remember { mutableStateOf(RECIPIENT_HINT) }
    var scan by remember { mutableStateOf(SignatureScan()) }
    val scanPump = rememberScanPump()
    var scanReading by remember { mutableStateOf<ReplyReading?>(null) }
    // True while the scan read a code that is not part of the reply being read: the scan page says so, with Start Scan Again (#3695).
    var scanNotPart by remember { mutableStateOf(false) }
    var scanNotice by remember { mutableStateOf<String?>(null) }
    var scanBusy by remember { mutableStateOf(false) }
    var sentSignature by remember { mutableStateOf<String?>(null) }
    // The Priority Fee switch of the fee sheet. It is saved, so that a rotation keeps the owner's choice.
    var priorityFee by rememberSaveable { mutableStateOf(false) }
    var feeSheet by remember { mutableStateOf(false) }
    // The pending attempt of this account whose nonce value the send names, read with the nonce account. The fee sheet says this send takes its place.
    var reused by remember { mutableStateOf<SendAttempt?>(null) }
    // How many times the Amount page was opened from the recipient page. Each opening reads the balance again.
    var amountOpens by remember { mutableStateOf(0) }

    // The chosen coin is offered once the account's coins are read. Until then, and for a token that the send does not offer, the send goes no further.
    val coinOffered = assets.any { it.key == selectedKey }
    val selected = assets.firstOrNull { it.key == selectedKey } ?: SolanaAssets.native
    val token = selected.token
    val balanceText: String? = if (token == null) {
        balance?.let { "${SolanaSendInput.format(it)} SOL" }
    } else {
        "${SolanaAssets.text(token.amount, selected.decimals)} ${selected.symbol}"
    }
    val maxText: String? = if (token == null) {
        balance?.let { SolanaSend.maxLamports(it, priorityFee, setupRent) }?.let { SolanaSendInput.format(BigInteger.valueOf(it)) }
    } else {
        SolanaAssets.text(token.amount, selected.decimals)
    }
    val networkLabel = solanaNetworkName(network)
    val feeText = "${SolanaSendInput.format(BigInteger.valueOf(SOLANA_FEE_LAMPORTS))} SOL"

    /** The nonce path of [from], or null when the chain cannot be read or its nonce account cannot be used. */
    suspend fun noncePathOf(from: SolanaSendAccount): SolanaNoncePath? = runCatching {
        val state = scheduler.run(SolanaAccountRead(network, Base58.encode(SolanaNonce.accountOf(from.key))), Priority.FOREGROUND)
        SolanaSend.noncePath(state, from.key)
    }.getOrNull()

    /** The rent of the one-time setup while [path] is the setup, or null once the account has a nonce account or when the chain cannot be read. */
    suspend fun setupRentOf(path: SolanaNoncePath?): Long? = if (path != SolanaNoncePath.Setup) {
        null
    } else {
        runCatching { scheduler.run(RentExemptMinimum(network, SolanaNonce.ACCOUNT_BYTES), Priority.FOREGROUND) }.getOrNull()
    }

    // The balance, the coins, the setup's rent and a pending send that names the same nonce are read once the account is known: SOL, then the SPL tokens
    // that the account holds. A failed token read leaves SOL alone.
    LaunchedEffect(account) {
        val from = account ?: return@LaunchedEffect
        val attempts = vault?.attempts
        val read = withContext(io) {
            val sol = runCatching { scheduler.run(NativeBalance(network, from.address), Priority.FOREGROUND) }.getOrNull()
            val tokens = runCatching { scheduler.run(SplTokenBalances(network, from.address), Priority.FOREGROUND) }.getOrDefault(emptyList())
            Triple(sol, SolanaAssets.choices(tokens, ChainHoldings.solanaNames(app)), noncePathOf(from))
        }
        val path = read.third
        // Once the Amount page has opened, its read (or a review's) holds the balance and the setup's rent, and this older read does not replace them.
        if (amountOpens == 0) balance = read.first
        assets = read.second
        val rent = withContext(io) { setupRentOf(path) }
        if (amountOpens == 0) setupRent = rent
        reused = withContext(io) {
            runCatching { attempts?.attemptsOf(from.address) }.getOrNull()?.let { reusedNonceAttempt(it, (path as? SolanaNoncePath.Durable)?.nonceValue) }
        }
        coinsRead = true
    }

    // The balance and the setup's rent are read again each time the Amount page opens from the recipient page, so that the page and its Use Max never
    // work from a read older than the page. Until the read lands the page shows no balance and offers no Use Max; a read that lands clears the words of an
    // earlier failure. A review stores the read it used.
    LaunchedEffect(account, amountOpens) {
        val from = account ?: return@LaunchedEffect
        if (amountOpens == 0) return@LaunchedEffect
        balance = null
        val read = withContext(io) {
            runCatching { scheduler.run(NativeBalance(network, from.address), Priority.FOREGROUND) to setupRentOf(noncePathOf(from)) }
        }
        read.onSuccess { (sol, rent) ->
            balance = sol
            setupRent = rent
            notice = null
        }.onFailure { if (it !is CancellationException) notice = NETWORK_FAILED }
    }

    // Replace Send (#2764 T5): the attempts of the send it replaces, oldest first, read once the account is known. The form starts from the send's last
    // attempt that is not a cancel, with the Priority Fee switch on, as the cancel starts (Solana has no replacement minimum). A send whose nonce account
    // no longer holds its nonce value is no longer pending, and no replacement of it is offered.
    var replaceAttempts by remember { mutableStateOf<List<SendAttempt>?>(null) }
    var replaceGone by remember { mutableStateOf<String?>(null) }
    var replaceStart by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(account) {
        val from = account ?: return@LaunchedEffect
        val sendId = replaceSendId ?: return@LaunchedEffect
        val read = withContext(io) {
            runCatching { vault?.attempts?.attempts(sendId) }.getOrNull()
                ?.filter { it.account == from.address && it.chain == TxStore.networkKey(network) }
        }
        val place = read?.let { runCatching { SolanaReplace.baseOf(it) }.getOrNull() }
        if (read == null || place == null) {
            replaceGone = PENDING_UNREADABLE
            return@LaunchedEffect
        }
        val held = withContext(io) { (noncePathOf(from) as? SolanaNoncePath.Durable)?.nonceValue?.toHex() }
        if (held != null && held != SolanaPendingSend.nonceOf(read)) {
            replaceGone = EvmPendingSend.USED_BODY
            return@LaunchedEffect
        }
        replaceAttempts = read
        if (!replaceStart) {
            val base = read[place]
            val asset = base.asset!!
            recipient = base.recipient!!
            selectedKey = asset.contract ?: SolanaAssets.SOL_KEY
            amount = if (asset.contract == null) SolanaSendInput.format(base.amount!!) else SolanaAssets.text(base.amount!!, asset.decimals)
            priorityFee = true
            replaceStart = true
        }
    }
    // What the form held when a Change on Replace Send left it, so Back from the Recipient or Amount step leaves the replacement as it was.
    var replaceKept by remember { mutableStateOf<Pair<String, String>?>(null) }
    fun leaveReplace(next: SolanaSendStep) {
        replaceKept = recipient to amount
        if (next == SolanaSendStep.Amount) {
            balance = null
            amountOpens++
        }
        step = next
    }
    fun backToReplace() {
        replaceKept?.let { (keptRecipient, keptAmount) ->
            recipient = keptRecipient
            amount = keptAmount
        }
        notice = null
        step = SolanaSendStep.ReplaceEdit
    }

    /**
     * The plan of the send of the selected coin. A send names the account's nonce, and until the account has a nonce account the one-time setup comes
     * first. A token send opens the recipient's token account for the mint when it has none, and that account pays its rent. The balance and the
     * setup's rent of the read the plan used replace the page's, whether the plan is made or refused, so the page's Use Max then comes from that read.
     */
    fun review() {
        if (vault == null) {
            notice = PREPARE_FAILED
            return
        }
        val from = account ?: return
        val asset = selected
        val priority = priorityFee
        busy = true
        notice = null
        scope.launch {
            val outcome = withContext(io) {
                runCatching {
                    val to = SolanaSendInput.recipient(recipient)
                    val units = if (asset.token == null) {
                        BigInteger.valueOf(SolanaSendInput.lamports(amount))
                    } else {
                        SolanaSendInput.tokenUnits(amount, asset.decimals)
                    }
                    val available = scheduler.run(NativeBalance(network, from.address), Priority.FOREGROUND)
                    val nonceAccount = SolanaNonce.accountOf(from.key)
                    val state = scheduler.run(SolanaAccountRead(network, Base58.encode(nonceAccount)), Priority.FOREGROUND)
                    val path = SolanaSend.noncePath(state, from.key)
                    val setup = if (path == SolanaNoncePath.Setup) scheduler.run(RentExemptMinimum(network, SolanaNonce.ACCOUNT_BYTES), Priority.FOREGROUND) else null
                    // A replacement reads the send's attempts again with the nonce, so its review counts every attempt out now (a cancel sent since).
                    val stored = replaceSendId?.let { sendId ->
                        vault.attempts.attempts(sendId).filter { it.account == from.address && it.chain == TxStore.networkKey(network) }
                    }
                    SolanaReviewRead(available, setup, stored, runCatching {
                        // A replacement is planned only at the nonce value of the send it replaces (#2764 T5): once the nonce account holds another
                        // value, the send is no longer pending, and a plan at the new value would be a send of its own, not a replacement.
                        if (replaceSendId != null) {
                            val sendNonce = stored?.let { runCatching { SolanaPendingSend.nonceOf(it) }.getOrNull() } ?: throw IllegalArgumentException(PREPARE_FAILED)
                            if ((path as? SolanaNoncePath.Durable)?.nonceValue?.toHex() != sendNonce) throw IllegalArgumentException(EvmPendingSend.USED_BODY)
                        }
                        when (path) {
                            SolanaNoncePath.Setup -> {
                                val rent = checkNotNull(setup)
                                SolanaSend.checkSetupFunds(available, rent)
                                SolanaSendStep.SetupReview(Base58.encode(nonceAccount), rent)
                            }
                            is SolanaNoncePath.Durable -> {
                                val mint = asset.token?.let { Base58.decode(it.mint) }
                                val exists = mint == null || SolanaSplSend.recipientAccountExists(
                                    scheduler.run(SolanaAccountRead(network, Base58.encode(SolanaTokenAccounts.associatedAddress(to, mint))), Priority.FOREGROUND),
                                )
                                val rent = if (exists) 0L else scheduler.run(RentExemptMinimum(network, SolanaAssets.TOKEN_ACCOUNT_BYTES), Priority.FOREGROUND)
                                SolanaSendStep.Review(
                                    SolanaAssets.plan(
                                        network, asset, from, to, units, available, path.nonceValue, SolanaSend.newRequestId(), exists, rent, priority,
                                    ),
                                    rent,
                                )
                            }
                        }
                    })
                }
            }
            busy = false
            outcome.onSuccess { read ->
                balance = read.balance
                setupRent = read.setupRent
                read.attempts?.let { replaceAttempts = it }
            }
            outcome.mapCatching { read -> read.next.getOrThrow() }.fold(
                onSuccess = { next -> step = next },
                onFailure = { error ->
                    notice = ownerWords(error, PREPARE_FAILED)
                    // A replaced send whose nonce has moved is no longer pending: Replace Send shows why, and offers no replacement of it again.
                    if (replaceSendId != null && error.message == EvmPendingSend.USED_BODY) replaceGone = EvmPendingSend.USED_BODY
                },
            )
        }
    }

    fun confirm(plan: SolanaSendPlan, setup: Boolean = false, cancel: SolanaSendPlan? = null) {
        runCatching { SolanaSend.requestParts(plan, cancel) }
            .onSuccess { parts ->
                notice = null
                step = SolanaSendStep.Request(plan, parts, setup, cancel)
            }
            .onFailure { notice = REQUEST_FAILED }
    }

    /** The setup at the latest blockhash, fetched now, so that the request Lensly signs names a blockhash that is as recent as the network allows. */
    fun prepareSetup(current: SolanaSendStep.SetupReview) {
        val from = account ?: return
        if (vault == null) {
            notice = PREPARE_FAILED
            return
        }
        busy = true
        notice = null
        scope.launch {
            val outcome = withContext(io) {
                runCatching { SolanaSend.setupAt(scheduler, network, from, current.rentLamports) }
            }
            busy = false
            outcome.fold(
                onSuccess = { plan -> confirm(plan, setup = true) },
                onFailure = { error -> notice = ownerWords(error, PREPARE_FAILED) },
            )
        }
    }

    /** A scanned recipient fills the form. A code that is refused keeps the camera on, with the words why. */
    fun onRecipientText(text: String) {
        runCatching { SolanaSendInput.recipientAddress(text) }
            .onSuccess { address ->
                recipient = address
                notice = null
                step = SolanaSendStep.Recipient
            }
            .onFailure { error -> recipientStatus = ownerWords(error, RECIPIENT_HINT) }
    }

    fun startScan(current: SolanaSendStep.Request) {
        scan = SignatureScan()
        scanReading = null
        scanNotPart = false
        scanNotice = null
        notice = null
        step = SolanaSendStep.Scanning(current.plan, current.parts, current.setup, current.cancel)
    }

    /** Start Scan Again: a new scan of the same reply, on the same page and step (#3695). */
    fun scanAgain() {
        scan = SignatureScan()
        scanReading = null
        scanNotice = null
        scanNotPart = false
    }

    /** Checks Lensly's signature and holds the signed transaction. Nothing is sent until the owner sends it on the next page. */
    fun applySignature(current: SolanaSendStep.Scanning, ur: UR) {
        val store = vault ?: run {
            scanNotice = PREPARE_FAILED
            return
        }
        scanBusy = true
        scanNotice = SCAN_READ
        val owner = scan
        scope.launch {
            val signed = withContext(io) {
                runCatching {
                    val allowUnknownKeys = paired?.mayAddSignatureKeys == true
                    SolanaSend.signed(current.plan, ur, allowUnknownKeys) to
                        SolanaCancel.signedCancel(current.cancel, ur, System.currentTimeMillis(), allowUnknownKeys)
                }
            }
            scanBusy = false
            // Back, Cancel or Start Scan Again while the reply was checked left this scan: its result is dropped (#3763).
            if (scan !== owner || step !== current) return@launch
            signed.fold(
                onFailure = { error ->
                    scan = SignatureScan()
                    scanReading = null
                    scanNotice = ownerWords(error, SIGNATURE_FAILED)
                },
                onSuccess = { (send, cancel) ->
                    val attempts = store.attempts
                    val machine = SubmitMachine(
                        signed = send,
                        broadcast = { signedSend ->
                            withContext(io) {
                                // A setup whose blockhash has run out is not sent: the owner is told so, and the setup is started again.
                                current.plan.window?.let { SolanaSend.requireUnexpired(scheduler, network, it) }
                                attempts.recordingSolanaBroadcast(signedSend.value, current.setup, selected, presigned = cancel) {
                                    SolanaSend.broadcast(scheduler, signedSend)
                                }
                            }
                        },
                        describe = { error, unknown -> solanaFailure(error, setup = current.setup, unknown = unknown) },
                    )
                    notice = null
                    step = SolanaSendStep.Submit(current.plan, current.parts, machine, current.setup, current.cancel)
                },
            )
        }
    }

    fun onSignatureText(current: SolanaSendStep.Scanning, text: String) {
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

    fun openExplorer(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, NO_BROWSER, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Opens the cancel of the sent [plan] (#2805 T3). A send placed in another send's nonce is stored as that send's attempt (recordSolanaBroadcast), so
     * the cancel opens under the ID its stored attempt carries, read by its signature, and else under the plan's own ID.
     */
    fun openCancel(plan: SolanaSendPlan) {
        val signature = sentSignature
        scope.launch {
            val stored = signature?.let { sig ->
                withContext(io) { runCatching { vault?.attempts?.attemptsOf(plan.senderAddress)?.firstOrNull { it.txid == sig }?.sendId }.getOrNull() }
            }
            navController.navigate(LumioRoute.solanaCancel(walletId, accountId, stored ?: plan.sendId))
        }
    }

    /**
     * Opens Pending Send of the sent [plan] (#2764 T5). A send placed in another send's nonce, as a replacement is, is stored as that send's attempt, so
     * Pending Send opens under the ID its stored attempt carries, read by its signature, and else under the plan's own ID.
     */
    fun openPendingSend(plan: SolanaSendPlan) {
        val signature = sentSignature
        scope.launch {
            val stored = signature?.let { sig ->
                withContext(io) { runCatching { vault?.attempts?.attemptsOf(plan.senderAddress)?.firstOrNull { it.txid == sig }?.sendId }.getOrNull() }
            }
            navController.navigate(LumioRoute.solanaPendingSend(walletId, accountId, stored ?: replaceSendId ?: plan.sendId))
        }
    }

    /** Leaves a submit that did not send. A refusal for its blockhash or nonce goes to a step that makes a fresh one, with the words why. */
    fun leaveSubmit(current: SolanaSendStep.Submit) {
        val next = unsentExit(current)
        notice = if (next is SolanaSendStep.Request) null else (current.machine.state.value as? SubmitState.Failed)?.message
        step = next
    }

    /**
     * Done on a setup's submit page. The form comes back with the outcome, and the balance is read again, since the rent has left the account.
     */
    fun finishSetup() {
        val from = account ?: return
        notice = when (sentSignature?.let { app.arrivalsOf(session)?.landingNow(network, it) }) {
            Landing.LANDED -> SETUP_DONE
            Landing.REFUSED, Landing.DROPPED -> SETUP_FAILED
            else -> SETUP_PENDING
        }
        step = SolanaSendStep.Recipient
        scope.launch {
            balance = withContext(io) {
                runCatching { scheduler.run(NativeBalance(network, from.address), Priority.FOREGROUND) }.getOrNull()
            }
            setupRent = withContext(io) { setupRentOf(noncePathOf(from)) }
        }
    }

    BackHandler {
        when (val current = step) {
            SolanaSendStep.Recipient -> if (replaceSendId != null) backToReplace() else navController.popBackStack()
            SolanaSendStep.ScanRecipient -> step = SolanaSendStep.Recipient
            SolanaSendStep.Amount -> if (replaceSendId != null) backToReplace() else step = SolanaSendStep.Recipient
            SolanaSendStep.ReplaceEdit -> navController.popBackStack()
            is SolanaSendStep.Review -> {
                notice = null
                step = if (replaceSendId != null) SolanaSendStep.ReplaceEdit else SolanaSendStep.Amount
            }
            is SolanaSendStep.SetupReview -> {
                notice = null
                step = SolanaSendStep.Amount
            }
            is SolanaSendStep.Request -> {
                notice = null
                step = if (current.setup) SolanaSendStep.Amount else SolanaSendStep.Review(current.plan)
            }
            is SolanaSendStep.Scanning -> step = SolanaSendStep.Request(current.plan, current.parts, current.setup, current.cancel)
            is SolanaSendStep.Declined -> navController.popBackStack()
            is SolanaSendStep.Submit -> when (current.machine.state.value) {
                SubmitState.Submitting -> Unit
                is SubmitState.Sent -> if (current.setup) finishSetup() else navController.popBackStack()
                else -> leaveSubmit(current)
            }
        }
    }

    // A debug build can read a fixture in place of the camera, as the other sends do. Release builds have no fixture.
    LaunchedEffect(step) {
        val now = step
        if (now is SolanaSendStep.Scanning) DebugBtcFixture.take()?.split(' ')?.forEach { onSignatureText(now, it) }
    }

    val from = account ?: return
    // The name of the account. [account] comes from [paired], so this never returns where [from] did not.
    val accountName = paired?.let { sendAccountNameOf(it, it.solanaNames, from.index) } ?: return
    val fromName = accountName.label
    val backLabel = navController.backLabel()
    // The cancel the request carries, only when the paired Lensly announced that it signs one (#2806); a send placed in a pending send's nonce takes
    // that send's place, so it gets none. The review's row and the request take this one object (#3810).
    val reviewed = (step as? SolanaSendStep.Review)?.plan
    val replacing = replaceSendId != null || reused?.let { (it.slot as? AttemptSlot.Solana)?.nonceValue == reviewed?.blockhash?.toHex() } == true
    val shownCancel = remember(reviewed, paired?.signsCancel, replacing) {
        reviewed?.let { SolanaCancel.presigned(it, paired?.signsCancel == true, replacing) }
    }
    val alsoSigned = shownCancel?.let { alsoSignedRow("${SolanaSendInput.format(BigInteger.valueOf(it.feeLamports + it.priorityFeeLamports))} SOL") }
    when (val current = step) {
        SolanaSendStep.Recipient -> {
            // The error waits until the owner pauses, so it never shows while the first characters are typed.
            var settled by remember { mutableStateOf("") }
            LaunchedEffect(recipient) {
                delay(SETTLE_MS)
                settled = recipient
            }
            val invalid = settled.isNotBlank() && solanaRecipientError(settled) != null
            SendRecipientPage(
                value = recipient,
                onValueChange = {
                    recipient = it.trim()
                    notice = null
                },
                error = if (invalid) solanaRecipientError(settled) else null,
                hint = if (coinOffered) null else if (coinsRead) COIN_NOT_OFFERED else COIN_READING,
                canContinue = coinOffered && recipient.isNotBlank() && solanaRecipientError(recipient) == null,
                accounts = paired?.let { solanaOwnChoices(it, from.address) }.orEmpty(),
                addressBook = addressBook
                    .filter { solanaRecipientError(it.address) == null }
                    .map { it.sendChoice() },
                onPick = { choice -> recipient = choice.address },
                onScan = {
                    recipientStatus = RECIPIENT_HINT
                    step = SolanaSendStep.ScanRecipient
                },
                onContinue = {
                    if (replaceSendId != null) {
                        step = SolanaSendStep.ReplaceEdit
                    } else {
                        balance = null
                        amountOpens++
                        step = SolanaSendStep.Amount
                    }
                },
                backLabel = backLabel,
                offline = offline,
                onBack = { if (replaceSendId != null) backToReplace() else navController.popBackStack() },
                onLock = onLock,
            )
        }
        SolanaSendStep.ScanRecipient -> RecipientScanScreen(
            status = recipientStatus,
            onText = ::onRecipientText,
            onCancel = { step = SolanaSendStep.Recipient },
            onStatusHidden = { recipientStatus = RECIPIENT_HINT },
        )
        SolanaSendStep.Amount -> {
            val notes = remember(recipient, own, addressBook) { addressNotesOf(recipient, SOLANA_FAMILY, own, addressBook) }
            val toName = nameOrAddress(notes, recipient)
            val amountError = SolanaAssets.amountError(amount, selected, if (token == null) balance else token.amount)
            val leaves = if (token == null && balance != null && amountError == null && amount.isNotBlank()) {
                runCatching { SolanaSendInput.lamports(amount) }.getOrNull()?.let { lamports ->
                    val left = balance!! - BigInteger.valueOf(lamports) - BigInteger.valueOf(SOLANA_FEE_LAMPORTS + SolanaSend.sendPriorityFee(priorityFee))
                    if (left.signum() >= 0) "Leaves ${SolanaSendInput.format(left)} SOL after the fee" else null
                }
            } else {
                null
            }
            SendAmountPage(
                symbol = selected.symbol,
                toTitle = toName,
                toDetail = notes?.let(::notesDetail).orEmpty(),
                toAddress = recipient,
                fromTitle = fromName,
                fromDetail = accountName.line(balanceText?.let { "$it available" } ?: "Reading the network"),
                asset = selected.symbol.takeIf { assets.size > 1 },
                onAsset = if (assets.size > 1) { { assetSheet = true } } else null,
                amount = amount,
                onAmount = { amount = it },
                amountError = amountError ?: notice,
                leaves = leaves,
                onUseMax = if (maxText != null) { { maxText.let { amount = it } } } else null,
                networkName = networkLabel,
                feeText = if (priorityFee) "$feeText and a priority fee" else feeText,
                onFee = { feeSheet = true },
                note = if (assets.size > 1) null else "Chosen for you: ${networkLabel}, the network this account sends on.",
                canReview = !busy && recipient.isNotBlank() && solanaRecipientError(recipient) == null && amount.isNotBlank() && amountError == null,
                // In Replace Send the Amount step is one of its Changes, so it goes back to Replace Send, which reviews the replacement.
                onReview = { if (replaceSendId != null) step = SolanaSendStep.ReplaceEdit else review() },
                onChangeRecipient = { changeRecipient = true },
                backLabel = backLabel,
                offline = offline,
                onBack = { if (replaceSendId != null) backToReplace() else step = SolanaSendStep.Recipient },
                onLock = onLock,
                overlayOpen = assetSheet || feeSheet,
            )
            val pending = remember(reused, own, addressBook) {
                reused?.let { attempt ->
                    val notes = attempt.recipient?.let { addressNotesOf(it, SOLANA_FAMILY, own, addressBook) }
                    PendingNonceRow(pendingNonceLine(attempt, notes, ZoneId.systemDefault()))
                }
            }
            SolanaFeeSheet(
                visible = feeSheet,
                networkFee = "${SolanaSendInput.format(BigInteger.valueOf(SOLANA_FEE_LAMPORTS))} SOL",
                timing = "About 1 second on $networkLabel",
                priority = priorityFee,
                // A token send's fee counts the recipient's token account as new: whether it exists is read at review, and the line never names less.
                priorityFee = "${SolanaSendInput.format(BigInteger.valueOf(if (token == null) SolanaSend.sendPriorityFee(true) else SolanaSplSend.sendPriorityFee(true, recipientAccountExists = false)))} SOL",
                onApply = { priorityFee = it },
                onClose = { feeSheet = false },
                pending = pending,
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
            if (changeRecipient) {
                SendChangeRecipientDialog(
                    keepLabel = toName,
                    onChange = {
                        changeRecipient = false
                        recipient = ""
                        step = SolanaSendStep.Recipient
                    },
                    onKeep = { changeRecipient = false },
                )
            }
        }
        SolanaSendStep.ReplaceEdit -> {
            val sendAttempts = replaceAttempts
            val notes = remember(recipient, own, addressBook) { addressNotesOf(recipient, SOLANA_FAMILY, own, addressBook) }
            val units = runCatching {
                if (token == null) BigInteger.valueOf(SolanaSendInput.lamports(amount)) else SolanaSendInput.tokenUnits(amount, selected.decimals)
            }.getOrNull()
            // The page shows the replacement only at the send's own nonce value, with the send's nonce account: the slot it keeps.
            val view = if (replaceGone == null && replaceStart && coinOffered && sendAttempts != null && units != null) {
                runCatching {
                    val shown = SolanaReplace.Replacement(
                        recipient = recipient,
                        amount = units,
                        symbol = selected.symbol,
                        decimals = selected.decimals,
                        mint = token?.mint,
                        feeLamports = SOLANA_FEE_LAMPORTS,
                        // A token send's priority fee counts the recipient's token account as new until the review reads it, so it never names less.
                        priorityLamports = if (token == null) {
                            SolanaSend.sendPriorityFee(priorityFee)
                        } else {
                            SolanaSplSend.sendPriorityFee(priorityFee, recipientAccountExists = false)
                        },
                        nonceAccount = Base58.encode(SolanaNonce.accountOf(from.key)),
                        nonceValue = SolanaPendingSend.nonceOf(sendAttempts),
                    )
                    solanaReplaceViewOf(sendAttempts, shown, networkLabel, review = false, notes)
                }.getOrNull()
            } else {
                null
            }
            if (view == null) {
                // A token the account's read does not offer (none of it held, or the token read failed) is said, as the token send says it.
                SendReadingPage(
                    title = EvmReplace.TITLE,
                    notice = replaceGone ?: notice ?: COIN_NOT_OFFERED.takeIf { replaceStart && coinsRead && !coinOffered },
                    backLabel = backLabel,
                    onBack = { navController.popBackStack() },
                    onLock = onLock,
                )
            } else {
                ReplaceEditPage(
                    view = view,
                    onChangeRecipient = { changeRecipient = true },
                    onChangeAmount = { leaveReplace(SolanaSendStep.Amount) },
                    onChangeFee = { feeSheet = true },
                    onReview = ::review,
                    canReview = !busy,
                    onExplorer = { txid -> openExplorer(SolanaSend.explorerTxUrl(network, txid)) },
                    backLabel = backLabel,
                    offline = offline,
                    onBack = { navController.popBackStack() },
                    onLock = onLock,
                    overlayOpen = feeSheet,
                    notice = notice,
                )
                SolanaFeeSheet(
                    visible = feeSheet,
                    networkFee = "${SolanaSendInput.format(BigInteger.valueOf(SOLANA_FEE_LAMPORTS))} SOL",
                    timing = "About 1 second on $networkLabel",
                    priority = priorityFee,
                    priorityFee = "${SolanaSendInput.format(BigInteger.valueOf(if (token == null) SolanaSend.sendPriorityFee(true) else SolanaSplSend.sendPriorityFee(true, recipientAccountExists = false)))} SOL",
                    onApply = { priorityFee = it },
                    onClose = { feeSheet = false },
                    pending = null,
                )
            }
            if (changeRecipient) {
                SendChangeRecipientDialog(
                    keepLabel = nameOrAddress(notes, recipient),
                    onChange = {
                        changeRecipient = false
                        leaveReplace(SolanaSendStep.Recipient)
                        recipient = ""
                    },
                    onKeep = { changeRecipient = false },
                )
            }
        }
        is SolanaSendStep.Review -> if (replaceSendId != null) {
            val notes = remember(current.plan.recipientAddress, own, addressBook) {
                addressNotesOf(current.plan.recipientAddress, SOLANA_FAMILY, own, addressBook)
            }
            val sendAttempts = replaceAttempts
            val view = remember(current.plan, sendAttempts, notes) {
                sendAttempts?.let { runCatching { solanaReplaceViewOf(it, replacementOf(current.plan, selected.symbol), networkLabel, review = true, notes) }.getOrNull() }
            }
            if (view == null) {
                SendReadingPage(
                    title = EvmReplace.REVIEW_TITLE,
                    notice = PENDING_UNREADABLE,
                    backLabel = backLabel,
                    onBack = { step = SolanaSendStep.ReplaceEdit },
                    onLock = onLock,
                )
            } else {
                val name = view.recipientName?.let { AnnotatedString(isolated(it)) } ?: nameWithEnds(null, current.plan.recipientAddress)
                val firstTime = if (view.changedTo != null && isFirstTime(notes)) listOf(FIRST_TIME) else emptyList()
                var bookTicked by remember(current.plan) { mutableStateOf(false) }
                val bookRow = addressBookConfirm(paired, bookTicked) { bookTicked = it }
                val canShow = bookRow?.ticked != false
                ReplaceReviewPage(
                    view = view,
                    heading = headingWithRecipient(view.heading, name),
                    warnings = firstTime + lookalikeWarnings(notes) + tokenAccountWarnings(current.newTokenAccountRent),
                    confirms = listOfNotNull(bookRow),
                    canShow = canShow,
                    onShow = { if (canShow) confirm(current.plan, cancel = shownCancel) },
                    onExplorer = { txid -> openExplorer(SolanaSend.explorerTxUrl(network, txid)) },
                    backLabel = backLabel,
                    offline = offline,
                    onBack = {
                        notice = null
                        step = SolanaSendStep.ReplaceEdit
                    },
                    onLock = onLock,
                    notice = notice,
                    // A token send goes to the recipient's token account, which Lensly shows in place of the wallet address this page shows (#3280).
                    next = if (current.plan.token != null) TOKEN_SEND_HINT else EvmReplace.NEXT,
                )
            }
        } else {
            val notes = remember(current.plan.recipientAddress, own, addressBook) {
                addressNotesOf(current.plan.recipientAddress, SOLANA_FAMILY, own, addressBook)
            }
            val toName = nameOrAddress(notes, current.plan.recipientAddress)
            var bookTicked by remember(current.plan) { mutableStateOf(false) }
            val bookRow = addressBookConfirm(paired, bookTicked) { bookTicked = it }
            SendReviewPage(
                heading = sendHeading(solanaAmountText(current.plan, selected.symbol), nameWithEnds(notes, current.plan.recipientAddress)),
                toTitle = toName,
                toIndex = notes?.internal?.placeMark(),
                toDetail = notes?.let(::notesDetail).orEmpty(),
                toAddress = current.plan.recipientAddress,
                validLine = "Address is valid on $networkLabel",
                firstTime = if (isFirstTime(notes)) "First time sending here. Compare every group with where you got it." else null,
                rows = solanaRows(current.plan, selected.symbol) + listOfNotNull(alsoSigned),
                warnings = lookalikeWarnings(notes) + tokenAccountWarnings(current.newTokenAccountRent),
                notice = notice,
                onShow = { if (bookRow?.ticked != false) confirm(current.plan, cancel = shownCancel) },
                confirms = listOfNotNull(bookRow),
                onEdit = {
                    notice = null
                    step = SolanaSendStep.Amount
                },
                backLabel = backLabel,
                offline = offline,
                onBack = {
                    notice = null
                    step = SolanaSendStep.Amount
                },
                onLock = onLock,
                lenslyShows = solanaReviewHint(current.plan),
            )
        }
        is SolanaSendStep.SetupReview -> SendReviewPage(
            heading = AnnotatedString("Offline Signing"),
            toTitle = "Nonce account",
            toDetail = "Created once for this account",
            toAddress = current.nonceAccount,
            validLine = "Create the nonce account for this account. You do this once.",
            firstTime = SETUP_SIGN_TEXT,
            rows = listOf(
                SummaryRow("Rent", "${SolanaSendInput.format(BigInteger.valueOf(current.rentLamports))} SOL"),
                SummaryRow("Network Fee", feeText),
                SummaryRow("Network", networkLabel),
                SummaryRow("From", groupAddress(from.address)),
            ),
            warnings = emptyList(),
            notice = notice,
            onShow = { prepareSetup(current) },
            onEdit = {
                notice = null
                step = SolanaSendStep.Amount
            },
            backLabel = backLabel,
            offline = offline,
            onBack = {
                notice = null
                step = SolanaSendStep.Amount
            },
            onLock = onLock,
            lenslyShows = SAME_AMOUNT_HINT,
        )
        is SolanaSendStep.Request -> SendShowPage(
            parts = current.parts,
            onNext = { startScan(current) },
            // In the replace flow the way out is Go Back, to the review, so "Cancel" never means leave this screen (#2805).
            onCancel = {
                step = when {
                    current.setup -> SolanaSendStep.Amount
                    replaceSendId != null -> SolanaSendStep.Review(current.plan)
                    else -> SolanaSendStep.Declined(current.plan)
                }
            },
            leaveLabel = if (replaceSendId != null) GO_BACK else "Cancel Send",
            backLabel = backLabel,
            offline = offline,
            onBack = {
                notice = null
                step = if (current.setup) SolanaSendStep.Amount else SolanaSendStep.Review(current.plan)
            },
            onLock = onLock,
        )
        is SolanaSendStep.Scanning -> SignatureScanScreen(
            reading = scanReading,
            notice = scanNotice,
            onText = { text -> onSignatureText(current, text) },
            onBack = { step = SolanaSendStep.Request(current.plan, current.parts, current.setup, current.cancel) },
            onCancel = {
                step = when {
                    current.setup -> SolanaSendStep.Request(current.plan, current.parts, current.setup)
                    replaceSendId != null -> SolanaSendStep.Request(current.plan, current.parts, current.setup, current.cancel)
                    else -> SolanaSendStep.Declined(current.plan)
                }
            },
            backLabel = backLabel,
            onLock = onLock,
            leaveLabel = if (replaceSendId != null) GO_BACK else "Cancel Send",
            onStartAgain = if (scanNotPart) ({ scanAgain() }) else null,
        )
        is SolanaSendStep.Declined -> SendDeclinedPage(
            amount = solanaAmountText(current.plan, selected.symbol),
            fromName = fromName,
            backLabel = backLabel,
            onBack = { navController.popBackStack() },
            onLock = onLock,
            fromAddress = current.plan.senderAddress,
        )
        is SolanaSendStep.Submit -> SignedSendSteps(
            machine = current.machine,
            headline = if (current.setup) "Offline Signing Is on Its Way" else "Your ${selected.symbol} Is on Its Way",
            amount = solanaAmountText(current.plan, selected.symbol),
            recipient = if (current.setup) "your nonce account (${groupAddress(current.plan.recipientAddress)})" else groupAddress(current.plan.recipientAddress),
            address = current.plan.recipientAddress,
            network = networkLabel,
            timing = "About 1 second on $networkLabel",
            fromName = fromName,
            fromAddress = current.plan.senderAddress,
            arrival = app.arrivalsOf(session)?.let { arrivals ->
                ArrivalWatch(
                    arrivals = arrivals,
                    network = current.plan.network,
                    arrivedHeadline = if (current.setup) null else "Your ${selected.symbol} Has Arrived",
                    read = SolanaSendLanding(scheduler, current.plan) { vault?.attempts?.attemptsOf(current.plan.senderAddress).orEmpty() }::landing,
                )
            },
            explorerUrl = { signature -> SolanaSend.explorerTxUrl(current.plan.network, signature) },
            onExplorer = { signature -> openExplorer(SolanaSend.explorerTxUrl(current.plan.network, signature)) },
            onSent = { signature -> sentSignature = signature },
            onStop = { navController.popBackStack() },
            onDone = { if (current.setup) finishSetup() else navController.popBackStack() },
            onReview = { leaveSubmit(current) },
            // The one-time setup is not a send, so it has nothing to cancel.
            onCancel = if (current.setup) null else ({ openCancel(current.plan) }),
            onPendingSend = if (current.setup) null else ({ openPendingSend(current.plan) }),
            droppedWords = if (current.setup) DroppedSend.SETUP else DroppedSend.SEND,
            lastChanceSeconds = transactions.lastChanceSeconds,
            backLabel = backLabel,
            offline = offline,
            onLock = onLock,
        )
    }
}

/**
 * What a review read: the balance, the setup's rent while the setup is pending (else null), the attempts of the send a replacement replaces (else null),
 * and the step it leads to, or why it was refused.
 */
private class SolanaReviewRead(val balance: BigInteger, val setupRent: Long?, val attempts: List<SendAttempt>?, val next: Result<SolanaSendStep>)

/**
 * The account of the send and its place in the wallet, read from the [wallets] the vault holds. Null when the wallet is not there or holds no account at
 * that address, so the send loads nothing.
 */
@VisibleForTesting
internal fun loadSolanaSend(wallets: List<PairedWallet>, walletId: String, accountId: AccountId): SolanaSendAccount? {
    val wallet = wallets.firstOrNull { it.id == walletId } ?: return null
    val index = WalletAccounts.indexOf(wallet, accountId) ?: return null
    return SolanaSendAccount(index, wallet.solana[index], wallet.fingerprint.toInt())
}

/**
 * The step that leaves a submit which did not send. A failure that is not retryable is a blockhash or nonce that the network refuses (see
 * [solanaFailure]). The request that names it is never shown again: a setup goes back to its review for a fresh blockhash, and a send goes back
 * to its form, whose review reads the nonce that the network holds now. Every other failure returns to the request, as before.
 */
internal fun unsentExit(current: SolanaSendStep.Submit): SolanaSendStep {
    val refused = (current.machine.state.value as? SubmitState.Failed)?.retryable == false
    return when {
        !refused -> SolanaSendStep.Request(current.plan, current.parts, current.setup, current.cancel)
        current.setup -> SolanaSendStep.SetupReview(current.plan.recipientAddress, current.plan.lamports)
        else -> SolanaSendStep.Amount
    }
}

/** The words a failure shows: the owner's words for a refusal, a server's refusal, or a failed network read, else [fallback]. */
/**
 * The page of the replacement [shown] of the send whose broadcasts are [attempts] (#2764 T5): its recipient named by [notes], its attempts as Pending Send
 * lists them. Throws IllegalArgumentException as [SolanaReplace.viewOf] does.
 */
private fun solanaReplaceViewOf(
    attempts: List<SendAttempt>,
    shown: SolanaReplace.Replacement,
    networkLabel: String,
    review: Boolean,
    notes: AddressNotes?,
): ReplaceView {
    val (name, line) = recipientOf(notes)
    val rows = SolanaPendingSend.viewOf(attempts, ownName = "", recipientName = null, recipientLine = null, nowMs = System.currentTimeMillis()).attempts
    return SolanaReplace.viewOf(attempts, shown, networkLabel, review, name, line, rows)
}

/** What the replacement pages show of the planned replacement [plan] of the coin [symbol]: its recipient, amount, fees and nonce. */
private fun replacementOf(plan: SolanaSendPlan, symbol: String): SolanaReplace.Replacement {
    val token = plan.token
    return SolanaReplace.Replacement(
        recipient = plan.recipientAddress,
        amount = token?.amount?.toString()?.let(::BigInteger) ?: BigInteger.valueOf(plan.lamports),
        symbol = if (token == null) SolanaAssets.native.symbol else symbol,
        decimals = token?.decimals ?: SolanaAssets.native.decimals,
        mint = token?.mint,
        feeLamports = plan.feeLamports,
        priorityLamports = plan.priorityFeeLamports,
        nonceAccount = Base58.encode(SolanaNonce.accountOf(plan.account.key)),
        nonceValue = plan.blockhash.toHex(),
    )
}

/** The warning of a token send that opens the recipient's token account, whose rent [rent] the sender pays, or none when the account exists. */
private fun tokenAccountWarnings(rent: Long): List<String> =
    if (rent > 0) listOf("Creates their token account (≈ ${solAmountText(rent)} SOL)") else emptyList()

private fun ownerWords(error: Throwable, fallback: String): String = when (error) {
    is IllegalArgumentException -> error.message ?: fallback
    is ProviderError.Fatal -> error.message ?: fallback
    is ProviderError -> NETWORK_FAILED
    else -> fallback
}

/**
 * The words of a failed Solana submission. The network refuses a transaction whose blockhash it does not know, and the words say which of the two
 * that was: a setup whose blockhash aged out is started again, and a send whose nonce moved is made again. Neither can be sent as it is, so the
 * screen offers no retry. After an [unknown] outcome an earlier broadcast of the setup may have made the nonce account, so its expiry gets
 * [NO_LONGER_SENDABLE] in place of [SETUP_EXPIRED], which says that no account was made (#3141).
 */
internal fun solanaFailure(error: Throwable, setup: Boolean, unknown: Boolean): SubmitFailure {
    val setupExpired = if (unknown) NO_LONGER_SENDABLE else SETUP_EXPIRED
    if (error is BlockhashExpired) return SubmitFailure(setupExpired, retryable = false)
    val refused = error is ProviderError.Fatal && error.message == JsonRpc.BLOCKHASH_REFUSED_MESSAGE
    return if (refused) {
        SubmitFailure(if (setup) setupExpired else NONCE_MOVED, retryable = false)
    } else {
        SubmitFailure(ownerWords(error, notSentWords(BROADCAST_FAILED, unknown)))
    }
}

/** The name of a Solana network on the send pages. */
internal fun solanaNetworkName(network: NetworkId): String = if (network.testnet) "Solana Devnet" else "Solana Mainnet-Beta"

/** The reason [text] is not a Solana address or a `solana:` link to one, or null when it is. */
private fun solanaRecipientError(text: String): String? = runCatching { SolanaSendInput.recipientAddress(text) }
    .exceptionOrNull()
    ?.let { it.message ?: "Enter a valid recipient address." }

/** The amount a send moves, in the coin it moves: lamports as SOL, or the token's units in its symbol. */
private fun solanaAmountText(plan: SolanaSendPlan, symbol: String): String {
    val token = plan.token
    return if (token == null) {
        "${SolanaSendInput.format(BigInteger.valueOf(plan.lamports))} SOL"
    } else {
        "${SolanaAssets.text(token.amount, token.decimals)} $symbol"
    }
}

/**
 * The rows under the recipient on the Review page: the amount, the network fee in SOL, the priority fee when the switch set one (an upper bound, as
 * Lensly shows it), the network and the sender.
 */
private fun solanaRows(plan: SolanaSendPlan, symbol: String): List<SummaryRow> = buildList {
    add(SummaryRow("Amount", solanaAmountText(plan, symbol)))
    add(SummaryRow("Network Fee", "${SolanaSendInput.format(BigInteger.valueOf(plan.feeLamports))} SOL"))
    if (plan.priorityFeeLamports > 0) {
        add(SummaryRow("Priority Fee", "up to ${SolanaSendInput.format(BigInteger.valueOf(plan.priorityFeeLamports))} SOL"))
    }
    add(SummaryRow("Network", solanaNetworkName(plan.network)))
    add(SummaryRow("From", groupAddress(plan.senderAddress)))
}

/**
 * The hint above Show to Lensly on the review of [plan]: what Lensly's review of it shows next. A token send goes to the recipient's token account,
 * which Lensly shows in place of the wallet address this page shows (#3280).
 */
internal fun solanaReviewHint(plan: SolanaSendPlan): String = if (plan.token != null) TOKEN_SEND_HINT else SAME_AMOUNT_HINT

/** A rent in lamports as SOL, rounded to a thousandth as the copy shows it. */
private fun solAmountText(lamports: Long): String =
    BigDecimal.valueOf(lamports).movePointLeft(9).setScale(3, RoundingMode.HALF_UP).toPlainString()

/** The balance an asset row of the Amount page shows, or that it is the native coin. */
private fun assetDetail(asset: SolanaSendAsset): String {
    val token = asset.token ?: return "Native Coin"
    return "Balance ${SolanaAssets.text(token.amount, asset.decimals)} ${asset.symbol}"
}

/**
 * The line of a pending send in the fee sheet's Nonce section: its amount and asset, to the name its [notes] give ([notesName]) or else the short form of
 * its recipient, and the time it was sent in [zone], as "12.5 SOL to Lena Park · sent 14:02". A part the attempt does not hold, as one stored before it kept
 * them, is left out. When a name before the one shown looks like part of an address ([nameDropped]), the line's first line says why (#3437).
 */
internal fun pendingNonceLine(attempt: SendAttempt, notes: AddressNotes?, zone: ZoneId): String {
    val name = notes?.let(::notesName)?.takeIf { it.isNotEmpty() }
    val sent = "sent ${PENDING_CLOCK.format(Instant.ofEpochMilli(attempt.sentAtMs).atZone(zone))}"
    val amount = attempt.amount
    val asset = attempt.asset
    val what = if (amount != null && asset != null) "${SolanaAssets.text(amount, asset.decimals)} ${asset.symbol}" else null
    val to = attempt.recipient?.let { "to ${name?.let(::isolated) ?: AddressGroups.compact(it)}" }
    val head = listOfNotNull(what, to).joinToString(" ")
    return withAddressLikeReason(if (head.isEmpty()) sent else "$head · $sent", nameDropped(notes))
}

private val PENDING_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

/**
 * Sends [sent], a signed Solana transaction, with [broadcast], and stores it as [recordSolanaBroadcast] does, with its bytes, once the network took it or
 * may hold it after an unknown outcome, as an EVM send is stored ([EvmOwnPending.recordingBroadcast], #3422): a later cancel or replacement then pays more
 * than it, and Pending Send can send it again. A refusal stores nothing.
 */
internal suspend fun TxAttemptStore.recordingSolanaBroadcast(
    sent: SolanaSignedSend,
    setup: Boolean,
    shown: SolanaSendAsset,
    cancel: Boolean = false,
    presigned: SolanaSignedCancel? = null,
    broadcast: suspend () -> String,
): String = EvmOwnPending.recordingBroadcast(
    record = { recordSolanaBroadcast(sent.plan, setup, sent.signature, shown, cancel, presigned, sent.raw) },
    broadcast = broadcast,
)

/**
 * Stores the broadcast of a Solana transaction. A one-time setup creates the nonce account and is not a send, so it stores no attempt. A send's slot is
 * its durable nonce value, which its plan carries as the blockhash. A send that names the nonce value of another send's pending attempt takes that send's
 * place, so it is stored as that send's next attempt, of the kind REPLACE. A token send's asset is the token, by its mint, named as [shown] names it, or by
 * its mint when [shown] is another coin; a SOL send's asset is SOL. A cancel ([cancel] true, #2805) is planned under its send's ID and stored as its next
 * attempt, of the kind CANCEL. [presigned], the cancel Lensly signed with the send, is kept in the attempt and not broadcast (#2806). [raw], the signed
 * bytes of the attempt, is kept so Pending Send can send them again once no provider holds them (#3422). A send that already holds an attempt of [txid]
 * (a retry of the same bytes after an unknown outcome) keeps that one.
 */
internal suspend fun TxAttemptStore.recordSolanaBroadcast(
    plan: SolanaSendPlan,
    setup: Boolean,
    txid: String,
    shown: SolanaSendAsset,
    cancel: Boolean = false,
    presigned: SolanaSignedCancel? = null,
    raw: ByteArray? = null,
) {
    if (setup) return
    afterBroadcast {
        val token = plan.token
        val asset = if (token == null) {
            TxAsset(contract = null, symbol = SolanaAssets.native.symbol, name = "Solana", decimals = SolanaAssets.native.decimals)
        } else {
            val symbol = shown.symbol.takeIf { shown.token?.mint == token.mint } ?: ChainHoldings.mintName(token.mint)
            TxAsset(contract = token.mint, symbol = symbol, name = symbol, decimals = token.decimals)
        }
        val amount = token?.amount?.toString()?.let(::BigInteger) ?: BigInteger.valueOf(plan.lamports)
        val replaced = if (cancel) null else reusedNonceAttempt(attemptsOf(plan.senderAddress).filter { it.sendId != plan.sendId }, plan.blockhash)?.sendId
        if (attempts(replaced ?: plan.sendId).any { it.txid == txid }) return@afterBroadcast
        recordBroadcast(
            replaced ?: plan.sendId, plan.senderAddress, plan.network, txid, BigInteger.valueOf(plan.feeLamports), AttemptSlot.Solana(plan.blockhash.toHex()),
            kind = when {
                cancel -> AttemptKind.CANCEL
                replaced != null -> AttemptKind.REPLACE
                else -> AttemptKind.SEND
            },
            amount = amount, asset = asset, recipient = plan.recipientAddress, feeDetail = AttemptFeeDetail.Solana(plan.priorityFeeLamports),
            presignedCancel = presigned?.let(SolanaCancel::presignedCancelOf), raw = raw,
        )
    }
}
