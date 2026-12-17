package app.lumio

import app.lumio.ui.kit.spokenMintName
import android.content.ActivityNotFoundException
import android.content.Intent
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
import androidx.compose.runtime.snapshotFlow
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.navigation.NavHostController
import app.airvault.core.model.AccountId
import app.lensly.DebugBtcFixture
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.BITCOIN_FAMILY
import app.lensly.app.VaultGate
import app.lensly.app.addressNotesOf
import app.lensly.app.isolated
import app.lensly.app.placeMark
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lensly.core.vault.VaultSession
import app.lensly.ui.components.groupAddress
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.lumio.btc.AUTO_CHOICE_SHORT_WORDS
import app.lumio.btc.AddressStatsCache
import app.lumio.btc.BtcAccountRef
import app.lumio.btc.BtcAdvanced
import app.lumio.btc.BtcCancel
import app.lumio.btc.BtcPortfolio
import app.lumio.btc.BtcReadException
import app.lumio.btc.BtcSend
import app.lumio.btc.BtcSendInput
import app.lumio.btc.BtcSendPlan
import app.lumio.btc.BtcSignedCancel
import app.lumio.btc.BtcSpendable
import app.lumio.btc.CoinChoiceShort
import app.lumio.btc.FALLBACK_FEE_RATE_SAT_PER_VB
import app.lumio.btc.HeldCoins
import app.lumio.btc.btcText
import app.lumio.btc.effectiveRateTenths
import app.lumio.btc.coinAddress
import app.lumio.btc.indexerOf
import app.lumio.btc.networkId
import app.lumio.btc.settlement
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.FeeEstimates
import app.lumio.data.provider.ProviderError
import app.lumio.data.sched.Priority
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.BTC_ASSET
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.afterBroadcast
import app.lumio.data.tx.recordBroadcast
import app.lumio.evm.EvmOwnPending
import app.lumio.evm.SignatureScan
import app.lumio.evm.SignatureStep
import app.lumio.network.NetworkMode
import app.lumio.pair.PairedWallet
import app.lumio.pair.PairedWallets
import app.lumio.pair.ownAccountsOf
import app.lumio.scan.rememberScanPump
import app.lumio.send.ArrivalWatch
import app.lumio.send.BtcPaymentCode
import app.lumio.send.Landing
import app.lumio.send.SubmitFailure
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import app.lumio.send.bitcoinOwnChoices
import app.lumio.send.notSentWords
import app.lumio.ui.pair.PairLabels
import app.lumio.ui.send.RECIPIENT_SCAN_HINT
import app.lumio.ui.send.RecipientScanScreen
import app.lumio.ui.send.SendAmountPage
import app.lumio.ui.send.SendChangeRecipientDialog
import app.lumio.ui.send.sendChoice
import app.lumio.ui.send.SendCoin
import app.lumio.ui.send.SendCoinControlPage
import app.lumio.ui.send.SendConfirm
import app.lumio.ui.send.SendDeclinedPage
import app.lumio.ui.send.PendingCoinsRow
import app.lumio.ui.send.SendFeeRateSheet
import app.lumio.ui.send.SendRecipientPage
import app.lumio.ui.send.SendReviewPage
import app.lumio.ui.send.SendShowPage
import app.lumio.ui.scan.ReplyReading
import app.lumio.ui.send.SignatureScanScreen
import app.lumio.ui.send.SignedSendSteps
import app.lumio.ui.send.SummaryRow
import app.lumio.ui.send.alsoSignedRow
import app.lensly.app.AddressNotes
import app.lumio.transactions.BtcPendingSend
import app.lumio.transactions.BtcReplace
import app.lumio.transactions.EvmReplace
import app.lumio.transactions.ReplaceView
import app.lumio.ui.send.FeeStop
import app.lumio.ui.send.GO_BACK
import app.lumio.ui.send.ReplaceEditPage
import app.lumio.ui.send.ReplaceReviewPage
import app.lumio.ui.send.SendReadingPage
import app.lumio.ui.send.stopRate
import app.lumio.ui.send.rememberSendOffline
import app.lumio.wallets.WalletAccounts
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Transaction
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.airvault.core.model.AddressGroups
import app.lensly.ui.theme.ClearAirType

/**
 * The steps of a Bitcoin send, in the order the owner goes through them: Recipient, Amount, Review, Lensly Signs, the scan of Lensly's reply, and the
 * signed transaction. Cancel Send before the reply is scanned goes to [Declined], which sends nothing.
 */
private sealed interface BtcSendStep {
    data object Recipient : BtcSendStep

    /** The camera reads a recipient: an address, or a payment code that fills the form. */
    data object ScanRecipient : BtcSendStep

    data object Amount : BtcSendStep

    /** Replace Send (#2764 T4): the replacement of a pending send, prefilled from it, with its recipient, amount and fee to change. */
    data object ReplaceEdit : BtcSendStep

    /** The coins the send spends, ticked by the owner. Back and Review return to [Amount]. */
    data object Coins : BtcSendStep

    class Review(val plan: BtcSendPlan) : BtcSendStep

    /** Lensly Signs: [parts] is the request of [plan], carrying [cancel], the cancel Lensly signs with it (#2806), when there is one. */
    class Request(val plan: BtcSendPlan, val parts: List<String>, val cancel: BtcSendPlan?) : BtcSendStep

    class Scanning(val plan: BtcSendPlan, val parts: List<String>, val cancel: BtcSendPlan?) : BtcSendStep

    /** The owner ended the send before Lensly's signature was scanned, so nothing reached Lumio. */
    class Declined(val plan: BtcSendPlan) : BtcSendStep

    /** The signed transaction, held in memory until the owner sends it. Leaving the page discards it. */
    class Submit(val plan: BtcSendPlan, val parts: List<String>, val machine: SubmitMachine<*, String>, val cancel: BtcSendPlan?) : BtcSendStep
}

private const val SCAN_READ = "Signature read. Check the transaction, then send it."
private const val PREPARE_FAILED = "The send could not be prepared. Try again."
private const val REQUEST_FAILED = "The sign request could not be made. Try again."
private const val SIGNATURE_FAILED = "That code could not be used. Scan the signature again."
private const val BROADCAST_FAILED = "The transaction could not be sent. Check the balance, then try again."
private const val NETWORK_FAILED = "The Bitcoin network could not be read. Try again."
private const val NO_BROWSER = "No browser can open the explorer."
/** The timing line of a Bitcoin send's fee sheet and sent screen. */
internal const val BTC_TIMING = "Usually 10–60 minutes for the first confirmation"
private const val SETTLE_MS = 700L

/** The address readings of [net] that this vault took. A send reads them only while its vault is open; a locked one gets an empty memo that dies with the call. */
internal fun LumioVault?.addressStatsOf(net: NetworkId) = (this?.addressStats ?: AddressStatsCache()).forNetwork(net)

/** The account a Bitcoin send is from: [Missing] when the vault has no such account on the side the owner chose. */
private sealed interface BtcSendLoad {
    data object Missing : BtcSendLoad

    class Ready(val account: BtcAccountRef) : BtcSendLoad
}

/**
 * A Bitcoin send from the paired [account] of the wallet [walletId], which is fixed. The send runs on the shared Clear Air pages: the recipient, the
 * amount with the fee sheet, the review, the request that Lensly signs, the scan of its signed answer, and the signed transaction. Lumio holds no wallet key.
 * It builds the unsigned transaction from public reads, and it broadcasts only a signed answer that carries the same transaction, with every input signed.
 * The coins are read through [readCoins], the account's send attempts through [readStoredAttempts] and the fee estimates through [readFeeEstimates] when
 * they are given (tests give them), else from the network and the vault.
 */
@Composable
internal fun BtcSendRoute(
    navController: NavHostController,
    gate: VaultGate,
    walletId: String,
    account: AccountId,
    mode: NetworkMode,
    onLock: () -> Unit,
    readCoins: (suspend () -> BtcSpendable)? = null,
    readFeeEstimates: (suspend () -> Map<Int, Double>?)? = null,
    readStoredAttempts: (suspend () -> List<SendAttempt>)? = null,
    replaceSendId: String? = null,
    io: CoroutineContext = Dispatchers.IO,
    compute: CoroutineContext = Dispatchers.Default,
) {
    val app = LocalContext.current.applicationContext as LumioApp
    val transactions = rememberTransactions(app)
    val context = LocalContext.current
    val offline = rememberSendOffline(app)
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    if (session == null) return
    // The vault this send began under, so a lock and a decoy unlock during it cannot move its reads or its change reservation to the decoy's memo.
    val vault = remember(session) { (gate.sessionAttachment() as? LumioVault)?.takeIf { it.session === session } }
    val scope = rememberCoroutineScope()
    // The account [account] of the wallet, on the side the owner chose: a mainnet send never opens a testnet account, and a testnet send never a mainnet one.
    val load by produceState<BtcSendLoad?>(initialValue = null, session, walletId, account, mode) {
        value = screenRead(io) {
            bitcoinSendAccount(session, walletId, account, mode)?.let { BtcSendLoad.Ready(it) } ?: BtcSendLoad.Missing
        }
    }
    // The paired wallets, for the names of the review: the Address Book of the wallet that holds the plan's account.
    val wallets by produceState<List<PairedWallet>>(initialValue = emptyList(), session) {
        value = onVault(emptyList()) { PairedWallets.list(session) }
    }
    if (load == BtcSendLoad.Missing) {
        LaunchedEffect(Unit) { navController.popBackStack() }
        return
    }
    val selected = (load as? BtcSendLoad.Ready)?.account ?: return

    var step by remember { mutableStateOf<BtcSendStep>(if (replaceSendId != null) BtcSendStep.ReplaceEdit else BtcSendStep.Recipient) }
    var recipient by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var feeRate by rememberSaveable { mutableStateOf("") }
    var feeSheet by remember { mutableStateOf(DebugDemoData.flag("fee:bitcoin")) }
    var changeRecipient by remember { mutableStateOf(false) }
    // Whether the owner has changed the fee field. Once they have, no suggestion replaces what they typed.
    var feeEdited by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var recipientStatus by remember { mutableStateOf(RECIPIENT_SCAN_HINT) }
    var scan by remember { mutableStateOf(SignatureScan()) }
    val scanPump = rememberScanPump()
    var scanReading by remember { mutableStateOf<ReplyReading?>(null) }
    // True while the scan read a code that is not part of the reply being read: the scan page says so, with Start Scan Again (#3695).
    var scanNotPart by remember { mutableStateOf(false) }
    var scanNotice by remember { mutableStateOf<String?>(null) }
    var scanBusy by remember { mutableStateOf(false) }
    // The server's fee estimate for the network, and the coins the send may spend. The fee sheet plans again on these.
    var suggestedRate by remember { mutableStateOf<Double?>(null) }
    var spendable by remember { mutableStateOf<BtcSpendable?>(null) }
    // The send as the amount is typed: its plan, whose fee is the network's for these coins, or why the coins cannot pay it; null while nothing is planned.
    var planned by remember { mutableStateOf<Result<BtcSendPlan>?>(null) }
    val preview = planned?.getOrNull()
    // The coins the owner ticked on the coin control page, by [coinKey]. Null while the send spends what the automatic choice picks.
    var coinTicks by remember { mutableStateOf<Set<String>?>(null) }
    // Why the owner's ticked coins cannot pay the send, in words. Null when they can, or while the choice is automatic.
    var coinRefusal by remember { mutableStateOf<String?>(null) }
    // Why the automatic coin choice cannot pay the send, in words (#3102). Null when it can, or while the owner's or a pending send's coins are picked.
    var autoRefusal by remember { mutableStateOf<String?>(null) }
    // The plan whose held coins the owner ticked on the review. Every new plan is a new object, so a changed fee or coin choice clears the tick.
    var coinsTickedFor by remember { mutableStateOf<BtcSendPlan?>(null) }
    // Whether the amount is the one Use Max filled in, so the note names the held coins it left out. Typing an amount clears it.
    var usedMax by remember { mutableStateOf(false) }
    // The broadcast attempts of the account, read with the coins, so the fee sheet can offer the coins of a pending send (#2811).
    var attempts by remember { mutableStateOf<List<SendAttempt>>(emptyList()) }
    // The txid of the pending send whose coins the owner picked on the fee sheet, so this send replaces it. Null while the send spends new coins.
    var replaceTxid by rememberSaveable { mutableStateOf<String?>(null) }
    // The least whole fee rate at which this send replaces the pending send, planned with the preview; null when none can be planned.
    var replaceMinRate by remember { mutableStateOf<Double?>(null) }

    val network = selected.account.network
    val fromName = PairLabels.scriptType(selected.account.scriptType)
    val fromPath = selected.account.path.asString('\'')
    val paired = wallets.firstOrNull { it.fingerprint == selected.account.masterFingerprint }
    val addressBook = paired?.addressBook.orEmpty()
    val own = remember(wallets) { ownAccountsOf(wallets) }

    // The coins the send may spend, read from the network, or from the pairing fixture in a debug build. A read failure keeps the page, with the words why.
    suspend fun readSpendable(): BtcSpendable = readCoins?.invoke() ?: DebugSpendFixture.spendable(selected.account)
        ?: BtcSend.spendable(
            selected.account,
            app.scheduler,
            vault.addressStatsOf(network.networkId()),
            indexer = vault?.let { indexerOf(it.configs(), app.http) },
        )

    // The attempts this vault stored for the account; none when no vault is open or they cannot be read, so no pending send's coins are offered.
    suspend fun readAttempts(): List<SendAttempt> =
        runCatching { readStoredAttempts?.invoke() ?: vault?.attempts?.attemptsOf(selected.account.receiveAddress(0)) }.getOrNull().orEmpty()

    // Replace Send (#2764 T4): the attempts of the send it replaces, oldest first. Only that send's coins are offered, so it never replaces another send.
    fun offered(stored: List<SendAttempt>): List<SendAttempt> =
        if (replaceSendId == null) stored else stored.filter { it.sendId == replaceSendId }.sortedBy { it.index }
    // The pending send whose coins the fee sheet offers, and the one this send replaces: that send, once the owner picked its coins.
    val replaceable = spendable?.let { BtcSend.replaceableAttempt(it, offered(attempts)) }
    val replacing = replaceable?.takeIf { it.txid == replaceTxid }

    // The fee rate is optional: the form starts at the server's estimate for about 30 minutes, or at the fallback rate while that is read or when
    // no estimate comes. A rate the owner has typed is never replaced, and a blank field means the suggestion. An estimate that arrives while the fee
    // sheet is open waits for it to close, so it never replaces a rate being typed there (#3112).
    LaunchedEffect(network) {
        if (feeRate.isBlank() && !feeEdited) feeRate = BtcSend.formatFeeRate(FALLBACK_FEE_RATE_SAT_PER_VB)
        val estimates = runCatching {
            if (readFeeEstimates != null) {
                readFeeEstimates()
            } else {
                withContext(io) { app.scheduler.run(FeeEstimates(network.networkId()), Priority.FOREGROUND) }
            }
        }.getOrNull()
        val suggestion = BtcSend.feeSuggestion(estimates)
        suggestedRate = suggestion.satPerVb
        snapshotFlow { feeSheet }.first { open -> !open }
        // A replacement starts at the Fast stop instead, raised to what it must pay (below).
        if (replaceSendId == null) feeRate = BtcSend.fieldAfterSuggestion(feeRate, feeEdited, suggestion.satPerVb)
    }

    // The coins the send spends when the owner has ticked them, in the pool's order; null while the choice is automatic.
    fun chosenCoins(pool: BtcSpendable): List<BtcCoin>? = coinTicks?.let { ticks -> pool.coins.filter { coinKey(it) in ticks } }

    // The coins are read when the Amount page opens from the recipient page (Continue clears them), so that the page and its Use Max never work from a
    // read older than the page; a read that lands clears the words of an earlier failure. A review stores the coins it read. The send is planned again whenever the owner changes what it moves or which coins it spends.
    val onSendPage = step is BtcSendStep.Amount || step is BtcSendStep.Coins || step is BtcSendStep.ReplaceEdit
    LaunchedEffect(onSendPage) {
        if (!onSendPage) return@LaunchedEffect
        if (spendable == null) {
            runCatching { withContext(io) { readSpendable() to readAttempts() } }
                .onSuccess { (pool, stored) ->
                    attempts = stored
                    spendable = pool
                    notice = null
                }
                .onFailure { notice = ownerWords(it, NETWORK_FAILED) }
        }
    }
    LaunchedEffect(onSendPage, recipient, amount, feeRate, spendable, coinTicks, replaceable, replacing) {
        val pool = spendable
        planned = null
        coinRefusal = null
        autoRefusal = null
        replaceMinRate = null
        if (!onSendPage || pool == null) return@LaunchedEffect
        val chosen = chosenCoins(pool)
        val outcome = withContext(compute) { planTyped(selected.account, pool, recipient, amount, feeRate, chosen, replacing) }
        planned = outcome
        // A coin choice that cannot pay is refused in words here, as is a send that spends a pending send's coins; a wrong amount or fee is shown by its own field.
        coinRefusal = if (chosen != null || replacing != null) outcome?.exceptionOrNull()?.message else null
        // The automatic choice's own words can name a Pending Send that Lumio has no attempt for, so the page shows words true in every case instead.
        autoRefusal = if (outcome?.exceptionOrNull() is CoinChoiceShort) AUTO_CHOICE_SHORT_WORDS else null
        replaceMinRate = replaceable?.let { attempt ->
            withContext(compute) {
                runCatching {
                    BtcSend.replacementRate(
                        selected.account, pool, BtcSendInput.recipient(recipient, network), BtcSendInput.amountSats(amount), attempt, chosen,
                    )
                }.getOrNull()
            }
        }
    }

    // Replace Send (#2764 T4): once the coins and attempts are read, the form starts from the send's last attempt that is not a cancel and takes the coins
    // of its attempt that is pending now; the fee starts at the Fast stop, raised to the least rate that replaces the send, until the owner sets one.
    var replaceStart by rememberSaveable { mutableStateOf(false) }
    var replaceGone by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(spendable, attempts) {
        if (replaceSendId == null || spendable == null) return@LaunchedEffect
        // A later read (Review, or the Amount page) in which the send's attempt no longer holds its coins ends the replacement: the form is never shown
        // as one again, since its plan would be a send of new coins.
        if (replaceStart) {
            replaceGone = if (replacing == null) PREPARE_FAILED else null
            return@LaunchedEffect
        }
        val own = offered(attempts)
        val place = runCatching { BtcReplace.baseOf(own) }.getOrNull()
        val pending = replaceable
        if (place == null || pending == null) {
            replaceGone = if (place == null) PENDING_UNREADABLE else PREPARE_FAILED
            return@LaunchedEffect
        }
        recipient = own[place].recipient.orEmpty()
        amount = BtcSend.formatAmount(own[place].amount?.longValueExact() ?: 0L)
        replaceTxid = pending.txid
        replaceStart = true
    }
    LaunchedEffect(suggestedRate, replaceMinRate, feeEdited, replaceStart) {
        val suggested = suggestedRate
        if (replaceSendId == null || !replaceStart || feeEdited || suggested == null) return@LaunchedEffect
        val text = BtcSend.formatFeeRate(maxOf(stopRate(suggested, FeeStop.Fast), replaceMinRate ?: 0.0))
        if (feeRate != text) feeRate = text
    }
    // What the form held when a Change on Replace Send left it, so Back from the Recipient or Amount step leaves the replacement as it was.
    var replaceKept by remember { mutableStateOf<Pair<String, String>?>(null) }
    fun leaveReplace(next: BtcSendStep) {
        replaceKept = recipient to amount
        step = next
    }
    fun backToReplace() {
        replaceKept?.let { (keptRecipient, keptAmount) ->
            recipient = keptRecipient
            amount = keptAmount
        }
        notice = null
        step = BtcSendStep.ReplaceEdit
    }

    // The coins and attempts of the read the plan used replace the page's, whether the plan is made or refused, so the page's Use Max then comes from that read.
    fun review() {
        if (vault == null) {
            notice = PREPARE_FAILED
            return
        }
        busy = true
        notice = null
        scope.launch {
            val outcome = withContext(io) {
                runCatching {
                    val to = BtcSendInput.recipient(recipient, network)
                    val sats = BtcSendInput.amountSats(amount)
                    val rate = BtcSendInput.feeRate(feeRate.ifBlank { BtcSend.formatFeeRate(suggestedRate ?: FALLBACK_FEE_RATE_SAT_PER_VB) })
                    // The coins are read again here, not reused from the Amount page, so a coin spent since then is not planned.
                    val pool = readSpendable()
                    val stored = readAttempts()
                    Triple(pool, stored, runCatching {
                        // A send that replaces a pending send is never planned on new coins instead: when that send's coins are no longer pending (it
                        // confirmed, or another transaction took its place), the send is refused and the owner sees the sheet without the choice.
                        val replaced = replacedAtReview(replaceTxid, pool, offered(stored))
                        // A replacement is never planned on new coins alone.
                        if (replaceSendId != null && replaced == null) throw PendingSendGone(pool, stored)
                        BtcSend.plan(selected.account, pool, to, sats, rate, chosenCoins(pool), replaced)
                    })
                }
            }
            busy = false
            outcome.onSuccess { (pool, stored) ->
                attempts = stored
                spendable = pool
            }
            outcome.mapCatching { (_, _, plan) -> plan.getOrThrow() }.fold(
                onSuccess = { plan -> step = BtcSendStep.Review(plan) },
                onFailure = { error ->
                    if (error is PendingSendGone && replaceSendId == null) replaceTxid = null
                    // The automatic choice's own words can name a Pending Send that Lumio has no attempt for, so the page shows its words instead (#3102).
                    if (error is CoinChoiceShort) autoRefusal = AUTO_CHOICE_SHORT_WORDS else notice = ownerWords(error, PREPARE_FAILED)
                },
            )
        }
    }

    /**
     * Use Max fills the amount with every plain coin, of the ticked coins when the owner ticked some, less the fee at the rate in the field; held coins
     * are left out, and the note names them. With no such plain coin it fills nothing. While the pending send's coins are picked, it also counts that send's coins and plans the amount as Review does (#3121).
     * The owner's amount is replaced, and a refusal shows its words.
     */
    fun useMax() {
        val pool = spendable ?: return
        // Read from the page's state at the click, not from the composition that made this function, which can be older than the pick.
        val replaced = BtcSend.replaceableAttempt(pool, offered(attempts))?.takeIf { it.txid == replaceTxid }
        runCatching {
            BtcSend.maxAmountSats(selected.account, pool, BtcSendInput.recipient(recipient, network), BtcSendInput.feeRate(feeRate), attempts,
                replaced, chosenCoins(pool),
            )
        }
            .onSuccess { max ->
                max?.let { amount = BtcSend.formatAmount(it) }
                usedMax = true
                notice = null
            }
            .onFailure { error ->
                usedMax = false
                notice = ownerWords(error, PREPARE_FAILED)
            }
    }

    /** A scanned recipient fills To, and the amount when the form has none. A code that is refused keeps the camera on, with the words why. */
    fun onRecipientText(text: String) {
        runCatching { BtcPaymentCode.read(text, network) }
            .onSuccess { payment ->
                recipient = payment.address
                if (payment.amount != null && amount.isBlank()) amount = payment.amount
                notice = null
                step = BtcSendStep.Recipient
            }
            .onFailure { error -> recipientStatus = ownerWords(error, RECIPIENT_SCAN_HINT) }
    }

    fun confirm(plan: BtcSendPlan, cancel: BtcSendPlan?) {
        runCatching { BtcPsbt.encodeUrParts(BtcCancel.requestOf(plan, cancel)) }
            .onSuccess { parts ->
                notice = null
                step = BtcSendStep.Request(plan, parts, cancel)
            }
            .onFailure { notice = REQUEST_FAILED }
    }

    fun startScan(current: BtcSendStep.Request) {
        scan = SignatureScan()
        scanReading = null
        scanNotPart = false
        scanNotice = null
        notice = null
        step = BtcSendStep.Scanning(current.plan, current.parts, current.cancel)
    }

    /** Start Scan Again: a new scan of the same reply, on the same page and step (#3695). */
    fun scanAgain() {
        scan = SignatureScan()
        scanReading = null
        scanNotice = null
        scanNotPart = false
    }

    /** Checks Lensly's signature and holds the signed transaction. Nothing is sent until the owner sends it on the next page. */
    fun applySignature(current: BtcSendStep.Scanning, ur: UR) {
        val store = vault ?: run {
            scanNotice = PREPARE_FAILED
            return
        }
        scanBusy = true
        scanNotice = SCAN_READ
        val owner = scan
        scope.launch {
            val signed = withContext(io) {
                runCatching { BtcSend.signed(current.plan, ur) to BtcCancel.signedCancel(current.cancel, ur, System.currentTimeMillis()) }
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
                onSuccess = { (paired, cancel) ->
                    val planNetwork = current.plan.network
                    val attempts = store.attempts
                    val machine = SubmitMachine(
                        signed = paired,
                        broadcast = { signedTx ->
                            withContext(io) {
                                attempts.recordingBtcBroadcast(current.plan, signedTx.value.tx, cancel = cancel) {
                                    BtcSend.broadcastPlan(app.scheduler, signedTx, vault.addressStatsOf(planNetwork.networkId()))
                                }
                            }
                        },
                        describe = ::btcFailure,
                    )
                    notice = null
                    step = BtcSendStep.Submit(current.plan, current.parts, machine, current.cancel)
                },
            )
        }
    }

    fun onSignatureText(current: BtcSendStep.Scanning, text: String) {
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

    // A debug build can read a fixture in place of the camera, so the signature can be shown without one. Release builds have no fixture.
    LaunchedEffect(step) {
        val current = step
        if (current is BtcSendStep.Scanning) DebugBtcFixture.take()?.split(' ')?.forEach { onSignatureText(current, it) }
    }

    fun openExplorer(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, NO_BROWSER, Toast.LENGTH_SHORT).show()
        }
    }

    val backLabel = navController.backLabel()
    BackHandler {
        when (val current = step) {
            BtcSendStep.Recipient -> if (replaceSendId != null) backToReplace() else navController.popBackStack()
            BtcSendStep.ScanRecipient -> step = BtcSendStep.Recipient
            BtcSendStep.Amount -> if (replaceSendId != null) backToReplace() else step = BtcSendStep.Recipient
            BtcSendStep.ReplaceEdit -> navController.popBackStack()
            BtcSendStep.Coins -> step = BtcSendStep.Amount
            is BtcSendStep.Review -> {
                notice = null
                step = if (replaceSendId != null) BtcSendStep.ReplaceEdit else BtcSendStep.Amount
            }
            is BtcSendStep.Request -> {
                notice = null
                step = BtcSendStep.Review(current.plan)
            }
            is BtcSendStep.Scanning -> step = BtcSendStep.Request(current.plan, current.parts, current.cancel)
            is BtcSendStep.Declined -> navController.popBackStack()
            is BtcSendStep.Submit -> when (current.machine.state.value) {
                SubmitState.Submitting -> Unit
                is SubmitState.Sent -> navController.popBackStack()
                else -> {
                    notice = null
                    step = BtcSendStep.Request(current.plan, current.parts, current.cancel)
                }
            }
        }
    }

    // The cancel the request carries, only when the paired Lensly announced that it signs one (#2806). A cancel that cannot be built leaves the send
    // without one. It is priced from the rate the review shows, and the review's row and the request take this one object (#3810).
    val signsCancel = wallets.firstOrNull { it.id == walletId }?.signsCancel == true
    val reviewed = (step as? BtcSendStep.Review)?.plan
    val shownCancel = remember(reviewed, signsCancel, spendable) {
        reviewed?.let { plan ->
            (plan.changeIndex ?: spendable?.nextChangeIndex)?.let { index ->
                runCatching { BtcCancel.presigned(plan, index, plan.feeRateSatPerVb, signsCancel) }.getOrNull()
            }
        }
    }
    val alsoSigned = shownCancel?.let { alsoSignedRow(btcText(it.feeSats)) }
    when (val current = step) {
        BtcSendStep.Recipient -> {
            // The error waits until the owner pauses, so it never shows while the first characters are typed.
            var settled by remember { mutableStateOf("") }
            LaunchedEffect(recipient) {
                delay(SETTLE_MS)
                settled = recipient
            }
            val invalid = settled.isNotBlank() && btcRecipientError(settled, network) != null
            SendRecipientPage(
                value = recipient,
                onValueChange = {
                    recipient = it.trim()
                    notice = null
                },
                error = if (invalid) btcRecipientError(settled, network) else null,
                hint = null,
                canContinue = recipient.isNotBlank() && btcRecipientError(recipient, network) == null,
                accounts = paired?.let { bitcoinOwnChoices(it, network, selected.account.receiveAddress(0)) }.orEmpty(),
                addressBook = addressBook
                    .filter { btcRecipientError(it.address, network) == null }
                    .map { it.sendChoice() },
                onPick = { choice -> recipient = choice.address },
                onScan = {
                    recipientStatus = RECIPIENT_SCAN_HINT
                    step = BtcSendStep.ScanRecipient
                },
                onContinue = {
                    spendable = null
                    step = if (replaceSendId != null) BtcSendStep.ReplaceEdit else BtcSendStep.Amount
                },
                backLabel = backLabel,
                offline = offline,
                onBack = { if (replaceSendId != null) backToReplace() else navController.popBackStack() },
                onLock = onLock,
            )
        }
        BtcSendStep.ScanRecipient -> RecipientScanScreen(
            status = recipientStatus,
            onText = ::onRecipientText,
            onCancel = { step = BtcSendStep.Recipient },
            onStatusHidden = { recipientStatus = RECIPIENT_SCAN_HINT },
        )
        BtcSendStep.Amount -> {
            val pool = spendable
            // A send that replaces a pending send may also spend that send's coins, so they count as available while they are picked.
            val total = pool?.availableSats(replacing)
            val notes = remember(recipient, own, addressBook) { addressNotesOf(recipient, BITCOIN_FAMILY, own, addressBook) }
            val toName = nameOrAddress(notes, recipient)
            val sent = preview
            // The row names the coins the send spends: the owner's ticks, or else the automatic pick.
            val spent = coinTicks ?: sent?.coins?.map(::coinKey)?.toSet()
            val feeRow = btcFeeRow(planned, feeRate)
            val sheetRate = feeRow.sheetRate
            SendAmountPage(
                symbol = "BTC",
                toTitle = toName,
                toDetail = notes?.let(::notesDetail).orEmpty(),
                toAddress = recipient,
                fromTitle = fromName,
                fromDetail = total?.let { "${btcText(it)} available" } ?: "Reading the network",
                asset = null,
                onAsset = null,
                amount = amount,
                onAmount = {
                    amount = it
                    usedMax = false
                },
                amountError = BtcSendInput.amountError(amount, total) ?: coinRefusal ?: notice ?: autoRefusal,
                leaves = if (sent != null && total != null && total - sent.amountSats - sent.feeSats >= 0) {
                    "Leaves ${btcText(total - sent.amountSats - sent.feeSats)} after the fee"
                } else {
                    null
                },
                onUseMax = if (total != null) ::useMax else null,
                networkName = btcNetworkName(network),
                feeText = feeRow.text,
                onFee = if (sheetRate != null) { { feeSheet = true } } else null,
                spends = spent?.let { spendsRowText(it.size) },
                onSpends = { step = BtcSendStep.Coins },
                note = if (usedMax) pool?.let { useMaxNote(it.heldLeftOut) } else null,
                canReview = sent != null && !busy,
                onReview = { if (replaceSendId != null) step = BtcSendStep.ReplaceEdit else review() },
                onChangeRecipient = { changeRecipient = true },
                backLabel = backLabel,
                offline = offline,
                onBack = { if (replaceSendId != null) backToReplace() else step = BtcSendStep.Recipient },
                onLock = onLock,
                overlayOpen = feeSheet,
            )
            val pendingRow = remember(replaceable, replaceMinRate, own, addressBook) {
                replaceable?.let { attempt ->
                    val notes = attempt.recipient?.let { addressNotesOf(it, BITCOIN_FAMILY, own, addressBook) }
                    PendingCoinsRow(pendingCoinsLine(attempt, notes, ZoneId.systemDefault()), replaceMinRate)
                }
            }
            // The field's text when the fee sheet opened. A close that applies the same text is no change, so the network's estimate can still replace it (#3101).
            val feeAtOpen = remember(feeSheet) { feeRate }
            if (sheetRate != null) {
                SendFeeRateSheet(
                    visible = feeSheet,
                    suggestedRate = suggestedRate ?: sheetRate,
                    rate = sheetRate,
                    networkFee = feeRow.text,
                    timing = BTC_TIMING,
                    onApply = { text ->
                        if (text != feeAtOpen) feeEdited = true
                        feeRate = text
                    },
                    onClose = { feeSheet = false },
                    // A replacement's coins are fixed: the sheet offers no choice, and its range starts at what replaces the send.
                    pending = pendingRow.takeIf { replaceSendId == null },
                    replace = replacing != null,
                    onReplace = { pick -> replaceTxid = if (pick) replaceable?.txid else null },
                    minimum = replaceMinRate.takeIf { replaceSendId != null },
                )
            }
            if (changeRecipient) {
                SendChangeRecipientDialog(
                    keepLabel = toName,
                    onChange = {
                        changeRecipient = false
                        recipient = ""
                        step = BtcSendStep.Recipient
                    },
                    onKeep = { changeRecipient = false },
                )
            }
        }
        BtcSendStep.ReplaceEdit -> {
            val plan = preview
            val sendAttempts = offered(attempts)
            val notes = remember(recipient, own, addressBook) { addressNotesOf(recipient, BITCOIN_FAMILY, own, addressBook) }
            // Only a plan that replaces the send is shown as its replacement; a plan of new coins (the send's coins read again as no longer pending) is not.
            val view = plan?.takeIf { replaceStart && it.replacing != null }?.let { runCatching { btcReplaceViewOf(sendAttempts, it, fast = !feeEdited, review = false, notes) }.getOrNull() }
            if (plan == null || view == null) {
                SendReadingPage(
                    title = EvmReplace.TITLE,
                    notice = replaceGone ?: coinRefusal ?: notice ?: autoRefusal,
                    backLabel = backLabel,
                    onBack = { navController.popBackStack() },
                    onLock = onLock,
                )
            } else {
                ReplaceEditPage(
                    view = view,
                    onChangeRecipient = { changeRecipient = true },
                    onChangeAmount = { leaveReplace(BtcSendStep.Amount) },
                    onChangeFee = { feeSheet = true },
                    onReview = ::review,
                    canReview = !busy,
                    onExplorer = { txid -> openExplorer(BtcPortfolio.explorerTxUrl(network, txid)) },
                    backLabel = backLabel,
                    offline = offline,
                    onBack = { navController.popBackStack() },
                    onLock = onLock,
                    overlayOpen = feeSheet,
                    notice = notice,
                )
                // The field's text when the fee sheet opened: a close that applies the same text keeps the fee the page started with.
                val feeAtOpen = remember(feeSheet) { feeRate }
                SendFeeRateSheet(
                    visible = feeSheet,
                    suggestedRate = suggestedRate ?: plan.feeRateSatPerVb,
                    rate = plan.feeRateSatPerVb,
                    networkFee = btcText(plan.feeSats),
                    timing = BTC_TIMING,
                    onApply = { text ->
                        if (text != feeAtOpen) feeEdited = true
                        feeRate = text
                    },
                    onClose = { feeSheet = false },
                    minimum = replaceMinRate,
                )
            }
            if (changeRecipient) {
                SendChangeRecipientDialog(
                    keepLabel = nameOrAddress(notes, recipient),
                    onChange = {
                        changeRecipient = false
                        leaveReplace(BtcSendStep.Recipient)
                        recipient = ""
                    },
                    onKeep = { changeRecipient = false },
                )
            }
        }
        BtcSendStep.Coins -> spendable?.let { pool ->
            val sent = preview
            val ticked = coinTicks ?: sent?.coins?.map(::coinKey)?.toSet().orEmpty()
            SendCoinControlPage(
                amount = runCatching { btcText(BtcSendInput.amountSats(amount)) }.getOrDefault(amount),
                coins = pool.coins.map { coin ->
                    SendCoin(value = btcText(coin.valueSats), address = coinAddress(selected.account, coin), ticked = coinKey(coin) in ticked)
                },
                onToggle = { index ->
                    val key = coinKey(pool.coins[index])
                    coinTicks = if (key in ticked) ticked - key else ticked + key
                },
                change = sent?.let { if (it.changeSats > 0) btcText(it.changeSats) else "None" } ?: "Not covered",
                fee = sent?.let { btcText(it.feeSats) } ?: "Not covered",
                refusal = coinRefusal,
                canReview = sent != null,
                onReview = { step = BtcSendStep.Amount },
                backLabel = "Amount",
                offline = offline,
                onBack = { step = BtcSendStep.Amount },
                onLock = onLock,
            )
        }
        is BtcSendStep.Review -> if (replaceSendId != null) {
            val notes = remember(current.plan.recipient, own, addressBook) {
                addressNotesOf(current.plan.recipient, BITCOIN_FAMILY, own, addressBook)
            }
            val view = remember(current.plan, attempts, notes) {
                runCatching { btcReplaceViewOf(offered(attempts), current.plan, fast = !feeEdited, review = true, notes) }.getOrNull()
            }
            if (view == null) {
                SendReadingPage(
                    title = EvmReplace.REVIEW_TITLE,
                    notice = PENDING_UNREADABLE,
                    backLabel = backLabel,
                    onBack = { step = BtcSendStep.ReplaceEdit },
                    onLock = onLock,
                )
            } else {
                val name = view.recipientName?.let { AnnotatedString(isolated(it)) } ?: nameWithEnds(null, current.plan.recipient)
                val firstTime = if (view.changedTo != null && isFirstTime(notes)) listOf(FIRST_TIME) else emptyList()
                val coins = coinsConfirm(current.plan, coinsTickedFor) { ticked -> coinsTickedFor = if (ticked) current.plan else null }
                var bookTicked by remember(current.plan) { mutableStateOf(false) }
                val bookRow = addressBookConfirm(paired, bookTicked) { bookTicked = it }
                val canShow = btcMayShow(current.plan, coinsTickedFor) && bookRow?.ticked != false
                ReplaceReviewPage(
                    view = view,
                    heading = headingWithRecipient(view.heading, name),
                    warnings = firstTime + lookalikeWarnings(notes) +
                        BtcAdvanced.warnings(suggestedRate ?: current.plan.feeRateSatPerVb, current.plan.feeRateSatPerVb),
                    confirms = listOfNotNull(bookRow, coins),
                    canShow = canShow,
                    onShow = { if (canShow) confirm(current.plan, shownCancel) },
                    onExplorer = { txid -> openExplorer(BtcPortfolio.explorerTxUrl(network, txid)) },
                    backLabel = backLabel,
                    offline = offline,
                    onBack = {
                        notice = null
                        step = BtcSendStep.ReplaceEdit
                    },
                    onLock = onLock,
                    notice = notice,
                )
            }
        } else {
            val notes = remember(current.plan.recipient, own, addressBook) {
                addressNotesOf(current.plan.recipient, BITCOIN_FAMILY, own, addressBook)
            }
            val toName = nameOrAddress(notes, current.plan.recipient)
            val warnings = lookalikeWarnings(notes) + BtcAdvanced.warnings(suggestedRate ?: current.plan.feeRateSatPerVb, current.plan.feeRateSatPerVb)
            var bookTicked by remember(current.plan) { mutableStateOf(false) }
            val bookRow = addressBookConfirm(paired, bookTicked) { bookTicked = it }
            SendReviewPage(
                heading = headingWithRecipient("Send ${btcText(current.plan.amountSats)} from ${isolated(fromName)} to ", nameWithEnds(notes, current.plan.recipient)),
                toTitle = toName,
                toIndex = notes?.internal?.placeMark(),
                toDetail = notes?.let(::notesDetail).orEmpty(),
                toAddress = current.plan.recipient,
                validLine = "Address is valid on ${btcNetworkName(network)}",
                firstTime = if (isFirstTime(notes)) "First time sending here. Compare every group with where you got it." else null,
                rows = btcRows(current.plan, fromName, fromPath) + listOfNotNull(alsoSigned),
                warnings = warnings,
                notice = notice,
                confirms = listOfNotNull(bookRow, coinsConfirm(current.plan, coinsTickedFor) { ticked -> coinsTickedFor = if (ticked) current.plan else null }),
                onShow = { if (btcMayShow(current.plan, coinsTickedFor) && bookRow?.ticked != false) confirm(current.plan, shownCancel) },
                onEdit = {
                    notice = null
                    step = BtcSendStep.Amount
                },
                backLabel = backLabel,
                offline = offline,
                onBack = {
                    notice = null
                    step = BtcSendStep.Amount
                },
                onLock = onLock,
            )
        }
        is BtcSendStep.Request -> SendShowPage(
            parts = current.parts,
            onNext = { startScan(current) },
            // In the replace flow the way out is Go Back, to the review, so "Cancel" never means leave this screen (#2805).
            onCancel = { step = if (replaceSendId != null) BtcSendStep.Review(current.plan) else BtcSendStep.Declined(current.plan) },
            leaveLabel = if (replaceSendId != null) GO_BACK else "Cancel Send",
            backLabel = backLabel,
            offline = offline,
            onBack = {
                notice = null
                step = BtcSendStep.Review(current.plan)
            },
            onLock = onLock,
        )
        is BtcSendStep.Scanning -> SignatureScanScreen(
            reading = scanReading,
            notice = scanNotice,
            onText = { text -> onSignatureText(current, text) },
            onBack = { step = BtcSendStep.Request(current.plan, current.parts, current.cancel) },
            onCancel = {
                step = if (replaceSendId != null) BtcSendStep.Request(current.plan, current.parts, current.cancel) else BtcSendStep.Declined(current.plan)
            },
            backLabel = backLabel,
            onLock = onLock,
            leaveLabel = if (replaceSendId != null) GO_BACK else "Cancel Send",
            onStartAgain = if (scanNotPart) ({ scanAgain() }) else null,
        )
        is BtcSendStep.Declined -> SendDeclinedPage(
            amount = btcText(current.plan.amountSats),
            fromName = fromName,
            backLabel = backLabel,
            onBack = { navController.popBackStack() },
            onLock = onLock,
        )
        is BtcSendStep.Submit -> {
            val toNotes = addressNotesOf(current.plan.recipient, BITCOIN_FAMILY, own, addressBook)
            SignedSendSteps(
                machine = current.machine,
                headline = "Your BTC Is on Its Way",
                amount = btcText(current.plan.amountSats),
                recipient = nameWithAddress(toNotes, current.plan.recipient),
                nameDropped = nameDropped(toNotes),
                address = current.plan.recipient,
                network = btcNetworkName(network),
                timing = BTC_TIMING,
                fromName = fromName,
                arrival = app.arrivalsOf(session)?.let { arrivals ->
                    ArrivalWatch(
                        arrivals = arrivals,
                        network = current.plan.network.networkId(),
                        arrivedHeadline = "Your BTC Has Arrived",
                        // The scheduler is the app's, so the read goes through only while the vault that started this watch is still the open one.
                        read = { txid ->
                            if (vault == null || gate.sessionAttachment() !== vault) {
                                Landing.PENDING
                            } else {
                                app.scheduler.settlement(current.plan.network.networkId(), txid, Priority.BACKGROUND)
                            }
                        },
                    )
                },
                explorerUrl = { txid -> BtcPortfolio.explorerTxUrl(current.plan.network, txid) },
                onExplorer = { txid -> openExplorer(BtcPortfolio.explorerTxUrl(current.plan.network, txid)) },
                onSent = {},
                onStop = { navController.popBackStack() },
                onDone = { navController.popBackStack() },
                onReview = {
                    notice = null
                    step = BtcSendStep.Review(current.plan)
                },
                // A send that replaced a pending send is stored as that send's attempt, so its cancel opens under that send's ID.
                onCancel = { navController.navigate(LumioRoute.btcCancel(walletId, account, current.plan.replacing?.sendId ?: current.plan.sendId)) },
                onPendingSend = { navController.navigate(LumioRoute.btcPendingSend(walletId, account, current.plan.replacing?.sendId ?: current.plan.sendId)) },
                lastChanceSeconds = transactions.lastChanceSeconds,
                backLabel = backLabel,
                offline = offline,
                onLock = onLock,
            )
        }
    }
}

/**
 * The page of the replacement [plan] of the send whose broadcasts are [attempts] (#2764 T4): the edit page, or with [review] the review. Its recipient is
 * named as Pending Send names it from [notes], and the attempts already sent are listed as Pending Send lists them. Throws IllegalArgumentException
 * when the attempts do not hold what the page shows.
 */
private fun btcReplaceViewOf(attempts: List<SendAttempt>, plan: BtcSendPlan, fast: Boolean, review: Boolean, notes: AddressNotes?): ReplaceView {
    val (name, line) = recipientOf(notes)
    val rows = BtcPendingSend.viewOf(attempts, ownName = "", recipientName = null, recipientLine = null, blocksRate = null, nowMs = System.currentTimeMillis()).attempts
    val shown = BtcReplace.Replacement(plan.recipient, plan.amountSats, plan.feeSats, plan.vsize, plan.coins.size)
    return BtcReplace.viewOf(attempts, shown, btcNetworkName(plan.network), fast, review, name, line, rows)
}

/**
 * The Bitcoin account of the wallet [walletId] that [account] names, on [mode]'s side. Null when the vault holds no such account there, so the send loads
 * nothing.
 */
@VisibleForTesting
internal fun bitcoinSendAccount(session: VaultSession, walletId: String, account: AccountId, mode: NetworkMode): BtcAccountRef? {
    val index = PairedWallets.get(session, walletId)?.let { WalletAccounts.indexOf(it, account) } ?: return null
    return bitcoinAccountRef(session, walletId, index, mode)
}

/** The name of a Bitcoin network on the send pages. */
@VisibleForTesting
internal fun btcNetworkName(network: BtcNetwork): String = if (network == BtcNetwork.TESTNET4) "Bitcoin Testnet4" else "Bitcoin Mainnet"

/**
 * The rows under the recipient on the Review page: the amount's fee, the effective fee rate when the fee is above the rate (a remainder went to the
 * fee, or a replacement pays its minimum, #3127), the inputs the send spends, the change when there is some, the network, and the account with the
 * full address of its first receive address, the one Lumio names the account by (#4171). */
@VisibleForTesting
internal fun btcRows(plan: BtcSendPlan, fromName: String, fromPath: String): List<SummaryRow> = buildList {
    add(SummaryRow("Amount", btcText(plan.amountSats)))
    add(SummaryRow("Fee", btcText(plan.feeSats)))
    if (plan.feeAboveRate) {
        // The note names only a remainder that went to the fee; a replacement's raise to its minimum has no note of its own (no new text, #3127).
        val note = plan.droppedChangeSats.takeIf { it > 0 }?.let { effectiveRateNote(plan.feeRateSatPerVb, it) }
        add(SummaryRow("Effective Rate", effectiveRateText(plan.effectiveRateTenths), note = note))
    }
    add(SummaryRow("Spends", "${plan.coins.size} ${if (plan.coins.size == 1) "Input" else "Inputs"}"))
    coinsRowText(plan.heldSpent)?.let { add(SummaryRow("Coins", it)) }
    if (plan.changeSats > 0) add(SummaryRow("Change", btcText(plan.changeSats)))
    add(SummaryRow("Network", btcNetworkName(plan.network)))
    val line = "$fromName, $fromPath"
    val address = groupAddress(plan.account.receiveAddress(0))
    add(SummaryRow("From", line, detail = address, detailAddress = true, spoken = AnnotatedString("$line, ") + (spokenMintName(address) ?: AnnotatedString(address))))
}

/** The value of the review's Effective Rate row: the rate in tenths of a sat/vB, with one decimal, as "12.1 sat/vB". */
internal fun effectiveRateText(tenths: Long): String = "${tenths / 10}.${tenths % 10} sat/vB"

/** The note of the review's Effective Rate row: the [chosenRate] it is above, and why the fee is above it (issue #1925). */
internal fun effectiveRateNote(chosenRate: Double, droppedChangeSats: Long): String =
    "You chose ${chosenRateText(chosenRate)}. Change of $droppedChangeSats sats was too small to send back, so it was added to the fee."

/**
 * The chosen fee rate in the Effective Rate row's format, as "12.0 sat/vB": one decimal for a rate in whole tenths, which every rate of the fee
 * sheet's stops is. A rate typed with more decimals keeps them all, so the note never names a rate the owner did not choose.
 */
internal fun chosenRateText(satPerVb: Double): String {
    val exact = BigDecimal.valueOf(satPerVb)
    return "${exact.setScale(maxOf(exact.scale(), 1)).toPlainString()} sat/vB"
}

/** The value of the review's Coins row: "2 Marked", "1 Unchecked" or "2 Marked, 1 Unchecked". Null when the send spends no held coin, and no row shows. */
internal fun coinsRowText(held: HeldCoins): String? =
    listOfNotNull(held.marked.takeIf { it > 0 }?.let { "$it Marked" }, held.unchecked.takeIf { it > 0 }?.let { "$it Unchecked" })
        .joinToString(", ")
        .ifEmpty { null }

/** The held coins in words: "1 coin with an inscription or rune and 2 coins that could not be checked", or the one part that applies. */
private fun heldCoinsWords(held: HeldCoins): String = listOfNotNull(
    when (held.marked) {
        0 -> null
        1 -> "1 coin with an inscription or rune"
        else -> "${held.marked} coins with inscriptions or runes"
    },
    when (held.unchecked) {
        0 -> null
        1 -> "1 coin that could not be checked"
        else -> "${held.unchecked} coins that could not be checked"
    },
).joinToString(" and ")

/** The review's warning for a send that spends held coins. Null when it spends none. */
internal fun coinsWarning(held: HeldCoins): String? = if (held.isEmpty()) {
    null
} else {
    "This send spends ${heldCoinsWords(held)}. Inscriptions or runes on these coins can leave your wallet with this send."
}

/** The words beside the box that confirms a send of held coins. */
internal const val COINS_TICK = "I accept spending these coins."

/** The line under a disabled Show to Lensly while the box that confirms a send of held coins is not ticked. */
internal const val COINS_HINT = "Tick the box to show this send."

/** The note on the Amount page after Use Max, naming the held coins it left out and their total. Null when it left none out. */
internal fun useMaxNote(leftOut: HeldCoins): String? = if (leftOut.isEmpty()) {
    null
} else {
    "Use Max left out ${heldCoinsWords(leftOut)}. They stay in your wallet, ${btcText(leftOut.sats)} in total."
}

/**
 * The confirm row of the review of [plan]: its warning and tick when it spends a held coin, else null. The box is ticked only when [tickedFor] is
 * this very plan, so a new plan, with a changed fee or coin choice, starts unticked.
 */
internal fun coinsConfirm(plan: BtcSendPlan, tickedFor: BtcSendPlan?, onTick: (Boolean) -> Unit): SendConfirm? =
    coinsWarning(plan.heldSpent)?.let { SendConfirm(text = it, tick = COINS_TICK, hint = COINS_HINT, ticked = tickedFor === plan, onTick = onTick) }

/** Whether the review of [plan] may go on to Lensly: always when it spends no held coin, else only once the owner ticked this very plan. */
internal fun btcMayShow(plan: BtcSendPlan, tickedFor: BtcSendPlan?): Boolean = plan.heldSpent.isEmpty() || tickedFor === plan

/** The Network Fee row of a Bitcoin send's Amount page: [text] is its value, also shown in the fee sheet, and [sheetRate] the rate the sheet opens at. */
internal class BtcFeeRow(val text: String, val sheetRate: Double?)

/**
 * The send the Amount page plans from the typed [recipient], [amount] and [feeRate] on the coins of [pool]: its plan, or the failure when the coins cannot
 * pay it. Null while a field is not valid, as that field shows.
 */
internal fun planTyped(
    account: BtcWatchOnlyAccount,
    pool: BtcSpendable,
    recipient: String,
    amount: String,
    feeRate: String,
    chosen: List<BtcCoin>?,
    replacing: SendAttempt?,
): Result<BtcSendPlan>? {
    val (to, sats, rate) = runCatching {
        Triple(BtcSendInput.recipient(recipient, account.network), BtcSendInput.amountSats(amount), BtcSendInput.feeRate(feeRate))
    }.getOrElse { return null }
    return runCatching { BtcSend.plan(account, pool, to, sats, rate, chosen, replacing) }
}

/**
 * The Network Fee row of the Amount page for the send [planned] by [planTyped]. When it could not be planned, the row reads "Not covered" and the sheet
 * still opens at the rate in [field], so the rate can be lowered or the coins of a pending send picked or unpicked (#3042). While nothing is planned yet,
 * the sheet does not open.
 */
internal fun btcFeeRow(planned: Result<BtcSendPlan>?, field: String): BtcFeeRow {
    val plan = planned?.getOrNull()
    return when {
        plan != null -> BtcFeeRow(btcText(plan.feeSats), plan.feeRateSatPerVb)
        planned != null -> BtcFeeRow("Not covered", runCatching { BtcSendInput.feeRate(field) }.getOrNull())
        else -> BtcFeeRow("Reading the network", null)
    }
}

/** The value of the row that names the coins of a send, such as "5 Inputs" or "1 Input". */
internal fun spendsRowText(count: Int): String = "$count ${if (count == 1) "Input" else "Inputs"}"

/** The key of [coin] in a coin choice: its previous transaction and output index. */
private fun coinKey(coin: BtcCoin): String = "${coin.previous.txid}:${coin.vout}"

/** The reason [text] is not a Bitcoin address on [network], or null when it is one. */
internal fun btcRecipientError(text: String, network: BtcNetwork): String? = runCatching { BtcSendInput.recipient(text, network) }
    .exceptionOrNull()
    ?.let { it.message ?: "Enter a valid recipient address." }

/** The words a failure shows: the owner's words for a refusal, a server's refusal, or a failed network read, else [fallback]. */
/** The words of a failed Bitcoin submission; after an [unknown] outcome they never say that the network did not take the transaction ([notSentWords]). */
internal fun btcFailure(error: Throwable, unknown: Boolean): SubmitFailure = SubmitFailure(ownerWords(error, notSentWords(BROADCAST_FAILED, unknown)))

private fun ownerWords(error: Throwable, fallback: String): String = when (error) {
    is IllegalArgumentException -> error.message ?: fallback
    // A read names the step that failed, so the owner sees what Lumio was reading and why.
    is BtcReadException -> error.message ?: fallback
    is ProviderError.Fatal -> error.message ?: fallback
    is ProviderError -> NETWORK_FAILED
    else -> fallback
}

/**
 * Stores the broadcast of a Bitcoin send: the inputs it spends as the slot, what it pays and to whom, and its virtual size. A send that spends the coins of
 * a pending send ([BtcSendPlan.replacing]) takes that send's place, so it is stored as that send's next attempt, of the kind REPLACE. A cancel
 * ([app.lumio.btc.BtcCancel]) is planned under its send's ID and stored with [kind] CANCEL. [cancel], the cancel Lensly signed with the send, is kept in
 * the attempt and not broadcast (#2806). [raw], the signed bytes of the attempt, is kept so Pending Send can send them again once no provider holds them
 * (#3422). A send that already holds an attempt of [txid] (a retry of the same bytes after an unknown outcome) keeps that one.
 */
internal suspend fun TxAttemptStore.recordBtcBroadcast(
    plan: BtcSendPlan,
    txid: String,
    kind: AttemptKind? = null,
    cancel: BtcSignedCancel? = null,
    raw: ByteArray? = null,
) {
    afterBroadcast {
        val inputs = plan.coins.map { "${it.previous.txid}:${it.vout}" }
        val replaced = plan.replacing?.sendId
        if (attempts(replaced ?: plan.sendId).any { it.txid == txid }) return@afterBroadcast
        recordBroadcast(
            replaced ?: plan.sendId, plan.account.receiveAddress(0), plan.network.networkId(), txid, BigInteger.valueOf(plan.feeSats), AttemptSlot.Bitcoin(inputs),
            kind = kind ?: if (replaced != null) AttemptKind.REPLACE else AttemptKind.SEND,
            amount = BigInteger.valueOf(plan.amountSats), asset = BTC_ASSET, recipient = plan.recipient, feeDetail = AttemptFeeDetail.Bitcoin(plan.vsize),
            presignedCancel = cancel?.let(BtcCancel::presignedCancelOf), raw = raw,
        )
    }
}

/**
 * Sends [tx], the signed transaction of [plan], with [broadcast], and stores it as [recordBtcBroadcast] does, with its bytes, once the network took it or
 * may hold it after an unknown outcome, as an EVM send is stored ([EvmOwnPending.recordingBroadcast], #3422): a later cancel or replacement then pays
 * more than it, and Pending Send can send it again. A refusal stores nothing.
 */
internal suspend fun TxAttemptStore.recordingBtcBroadcast(
    plan: BtcSendPlan,
    tx: Transaction,
    kind: AttemptKind? = null,
    cancel: BtcSignedCancel? = null,
    broadcast: suspend () -> String,
): String = EvmOwnPending.recordingBroadcast(
    record = { recordBtcBroadcast(plan, tx.txid.toString(), kind, cancel, Transaction.write(tx)) },
    broadcast = broadcast,
)

/** The pending send a send was to replace no longer holds its coins, read again at Review, with the coins and attempts read then. */
internal class PendingSendGone(val pool: BtcSpendable, val attempts: List<SendAttempt>) : Exception()

/**
 * The pending send that the send planned at Review replaces: the one of [replaceTxid], read again from [pool] and [stored]. Null when the owner picked
 * new coins ([replaceTxid] null). Throws [PendingSendGone] when that send no longer holds its coins, so the send is never planned on new coins instead.
 */
internal fun replacedAtReview(replaceTxid: String?, pool: BtcSpendable, stored: List<SendAttempt>): SendAttempt? = replaceTxid?.let { txid ->
    BtcSend.replaceableAttempt(pool, stored)?.takeIf { it.txid == txid } ?: throw PendingSendGone(pool, stored)
}

/**
 * The line of a pending send in the fee sheet's Coins section: its amount, to the name its [notes] give ([notesName]) or else its whole recipient address in groups of four in the address
 * face, the time it was sent in [zone], and its fee rate, as "0.73 BTC to bc1q xy2k … lh · sent 14:02 · fee 3 sat/vB". The rate is the planned fee over
 * the vsize in tenths of a sat/vB, rounded up as [effectiveRateTenths] rounds it, and written without ".0". A part the attempt does not hold is left out.
 * When a name before the one shown looks like part of an address ([nameDropped]), the line's first line says why (#3437).
 */
internal fun pendingCoinsLine(attempt: SendAttempt, notes: AddressNotes?, zone: ZoneId): AnnotatedString = buildAnnotatedString {
    val name = notes?.let(::notesName)?.takeIf { it.isNotEmpty() }
    if (nameDropped(notes)) append("$ADDRESS_LIKE_NAME_REASON\n")
    val head = length
    val what = attempt.amount?.let { btcText(it.longValueExact()) }
    val recipient = attempt.recipient
    what?.let(::append)
    if (recipient != null) {
        if (what != null) append(" ")
        append("to ")
        if (name != null) {
            append(isolated(name))
        } else {
            withStyle(PENDING_ADDRESS_STYLE) { append(AddressGroups.group(recipient)) }
        }
    }
    if (length > head) append(" · ")
    append("sent$KEEP${PENDING_CLOCK.format(Instant.ofEpochMilli(attempt.sentAtMs).atZone(zone))}")
    val vsize = (attempt.feeDetail as? AttemptFeeDetail.Bitcoin)?.vsize
    if (vsize != null && vsize > 0) {
        val tenths = effectiveRateTenths(attempt.plannedFee.longValueExact(), vsize)
        append(" · fee$KEEP${tenths / 10}${if (tenths % 10 == 0L) "" else ".${tenths % 10}"}${KEEP}sat/${JOIN}vB")
    }
}

/** The address in a pending send's line: the address face at 13 sp, as the approved frame us-sheet-btc sets it in the caption. */
private val PENDING_ADDRESS_STYLE = SpanStyle(fontFamily = ClearAirType.address.fontFamily, fontSize = 13.sp, letterSpacing = (-0.01).em)

private val PENDING_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

/**
 * The frame keeps "sent 14:02" and "fee 3 sat/vB" on one line each. Compose breaks after a no-break space and after a slash, so a word joiner follows
 * each: the space stays a no-break space, and no line starts with "vB".
 */
private const val JOIN = "\u2060"
private const val KEEP = "\u00A0$JOIN"
