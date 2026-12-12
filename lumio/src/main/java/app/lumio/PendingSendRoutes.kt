package app.lumio

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import app.airvault.core.model.AccountId
import app.lensly.app.AddressNotes
import app.lensly.app.EVM_FAMILY
import app.lensly.app.VaultGate
import app.lensly.app.YOUR_ACCOUNT
import app.lensly.app.addressNotesOf
import app.lensly.app.isAddressLikeName
import app.lensly.app.withAddressLikeReason
import app.lensly.app.plainName
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.data.provider.Broadcast
import app.lumio.data.provider.Request
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxQuery
import app.lumio.data.tx.TxStatus
import app.lumio.evm.EvmCancel
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmReads
import app.lumio.evm.EvmSend
import app.lumio.evm.EvmSendLanding
import app.lumio.data.net.NetworkId
import app.lumio.data.tx.txIdOf
import app.lumio.network.NetworkMode
import app.lumio.transactions.EvmPendingSend
import app.lumio.transactions.PendingOutcome
import app.lumio.transactions.assetIdOf
import app.lumio.transactions.PendingSendView
import app.lumio.transactions.evmNetwork
import app.lumio.ui.send.PendingNonceUsedPage
import app.lumio.ui.send.PendingSendPage
import app.lumio.ui.send.SendReadingPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.web3j.utils.Numeric

/** The words of Pending Send when the send's attempts do not hold what the screen shows, such as an attempt stored before they were kept. */
internal const val PENDING_UNREADABLE = "Lumio cannot show the attempts of this send."

/**
 * The words of Pending Send when it cannot be opened for any other reason: its account or its network is not in the wallet's settings any more, or the
 * vault could not be read. They say nothing about the attempts, which may be intact (DeepSeek review of #3363, lane B).
 */
internal const val PENDING_FAILED = "Lumio could not open this send."

/**
 * The name of a send's recipient on Pending Send and the line under it, from its [notes]: an own account's name over "Your account", else an Address
 * Book entry's name over "Address book", or neither when nothing names it (frames pend-eth and us-pend-eth). An own account comes first, as on the
 * transaction page. The line says why first when the name shown stands in for one that looks like part of an address (#3386): the account's Display
 * Name, or its Auto-Name with no Display Name ([nameDropped], #3442); a label or wallet name, which this card never shows, is not counted. An own account
 * whose names are all dropped takes the entry's name (or its address in groups) as its title when the Address Book has it, so the card never reads
 * "Not in address book" over an address the book holds.
 */
internal fun recipientOf(notes: AddressNotes?): Pair<String?, String?> {
    val entry = notes?.entry
    val own = notes?.internal
    return when {
        own != null -> (own.plainName() ?: entry?.plainName()) to withAddressLikeReason(YOUR_ACCOUNT, own.nameDropped())
        entry != null -> entry.plainName() to withAddressLikeReason(EvmPendingSend.ADDRESS_BOOK, isAddressLikeName(entry.name))
        else -> null to null
    }
}

/**
 * This view with its recipient named from [notesOf] the address it shows ([recipientOf]), so the name is always the shown address's, whichever attempt
 * the page describes (#3773).
 */
internal fun PendingSendView.namedBy(notesOf: (String) -> AddressNotes?): PendingSendView {
    val (name, line) = recipientOf(notesOf(recipient))
    return copy(recipientName = name, recipientLine = line)
}

private const val NO_BROWSER = "No browser can open the explorer."

/** What Pending Send reads: the screen, the page of an attempt that is no longer pending, or why it cannot be shown. */
private sealed interface PendingLoad {
    /**
     * The send's attempts as the page shows them, on [chain], sent from [from] with [nonce] (null when the attempts do not hold it). [again] is the
     * signed bytes Send Again sends, those of the send's newest attempt, while no provider sees any attempt at the nonce (#3379); else null.
     */
    class Ready(val view: PendingSendView, val chain: EvmChain, val from: String = "", val nonce: Long? = null, val again: ByteArray? = null) : PendingLoad

    /** An attempt of the send is in a block, confirmed or failed: the screen opens that transaction's page ([row]) in its place (#2764 T1). */
    class Ended(val row: LumioTx) : PendingLoad

    /** A confirmed transaction uses the send's [nonce], and the history does not hold it yet: no attempt can still confirm. */
    class Used(val nonce: Long) : PendingLoad

    class Failed(val notice: String) : PendingLoad
}

/**
 * Pending Send of the EVM send [sendId] from [account] of the wallet [walletId], on the network [chainId] (#2764 T1): every attempt of the send while
 * they are all pending, with Cancel This Send, which opens the cancel of the send, until a cancel is out. It reads again each time it comes back into
 * view, as after a cancel. Once an attempt of the send is in a block, it shows the outcome ([outcomeOrNull], #2764 T2), or the page of that
 * transaction opens in its place where no frame draws the outcome; once a confirmed transaction uses the send's nonce before the history holds it,
 * the page says the send is no longer pending, and shows no attempt as pending. While it stays open it also reads again once the watch of one of
 * its attempts sees that attempt land or refused (#3385, [FollowAttempts]); [historyRefresh] stands in for the history read that follows, in tests.
 */
@Composable
internal fun PendingSendRoute(
    navController: NavHostController,
    gate: VaultGate,
    walletId: String,
    account: AccountId,
    mode: NetworkMode,
    chainId: Long,
    sendId: String,
    onLock: () -> Unit,
    evmReads: EvmReads? = null,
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
    val reads by lazy { evmReads ?: app.evmReadsFor(session) }
    var reading by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { reading++ } }
    val hidden = !display.showAssets
    val load by produceState<PendingLoad?>(initialValue = null, session, walletId, account, mode, chainId, sendId, reading, hidden) {
        if (reading == 0) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val ready = (loadSend(app, session, walletId, account, mode) as? SendLoad.Ready)?.context ?: error("No such account.")
                val chain = (ready.chains + ready.otherSide).first { it.chainId == chainId }
                val vault = checkNotNull((gate.sessionAttachment() as? LumioVault)?.takeIf { it.session === session })
                val attempts = vault.attempts.attempts(sendId).filter { it.account.equals(ready.from, ignoreCase = true) }
                val notesOf = { address: String -> addressNotesOf(address, EVM_FAMILY, ready.accounts, ready.wallet.addressBook) }
                endedRow(vault, ready.from, chain, attempts)?.let { row ->
                    return@runCatching outcomeOrNull(attempts, row, chain, fromNameOf(ready), null, null, hidden)
                        ?.let { PendingLoad.Ready(it.namedBy(notesOf).copy(usd = usdOrNull(app, chain, row, it)), chain) }
                        ?: PendingLoad.Ended(row)
                }
                val nonce = (attempts.firstOrNull()?.slot as? AttemptSlot.Evm)?.nonce
                val confirmed = confirmedCountOrNull(reads, chain, ready.from)
                if (nonce != null && confirmed != null && confirmed > nonce) return@runCatching PendingLoad.Used(nonce)
                val atNonce = EvmCancel.atNonce(attempts, vault.attempts.attemptsOf(ready.from))
                val gone = nonce != null && confirmed != null && noProviderSees(reads, chain, atNonce)
                val again = attempts.lastOrNull()?.raw?.takeIf { gone }?.let { raw -> runCatching { Numeric.hexStringToByteArray(raw) }.getOrNull() }
                val blocksTake = blocksTakeOrNull(reads, chain)
                val view = try {
                    EvmPendingSend.viewOf(
                        attempts, chain, fromNameOf(ready), null, null, blocksTake, System.currentTimeMillis(), hidden = hidden, atNonce = atNonce.size,
                        gone = gone, sendAgain = again != null,
                    ).namedBy(notesOf)
                } catch (e: IllegalArgumentException) {
                    return@runCatching PendingLoad.Failed(PENDING_UNREADABLE)
                }
                PendingLoad.Ready(view, chain, ready.from, nonce, again)
            }.getOrElse { PendingLoad.Failed(PENDING_FAILED) }
        }
    }
    val vault = remember(session) { (gate.sessionAttachment() as? LumioVault)?.takeIf { it.session === session } }
    val sendAgain = rememberSendAgain { reading++ }
    FollowAttempts(app, vault, (load as? PendingLoad.Ready)?.takeIf { it.view.outcome == null && it.nonce != null }, reads, historyRefresh) { reading++ }
    fun openExplorer(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, NO_BROWSER, Toast.LENGTH_SHORT).show()
        }
    }
    when (val now = load) {
        null, is PendingLoad.Failed -> {
            BackHandler { navController.popBackStack() }
            SendReadingPage(
                title = EvmPendingSend.TITLE,
                notice = (now as? PendingLoad.Failed)?.notice,
                backLabel = backLabel,
                onBack = { navController.popBackStack() },
                onLock = onLock,
            )
        }
        is PendingLoad.Ended -> LaunchedEffect(now) {
            val here = navController.currentBackStackEntry?.destination?.route
            navController.navigate(LumioRoute.transaction(walletId, now.row.account, now.row.id)) {
                here?.let { popUpTo(it) { inclusive = true } }
            }
        }
        is PendingLoad.Used -> PendingNonceUsedPage(
            nonce = now.nonce,
            onClose = { navController.popBackStack() },
            backLabel = backLabel,
            onLock = onLock,
        )
        is PendingLoad.Ready -> PendingSendPage(
            view = now.view,
            onCancel = { navController.navigate(LumioRoute.cancel(walletId, account, chainId, sendId)) },
            onSendAgain = now.again?.let { raw -> { sendAgain { sentAgain(reads, now.chain, raw) } } },
            onReplace = { navController.navigate(LumioRoute.replace(walletId, account, chainId, sendId)) },
            onExplorer = if (EvmSend.explorerLink(now.chain, now.view.sendTxid) != null) {
                { hash -> EvmSend.explorerLink(now.chain, hash)?.let(::openExplorer) }
            } else {
                null
            },
            onClose = { navController.popBackStack() },
            backLabel = backLabel,
            onBack = { navController.popBackStack() },
            onLock = onLock,
            shown = display.showAssets,
        )
    }
}

/**
 * Follows each attempt of the pending send [ready] with the open vault's arrival watch (#3385, Decision 2026-12-10): the watch the sent screen started for
 * it, or a new one that polls as every watch does ([SendArrivals]). Once one of them lands or is refused while the page is open, the history of the
 * sending account is read again ([historyRefresh], by default the history read of the Transactions tab), so it holds the attempt in its block, and then
 * [onChange] has the page read the attempts again. A watch that had already ended when the page read the attempts changes nothing.
 */
@Composable
private fun FollowAttempts(
    app: LumioApp,
    vault: LumioVault?,
    ready: PendingLoad.Ready?,
    reads: EvmReads,
    historyRefresh: (suspend (vault: LumioVault, network: NetworkId, address: String) -> Unit)?,
    onChange: () -> Unit,
) {
    val txids = ready?.view?.attempts?.map { it.txid }
    LaunchedEffect(txids) {
        val now = ready ?: return@LaunchedEffect
        val nonce = now.nonce ?: return@LaunchedEffect
        val open = vault ?: return@LaunchedEffect
        val network = evmNetwork(now.chain)
        val landing = EvmSendLanding(
            reads, now.chain, now.from, nonce,
            onReceipt = { hash, receipt -> historyOnly { open.txs.endPending(now.from, txIdOf(network, hash), receipt) } },
            onDropped = { hash -> historyOnly { open.txs.removePending(now.from, txIdOf(network, hash)) } },
        )
        val watches = txids.orEmpty().map { txid -> open.arrivals.watch(network, txid, notify = false) { landing.landing(txid) } }
        if (watches.isEmpty()) return@LaunchedEffect
        val before = watches.map { it.value }
        combine(watches) { it.toList() }.first { it != before }
        withContext(Dispatchers.IO) {
            historyOnly { (historyRefresh ?: { v, net, address -> app.txHistory(v).refresh(net, address, Priority.FOREGROUND) })(open, network, now.from) }
        }
        onChange()
    }
}

/** Runs [block], a write or read of the history only: a failure leaves the history as it was, and a cancellation is passed on. */
private suspend fun historyOnly(block: suspend () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The history keeps what it held; the next read settles it.
    }
}

/**
 * The outcome of the send whose broadcasts are [attempts] once [row], one of them, is in a block ([EvmPendingSend.outcomeOf]), or null when no frame
 * draws it or the attempts do not hold what the page shows: the page of [row] then opens in its place, as before #2764 T2.
 */
internal fun outcomeOrNull(
    attempts: List<SendAttempt>,
    row: LumioTx,
    chain: EvmChain,
    ownName: String,
    name: String?,
    line: String?,
    hidden: Boolean,
): PendingSendView? = try {
    EvmPendingSend.outcomeOf(attempts, row, chain, ownName, name, line, hidden = hidden)
} catch (e: IllegalArgumentException) {
    null
}

/**
 * The value in dollars of the send of [view] that confirmed before its cancel, [row], as the transaction page counts it (frame late-eth), or null on a
 * testnet, for any other outcome, or when no price can be read.
 */
private suspend fun usdOrNull(app: LumioApp, chain: EvmChain, row: LumioTx, view: PendingSendView): Double? {
    if (view.outcome != PendingOutcome.LATE || chain.testnet) return null
    return try {
        val asset = assetIdOf(row)
        EvmPendingSend.usdOf(view, row, chain.testnet, app.prices.assetPrices(listOf(asset))[asset]?.usd)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}

/**
 * The row of an attempt of [attempts] that is no longer pending in the history of [from] on [chain]: in a block, confirmed or failed. Null while every
 * attempt the history holds is pending. A token send's row is found by its hash, since the explorer's row of it carries the transfer in its ID.
 */
internal suspend fun endedRow(vault: LumioVault, from: String, chain: EvmChain, attempts: List<SendAttempt>): LumioTx? {
    val hashes = attempts.map { it.txid.lowercase() }.toSet()
    val rows = vault.txs.search(TxQuery(accounts = setOf(from), networks = setOf(evmNetwork(chain)), includeSpam = true))
    return rows.firstOrNull { it.hash.lowercase() in hashes && it.status != TxStatus.PENDING }
}

/**
 * Whether a confirmed transaction of [from] on [chain] already uses [nonce]: its confirmed transaction count is above it. False when the count cannot be
 * read, so the page then shows the attempts as the history holds them.
 */
internal suspend fun nonceUsed(reads: EvmReads, chain: EvmChain, from: String, nonce: Long): Boolean =
    confirmedCountOrNull(reads, chain, from)?.let { it > nonce } ?: false

/** The confirmed transaction count of [from] on [chain], or null when it cannot be read. */
private suspend fun confirmedCountOrNull(reads: EvmReads, chain: EvmChain, from: String): Long? = try {
    reads.nonce(chain, from, pending = false, Priority.FOREGROUND)
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}

/**
 * Whether no provider sees any of [atNonce], the account's transactions at one nonce on [chain], now (#3379, Decision 2026-12-10): every enabled
 * provider answered for each of them that it does not know it. A read that failed on any provider is no such answer, so the result is then false, as
 * it is with no provider to ask.
 */
internal suspend fun noProviderSees(reads: EvmReads, chain: EvmChain, atNonce: List<SendAttempt>): Boolean {
    if (atNonce.isEmpty()) return false
    return atNonce.all { attempt ->
        val answers = try {
            reads.transactionOnEach(chain, attempt.txid, Priority.FOREGROUND)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return false
        }
        answers.isNotEmpty() && answers.all { it.isSuccess && it.getOrNull() == null }
    }
}

/**
 * Sends [raw] again through every enabled provider of [chain] (#3379): true when one of them reported its hash, so it took the transaction. Each
 * provider is asked once; a failure of one does not stop the others.
 */
internal suspend fun sentAgain(reads: EvmReads, chain: EvmChain, raw: ByteArray): Boolean {
    val txid = EvmSend.txidOf(raw)
    return try {
        reads.broadcastToEach(chain, raw).any { it.getOrNull()?.equals(txid, ignoreCase = true) == true }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }
}

/**
 * Whether no provider knows any of [txids] now (#3379, #3422): for each, every provider the router offers for [request] ([Scheduler.runOnEach])
 * answered that it does not know it ([unknown]). A read that failed on any provider is no such answer, so the result is then false, as it is with no
 * provider to ask or no transaction.
 */
internal suspend fun <T> noProviderKnows(scheduler: Scheduler, txids: List<String>, request: (String) -> Request<T>, unknown: (Result<T>) -> Boolean): Boolean {
    if (txids.isEmpty()) return false
    return txids.all { txid ->
        val answers = try {
            scheduler.runOnEach(request(txid), Priority.FOREGROUND)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return false
        }
        answers.isNotEmpty() && answers.all(unknown)
    }
}

/**
 * Sends the signed transaction [raw] again through every provider the router offers on [net] ([Scheduler.runOnEach], #3422): true when one of them
 * reported its ID, [txidOf] it, so it took the transaction. Each provider is asked once; a failure of one does not stop the others. Bytes whose ID
 * cannot be read are not sent.
 */
internal suspend fun sentAgainOnEach(scheduler: Scheduler, net: NetworkId, raw: ByteArray, txidOf: (ByteArray) -> String): Boolean = try {
    val txid = txidOf(raw)
    scheduler.runOnEach(Broadcast(net, raw), Priority.FOREGROUND).any { it.getOrNull() == txid }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    false
}

/**
 * Send Again of a Pending Send page (#3379, #3422): the returned function runs one send, [send], at a time, says in a toast whether a provider took the
 * transaction, then calls [onSent], which reads the page again.
 */
@Composable
internal fun rememberSendAgain(onSent: () -> Unit): (send: suspend () -> Boolean) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    return { send ->
        if (!sending) {
            sending = true
            scope.launch {
                val took = withContext(Dispatchers.IO) { send() }
                sending = false
                Toast.makeText(context, if (took) SENT_AGAIN else SEND_AGAIN_FAILED, Toast.LENGTH_SHORT).show()
                onSent()
            }
        }
    }
}

/** The toast once a provider took the transaction Send Again sent (#3379). */
internal const val SENT_AGAIN = "Sent again."

/** The toast once no provider reported that it took the transaction Send Again sent (#3379). */
internal const val SEND_AGAIN_FAILED = "No provider said it took the transaction."

/** What blocks take per gas on [chain] now ([EvmCancel.blocksTake]), or null when the fee cannot be read: the note that needs it is then left out. */
private suspend fun blocksTakeOrNull(reads: EvmReads, chain: EvmChain) = try {
    EvmCancel.blocksTake(reads.fees(chain, Priority.FOREGROUND))
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}
