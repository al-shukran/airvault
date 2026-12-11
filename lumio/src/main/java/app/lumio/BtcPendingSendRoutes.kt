package app.lumio

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import app.airvault.core.model.AccountId
import app.lensly.app.BITCOIN_FAMILY
import app.lensly.app.VaultGate
import app.lensly.app.addressNotesOf
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.btc.BtcCancel
import app.lumio.btc.BtcPortfolio
import app.lumio.btc.BtcSend
import app.lumio.btc.MemoStats
import app.lumio.btc.outpointOf
import app.lumio.btc.networkId
import app.lumio.btc.settlement
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.FeeEstimates
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.Tx
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxQuery
import app.lumio.data.tx.TxStatus
import app.lumio.network.NetworkMode
import app.lumio.pair.PairedWallets
import app.lumio.pair.ownAccountsOf
import app.lumio.send.Landing
import app.lumio.send.sendAccountNameOf
import app.lumio.transactions.BtcPendingSend
import app.lumio.transactions.EvmPendingSend
import app.lumio.transactions.PendingOutcome
import app.lumio.transactions.PendingSendView
import app.lumio.transactions.assetIdOf
import app.lumio.ui.send.PendingNoLongerPage
import app.lumio.ui.send.PendingSendPage
import app.lumio.ui.send.SendReadingPage
import app.lumio.wallets.WalletAccounts
import fr.acinq.bitcoin.Transaction
import java.util.concurrent.ConcurrentMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.web3j.utils.Numeric

/** What Pending Send of a Bitcoin send reads: the screen, the page of an attempt that is no longer pending, or why it cannot be shown. */
private sealed interface BtcPendingLoad {
    /**
     * The send's attempts as the page shows them, on [network]. [again] is the signed bytes Send Again sends, those of the send's newest attempt, while
     * no provider sees any attempt and their coins are still unspent (#3422); else null.
     */
    class Ready(val view: PendingSendView, val network: BtcNetwork, val again: ByteArray? = null) : BtcPendingLoad

    /** An attempt of the send is in a block, and no frame draws the outcome: the screen opens that transaction's page ([row]) in its place. */
    class Ended(val row: LumioTx) : BtcPendingLoad

    /** The network shows an attempt of the send confirmed, and the history does not hold it yet: no attempt can still confirm. */
    data object Confirmed : BtcPendingLoad

    class Failed(val notice: String) : BtcPendingLoad
}

/**
 * Pending Send of the Bitcoin send [sendId] from [account] of the wallet [walletId] (#2764 T4; frames pend-btc, history-btc, late-btc): every attempt of
 * the send while they are all pending, with Cancel This Send, which opens the Bitcoin cancel of the send, until a cancel is out, and Replace Send. It
 * reads again each time it comes back into view, and once the watch of one of its attempts sees that attempt land or refused while it stays open.
 * Once the history holds an attempt of the send in a block, it shows the outcome ([BtcPendingSend.outcomeOf]), or the page of that transaction opens in
 * its place where no frame draws the outcome; once the network shows an attempt confirmed before the history holds it, the page says the send is no
 * longer pending, and shows no attempt as pending. The reads go through [readScheduler] when a test gives one, else the app's scheduler.
 */
@Composable
internal fun BtcPendingSendRoute(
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
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    if (session == null) return
    val backLabel = navController.backLabel()
    val display = rememberDisplay(app)
    val scheduler = readScheduler ?: app.scheduler
    val vault = remember(session) { (gate.sessionAttachment() as? LumioVault)?.takeIf { it.session === session } }
    var reading by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { reading++ } }
    val hidden = !display.showAssets
    val load by produceState<BtcPendingLoad?>(initialValue = null, session, walletId, account, mode, sendId, reading, hidden) {
        if (reading == 0) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val open = checkNotNull(vault) { "No vault is open." }
                val wallets = PairedWallets.list(session)
                val wallet = wallets.firstOrNull { it.id == walletId } ?: error("No such wallet.")
                val index = WalletAccounts.indexOf(wallet, account) ?: error("No such account.")
                val selected = bitcoinAccountRef(session, walletId, index, mode)?.account ?: error("No such account.")
                val net = selected.network.networkId()
                val from = selected.receiveAddress(0)
                val attempts = open.attempts.attempts(sendId).filter { it.account == from }
                val own = sendAccountNameOf(wallet, wallet.bitcoinNames, index, wallet.bitcoinPlaceAt(index)).label
                val notes = addressNotesOf(attempts.firstOrNull()?.recipient.orEmpty(), BITCOIN_FAMILY, ownAccountsOf(wallets), wallet.addressBook)
                val (name, line) = recipientOf(notes)
                btcEndedRow(open, net, attempts)?.let { row ->
                    val outcome = try {
                        BtcPendingSend.outcomeOf(attempts, row, own, name, line, hidden = hidden)
                    } catch (e: IllegalArgumentException) {
                        null
                    }
                    return@runCatching outcome?.let { BtcPendingLoad.Ready(it.copy(usd = btcUsdOrNull(app, net, row, it)), selected.network) }
                        ?: BtcPendingLoad.Ended(row)
                }
                if (anyLanded(scheduler, net, attempts)) return@runCatching BtcPendingLoad.Confirmed
                // No provider holds any attempt, and their coins are still the account's unspent coins: the bytes can still confirm (#3422).
                val gone = noProviderKnows(scheduler, attempts.map { it.txid }, { Tx(net, it) }) { it.exceptionOrNull() is ProviderError.NotFound } &&
                    coinsUnspent(selected, scheduler, open.addressStatsOf(net), attempts)
                val again = attempts.lastOrNull()?.raw?.takeIf { gone }?.let { raw -> runCatching { Numeric.hexStringToByteArray(raw) }.getOrNull() }
                val blocksRate = try {
                    scheduler.run(FeeEstimates(net), Priority.FOREGROUND)[BLOCKS_TARGET]
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                val view = try {
                    BtcPendingSend.viewOf(attempts, own, name, line, blocksRate, System.currentTimeMillis(), hidden = hidden, gone = gone, sendAgain = again != null)
                } catch (e: IllegalArgumentException) {
                    return@runCatching BtcPendingLoad.Failed(PENDING_UNREADABLE)
                }
                BtcPendingLoad.Ready(view, selected.network, again)
            }.getOrElse { BtcPendingLoad.Failed(PENDING_FAILED) }
        }
    }
    FollowBtcAttempts(gate, vault, scheduler, (load as? BtcPendingLoad.Ready)?.takeIf { it.view.outcome == null }) { reading++ }
    val sendAgain = rememberSendAgain { reading++ }
    fun openExplorer(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "No browser can open the explorer.", Toast.LENGTH_SHORT).show()
        }
    }
    when (val now = load) {
        null, is BtcPendingLoad.Failed -> {
            BackHandler { navController.popBackStack() }
            SendReadingPage(
                title = EvmPendingSend.TITLE,
                notice = (now as? BtcPendingLoad.Failed)?.notice,
                backLabel = backLabel,
                onBack = { navController.popBackStack() },
                onLock = onLock,
            )
        }
        is BtcPendingLoad.Ended -> LaunchedEffect(now) {
            val here = navController.currentBackStackEntry?.destination?.route
            navController.navigate(LumioRoute.transaction(walletId, now.row.account, now.row.id)) {
                here?.let { popUpTo(it) { inclusive = true } }
            }
        }
        BtcPendingLoad.Confirmed -> PendingNoLongerPage(
            whatHappened = BtcCancel.CONFIRMED,
            onClose = { navController.popBackStack() },
            backLabel = backLabel,
            onLock = onLock,
        )
        is BtcPendingLoad.Ready -> PendingSendPage(
            view = now.view,
            // While no provider sees any attempt, the cancel spends their coins as the account's unspent coins (#3457); the replacement spends only the
            // coins of a pending attempt, so it is not offered then (#3462).
            onCancel = { navController.navigate(LumioRoute.btcCancel(walletId, account, sendId)) },
            onSendAgain = now.again?.let { raw ->
                { sendAgain { sentAgainOnEach(scheduler, now.network.networkId(), raw) { Transaction.read(it).txid.toString() } } }
            },
            onReplace = { navController.navigate(LumioRoute.btcReplace(walletId, account, sendId)) }.takeIf { !now.view.gone },
            onExplorer = { txid -> openExplorer(BtcPortfolio.explorerTxUrl(now.network, txid)) },
            onClose = { navController.popBackStack() },
            backLabel = backLabel,
            onBack = { navController.popBackStack() },
            onLock = onLock,
            shown = display.showAssets,
        )
    }
}

/** The fee estimate of what blocks take now: the rate the server gives for the next block. */
private const val BLOCKS_TARGET = 1

/**
 * Follows each attempt of the pending send [ready] with the open vault's arrival watch, as Pending Send of an EVM send does (#3385): the watch the sent
 * screen started for it, or a new one that reads the attempt's settlement, only while the vault that started it is still the open one. Once one of them
 * lands or is refused while the page is open, [onChange] has the page read the attempts again.
 */
@Composable
private fun FollowBtcAttempts(gate: VaultGate, vault: LumioVault?, scheduler: Scheduler, ready: BtcPendingLoad.Ready?, onChange: () -> Unit) {
    val txids = ready?.view?.attempts?.map { it.txid }
    LaunchedEffect(txids) {
        val now = ready ?: return@LaunchedEffect
        val open = vault ?: return@LaunchedEffect
        val net = now.network.networkId()
        val watches = txids.orEmpty().map { txid ->
            open.arrivals.watch(net, txid, notify = false) {
                if (gate.sessionAttachment() !== open) Landing.PENDING else scheduler.settlement(net, txid, Priority.BACKGROUND)
            }
        }
        if (watches.isEmpty()) return@LaunchedEffect
        val before = watches.map { it.value }
        combine(watches) { it.toList() }.first { it != before }
        onChange()
    }
}

/** The row of an attempt of [attempts] that is no longer pending in the history of [net]: in a block, confirmed or failed. Null while there is none. */
internal suspend fun btcEndedRow(vault: LumioVault, net: NetworkId, attempts: List<SendAttempt>): LumioTx? {
    val txids = attempts.map { it.txid.lowercase() }.toSet()
    return vault.txs.search(TxQuery(networks = setOf(net), includeSpam = true)).firstOrNull { it.hash.lowercase() in txids && it.status != TxStatus.PENDING }
}

/** Whether the network shows one of [attempts] in a block ([settlement]). A read that fails shows nothing, so the page shows the attempts as stored. */
private suspend fun anyLanded(scheduler: Scheduler, net: NetworkId, attempts: List<SendAttempt>): Boolean = attempts.any { attempt ->
    try {
        scheduler.settlement(net, attempt.txid, Priority.FOREGROUND) == Landing.LANDED
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }
}

/**
 * Whether every coin that [attempts] spend is still an unspent coin of [account] that no pending transaction spends ([BtcSend.spendable], read through
 * [scheduler] with the session's [memo]), so their signed bytes can still confirm (#3422). False when the coins cannot be read or an attempt holds no coins.
 */
private suspend fun coinsUnspent(
    account: BtcWatchOnlyAccount,
    scheduler: Scheduler,
    memo: ConcurrentMap<String, MemoStats>,
    attempts: List<SendAttempt>,
): Boolean = try {
    val unspent = BtcSend.spendable(account, scheduler, memo).coins.mapTo(HashSet(), ::outpointOf)
    attempts.isNotEmpty() && attempts.all { attempt -> (attempt.slot as? AttemptSlot.Bitcoin)?.inputs?.let { it.isNotEmpty() && unspent.containsAll(it) } == true }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    false
}

/** The value in dollars of the send of [view] that confirmed before its cancel, [row] (frame late-btc), or null on a testnet, for any other outcome, or with no price. */
private suspend fun btcUsdOrNull(app: LumioApp, net: NetworkId, row: LumioTx, view: PendingSendView): Double? {
    if (view.outcome != PendingOutcome.LATE || net.testnet) return null
    return try {
        val asset = assetIdOf(row)
        EvmPendingSend.usdOf(view, row, net.testnet, app.prices.assetPrices(listOf(asset))[asset]?.usd)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
