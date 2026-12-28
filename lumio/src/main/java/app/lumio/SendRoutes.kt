package app.lumio

import app.lumio.scan.rememberScanPump
import app.lumio.transactions.ReplaceBase
import app.lumio.transactions.EvmReplace
import app.lumio.transactions.ReplaceView
import app.lumio.transactions.EvmPendingSend
import app.lumio.ui.send.ReplaceEditPage
import app.lumio.ui.send.ReplaceReviewPage
import app.lumio.ui.send.GO_BACK
import app.lumio.ui.send.SendReadingPage
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.navigation.NavHostController
import app.airvault.chains.evm.CALLDATA_HASH_LABEL
import app.airvault.chains.evm.calldataHash
import app.airvault.chains.evm.signer.showsCalldataHash
import app.airvault.core.model.AccountId
import app.airvault.core.model.AddressGroups
import app.lensly.DebugBtcFixture
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.app.hasAddressLikeName
import app.lensly.app.isAddressLikeName
import app.lensly.app.withAddressLikeReason
import app.lumio.ui.send.ownAccountDetail
import app.lumio.ui.send.sendChoice
import app.lensly.app.AddressNotes
import app.lensly.app.EVM_FAMILY
import app.lensly.app.InternalAccount
import app.lensly.app.VaultGate
import app.lensly.app.addressKeyOf
import app.lensly.app.addressNotesOf
import app.lensly.app.addressEnds
import app.lensly.app.isolated
import app.lensly.app.lookalikeWarningText
import app.lensly.app.placeMark
import app.lensly.app.plainLabel
import app.lensly.app.plainName
import app.lensly.app.plainNameOf
import app.lensly.app.plainNameOrNull
import app.lensly.app.export.partsOf
import app.lensly.app.reviewDetail
import app.lensly.core.registry.Amounts
import app.lensly.core.ur.EthSignRequestEncoder
import app.lensly.core.vault.VaultSession
import app.lensly.ui.components.groupAddress
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.provider.EvmReceipt
import app.lensly.core.wallet.toHex
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.PresignedCancel
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.data.tx.TxStore
import app.lumio.data.tx.afterBroadcast
import app.lumio.data.tx.recordBroadcast
import app.lumio.data.tx.txIdOf
import app.lumio.evm.EvmAdvanced
import app.lumio.evm.EvmCancel
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmFormat
import app.lumio.evm.EvmOwnPending
import app.lumio.evm.EvmSend
import app.lumio.evm.EvmSendLanding
import app.lumio.send.cancel.EvmFee
import app.lumio.send.cancel.ReplacementFee
import app.lumio.evm.EvmSignedCancel
import app.lumio.evm.EvmSentNonces
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.evm.OwnPendingCheck
import app.lumio.evm.PreparedSend
import app.lumio.evm.RpcFailure
import app.lumio.evm.SendAsset
import app.lumio.evm.SendAssets
import app.lumio.evm.SendInput
import app.lumio.evm.SendPreparation
import app.lumio.evm.SignatureScan
import app.lumio.evm.SignatureStep
import app.lumio.network.NetworkMode
import app.lumio.pair.PairedWallet
import app.lumio.pair.PairedWallets
import app.lumio.pair.ownAccountsOf
import app.lumio.send.ArrivalWatch
import app.lumio.send.EvmPaymentCode
import app.lumio.send.FeeCheck
import app.lumio.send.SubmitFailure
import app.lumio.send.SubmitMachine
import app.lumio.send.notSentWords
import app.lumio.tokens.Token
import app.lumio.tokens.TokenBalanceCache
import app.lumio.tokens.TokenBalances
import app.lumio.tokens.TokenCatalog
import app.lumio.tokens.TokenHolding
import app.lumio.tokens.TokenPortfolio
import app.lumio.transactions.evmNetwork
import app.lumio.ui.kit.spokenMintName
import app.lumio.ui.send.RECIPIENT_SCAN_HINT
import app.lumio.ui.send.SET_GAS_LIMIT
import app.lumio.ui.send.noEstimateAmountNote
import app.lumio.ui.send.RecipientScanScreen
import app.lumio.ui.send.SendAmountPage
import app.lumio.ui.send.monoStyle
import app.lumio.ui.send.recipientError
import app.lumio.ui.send.SendChangeRecipientDialog
import app.lumio.ui.send.SendChoice
import app.lumio.ui.send.SendConfirm
import app.lumio.ui.send.SendDeclinedPage
import app.lumio.ui.send.SendFeeSheet
import app.lumio.ui.send.NoncesInUse
import app.lumio.ui.send.PendingNonce
import app.lumio.ui.send.SendOption
import app.lumio.ui.send.SendOptionSheet
import app.lumio.ui.send.SendOutcomePage
import app.lumio.ui.send.SendRecipientPage
import app.lumio.ui.send.SendReviewPage
import app.lumio.ui.send.alsoSignedRow
import app.lumio.ui.send.SendShowPage
import app.lumio.ui.scan.ReplyReading
import app.lumio.ui.send.SignatureScanScreen
import app.lumio.ui.send.SignedSendSteps
import app.lumio.ui.send.SummaryRow
import app.lumio.ui.send.rememberSendOffline
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.canonicalAddress
import app.lumio.wallets.WalletAccounts
import com.sparrowwallet.hummingbird.UR
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import org.web3j.utils.Numeric

/**
 * What a send reads from the open vault: the wallet, the address that sends, the settings, the chains that are on, and the tokens that the sending
 * address holds in the balance cache.
 */
internal class SendContext(
    val wallet: PairedWallet,
    /** The place of the sending account among the wallet's Ethereum accounts. */
    val index: Int,
    val from: String,
    val settings: EvmSettings,
    val chains: List<EvmChain>,
    /** The chains that are on but on the other side of the mainnet/testnet switch, which a payment code may name. */
    val otherSide: List<EvmChain>,
    val held: List<TokenHolding>,
    /** The tokens each chain lists, bundled and the owner's, whether or not the balance cache holds an entry for them. */
    val tokensOf: (EvmChain) -> List<Token>,
    /** The Ethereum accounts of every paired wallet, which the send names. */
    val accounts: Map<String, InternalAccount>,
)

/** [Missing] when the wallet, its EVM account or the address is not in the open vault, otherwise the context. */
internal sealed interface SendLoad {
    data object Missing : SendLoad

    class Ready(val context: SendContext) : SendLoad
}

/**
 * The pages of a send, in the order the owner goes through them: Recipient, Amount, Review, Show to Lensly, the scan of Lensly's reply, and then the
 * signed transaction, which is Last Chance, On Its Way or a failure. The branches are Lensly Didn't Sign, the signature for another send, and the
 * change of recipient.
 */
private sealed interface SendStep {
    data object Recipient : SendStep

    /** The camera reads a recipient: an address, or a payment code that fills the form. */
    data object ScanRecipient : SendStep

    data object Amount : SendStep

    /** Replace Send (#2764 T3): the replacement of a pending send, prefilled from it, with its recipient, amount and fee to change. */
    data object ReplaceEdit : SendStep

    class Review(val send: PreparedSend) : SendStep

    /** The request is shown to Lensly. [cancel] is the cancel it carries for Lensly to sign with the send (#2806), or null when it carries none. */
    class Show(val send: PreparedSend, val requestId: ByteArray, val parts: List<String>, val cancel: PreparedSend?) : SendStep

    class Scanning(val send: PreparedSend, val requestId: ByteArray, val parts: List<String>, val cancel: PreparedSend?) : SendStep

    /** Lensly's reply answers another send, so it is refused, and it is never sent. */
    class Mismatch(val send: PreparedSend, val requestId: ByteArray, val parts: List<String>, val cancel: PreparedSend?) : SendStep

    /** Lensly's signature is held in memory, and the transaction waits for Last Chance. Leaving the page discards it. */
    class Signed(val send: PreparedSend, val machine: SubmitMachine<*, String>) : SendStep

    /** The owner ended the send before Lensly's signature was scanned, so nothing reached Lumio. */
    class Declined(val send: PreparedSend) : SendStep
}

private const val SCAN_READ = "Signature read. Check the transaction, then send it."
private const val COIN_NOT_OFFERED = "This token cannot be sent from here."
private const val COIN_READING = "Reading the coin to send."
private const val COIN_UNREAD = "The balance of this token could not be read."
private const val PREPARE_FAILED = "The send could not be prepared. Try again."
private const val REQUEST_FAILED = "The sign request could not be made. Try again."
private const val SIGNATURE_FAILED = "That code could not be used. Scan the signature again."
private const val BROADCAST_FAILED = "The transaction could not be sent. Check the balance, then try again."
private const val NO_BROWSER = "No browser can open the explorer."
private const val REQUEST_ID_BYTES = 16
private const val PAUSE_BEFORE_PREPARE_MS = 350L
private const val SETTLE_MS = 700L
private const val REPLY_DEMO_READ = 6
private const val REPLY_DEMO_PARTS = 9
private const val BITCOIN_PREFIX_MAIN = "bc1"
private const val BITCOIN_PREFIX_TEST = "tb1"

/**
 * A send from one address of a paired wallet, on the network [chainId]. It opens on the token at [initialContract], or on the native coin when that is
 * null. The page covers the recipient, the amount and the fee, the sentence that Lensly signs, the request as a code, the scan of Lensly's reply, Last
 * Chance, and the transaction that is sent. The network is fixed by the account, so the send offers no other. Lumio holds no wallet key. It builds the
 * transaction from public reads, and it sends only a signature that answers its own request from the account that sends. With [scanFirst] set, the send
 * opens on the camera for its recipient, as Scan to Pay does.
 */
@Composable
internal fun SendRoute(
    navController: NavHostController,
    gate: VaultGate,
    walletId: String,
    account: AccountId,
    mode: NetworkMode,
    chainId: Long,
    initialContract: String?,
    scanFirst: Boolean,
    onLock: () -> Unit,
    replaceSendId: String? = null,
    // Where Lensly's reply is checked and the stored attempts are read; a test holds it to leave the scan while the check runs.
    replyCheck: CoroutineContext = Dispatchers.IO,
    // Where the request ID of a send is made; a test holds it to answer the request that the route names.
    newRequestId: () -> ByteArray = { ByteArray(REQUEST_ID_BYTES).also { SecureRandom().nextBytes(it) } },
) {
    val app = LocalContext.current.applicationContext as LumioApp
    val transactions = rememberTransactions(app)
    val context = LocalContext.current
    val offline = rememberSendOffline(app)
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    // A lock closes the session while this route is still composed for its exit transition; nothing below may read it.
    if (session == null) return
    val vault = remember(session) { (gate.sessionAttachment() as? LumioVault)?.takeIf { it.session === session } }
    val scope = rememberCoroutineScope()
    val load by produceState<SendLoad?>(initialValue = null, session, walletId, account, mode) {
        value = if (session == null) null else withContext(Dispatchers.IO) { loadSend(app, session, walletId, account, mode) }
    }
    if (load is SendLoad.Missing) {
        LaunchedEffect(Unit) { navController.popBackStack() }
        return
    }
    val ready = (load as? SendLoad.Ready)?.context ?: return

    var step by remember {
        mutableStateOf<SendStep>(if (replaceSendId != null) SendStep.ReplaceEdit else if (scanFirst) SendStep.ScanRecipient else SendStep.Recipient)
    }
    var recipient by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    // The contract of the token the send moves, or null for the native coin of the chain. The send opens on [initialContract].
    var contract by rememberSaveable { mutableStateOf(initialContract) }
    var notice by remember { mutableStateOf<String?>(null) }
    var recipientScanStatus by remember { mutableStateOf(RECIPIENT_SCAN_HINT) }
    var scan by remember { mutableStateOf(SignatureScan()) }
    val scanPump = rememberScanPump()
    var scanReading by remember { mutableStateOf<ReplyReading?>(null) }
    // True while the scan read a code that is not part of the reply being read: the scan page says so, with Start Scan Again (#3695).
    var scanNotPart by remember { mutableStateOf(false) }
    var scanNotice by remember { mutableStateOf<String?>(null) }
    var scanBusy by remember { mutableStateOf(false) }
    var changeRecipient by remember { mutableStateOf(false) }
    var assetSheet by remember { mutableStateOf(false) }
    // The send the network prepared for the amount as typed, the send with the owner's fee edits, and the fee sheet. Review and Lensly both take the edited one.
    val fee = remember { EvmAmountFee() }
    var preparing by remember { mutableStateOf(false) }
    var amountError by remember { mutableStateOf<String?>(null) }

    // The network the send is bound to. It is the route's, or the one that a scanned code names when Scan to Pay opened the send. Null when that network is off, and the page then says so.
    var boundChainId by rememberSaveable { mutableStateOf(chainId) }
    var chosenByCode by rememberSaveable { mutableStateOf(false) }
    val selectedChain = ready.chains.firstOrNull { it.chainId == boundChainId }
    // The coins the chain offers: the native coin, and the tokens held here. The send moves the chosen one, native by default.
    val cachedAssets = selectedChain?.let { chain -> SendAssets.onChain(chain, ready.held) }.orEmpty()
    // A listed token the balance cache has no entry for (unreadable record, custom token not read yet) is read live, as the send prepares it (#4270).
    // A refusal rests on that read, never on the cache: null while it is read, a failure when it could not be.
    val unreadToken = if (contract == null || cachedAssets.any { it.token?.contract.equals(contract, ignoreCase = true) }) {
        null
    } else {
        selectedChain?.let(ready.tokensOf)?.firstOrNull { it.contract.equals(contract, ignoreCase = true) }
    }
    val liveBalance by produceState<Result<BigInteger>?>(null, selectedChain, unreadToken, session) {
        val chain = selectedChain
        val token = unreadToken
        value = if (chain == null || token == null) {
            null
        } else {
            withContext(Dispatchers.IO) { runCatching { TokenBalances.balance(app.evmReadsFor(session), chain, ready.from, token.contract) } }
        }
    }
    val liveAsset = liveBalance?.getOrNull()?.takeIf { it.signum() > 0 }?.let { balance -> selectedChain?.let { SendAsset(it, unreadToken, balance) } }
    val assets = cachedAssets + listOfNotNull(liveAsset)
    // What the page says while no coin is chosen: the read is under way, it failed, or the token cannot be sent (not listed, or no balance on the address).
    val coinNotice = when {
        unreadToken == null -> COIN_NOT_OFFERED
        liveBalance == null -> COIN_READING
        liveBalance?.isFailure == true -> COIN_UNREAD
        else -> COIN_NOT_OFFERED
    }
    // A send of a token never moves another coin: with its token not held here, no coin is chosen, the send goes no further and none is prepared.
    val asset = if (contract == null) assets.firstOrNull() else assets.firstOrNull { it.token?.contract.equals(contract, ignoreCase = true) }
    val fromName = fromNameOf(ready)
    // The account's broadcast attempts, read again with each prepared send, for the fee sheet's list of nonces in use (#2988).
    val attempts by produceState(emptyList<SendAttempt>(), fee.suggested) {
        value = withContext(Dispatchers.IO) {
            runCatching { vault?.attempts?.attemptsOf(ready.from) }.getOrNull().orEmpty()
        }
    }

    // Replace Send (#2764 T3): the send it replaces, read once from the vault. The form starts from its last attempt that is not a cancel, and every
    // prepared send takes that send's nonce and ID, at the Fast fee raised to what a replacement must pay. Null while it is read, or for a new send.
    val replace by produceState<Result<ReplaceBase>?>(null, replaceSendId) {
        val id = replaceSendId ?: return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val stored = checkNotNull(vault).attempts
                EvmReplace.baseOf(stored.attempts(id).filter { it.account.equals(ready.from, ignoreCase = true) }, stored.attemptsOf(ready.from))
            }
        }
    }
    val replaceBase = replace?.getOrNull()
    LaunchedEffect(replaceBase) {
        val base = replaceBase ?: return@LaunchedEffect
        val asset = checkNotNull(base.attempt.asset)
        fee.replacing = checkNotNull(replaceSendId) to base
        recipient = base.recipient
        amount = Amounts.format(base.amount, asset.decimals)
        contract = asset.contract
    }
    // What the form held when a Change on Replace Send left it, so Back from the Recipient or Amount step leaves the replacement as it was (PR #3392 review).
    var replaceKept by remember { mutableStateOf<Triple<String, String, String?>?>(null) }
    fun leaveReplace(next: SendStep) {
        replaceKept = Triple(recipient, amount, contract)
        step = next
    }
    fun backToReplace() {
        replaceKept?.let { (keptRecipient, keptAmount, keptContract) ->
            recipient = keptRecipient
            amount = keptAmount
            contract = keptContract
        }
        step = SendStep.ReplaceEdit
    }
    val kind = if (replaceSendId != null) AttemptKind.REPLACE else AttemptKind.SEND
    val editing = step is SendStep.Amount || (step is SendStep.ReplaceEdit && replaceBase != null)

    // The amount is read again after the owner pauses typing. A send that cannot be prepared says why under the amount.
    LaunchedEffect(editing, recipient, amount, contract, asset == null) {
        if (!editing) return@LaunchedEffect
        val selected = asset ?: return@LaunchedEffect
        fee.clear()
        amountError = null
        if (amount.isBlank()) return@LaunchedEffect
        val problem = runCatching { SendInput.amountWei(amount, selected.decimals, selected.symbol) }.exceptionOrNull()
        if (problem != null) {
            amountError = problem.message ?: PREPARE_FAILED
            return@LaunchedEffect
        }
        if (vault == null) {
            amountError = PREPARE_FAILED
            return@LaunchedEffect
        }
        delay(PAUSE_BEFORE_PREPARE_MS)
        preparing = true
        val outcome = withContext(Dispatchers.IO) {
            runCatching {
                val to = SendInput.recipient(recipient)
                val value = SendInput.amountWei(amount, selected.decimals, selected.symbol)
                val token = selected.token
                val listed = token != null && TokenCatalog.isBundled(app.defaultTokens, token)
                EvmSend.prepare(app.evmReadsFor(checkNotNull(session)), selected.chain, ready.from, ready.index, to, value, token, listed)
            }
        }
        preparing = false
        outcome.fold(
            onSuccess = { preparation -> fee.onPrepared(preparation) },
            onFailure = { error -> amountError = ownerWords(error, PREPARE_FAILED) },
        )
    }

    /**
     * A scanned recipient fills To, and the amount when the form has none. A payment code's amount is in the native coin, so it fills the amount
     * only for the native coin. Scan to Pay moves the send to the network that the code names, when that network is on. A code that is refused keeps the camera on, with the words why.
     */
    fun onRecipientText(text: String) {
        val chain = selectedChain ?: return
        // Only Scan to Pay moves to another chain, so only it names the networks to move to or the side to switch to.
        val others = if (scanFirst) ready.chains else emptyList()
        val otherSide = if (scanFirst) ready.otherSide else emptyList()
        runCatching { EvmPaymentCode.read(text, chain, others, otherSide) }
            .onSuccess { payment ->
                payment.chainId?.let {
                    boundChainId = it
                    contract = null
                    chosenByCode = true
                }
                recipient = payment.address
                amount = payment.amountAfter(amount, native = asset?.token == null)
                notice = null
                step = SendStep.Recipient
            }
            .onFailure { error -> recipientScanStatus = ownerWords(error, RECIPIENT_SCAN_HINT) }
    }

    /** The cancel the request of [send] carries, or null for none (#2806). It is priced from the fee the review shows (#3810). */
    fun cancelOf(send: PreparedSend): PreparedSend? {
        // A send that takes a pending send's slot gets none: Cancel uses a stored cancel only for a send with one attempt (#3810).
        if (kind != AttemptKind.SEND || slotSendIdOf(attempts, send) != null) return null
        return EvmCancel.presigned(send, EvmFee(send.maxFeePerGas, send.maxPriorityFeePerGas), ready.wallet.signsCancel)
    }

    fun confirm(send: PreparedSend, cancel: PreparedSend?) {
        val requestId = newRequestId()
        runCatching { partsOf(EthSignRequestEncoder.encode(EvmSend.request(send, ready.wallet.fingerprint, requestId, cancel))) }
            .onSuccess { parts ->
                notice = null
                step = SendStep.Show(send, requestId, parts, cancel)
            }
            .onFailure { notice = REQUEST_FAILED }
    }

    fun startScan(send: PreparedSend, requestId: ByteArray, parts: List<String>, cancel: PreparedSend?) {
        scan = SignatureScan()
        scanReading = null
        scanNotPart = false
        scanNotice = null
        notice = null
        step = SendStep.Scanning(send, requestId, parts, cancel)
    }

    /** Start Scan Again: a new scan of the same reply, on the same page and step (#3695). */
    fun scanAgain() {
        scan = SignatureScan()
        scanReading = null
        scanNotice = null
        scanNotPart = false
    }

    /** Checks Lensly's signature and holds the signed transaction. Nothing is sent until Last Chance is over or the owner sends it now. */
    fun applySignature(scanning: SendStep.Scanning, ur: UR) {
        val store = vault ?: run {
            scanNotice = PREPARE_FAILED
            return
        }
        scanBusy = true
        scanNotice = SCAN_READ
        val owner = scan
        scope.launch {
            // The stored attempts are read with the check, so nothing suspends between the guard below and the page it opens.
            val signed = withContext(replyCheck) {
                runCatching { EvmSend.signed(scanning.send, scanning.requestId, ur, scanning.cancel, allowUnknownKeys = ready.wallet.mayAddSignatureKeys) }
                    .map { paired -> paired to runCatching { store.attempts.attemptsOf(scanning.send.from) }.getOrDefault(emptyList()) }
            }
            scanBusy = false
            // Back, Cancel or Start Scan Again while the reply was checked left this scan: its result is dropped (#3763).
            if (scan !== owner || step !== scanning) return@launch
            signed.fold(
                onFailure = { error ->
                    scan = SignatureScan()
                    scanReading = null
                    if (error is EvmSend.SignatureForAnotherSend) {
                        step = SendStep.Mismatch(scanning.send, scanning.requestId, scanning.parts, scanning.cancel)
                    } else {
                        scanNotice = ownerWords(error, SIGNATURE_FAILED)
                    }
                },
                onSuccess = { (paired, stored) ->
                    val reads = app.evmReadsFor(checkNotNull(session))
                    val chain = scanning.send.chain
                    // A new send at the nonce of a send Lumio stored takes that send's slot, so it is stored, and the sent page leads, under that send.
                    val (send, sendKind) = inPendingSlot(stored, scanning.send, kind)
                    val machine = SubmitMachine(
                        signed = paired,
                        broadcast = { sent ->
                            withContext(Dispatchers.IO) {
                                // The cancel Lensly signed with the send is stored with its attempt, never broadcast with it (#2806).
                                recordedEvmBroadcast(session, walletId, send, EvmSend.txidOf(sent), store.attempts, sent.value.cancel, sendKind, sent.value.raw) {
                                    EvmSend.broadcast(reads, sent)
                                }
                                    .also { txid -> vault?.txs.recordEvmPending(send, txid) }
                            }
                        },
                        describe = ::evmFailure,
                    )
                    notice = null
                    step = SendStep.Signed(send, machine)
                },
            )
        }
    }

    fun onSignatureText(scanning: SendStep.Scanning, text: String) {
        if (scanBusy) return
        val owner = scan
        // A step applies only while this scan page and this scan still show: Back or Cancel during a decode drops it (#3751).
        scanPump.submit(text, isCurrent = { scan === owner && step === scanning }, decode = { owner.onText(it) }) { result ->
            // A taken part clears the not-part line, as a new code does on Lensly; Ignored changes nothing.
            if (result != SignatureStep.Ignored) scanNotPart = result == SignatureStep.NotPart
            when (result) {
                is SignatureStep.Reading -> {
                    scanReading = ReplyReading(result.received, result.expected)
                }
                is SignatureStep.Complete -> applySignature(scanning, result.ur)
                SignatureStep.Refused -> {
                    scan = SignatureScan()
                    scanReading = null
                    scanNotice = SIGNATURE_FAILED
                }
                SignatureStep.NotPart, SignatureStep.Ignored -> Unit
            }
        }
    }

    // Debug demo mode: a frame opens the send at one of its steps with the form filled in, and the signature of Lensly stands in. Release builds have no stage.
    val demoStage = remember { DebugDemoData.sendStage() }
    LaunchedEffect(demoStage) {
        if (demoStage == null) return@LaunchedEffect
        if (demoStage == "recipient") return@LaunchedEffect
        recipient = if (demoStage == "recipientError") "0x12" else ready.wallet.evmAccounts[1].address
        if (demoStage == "recipientError") return@LaunchedEffect
        amount = if (demoStage == "amountError") "9999" else "0.25"
        step = SendStep.Amount
    }
    LaunchedEffect(fee.edited, step, demoStage) {
        val send = fee.edited
        val now = step
        when {
            demoStage == null -> Unit
            send != null && now is SendStep.Amount -> when (demoStage) {
                "changeRecipient" -> changeRecipient = true
                "feeAdvanced" -> fee.sheetOpen = true
                "amount", "amountError" -> Unit
                else -> step = SendStep.Review(send)
            }
            now is SendStep.Review -> when (demoStage) {
                "show", "scan", "declined", "mismatch" -> confirm(now.send, cancelOf(now.send))
                "signed", "sent", "failed" -> step = SendStep.Signed(now.send, DebugDemoData.signedMachine(failed = demoStage == "failed"))
            }
            now is SendStep.Show -> if (demoStage != "show") startScan(now.send, now.requestId, now.parts, now.cancel)
            now is SendStep.Scanning -> when (demoStage) {
                "scan" -> {
                    scanReading = ReplyReading(REPLY_DEMO_READ, REPLY_DEMO_PARTS)
                }
                "declined" -> step = SendStep.Declined(now.send)
                "mismatch" -> step = SendStep.Mismatch(now.send, now.requestId, now.parts, now.cancel)
            }
        }
    }

    // A debug build can read a fixture in place of the camera, so the signature can be shown without one. Release builds have no fixture.
    LaunchedEffect(step) {
        val now = step
        if (now is SendStep.Scanning) DebugBtcFixture.take()?.split(' ')?.forEach { onSignatureText(now, it) }
    }

    fun openExplorer(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, NO_BROWSER, Toast.LENGTH_SHORT).show()
        }
    }

    val backLabel = navController.backLabel()
    BackHandler {
        when (val now = step) {
            SendStep.Recipient -> if (replaceSendId != null) backToReplace() else navController.popBackStack()
            SendStep.ScanRecipient -> step = SendStep.Recipient
            SendStep.Amount -> if (replaceSendId != null) backToReplace() else step = SendStep.Recipient
            SendStep.ReplaceEdit -> navController.popBackStack()
            is SendStep.Review -> step = if (replaceSendId != null) SendStep.ReplaceEdit else SendStep.Amount
            is SendStep.Show -> step = SendStep.Review(now.send)
            is SendStep.Scanning -> step = SendStep.Show(now.send, now.requestId, now.parts, now.cancel)
            is SendStep.Mismatch -> step = SendStep.Scanning(now.send, now.requestId, now.parts, now.cancel)
            is SendStep.Signed, is SendStep.Declined -> navController.popBackStack()
        }
    }

    // The review's row and the request take this one object (#3810).
    val shownCancel = (step as? SendStep.Review)?.send?.let(::cancelOf)
    val alsoSigned = shownCancel?.let { alsoSignedRow(EvmFormat.amount(it.maxFeeWei, it.chain.decimals, it.chain.symbol)) }
    when (val now = step) {
        SendStep.Recipient -> {
            val chain = selectedChain
            // The error waits until the owner pauses, so it never shows while the first characters are typed.
            var settled by remember { mutableStateOf("") }
            LaunchedEffect(recipient) {
                delay(SETTLE_MS)
                settled = recipient
            }
            val invalid = settled.isNotBlank() && recipientError(settled) != null
            SendRecipientPage(
                value = recipient,
                onValueChange = {
                    recipient = it.trim()
                    notice = null
                },
                error = if (invalid && chain != null) "This isn't a ${chain.name} address" else null,
                hint = if (replaceSendId == null && chain != null && asset == null) coinNotice else bitcoinHint(recipient),
                canContinue = chain != null && (replaceSendId != null || asset != null) && recipient.isNotBlank() && recipientError(recipient) == null,
                accounts = ready.accounts.filterKeys { it.startsWith("0x") && it != addressKeyOf(ready.from) }.map { (address, account) ->
                    SendChoice(title = accountName(account), detail = ownAccountDetail(account), address = address)
                },
                addressBook = ready.wallet.addressBook.map { it.sendChoice() },
                onPick = { choice -> recipient = choice.address },
                onScan = {
                    recipientScanStatus = RECIPIENT_SCAN_HINT
                    step = SendStep.ScanRecipient
                },
                onContinue = { step = if (replaceSendId != null) SendStep.ReplaceEdit else SendStep.Amount },
                backLabel = backLabel,
                offline = offline,
                onBack = { if (replaceSendId != null) backToReplace() else navController.popBackStack() },
                onLock = onLock,
            )
        }
        SendStep.ScanRecipient -> RecipientScanScreen(
            status = recipientScanStatus,
            onText = ::onRecipientText,
            onCancel = { step = SendStep.Recipient },
            onStatusHidden = { recipientScanStatus = RECIPIENT_SCAN_HINT },
        )
        SendStep.Amount -> {
            val chain = selectedChain
            val send = fee.edited
            val notes = remember(recipient, ready.accounts, ready.wallet.addressBook) { notesFor(recipient, ready.accounts, ready.wallet.addressBook) }
            val toName = nameOrAddress(notes, recipient)
            val leaves = send?.takeIf { asset?.token == null }?.let { s ->
                val left = s.balanceWei - s.valueWei - s.maxFeeWei
                if (left.signum() < 0) null else "Leaves ${EvmFormat.amount(left, s.chain.decimals, s.chain.symbol)} after the fee"
            }
            SendAmountPage(
                symbol = asset?.symbol ?: chain?.symbol.orEmpty(),
                toTitle = toName,
                toDetail = notes?.let(::notesDetail).orEmpty(),
                toAddress = recipient,
                fromTitle = fromName,
                fromDetail = send?.let { "${EvmFormat.amount(it.balanceWei, it.chain.decimals, it.chain.symbol)} available" } ?: "Your account",
                asset = asset?.symbol?.takeIf { assets.size > 1 },
                onAsset = if (assets.size > 1) { { assetSheet = true } } else null,
                amount = amount,
                onAmount = { amount = it },
                amountError = amountError,
                leaves = leaves,
                onUseMax = send?.let { s ->
                    {
                        val maxSpend = if (s.token == null) s.balanceWei - s.maxFeeWei else s.tokenBalance ?: BigInteger.ZERO
                        if (maxSpend.signum() > 0) amount = Amounts.format(maxSpend, asset?.decimals ?: 0)
                    }
                },
                networkName = chain?.name.orEmpty(),
                feeText = fee.feeText,
                onFee = { fee.sheetOpen = true },
                note = if (assets.size > 1) null else chain?.let { if (chosenByCode) "Chosen by the code: ${it.name}." else "Chosen for you: ${it.name}, the network this account sends on." },
                feeAlert = fee.feeAlert,
                canReview = send != null && !preparing && amountError == null,
                onReview = { send?.let { step = if (replaceSendId != null) SendStep.ReplaceEdit else SendStep.Review(it) } },
                onChangeRecipient = { changeRecipient = true },
                backLabel = backLabel,
                offline = offline,
                onBack = { if (replaceSendId != null) backToReplace() else step = SendStep.Recipient },
                onLock = onLock,
                overlayOpen = assetSheet || fee.sheetOpen,
            )
            if (assets.size > 1) {
                SendOptionSheet(
                    visible = assetSheet,
                    heading = "Asset",
                    options = assets.map { SendOption(title = it.symbol, detail = assetDetail(it)) },
                    onPick = { index ->
                        contract = assets[index].token?.contract
                        assetSheet = false
                    },
                    onClose = { assetSheet = false },
                )
            }
            val inUse = remember(attempts, fee.suggested, ready.accounts, ready.wallet.addressBook) {
                fee.suggested?.let { suggested ->
                    val pending = pendingNonceAttempts(attempts, evmNetwork(suggested.chain), suggested.confirmedNonce, suggested.nonce).map { (nonce, attempt) ->
                        val notes = attempt.recipient?.let { notesFor(it, ready.accounts, ready.wallet.addressBook) }
                        PendingNonce(nonce, evmPendingNonceLine(attempt, notes, ZoneId.systemDefault()))
                    }
                    NoncesInUse(accountLabelOf(ready, fromName), ready.from, pending)
                }
            }
            EvmFeeSheet(fee = fee, timing = EVM_FEE_TIMING, attempts = attempts, inUse = inUse)
            if (changeRecipient) {
                SendChangeRecipientDialog(
                    keepLabel = toName,
                    onChange = {
                        changeRecipient = false
                        recipient = ""
                        step = SendStep.Recipient
                    },
                    onKeep = { changeRecipient = false },
                )
            }
        }
        SendStep.ReplaceEdit -> {
            val base = replaceBase
            // With no gas estimate the page shows the suggested send, Review stays off and the fee sheet asks for the gas limit, as the Amount step does.
            val send = fee.edited ?: fee.suggested
            val chain = selectedChain
            if (base == null || send == null || chain == null) {
                SendReadingPage(
                    title = EvmReplace.TITLE,
                    notice = if (replace?.isFailure == true) PENDING_UNREADABLE else amountError ?: coinNotice.takeIf { base != null && asset == null },
                    backLabel = backLabel,
                    onBack = { navController.popBackStack() },
                    onLock = onLock,
                )
            } else {
                val view = replaceViewOf(base, send, chain, fee.fast, review = false, ready, fromName)
                ReplaceEditPage(
                    view = fee.feeText?.takeIf { fee.edited == null }?.let { view.copy(fee = it) } ?: view,
                    onChangeRecipient = { changeRecipient = true },
                    onChangeAmount = { leaveReplace(SendStep.Amount) },
                    onChangeFee = { fee.sheetOpen = true },
                    onReview = { fee.edited?.let { step = SendStep.Review(it) } },
                    canReview = fee.edited != null && !preparing && amountError == null,
                    onExplorer = explorerOf(chain, ::openExplorer),
                    backLabel = backLabel,
                    offline = offline,
                    onBack = { navController.popBackStack() },
                    onLock = onLock,
                    overlayOpen = fee.sheetOpen,
                    notice = amountError,
                )
                EvmFeeSheet(fee = fee, timing = EVM_FEE_TIMING, attempts = attempts)
            }
            if (changeRecipient) {
                SendChangeRecipientDialog(
                    keepLabel = nameOrAddress(notesFor(recipient, ready.accounts, ready.wallet.addressBook), recipient),
                    onChange = {
                        changeRecipient = false
                        leaveReplace(SendStep.Recipient)
                        recipient = ""
                    },
                    onKeep = { changeRecipient = false },
                )
            }
        }
        is SendStep.Review -> if (replaceBase != null && selectedChain != null) {
            val notes = remember(now.send.to, ready.accounts, ready.wallet.addressBook) { notesFor(now.send.to, ready.accounts, ready.wallet.addressBook) }
            val view = replaceViewOf(replaceBase, now.send, selectedChain, fee.fast, review = true, ready, fromName, app.defaultTokens)
            var feeTickedFor by remember { mutableStateOf<PreparedSend?>(null) }
            val feeRow = evmFeeConfirm(now.send, feeTickedFor) { ticked -> feeTickedFor = if (ticked) now.send else null }
            var bookTicked by remember(now.send) { mutableStateOf(false) }
            val bookRow = addressBookConfirm(ready.wallet, bookTicked) { bookTicked = it }
            val canShow = feeRow?.ticked != false && bookRow?.ticked != false
            val name = view.recipientName?.let { AnnotatedString(isolated(it)) } ?: nameWithEnds(null, now.send.to)
            val firstTime = if (view.changedTo != null && isFirstTime(notes)) listOf(FIRST_TIME) else emptyList()
            ReplaceReviewPage(
                view = view,
                heading = headingWithRecipient(view.heading, name),
                warnings = firstTime + lookalikeWarnings(notes) + EvmAdvanced.warnings(fee.suggested ?: now.send, now.send),
                confirms = listOfNotNull(bookRow, feeRow),
                canShow = canShow,
                onShow = { if (canShow) confirm(now.send, shownCancel) },
                onExplorer = explorerOf(selectedChain, ::openExplorer),
                backLabel = backLabel,
                offline = offline,
                onBack = { step = SendStep.ReplaceEdit },
                onLock = onLock,
                notice = notice,
            )
        } else {
            val notes = remember(now.send.to, ready.accounts, ready.wallet.addressBook) { notesFor(now.send.to, ready.accounts, ready.wallet.addressBook) }
            val toName = nameOrAddress(notes, now.send.to)
            // Null while the vault is read: Show to Lensly stays off until the check of an own pending send with this nonce is done (#1894).
            val ownPending by produceState<OwnPendingCheck?>(initialValue = null, now.send) {
                value = withContext(Dispatchers.IO) { runCatching { EvmOwnPending.replacesOwnPending(session, now.send) }.getOrNull() }
            }
            var ownPendingTicked by remember(now.send) { mutableStateOf(false) }
            val confirmRow = EvmOwnPending.warningOf(ownPending, now.send.nonce)?.let { text ->
                SendConfirm(text, EvmOwnPending.TICK, EvmOwnPending.HINT, ownPendingTicked) { ownPendingTicked = it }
            }
            var feeTickedFor by remember { mutableStateOf<PreparedSend?>(null) }
            val feeRow = evmFeeConfirm(now.send, feeTickedFor) { ticked -> feeTickedFor = if (ticked) now.send else null }
            var bookTicked by remember(now.send) { mutableStateOf(false) }
            val bookRow = addressBookConfirm(ready.wallet, bookTicked) { bookTicked = it }
            val canShow = ownPending != null && confirmRow?.ticked != false && feeRow?.ticked != false && bookRow?.ticked != false
            SendReviewPage(
                heading = reviewHeading(now.send, fromName, nameWithEnds(notes, now.send.to)),
                toTitle = toName,
                toIndex = notes?.internal?.placeMark(),
                toDetail = notes?.let(::notesDetail).orEmpty(),
                toAddress = now.send.to,
                validLine = "Address is valid on ${now.send.chain.name}",
                firstTime = if (isFirstTime(notes)) FIRST_TIME else null,
                rows = reviewRows(
                    now.send,
                    fromName,
                    fromRowOf(ready.from, ready.accounts[addressKeyOf(ready.from)], fromName, ready.index, ready.wallet.name),
                    bundled = app.defaultTokens,
                ) + listOfNotNull(alsoSigned),
                warnings = lookalikeWarnings(notes) + EvmAdvanced.warnings(fee.suggested ?: now.send, now.send),
                notice = notice,
                onShow = { if (canShow) confirm(now.send, shownCancel) },
                onEdit = {
                    notice = null
                    step = SendStep.Amount
                },
                confirms = listOfNotNull(bookRow, confirmRow, feeRow),
                canShow = canShow,
                backLabel = backLabel,
                offline = offline,
                onBack = { step = SendStep.Amount },
                onLock = onLock,
            )
        }
        is SendStep.Show -> SendShowPage(
            parts = now.parts,
            onNext = { startScan(now.send, now.requestId, now.parts, now.cancel) },
            // In the replace flow the way out is Go Back, to the review, so "Cancel" never means leave this screen (#2805).
            onCancel = { step = if (replaceSendId != null) SendStep.Review(now.send) else SendStep.Declined(now.send) },
            leaveLabel = if (replaceSendId != null) GO_BACK else "Cancel Send",
            backLabel = backLabel,
            offline = offline,
            onBack = { step = SendStep.Review(now.send) },
            onLock = onLock,
        )
        is SendStep.Scanning -> SignatureScanScreen(
            reading = scanReading,
            notice = scanNotice,
            onText = { text -> onSignatureText(now, text) },
            onBack = { step = SendStep.Show(now.send, now.requestId, now.parts, now.cancel) },
            // In the replace flow the way out is Go Back, to the review, here as on Show to Lensly (#2805).
            onCancel = { step = if (replaceSendId != null) SendStep.Review(now.send) else SendStep.Declined(now.send) },
            leaveLabel = if (replaceSendId != null) GO_BACK else "Cancel Send",
            backLabel = backLabel,
            onLock = onLock,
            onStartAgain = if (scanNotPart) ({ scanAgain() }) else null,
        )
        is SendStep.Mismatch -> {
            val toNotes = notesFor(now.send.to, ready.accounts, ready.wallet.addressBook)
            SendOutcomePage(
                heading = "This Signature Is for a Different Send",
                body = mismatchBody(amountText(now.send), fromName, now.send.from),
                bodyAddress = now.send.from,
                notes = mismatchNotes(amountText(now.send), nameWithAddress(toNotes, now.send.to), nameDropped(toNotes)),
                detail = null,
                primary = "Scan Again",
                primaryIcon = ClearAirGlyph.SCAN,
                onPrimary = { startScan(now.send, now.requestId, now.parts, now.cancel) },
                secondary = "Cancel Send",
                // Lensly's reply was read, so nothing says Lensly did not sign: Cancel Send leaves the send (Decision 2026-12-10, #3346).
                onSecondary = { navController.popBackStack() },
                backLabel = backLabel,
                onBack = { step = SendStep.Scanning(now.send, now.requestId, now.parts, now.cancel) },
                onLock = onLock,
            )
        }
        is SendStep.Declined -> SendDeclinedPage(
            amount = amountText(now.send),
            fromName = fromName,
            fromAddress = now.send.from,
            backLabel = backLabel,
            onBack = { navController.popBackStack() },
            onLock = onLock,
        )
        is SendStep.Signed -> SignedSendSteps(
            machine = now.machine,
            headline = "Your ${now.send.chain.symbol} Is on Its Way",
            amount = amountText(now.send),
            recipient = nameWithAddress(notesFor(now.send.to, ready.accounts, ready.wallet.addressBook), now.send.to),
            address = now.send.to,
            summary = sendSummary(amountText(now.send), notesFor(now.send.to, ready.accounts, ready.wallet.addressBook), now.send.to),
            nameDropped = nameDropped(notesFor(now.send.to, ready.accounts, ready.wallet.addressBook)),
            network = now.send.chain.name,
            timing = EVM_SENT_TIMING,
            fromName = fromName,
            fromAddress = now.send.from,
            arrival = app.arrivalsOf(session)?.let { arrivals ->
                ArrivalWatch(
                    arrivals = arrivals,
                    network = NetworkId(Networks.evm(now.send.chain.chainId), now.send.chain.testnet),
                    arrivedHeadline = "Your ${now.send.chain.symbol} Has Arrived",
                    read = EvmSendLanding(
                        reads = app.evmReadsFor(session),
                        send = now.send,
                        onReceipt = { hash, receipt -> vault?.txs.recordEvmReceipt(now.send, hash, receipt) },
                        onDropped = { hash -> vault?.txs.recordEvmDropped(now.send, hash) },
                    )::landing,
                )
            },
            explorerUrl = { hash -> EvmSend.explorerLink(now.send.chain, hash) },
            onExplorer = { hash -> EvmSend.explorerLink(now.send.chain, hash)?.let(::openExplorer) },
            onSent = {},
            onStop = { navController.popBackStack() },
            onDone = { navController.popBackStack() },
            onReview = { step = SendStep.Review(now.send) },
            onCancel = { navController.navigate(LumioRoute.cancel(walletId, account, now.send.chain.chainId, now.send.sendId)) },
            onPendingSend = { navController.navigate(LumioRoute.pendingSend(walletId, account, now.send.chain.chainId, now.send.sendId)) },
            lastChanceSeconds = DebugDemoData.lastChanceSeconds(transactions.lastChanceSeconds, demoStage),
            backLabel = backLabel,
            offline = offline,
            onLock = onLock,
        )
    }
}

/** The note of a review whose recipient neither the device nor the Address Book names. */
internal const val FIRST_TIME = "First time sending here. Compare every group with where you got it."

/**
 * The page of the replacement [send] of [base] on [chain] (#2764 T3), its recipient named as Pending Send names it, and the attempts already sent as
 * Pending Send lists them (none when they do not hold what that list shows).
 */
private fun replaceViewOf(
    base: ReplaceBase,
    send: PreparedSend,
    chain: EvmChain,
    fast: Boolean,
    review: Boolean,
    ready: SendContext,
    fromName: String,
    bundled: List<Token> = emptyList(),
): ReplaceView {
    val (name, line) = recipientOf(notesFor(send.to, ready.accounts, ready.wallet.addressBook))
    val rows = runCatching { EvmPendingSend.viewOf(base.attempts, chain, fromName, null, null, null, System.currentTimeMillis()).attempts }.getOrDefault(emptyList())
    return EvmReplace.viewOf(base, send, chain, fast, review, name, line, rows, bundled)
}

/** What opens an attempt's transaction ID on [chain]'s explorer, or null when the chain has none on file. */
private fun explorerOf(chain: EvmChain, open: (String) -> Unit): ((String) -> Unit)? =
    if (EvmSend.explorerLink(chain, "0x" + "0".repeat(64)) != null) { { hash -> EvmSend.explorerLink(chain, hash)?.let(open) } } else null

/** The timing line of the Sent screen on every EVM chain. Lumio holds no block time per chain, so the line states only what the network is doing. */
internal const val EVM_SENT_TIMING = "Waiting for the network to confirm the transaction."

/** The timing line of the fee sheet on every EVM chain. It states only that arrival depends on the network and the fee, because Lumio holds no block time per chain. */
internal const val EVM_FEE_TIMING = "Arrival time depends on the network and the fee."

/** The notes of [address]: the device's own accounts first, then the Address Book. Null when neither knows the address. */
private fun notesFor(address: String, accounts: Map<String, InternalAccount>, addressBook: List<AddressBookEntry>): AddressNotes? =
    addressNotesOf(address, EVM_FAMILY, accounts, addressBook)

/** The name an account goes by on the screens: its own name, else the name the app gave it. */
private fun accountName(account: InternalAccount?): String = account?.plainName().orEmpty()

/** The name of the account the send is from, or "Account" with its place when the account has no name. */
internal fun fromNameOf(ready: SendContext): String = accountName(ready.accounts[addressKeyOf(ready.from)]).ifBlank { "Account ${ready.index + 1}" }

/** The account as the fee sheet's list of nonces in use names it: "Name #place", as the From row of a named account reads, else [fromName]. */
private fun accountLabelOf(ready: SendContext, fromName: String): String =
    if (ready.accounts[addressKeyOf(ready.from)]?.let { plainNameOrNull(it.displayName) } != null) "${isolated(fromName)} #${ready.index}" else fromName

/**
 * The nonces in use at an EVM account on [network] that an attempt of Lumio holds, each with that attempt, highest nonce first (#2988). A nonce is in use
 * from [confirmed], the confirmed count, up to below [pending], the pending count, both read with the send; a nonce below is in a block, and the endpoint
 * holds no transaction at or above [pending]. Of several attempts with one nonce (a send and its replacement) the one sent last stands for it. A revoke
 * (#2764) stands for no nonce: the send at that nonce does.
 */
internal fun pendingNonceAttempts(attempts: List<SendAttempt>, network: NetworkId, confirmed: Long, pending: Long): List<Pair<Long, SendAttempt>> =
    attemptsFrom(attempts.filterNot { it.kind == AttemptKind.REVOKE }, network, confirmed)
        .filterKeys { it < pending }
        .map { (nonce, same) -> nonce to same.maxBy { it.sentAtMs } }
        .sortedByDescending { it.first }

/**
 * The replacement minimum of each nonce that Lumio holds attempts at (#3220, Decision 2026-12-10): [ReplacementFee.evmMinimum] over every pending
 * attempt at that nonce, as the cancel of a send takes it. Every nonce from [confirmed], the confirmed count, counts: those of [pendingNonceAttempts] and
 * a queued one at or above the pending count (a send in a gap). A nonce with no pending attempt, or with one that does not hold its fee, has no known
 * minimum and is left out.
 */
internal fun replacementMinimums(attempts: List<SendAttempt>, network: NetworkId, confirmed: Long): Map<Long, EvmFee> =
    attemptsFrom(attempts, network, confirmed)
        .mapNotNull { (nonce, same) -> runCatching { ReplacementFee.evmMinimum(same) }.getOrNull()?.let { nonce to it } }
        .toMap()

/** The attempts on [network] at each nonce from [confirmed], the confirmed count, up. */
private fun attemptsFrom(attempts: List<SendAttempt>, network: NetworkId, confirmed: Long): Map<Long, List<SendAttempt>> {
    val key = TxStore.networkKey(network)
    return attempts
        .mapNotNull { attempt -> (attempt.slot as? AttemptSlot.Evm)?.nonce?.takeIf { attempt.chain == key && it >= confirmed }?.let { it to attempt } }
        .groupBy({ it.first }, { it.second })
}

/**
 * The line of a pending send in the fee sheet's list of nonces in use, as the approved frame us-sheet-eth writes it: "1,000 USDC to Bob · sent 14:02 ·
 * max fee 2.4 gwei". The recipient's name comes from its [notes] ([notesName]), else the short form of its address stands. A part the attempt did not
 * keep is left out. When a name before the one shown looks like part of an address ([nameDropped]), the line's first line says why (#3437).
 */
internal fun evmPendingNonceLine(attempt: SendAttempt, notes: AddressNotes?, zone: ZoneId): String {
    val name = notes?.let(::notesName)?.takeIf { it.isNotEmpty() }
    val amount = attempt.amount
    val asset = attempt.asset
    val what = if (amount != null && asset != null) "${groupedDigits(Amounts.format(amount, asset.decimals))} ${asset.symbol}" else null
    val to = attempt.recipient?.let { "to ${name?.let(::isolated) ?: AddressGroups.compact(canonicalAddress(it))}" }
    val head = listOfNotNull(what, to).joinToString(" ").takeIf { it.isNotEmpty() }
    val sent = "sent ${SENT_CLOCK.format(Instant.ofEpochMilli(attempt.sentAtMs).atZone(zone))}"
    val fee = attempt.maxFeePerGas?.let { "max fee ${EvmAdvanced.gwei(it)} gwei" }
    return withAddressLikeReason(listOfNotNull(head, sent, fee).joinToString(" · "), nameDropped(notes))
}

/** [exact], a plain decimal amount, with its whole part in groups of three, as the frame writes "1,000 USDC". Every digit stays. */
private fun groupedDigits(exact: String): String {
    val whole = exact.substringBefore('.')
    val grouped = String.format(Locale.ROOT, "%,d", BigInteger(whole))
    return if ('.' in exact) "$grouped.${exact.substringAfter('.')}" else grouped
}

private val SENT_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

/** The name of an address as a title: its Address Book name, else its account's name, as plain text. Empty when neither gives one. */
internal fun notesName(notes: AddressNotes): String =
    plainNameOrNull(notes.entry?.name) ?: notes.internal?.plainName().orEmpty()

/** The title of [address]: its name when [notes] give one, else the address in groups. The address is in full on the page, never replaced. */
internal fun nameOrAddress(notes: AddressNotes?, address: String): String =
    notes?.let(::notesName)?.takeIf { it.isNotEmpty() } ?: groupAddress(address)

/**
 * Whether a name [notesName] would give looks like part of an address and is dropped (#3423): the Address Book entry's name, an account's Display
 * Name with no entry name before it, or the account's Auto-Name with neither before it (#3441). A name after the one shown is not counted. A page
 * that names the recipient through [nameWithAddress] or [sendSummary], a cancel review and a fee sheet's line of a pending send say why when it is (#3437).
 */
internal fun nameDropped(notes: AddressNotes?): Boolean = droppedBefore(notes?.entry?.name, notes?.internal?.displayName, notes?.internal?.autoName)

/**
 * Whether a name of this account tried before the one it shows looks like part of an address and is dropped (#3442): its Display Name, or its Auto-Name
 * with no Display Name before it. Its label and wallet name are not counted. A place that names an own account by [InternalAccount.plainName] says why
 * when it is, even when the Auto-Name stands in.
 */
internal fun InternalAccount.nameDropped(): Boolean = droppedBefore(displayName, autoName)

/** Whether one of [names], tried in order up to the first plain one ([plainNameOrNull]), looks like part of an address ([isAddressLikeName]). */
internal fun droppedBefore(vararg names: String?): Boolean = names.asList().takeWhile { plainNameOrNull(it) == null }.any(::isAddressLikeName)

/** [address] in a sentence: "Name (address in groups)" when [notes] name it, else the address in groups. A name never stands for it alone. */
internal fun nameWithAddress(notes: AddressNotes?, address: String): String =
    notes?.let(::notesName)?.takeIf { it.isNotEmpty() }?.let { "${isolated(it)} (${groupAddress(address)})" } ?: groupAddress(address)

/**
 * The On Its Way line of an Ethereum send: the amount to the name the notes give, then the recipient's full address in groups of four, as
 * "0.25 MON to Name · 0x1020 … 122D". With no name, the amount to the address alone. A status page that names a party shows its address in full (#4178).
 */
internal fun sendSummary(amount: String, notes: AddressNotes?, address: String): String {
    val full = groupAddress(canonicalAddress(address))
    return notes?.let(::notesName)?.takeIf { it.isNotEmpty() }?.let { "$amount to ${isolated(it)} · $full" } ?: "$amount to $full"
}

/**
 * The recipient in a heading: "Name (start and end of the address)" when [notes] name it, else the address in groups. The address is in the mono face,
 * and the full address is on the page.
 */
internal fun nameWithEnds(notes: AddressNotes?, address: String): AnnotatedString {
    val name = notes?.let(::notesName)?.takeIf { it.isNotEmpty() } ?: return monoText(groupAddress(address))
    return buildAnnotatedString {
        append("${isolated(name)} (")
        withStyle(monoStyle(TextUnit.Unspecified)) { append(addressEnds(address)) }
        append(")")
    }
}

/** [text] in the mono face. */
private fun monoText(text: String): AnnotatedString = buildAnnotatedString { withStyle(monoStyle(TextUnit.Unspecified)) { append(text) } }

/** A review heading: [before] as it is, then [recipient] with its address in the mono face (see [nameWithEnds]), then the question mark. */
internal fun headingWithRecipient(before: String, recipient: AnnotatedString): AnnotatedString = buildAnnotatedString {
    append(before)
    append(recipient)
    append("?")
}

/** Whether neither the device nor the Address Book names the address, so it is the first time it shows here. */
internal fun isFirstTime(notes: AddressNotes?): Boolean = notes?.internal == null && notes?.entry == null

/** The warning of an address that looks like a saved entry but differs, with the saved address to compare. Empty when it does not. */
internal fun lookalikeWarnings(notes: AddressNotes?): List<String> =
    notes?.lookalike?.let { listOf("${lookalikeWarningText(it)}. ${isolated(it.plainName())} is saved as ${groupAddress(it.address)}.") }.orEmpty()

/** The warning of a send review whose Address Book could not be read, so the recipient was not checked for a lookalike (#3581, the words of Lensly's #3533). */
internal const val ADDRESS_BOOK_UNREAD = "Lumio could not read your Address Book, so it could not check this address for a lookalike."

/** The label of the box that [ADDRESS_BOOK_UNREAD] needs ticked before Show to Lensly turns on. */
internal const val ADDRESS_BOOK_TICK = "I checked this address myself."

/** The line under Show to Lensly while the box of [ADDRESS_BOOK_UNREAD] is not ticked. */
internal const val ADDRESS_BOOK_HINT = "Tick the box to show this send."

/**
 * The tick row of a send review from [wallet] whose Address Book is unknown ([PairedWallet.addressBookUnread]): its recipient was checked against no
 * saved entry, so the review warns and waits for the tick (#3581). Null when the book was read.
 */
internal fun addressBookConfirm(wallet: PairedWallet?, ticked: Boolean, onTick: (Boolean) -> Unit): SendConfirm? =
    if (wallet?.addressBookUnread == true) SendConfirm(ADDRESS_BOOK_UNREAD, ADDRESS_BOOK_TICK, ADDRESS_BOOK_HINT, ticked, onTick) else null

/**
 * The line under the recipient's title ([nameOrAddress]) on the Amount and Review pages. Its first line says why ([ADDRESS_LIKE_NAME_REASON], #3386) only
 * when a name the title or this line would show looks like part of an address: the entry's name, an account's Display Name with no entry name before
 * it, the wallet name of a named account, or the label of an entry that is no account. A label or name neither of them shows is not counted.
 */
internal fun notesDetail(notes: AddressNotes): String {
    notes.internal?.let { own ->
        val dropped = nameDropped(notes) || (plainNameOrNull(own.displayName) != null && isAddressLikeName(own.walletName))
        return withAddressLikeReason(own.reviewDetail(), dropped)
    }
    val entry = notes.entry ?: return ""
    val saved = entry.plainLabel()
    return withAddressLikeReason(if (entry.chain?.namespace == EVM_FAMILY.namespace) "$saved\n$SAVED_FOR_ALL_EVM" else saved, entry.hasAddressLikeName())
}

/** The line under the label of an EVM entry: the same account is on every EVM network. */
internal const val SAVED_FOR_ALL_EVM = "Saved for all EVM networks"

/**
 * The fee confirm of [send] on the Review page (#1895), or null when its Max Fee needs no tick ([FeeCheck]). The box is ticked only for the send
 * [tickedFor] names, so a fee changed in the fee sheet, which makes a new send, clears it.
 */
internal fun evmFeeConfirm(send: PreparedSend, tickedFor: PreparedSend?, onTick: (Boolean) -> Unit): SendConfirm? {
    val finding = FeeCheck.check(send.maxFeeWei, send.balanceWei, send.valueWei.takeIf { send.token == null }) ?: return null
    val fee = EvmFormat.amount(send.maxFeeWei, send.chain.decimals, send.chain.symbol)
    val text = FeeCheck.warning("The fee can be up to $fee.", finding, amountText(send), send.chain.symbol)
    return SendConfirm(text, FeeCheck.TICK, FeeCheck.HINT, ticked = tickedFor === send, onTick = onTick)
}

private fun amountText(send: PreparedSend): String {
    val token = send.token
    return if (token == null) {
        EvmFormat.amount(send.valueWei, send.chain.decimals, send.chain.symbol)
    } else {
        EvmFormat.amount(send.valueWei, token.decimals, plainNameOf(token.symbol))
    }
}

internal fun reviewHeading(send: PreparedSend, fromName: String, toName: AnnotatedString): AnnotatedString =
    headingWithRecipient("Send ${amountText(send)} from ${isolated(fromName)} to ", toName)

/**
 * The signature-mismatch page's body: Lensly's reply answers another send, so this one is still in the account, named as the Review names it
 * ([fromName], never an Address Book entry of the same address) with its full address [from] in groups.
 */
internal fun mismatchBody(amount: String, fromName: String, from: String): String =
    "Nothing was sent, and your $amount is still in ${isolated(fromName)} (${groupAddress(from)})."

/**
 * The signature-mismatch page's notes: Lumio never sends a signature that does not match the send, so it sends none here. The note that names the
 * recipient starts with [ADDRESS_LIKE_NAME_REASON] when [nameDropped] (#3423).
 */
internal fun mismatchNotes(amount: String, toName: String, nameDropped: Boolean): List<Pair<String, String>> = listOf(
    "What Happened" to "Lensly's reply doesn't match this send. Lumio never sends a signature that doesn't match.",
    "What You Can Do" to withAddressLikeReason("On Lensly, check that it shows $amount to $toName, then scan its reply again.", nameDropped),
)

/**
 * The rows under the recipient on the Review page, in the order Lensly shows them: the amount, the most the fee can be, the nonce the send uses (#1894),
 * the network and the sender, named with its full address.
 * A token that is not in the [bundled] list adds three rows after the amount (#1896): its symbol, as plain text so it cannot reorder the mark, marked as
 * a custom token that is not verified, its full
 * contract address, and the amount in base units with the decimals the network reports. The list is empty by default, so a caller that names none marks
 * every token.
 * A send ends with the hash of its calldata only when Lensly cannot read that calldata, the same condition under which Lensly shows the hash row.
 */
internal fun reviewRows(
    send: PreparedSend,
    fromName: String,
    from: SummaryRow = SummaryRow("From", "${isolated(fromName)} (${groupAddress(send.from)})"),
    bundled: List<Token> = emptyList(),
): List<SummaryRow> = buildList {
    add(SummaryRow("Amount", amountText(send)))
    addAll(customTokenRows(send, bundled))
    add(SummaryRow("Max Fee", EvmFormat.amount(send.maxFeeWei, send.chain.decimals, send.chain.symbol)))
    if (send.token == null) add(SummaryRow("Total at Most", EvmFormat.amount(send.maxCostWei, send.chain.decimals, send.chain.symbol)))
    add(SummaryRow("Nonce", send.nonce.toString()))
    add(SummaryRow("Network", "${send.chain.name} · ID ${send.chain.chainId}"))
    add(from)
    val calldata = Numeric.hexStringToByteArray(send.tx.data)
    if (showsCalldataHash(calldata)) add(SummaryRow(CALLDATA_HASH_LABEL, calldataHash(calldata), mono = true))
}

/** The rows that name a token of [send] that is not one of the [bundled] ones: its symbol, contract and base units. */
internal fun customTokenRows(send: PreparedSend, bundled: List<Token>): List<SummaryRow> {
    val token = send.token?.takeUnless { TokenCatalog.isBundled(bundled, it) } ?: return emptyList()
    return listOf(
        SummaryRow("Token", TokenCatalog.customTokenValue(token.symbol)),
        SummaryRow("Contract", groupAddress(token.contract), mono = true),
        SummaryRow("Base Units", "${send.valueWei} (${token.decimals} decimals, as the network reports)"),
    )
}

/**
 * The From row of a review. A named account of this device reads "Name #place · Wallet", as its frame does, shows its full address under the line and speaks it in full; an
 * unnamed one keeps "Name (address)".
 */
internal fun fromRowOf(from: String, account: InternalAccount?, fromName: String, index: Int, walletName: String): SummaryRow {
    if (account?.let { plainNameOrNull(it.displayName) } == null) {
        return SummaryRow("From", "${isolated(fromName)} (${groupAddress(from)})", note = ADDRESS_LIKE_NAME_REASON.takeIf { account?.nameDropped() == true })
    }
    val line = "${isolated(fromName)} #$index · ${isolated(walletName)}"
    val address = groupAddress(from)
    return SummaryRow("From", line, detail = address, detailAddress = true, spoken = AnnotatedString("$line, ") + (spokenMintName(address) ?: AnnotatedString(address)))
}

private fun assetDetail(asset: SendAsset): String {
    val token = asset.token ?: return "Native Coin"
    val balance = asset.balance ?: return "No balance on this address"
    return "Balance " + EvmFormat.amount(balance, token.decimals, token.symbol)
}

private fun bitcoinHint(text: String): String? =
    if (text.startsWith(BITCOIN_PREFIX_MAIN) || text.startsWith(BITCOIN_PREFIX_TEST)) {
        "It looks like a Bitcoin address. To send BTC, start from a Bitcoin account."
    } else {
        null
    }

/**
 * Reads the send's wallet, address and chains from the open vault, with the tokens each chain lists and the tokens the address holds in the
 * balance cache. The chains are the enabled ones on the side [mode] chooses, as on the wallet's portfolio. It runs off the main thread.
 */
@VisibleForTesting
internal fun loadSend(app: LumioApp, session: VaultSession, walletId: String, account: AccountId, mode: NetworkMode): SendLoad = runCatching {
    val wallets = PairedWallets.list(session)
    val wallet = wallets.firstOrNull { it.id == walletId } ?: return@runCatching SendLoad.Missing
    val index = WalletAccounts.indexOf(wallet, account) ?: return@runCatching SendLoad.Missing
    val from = wallet.evmAccounts.getOrNull(index)?.address ?: return@runCatching SendLoad.Missing
    val settings = EvmSettingsStore.read(session)
    if (index !in 0 until settings.addressCount) return@runCatching SendLoad.Missing
    val enabled = EvmCatalog.chains(app.registry, settings).filter { it.chainId in settings.enabled }
    val chains = enabled.filter { mode.holds(it) }
    val tokensOf = app.tokensFor(session)
    val held = TokenPortfolio.holdingsAt(wallet.id, from, chains, tokensOf, TokenBalanceCache.read(session))
    SendLoad.Ready(SendContext(wallet, index, from, settings, chains, enabled.filterNot { mode.holds(it) }, held, tokensOf, ownAccountsOf(wallets)))
}.getOrDefault(SendLoad.Missing)

/** The words a failure shows: the owner's words for a refusal (an invalid input, a signature that is not this one, an endpoint's answer), else [fallback]. */
/** The words of a failed EVM submission; after an [unknown] outcome they never say that the network did not take the transaction ([notSentWords]). */
internal fun evmFailure(error: Throwable, unknown: Boolean): SubmitFailure = SubmitFailure(ownerWords(error, notSentWords(BROADCAST_FAILED, unknown)))

private fun ownerWords(error: Throwable, fallback: String): String = when (error) {
    is IllegalArgumentException -> error.message ?: fallback
    is RpcFailure -> error.message ?: fallback
    else -> fallback
}

/**
 * Stores the broadcast of an EVM send: its nonce as the slot, what it moves and to whom, and its fee terms. A token send's asset is the token, its contract in
 * lower case as the history holds it; a coin send's asset is the chain's native coin. A transaction with one gas price is stored as legacy, that price in both
 * fee fields. A send that already holds an attempt of [txid] (a retry of the same bytes after an unknown outcome) keeps that one. A cancel is stored as
 * [AttemptKind.CANCEL] under the ID of the send it cancels. [cancel], the cancel Lensly signed with the send, is kept in the attempt and not broadcast (#2806).
 * [raw], the signed bytes of the attempt, is kept so Pending Send can send them again once the network no longer holds them (#3379).
 */
internal suspend fun TxAttemptStore.recordEvmBroadcast(
    send: PreparedSend,
    txid: String,
    kind: AttemptKind = AttemptKind.SEND,
    cancel: EvmSignedCancel? = null,
    raw: ByteArray? = null,
) {
    afterBroadcast {
        if (attempts(send.sendId).any { it.txid == txid }) return@afterBroadcast
        val chain = send.chain
        val asset = evmAssetOf(send)
        val gasPrice = send.tx.gasPrice
        val fee = AttemptFeeDetail.Evm(
            maxPriorityFeePerGas = gasPrice ?: send.maxPriorityFeePerGas,
            gasLimit = send.gasLimit,
            legacy = gasPrice != null,
        )
        val network = NetworkId(Networks.evm(chain.chainId), chain.testnet)
        recordBroadcast(
            send.sendId, send.from, network, txid, send.maxFeeWei, AttemptSlot.Evm(send.nonce), kind,
            amount = send.valueWei, asset = asset, recipient = send.to, feeDetail = fee, maxFeePerGas = gasPrice ?: send.maxFeePerGas,
            presignedCancel = cancel?.let(::presignedCancelOf), raw = raw,
        )
    }
}

/**
 * The ID of the send, other than [send]'s own, whose attempt among [attempts], the account's stored attempts, uses [send]'s nonce on its chain: the
 * pending send whose slot [send] takes (#2764). Null when no stored attempt uses that nonce.
 */
internal fun slotSendIdOf(attempts: List<SendAttempt>, send: PreparedSend): String? {
    val key = TxStore.networkKey(evmNetwork(send.chain))
    return attempts.firstOrNull { it.chain == key && (it.slot as? AttemptSlot.Evm)?.nonce == send.nonce && it.sendId != send.sendId }?.sendId
}

/**
 * [send] and its attempt [kind] as Lumio stores them (#2764): a new send (kind SEND) at the nonce of a pending send that [attempts], the account's stored
 * attempts, hold takes that send's slot, so it carries that send's ID and is its REPLACE attempt, as a Bitcoin, Solana or Algorand send in a pending
 * send's slot is. Pending Send of that send then lists it. Any other send, and a cancel or a replacement, stays as it is.
 */
internal fun inPendingSlot(attempts: List<SendAttempt>, send: PreparedSend, kind: AttemptKind): Pair<PreparedSend, AttemptKind> {
    if (kind != AttemptKind.SEND) return send to kind
    val id = slotSendIdOf(attempts, send) ?: return send to kind
    return send.inSlot(id, send.nonce, EvmFee(send.maxFeePerGas, send.maxPriorityFeePerGas)) to AttemptKind.REPLACE
}

/**
 * Runs [broadcast] of [send], whose transaction hash is [txid], and records the send once the network accepted it, or may hold it: its nonce, so a later
 * send with it warns (#1894), and its attempt with what Lumio sent, so the fee sheet lists its nonce in use (#3036). A refusal records neither.
 */
internal suspend fun recordedEvmBroadcast(
    session: VaultSession,
    walletId: String,
    send: PreparedSend,
    txid: String,
    attempts: TxAttemptStore,
    cancel: EvmSignedCancel? = null,
    kind: AttemptKind = AttemptKind.SEND,
    raw: ByteArray? = null,
    broadcast: suspend () -> String,
): String =
    EvmOwnPending.recordingBroadcast(
        record = {
            attempts.recordEvmBroadcast(send, txid, kind, cancel, raw)
            EvmSentNonces.add(session, walletId, send.chain.chainId, send.from, send.nonce)
        },
        broadcast = broadcast,
    )

/** [cancel] as the send's attempt stores it (#2806). */
private fun presignedCancelOf(cancel: EvmSignedCancel): PresignedCancel = PresignedCancel(
    raw = cancel.raw.toHex(),
    maxFeePerGas = cancel.cancel.maxFeePerGas,
    feeDetail = AttemptFeeDetail.Evm(cancel.cancel.maxPriorityFeePerGas, cancel.cancel.gasLimit, legacy = false),
    signedAtMs = cancel.signedAtMs,
)

/** The asset of an EVM send as the history holds it: the token, its contract in lower case, or the chain's native coin. */
private fun evmAssetOf(send: PreparedSend): TxAsset =
    send.token?.let { TxAsset(contract = it.contract.lowercase(), symbol = it.symbol, name = it.name, decimals = it.decimals) }
        ?: TxAsset(contract = null, symbol = send.chain.symbol, name = send.chain.name, decimals = send.chain.decimals)

/**
 * Stores an EVM send that the network accepted (it returned the hash) as a pending row of the sending account's history, so the send is pending from its
 * broadcast until a receipt is seen (owner, 2026-12-09), as a Bitcoin send is while the server lists it unconfirmed. The row's id is the one the explorer's
 * row of the same transaction has, so that row replaces it once the explorer lists the mined transaction; [recordEvmReceipt] ends it when the send's watch
 * reads the receipt first, and [recordEvmDropped] removes it when the watch finds the transaction dropped. Like the attempt, the row is history only: the network holds the transaction, so a failure to store it is dropped.
 */
internal suspend fun TxStore?.recordEvmPending(send: PreparedSend, txid: String, nowMs: Long = System.currentTimeMillis()) {
    val store = this ?: return
    afterBroadcast {
        val network = evmNetwork(send.chain)
        val id = txIdOf(network, txid)
        // A row the explorer or a receipt has already ended (a retried broadcast of a mined send answers with its hash) is left as it is.
        if (store.tx(send.from, id)?.let { it.status != TxStatus.PENDING } == true) return@afterBroadcast
        val self = send.to.equals(send.from, ignoreCase = true)
        val row = LumioTx(
            id = id,
            network = network,
            account = send.from,
            hash = txid,
            timestampMs = nowMs,
            asset = evmAssetOf(send),
            amount = send.valueWei,
            direction = if (self) TxDirection.SELF else TxDirection.OUT,
            fee = null,
            counterparty = if (self) null else send.to.lowercase(),
            status = TxStatus.PENDING,
            confirmations = 0L,
            inputData = null,
            memo = null,
        )
        store.put(listOf(row))
    }
}

/**
 * Ends the pending row of the EVM send [txid] once its [receipt] is seen: confirmed, or failed when the transaction reverted. A row the explorer has already
 * replaced is left as it is, and so is a pending explorer row of the hash that names another asset, amount or party than [send]: the history's checks
 * settle it (#3108). History only, so a failure to store it is dropped.
 */
internal suspend fun TxStore?.recordEvmReceipt(send: PreparedSend, txid: String, receipt: EvmReceipt) {
    val store = this ?: return
    afterBroadcast {
        val id = txIdOf(evmNetwork(send.chain), txid)
        val row = store.tx(send.from, id) ?: return@afterBroadcast
        val self = send.to.equals(send.from, ignoreCase = true)
        val sent = row.asset.contract == evmAssetOf(send).contract && row.amount == send.valueWei &&
            row.direction == (if (self) TxDirection.SELF else TxDirection.OUT) && row.counterparty == (if (self) null else send.to.lowercase())
        if (sent) store.endPending(send.from, id, receipt)
    }
}

/**
 * Removes the pending row of the EVM send [txid] once its watch finds it dropped: no receipt, and the account's confirmed nonce has passed its nonce, so no
 * block can include it. A Bitcoin row goes the same way once the server no longer lists it. History only, so a failure to remove it is dropped.
 */
internal suspend fun TxStore?.recordEvmDropped(send: PreparedSend, txid: String) {
    val store = this ?: return
    afterBroadcast { store.removePending(send.from, txIdOf(evmNetwork(send.chain), txid)) }
}

/**
 * The fee of the Amount step of an EVM send: the send the network prepared, the send with the owner's fee edits, and the fee sheet. When the gas
 * could not be estimated (#1927), nothing is prepared: the Network Fee row reads Set Gas Limit, a note says why, the fee sheet opens by itself once
 * with Advanced open and the suggested gas limit filled in, and Review stays off until the owner applies a valid gas limit there.
 */
internal class EvmAmountFee {
    /** The send the fee sheet starts from: the prepared send, or, with no estimate, the reads at the suggested gas limit, which is never reviewed. */
    var suggested by mutableStateOf<PreparedSend?>(null)
        private set

    /** The send that Review and Lensly take. Null until a gas limit is applied when the gas could not be estimated. */
    var edited by mutableStateOf<PreparedSend?>(null)
        private set

    /** Set while the gas could not be estimated, so the owner sets the gas limit. */
    var needsGas by mutableStateOf<SendPreparation.NeedsGasLimit?>(null)
        private set

    /** True while the fee sheet is open. */
    var sheetOpen by mutableStateOf(false)

    /** The sheet opens by itself only the first time the gas cannot be estimated; after that the row opens it. */
    private var openedByItself = false

    /**
     * The pending send a replacement takes the slot of (#2764 T3): its ID and where the replacement starts from. Every send prepared then takes that send's
     * nonce and ID, and starts at [EvmReplace.prefill]; a fee the owner applies keeps the nonce and the ID. Null for a new send.
     */
    var replacing: Pair<String, ReplaceBase>? = null

    /** False once the owner applied a fee of their own to a replacement in the sheet, so its fee no longer reads Fast. */
    val fast: Boolean
        get() = edited?.let { it.maxFeePerGas == suggested?.maxFeePerGas && it.maxPriorityFeePerGas == suggested?.maxPriorityFeePerGas } ?: true

    /** [send] in the slot of the send it replaces at [fee], or [send] itself for a new send. */
    private fun slotted(send: PreparedSend, fee: EvmFee): PreparedSend = replacing?.let { (id, base) -> send.inSlot(id, base.nonce, fee) } ?: send

    /** [send] in the slot of the send it replaces at the fee a replacement starts with ([EvmReplace.prefill]). */
    private fun prefilled(send: PreparedSend): PreparedSend =
        replacing?.let { (_, base) -> slotted(send, EvmReplace.prefill(EvmFee(send.maxFeePerGas, send.maxPriorityFeePerGas), base.atNonce)) } ?: send

    /** Drops the prepared send while the amount is read again. */
    fun clear() {
        suggested = null
        edited = null
        needsGas = null
    }

    fun onPrepared(preparation: SendPreparation) {
        when (preparation) {
            is SendPreparation.Ready -> {
                suggested = prefilled(preparation.send)
                edited = suggested
                needsGas = null
            }
            is SendPreparation.NeedsGasLimit -> {
                suggested = prefilled(EvmSend.withGasLimit(preparation, preparation.suggestedGas))
                edited = null
                needsGas = preparation
                if (!openedByItself) {
                    openedByItself = true
                    sheetOpen = true
                }
            }
        }
    }

    /** The send with the fees the owner applied in the sheet, which checked them. */
    fun apply(send: PreparedSend) {
        edited = slotted(send, EvmFee(send.maxFeePerGas, send.maxPriorityFeePerGas))
    }

    /** The Network Fee row's value: the most the fee can be, Set Gas Limit while the owner must set one, or null while the network is read. */
    val feeText: String?
        get() = edited?.let { "Up to ${EvmFormat.amount(it.maxFeeWei, it.chain.decimals, it.chain.symbol)}" } ?: needsGas?.let { SET_GAS_LIMIT }

    /** The alert note under the fee row while the owner must set a gas limit. */
    val feeAlert: String?
        get() = needsGas?.takeIf { edited == null }?.let { noEstimateAmountNote(it.suggestedGas) }
}

/**
 * The fee sheet of [fee], once the network has been read. With no gas estimate it opens on Advanced, with its note. [attempts], the account's stored
 * attempts, give the replacement minimum of each nonce they hold (#3220, [replacementMinimums]): the sheet refuses a fee below the one of the nonce in
 * its field. [attempts] has no default, so a caller cannot leave the minimum out by omission. In Replace Send the nonce is the send's and not editable,
 * and its minimum is over every attempt of the account at that nonce ([ReplaceBase.atNonce], Decision 2026-12-10), as the fee started from.
 */
@Composable
internal fun EvmFeeSheet(fee: EvmAmountFee, timing: String, attempts: List<SendAttempt>, inUse: NoncesInUse? = null) {
    val base = fee.suggested ?: return
    val replacing = fee.replacing?.second
    val least = remember(attempts, base, replacing) {
        if (replacing == null) {
            replacementMinimums(attempts, evmNetwork(base.chain), base.confirmedNonce)
        } else {
            listOfNotNull(runCatching { ReplacementFee.evmMinimum(replacing.atNonce) }.getOrNull()?.let { replacing.nonce to it }).toMap()
        }
    }
    SendFeeSheet(
        visible = fee.sheetOpen,
        suggested = base,
        current = fee.edited ?: base,
        timing = timing,
        initiallyAdvanced = fee.needsGas != null || DebugDemoData.flag("fee:advanced"),
        noEstimate = fee.needsGas != null,
        inUse = inUse,
        least = least::get,
        nonceFixed = replacing != null,
        onApply = fee::apply,
        onClose = { fee.sheetOpen = false },
    )
}
