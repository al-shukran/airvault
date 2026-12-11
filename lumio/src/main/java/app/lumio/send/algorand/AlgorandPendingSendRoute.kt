package app.lumio.send.algorand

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
import app.lensly.app.ALGORAND_FAMILY
import app.lensly.app.VaultGate
import app.lensly.app.addressNotesOf
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.LumioApp
import app.lumio.LumioRoute
import app.lumio.LumioVault
import app.lumio.PENDING_FAILED
import app.lumio.PENDING_UNREADABLE
import app.lumio.backLabel
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.AlgorandPendingInfo
import app.lumio.data.provider.AlgorandPendingTx
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxQuery
import app.lumio.data.tx.TxStatus
import app.lumio.data.tx.TxStore
import app.lumio.network.NetworkMode
import app.lumio.pair.PairedWallets
import app.lumio.pair.ownAccountsOf
import app.lumio.noProviderKnows
import app.lumio.recipientOf
import app.lumio.rememberDisplay
import app.lumio.rememberSendAgain
import app.lumio.sentAgainOnEach
import app.lumio.send.Landing
import app.lumio.send.sendAccountNameOf
import app.lumio.transactions.AlgorandPendingSend
import app.lumio.transactions.EvmPendingSend
import app.lumio.transactions.PendingOutcome
import app.lumio.transactions.PendingSendView
import app.lumio.transactions.assetIdOf
import app.lumio.ui.send.PendingNoLongerPage
import app.lumio.ui.send.PendingSendPage
import app.lumio.ui.send.SendReadingPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.web3j.utils.Numeric

/** The words of Pending Send when the Algorand network cannot be read: the words of the Algorand send for the same failure. */
private const val NETWORK_FAILED = "The Algorand network could not be read. Try again."
private const val NO_BROWSER = "No browser can open the explorer."

/** What Pending Send of an Algorand send reads: the screen, the page of the attempt that confirmed, a send that is no longer pending, or why it cannot be shown. */
private sealed interface AlgorandPendingLoad {
    /**
     * The send's attempts as the page shows them, on [network], valid until the round [lastValid]. [leased] is true when they hold a lease, which a cancel and a replacement take;
     * [replaceable] when the attempt a replacement starts from moves an amount, which an opt-in does not. [again] is the signed bytes Send Again sends,
     * those of the send's newest attempt, while no provider sees any attempt and the last valid round has not passed (#3422); else null.
     */
    class Ready(
        val view: PendingSendView,
        val network: NetworkId,
        val lastValid: Long,
        val leased: Boolean = false,
        val replaceable: Boolean = false,
        val again: ByteArray? = null,
    ) : AlgorandPendingLoad

    /** An attempt of the send confirmed in [row], and no frame draws the outcome: the screen opens that transaction's page in its place. */
    class Ended(val row: LumioTx) : AlgorandPendingLoad

    /** The network reads an attempt of the send as confirmed, and the history does not hold it yet: no attempt can still confirm. */
    data object Confirmed : AlgorandPendingLoad

    /** The network has passed [lastValid], the send's last valid round, and no attempt is known to have confirmed: none can confirm from now on. */
    class RoundPassed(val lastValid: Long) : AlgorandPendingLoad

    class Failed(val notice: String) : AlgorandPendingLoad
}

/**
 * Pending Send of the Algorand send [sendId] from [account] of the wallet [walletId] (#2764 T6; frames pend-algo, pend-algo-nolease, cancelled-algo,
 * late-algo): every attempt of the send while none has confirmed and the network has not passed their last valid round, with Cancel This Send, which
 * opens the Algorand cancel of the send, until a cancel is out, and Replace Send. A send that holds no lease (#2797 T4) offers neither. It reads again
 * each time it comes back into view, and once the watch of one of its attempts sees that attempt confirm or end while it stays open.
 *
 * Once the history holds an attempt of the send confirmed in a round, the page shows the outcome ([AlgorandPendingSend.outcomeOf]), or the page of
 * that transaction opens in its place where no frame draws it. Once the network reads an attempt as confirmed before the history holds it, the history
 * is read again ([historyRefresh], by default the history read of the Transactions tab); when it still does not hold it, the page says the send is no
 * longer pending, and shows no attempt as pending. Once the network has passed the last valid round with no attempt known to have confirmed, the page
 * says none can confirm from now on. The network is read through [readScheduler] when a test gives one, else the app's scheduler of the open vault.
 */
@Composable
internal fun AlgorandPendingSendRoute(
    navController: NavHostController,
    gate: VaultGate,
    walletId: String,
    account: AccountId,
    mode: NetworkMode,
    sendId: String,
    onLock: () -> Unit,
    readScheduler: Scheduler? = null,
    historyRefresh: (suspend (vault: LumioVault, network: NetworkId, address: String) -> Unit)? = null,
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
    val network = if (mode.holds(ALGORAND_TESTNET.testnet)) ALGORAND_TESTNET else ALGORAND_MAINNET
    val scheduler = readScheduler ?: app.nativeSchedulerFor(session)
    val vault = remember(session) { (gate.sessionAttachment() as? LumioVault)?.takeIf { it.session === session } }
    var reading by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { reading++ } }
    val hidden = !display.showAssets
    val refresh = historyRefresh ?: { v, net, address -> app.txHistory(v).refresh(net, address, Priority.FOREGROUND) }
    val load by produceState<AlgorandPendingLoad?>(initialValue = null, session, walletId, account, mode, sendId, reading, hidden) {
        if (reading == 0) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val open = checkNotNull(vault) { "No vault is open." }
                val wallets = PairedWallets.list(session)
                val (wallet, index) = loadAlgorandSend(wallets, walletId, account) ?: error("No such account.")
                val address = AlgorandAccount.addressOf(wallet.algorand[index])
                val attempts = open.attempts.attempts(sendId).filter { it.account == address && it.chain == TxStore.networkKey(network) }
                val own = sendAccountNameOf(wallet, wallet.algorandNames, index).label
                val notes = addressNotesOf(attempts.firstOrNull()?.recipient.orEmpty(), ALGORAND_FAMILY, ownAccountsOf(wallets), wallet.addressBook)
                val (name, line) = recipientOf(notes)
                val slot = try {
                    AlgorandPendingSend.checkedSlot(attempts)
                } catch (e: IllegalArgumentException) {
                    return@runCatching AlgorandPendingLoad.Failed(PENDING_UNREADABLE)
                }

                /** The outcome of [row], the attempt the history holds confirmed, or its page where no frame draws it. */
                suspend fun ended(row: LumioTx): AlgorandPendingLoad =
                    outcomeOrNull(attempts, row, own, name, line, hidden)
                        ?.let { AlgorandPendingLoad.Ready(it.copy(usd = usdOrNull(app, row, it)), network, slot.lastValid) }
                        ?: AlgorandPendingLoad.Ended(row)

                /** An attempt confirmed: the history is read again for its round and fee; until it holds them, the send is only no longer pending. */
                suspend fun confirmed(): AlgorandPendingLoad {
                    historyOnly { refresh(open, network, address) }
                    return confirmedRow(open, address, network, attempts)?.let { ended(it) } ?: AlgorandPendingLoad.Confirmed
                }

                confirmedRow(open, address, network, attempts)?.let { return@runCatching ended(it) }
                // The sent screen's watch saw an attempt confirm and wrote a row with no round: that attempt confirmed, whatever the pool says now.
                if (confirmedRow(open, address, network, attempts, inRound = false) != null) return@runCatching confirmed()
                val round = networkRead { AlgorandSend.funds(scheduler, network, address).params.lastRound }
                    ?: return@runCatching AlgorandPendingLoad.Failed(NETWORK_FAILED)
                val landing = try {
                    networkRead { AlgorandSlot.landingOf(attempts, round, everyBroadcastStored = false, AlgorandCancel.landingReads(scheduler, network, attempts)) }
                        ?: return@runCatching AlgorandPendingLoad.Failed(NETWORK_FAILED)
                } catch (e: IllegalStateException) {
                    // More than one attempt reads as confirmed, which one lease cannot hold: no attempt is shown as pending.
                    return@runCatching AlgorandPendingLoad.Confirmed
                }
                if (AlgorandSlot.AttemptLanding.CONFIRMED in landing.values) return@runCatching confirmed()
                if (AlgorandSend.expired(round, slot.lastValid.toULong())) return@runCatching AlgorandPendingLoad.RoundPassed(slot.lastValid)
                // No attempt confirmed and the last valid round has not passed, so the attempts can still confirm. When no provider holds any of them,
                // Send Again sends the newest again (#3422); a send past its last valid round never reaches here.
                val gone = noProviderKnows(scheduler, attempts.map { it.txid }, { AlgorandPendingTx(network, it) }, ::notInPool)
                val again = attempts.last().raw?.takeIf { gone }?.let { raw -> runCatching { Numeric.hexStringToByteArray(raw) }.getOrNull() }
                val base = AlgorandCancel.sendOf(attempts)
                AlgorandPendingLoad.Ready(
                    view = AlgorandPendingSend.viewOf(
                        attempts, own, name, line, System.currentTimeMillis(), round, hidden = hidden, gone = gone, sendAgain = again != null,
                    ),
                    network = network,
                    lastValid = slot.lastValid,
                    leased = slot.lease != null,
                    replaceable = base?.amount?.signum() == 1,
                    again = again,
                )
            }.getOrElse { if (it is CancellationException) throw it else AlgorandPendingLoad.Failed(PENDING_FAILED) }
        }
    }
    FollowAlgorandAttempts(gate, vault, scheduler, (load as? AlgorandPendingLoad.Ready)?.takeIf { it.view.outcome == null }) { reading++ }
    val sendAgain = rememberSendAgain { reading++ }
    fun openExplorer(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, NO_BROWSER, Toast.LENGTH_SHORT).show()
        }
    }
    when (val now = load) {
        null, is AlgorandPendingLoad.Failed -> {
            BackHandler { navController.popBackStack() }
            SendReadingPage(
                title = EvmPendingSend.TITLE,
                notice = (now as? AlgorandPendingLoad.Failed)?.notice,
                backLabel = backLabel,
                onBack = { navController.popBackStack() },
                onLock = onLock,
            )
        }
        is AlgorandPendingLoad.Ended -> LaunchedEffect(now) {
            val here = navController.currentBackStackEntry?.destination?.route
            navController.navigate(LumioRoute.transaction(walletId, now.row.account, now.row.id)) {
                here?.let { popUpTo(it) { inclusive = true } }
            }
        }
        AlgorandPendingLoad.Confirmed -> PendingNoLongerPage(
            whatHappened = AlgorandCancel.CONFIRMED,
            onClose = { navController.popBackStack() },
            backLabel = backLabel,
            onLock = onLock,
        )
        is AlgorandPendingLoad.RoundPassed -> PendingNoLongerPage(
            body = AlgorandPendingSend.ROUND_PASSED,
            whatHappened = AlgorandPendingSend.roundPassed(now.lastValid),
            whatYouCanDo = AlgorandCancel.CHECK_ACTIVITY,
            onClose = { navController.popBackStack() },
            backLabel = backLabel,
            onLock = onLock,
        )
        is AlgorandPendingLoad.Ready -> PendingSendPage(
            view = now.view,
            // A send with no lease can be neither cancelled nor replaced (frame pend-algo-nolease).
            onCancel = if (now.leased) ({ navController.navigate(LumioRoute.algorandCancel(walletId, account, sendId)) }) else null,
            onReplace = if (now.leased && now.replaceable) ({ navController.navigate(LumioRoute.algorandReplace(walletId, account, sendId)) }) else null,
            onSendAgain = now.again?.let { raw -> { sendAgain { sentAgainOnEach(scheduler, now.network, raw, AlgoSignedTxn::signedTxid) } } },
            onExplorer = { txid -> openExplorer(AlgorandSend.explorerUrl(now.network, txid)) },
            onClose = { navController.popBackStack() },
            backLabel = backLabel,
            onBack = { navController.popBackStack() },
            onLock = onLock,
            shown = display.showAssets,
        )
    }
}

/**
 * Follows each attempt of the pending send [ready] with the open vault's arrival watch, as Pending Send of an EVM send does (#3385): the watch the sent
 * screen started for it, or a new one that reads where the attempt stands, only while the vault that started it is still the open one. Once one of them
 * confirms or ends while the page is open, [onChange] has the page read the attempts again.
 */
@Composable
private fun FollowAlgorandAttempts(gate: VaultGate, vault: LumioVault?, scheduler: Scheduler, ready: AlgorandPendingLoad.Ready?, onChange: () -> Unit) {
    val txids = ready?.view?.attempts?.map { it.txid }
    LaunchedEffect(txids) {
        val now = ready ?: return@LaunchedEffect
        val open = vault ?: return@LaunchedEffect
        val watches = txids.orEmpty().map { txid ->
            open.arrivals.watch(now.network, txid, notify = false) {
                if (gate.sessionAttachment() !== open) Landing.PENDING else AlgorandSend.landing(scheduler, now.network, txid, now.lastValid.toULong())
            }
        }
        if (watches.isEmpty()) return@LaunchedEffect
        val before = watches.map { it.value }
        combine(watches) { it.toList() }.first { it != before }
        onChange()
    }
}

/**
 * The row of an attempt of [attempts] that the history of [address] on [network] holds confirmed in a round: the history's own row, which names the
 * round and the fee. Null while it holds none. The row Lumio writes when the sent screen's watch sees the send confirm names no round, so it counts
 * only when [inRound] is false.
 */
private suspend fun confirmedRow(vault: LumioVault, address: String, network: NetworkId, attempts: List<SendAttempt>, inRound: Boolean = true): LumioTx? {
    val txids = attempts.map { it.txid }.toSet()
    val rows = vault.txs.search(TxQuery(accounts = setOf(address), networks = setOf(network), includeSpam = true))
    return rows.firstOrNull { it.hash in txids && it.status == TxStatus.CONFIRMED && (!inRound || it.blockNumber != null) }
}

/**
 * The outcome of the send whose broadcasts are [attempts] once [row], one of them, confirmed ([AlgorandPendingSend.outcomeOf]), or null when no frame
 * draws it or the attempts do not hold what the page shows: the page of [row] then opens in its place.
 */
private fun outcomeOrNull(attempts: List<SendAttempt>, row: LumioTx, ownName: String, name: String?, line: String?, hidden: Boolean): PendingSendView? = try {
    AlgorandPendingSend.outcomeOf(attempts, row, ownName, name, line, hidden = hidden)
} catch (e: IllegalArgumentException) {
    null
}

/**
 * The value in dollars of the send of [view] that confirmed before its cancel, [row], at the price of its coin now, as the transaction page counts it
 * (frame late-algo), or null on a testnet, for any other outcome, or when no price can be read.
 */
private suspend fun usdOrNull(app: LumioApp, row: LumioTx, view: PendingSendView): Double? {
    if (view.outcome != PendingOutcome.LATE || row.network.testnet) return null
    return try {
        val asset = assetIdOf(row)
        EvmPendingSend.usdOf(view, row, row.network.testnet, app.prices.assetPrices(listOf(asset))[asset]?.usd)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}

/**
 * True when [answer], one provider's answer to the pool read of a transaction (`GET /v2/transactions/pending/{txid}`), says the pool does not hold it: a
 * 404, [ProviderError.NotFound] (#3422). A read that failed or could not be read is no such answer, and neither is a pool that holds it, with or without
 * a pool error.
 */
internal fun notInPool(answer: Result<AlgorandPendingInfo>): Boolean = answer.exceptionOrNull() is ProviderError.NotFound

/** The value of [block], a read of the network, or null when the network cannot be read. */
private suspend fun <T> networkRead(block: suspend () -> T): T? = try {
    block()
} catch (e: ProviderError) {
    null
} catch (e: java.io.IOException) {
    null
}

/** Runs [block], a read of the history only: a failure leaves the history as it was, and a cancellation is passed on. */
private suspend fun historyOnly(block: suspend () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The history keeps what it held; the next read settles it.
    }
}
