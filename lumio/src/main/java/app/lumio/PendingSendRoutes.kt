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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import app.lensly.app.plainName
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.data.sched.Priority
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxQuery
import app.lumio.data.tx.TxStatus
import app.lumio.evm.EvmCancel
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmReads
import app.lumio.evm.EvmSend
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
import kotlinx.coroutines.withContext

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
 * transaction page.
 */
internal fun recipientOf(notes: AddressNotes?): Pair<String?, String?> {
    val entry = notes?.entry
    val own = notes?.internal
    return when {
        own != null -> own.plainName() to YOUR_ACCOUNT
        entry != null -> entry.plainName() to EvmPendingSend.ADDRESS_BOOK
        else -> null to null
    }
}

private const val NO_BROWSER = "No browser can open the explorer."

/** What Pending Send reads: the screen, the page of an attempt that is no longer pending, or why it cannot be shown. */
private sealed interface PendingLoad {
    class Ready(val view: PendingSendView, val chain: EvmChain) : PendingLoad

    /** An attempt of the send is in a block, confirmed or failed: the screen opens that transaction's page ([row]) in its place (#2764 T1). */
    class Ended(val row: LumioTx) : PendingLoad

    /** A confirmed transaction uses the send's [nonce], and the history does not hold it yet: no attempt can still confirm. */
    class Used(val nonce: Long) : PendingLoad

    class Failed(val notice: String) : PendingLoad
}

/**
 * Pending Send of the EVM send [sendId] from [account] of the wallet [walletId], on the network [chainId] (#2764 T1): every attempt of the send while
 * they are all pending, with Cancel This Send, which opens the cancel of the send, until a cancel is out. It reads again each time it comes back into
 * view, as after a cancel; while it stays open it does not read again (#3385). Once an attempt of the send is in a block, it shows the outcome
 * ([outcomeOrNull], #2764 T2), or the page of that transaction opens in its place where no frame draws the outcome; once a confirmed transaction
 * uses the send's nonce before the history holds it, the page says the send is no longer pending, and shows no attempt as pending.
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
                val (name, line) = recipientOf(addressNotesOf(attempts.firstOrNull()?.recipient.orEmpty(), EVM_FAMILY, ready.accounts, ready.wallet.addressBook))
                endedRow(vault, ready.from, chain, attempts)?.let { row ->
                    return@runCatching outcomeOrNull(attempts, row, chain, fromNameOf(ready), name, line, hidden)
                        ?.let { PendingLoad.Ready(it.copy(usd = usdOrNull(app, chain, row, it)), chain) }
                        ?: PendingLoad.Ended(row)
                }
                val nonce = (attempts.firstOrNull()?.slot as? AttemptSlot.Evm)?.nonce
                if (nonce != null && nonceUsed(reads, chain, ready.from, nonce)) return@runCatching PendingLoad.Used(nonce)
                val blocksTake = blocksTakeOrNull(reads, chain)
                val view = try {
                    EvmPendingSend.viewOf(attempts, chain, fromNameOf(ready), name, line, blocksTake, System.currentTimeMillis(), hidden = hidden)
                } catch (e: IllegalArgumentException) {
                    return@runCatching PendingLoad.Failed(PENDING_UNREADABLE)
                }
                PendingLoad.Ready(view, chain)
            }.getOrElse { PendingLoad.Failed(PENDING_FAILED) }
        }
    }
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
            onExplorer = if (EvmSend.explorerLink(now.chain, now.view.attempts.first().txid) != null) {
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
internal suspend fun nonceUsed(reads: EvmReads, chain: EvmChain, from: String, nonce: Long): Boolean = try {
    reads.nonce(chain, from, pending = false, Priority.FOREGROUND) > nonce
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    false
}

/** What blocks take per gas on [chain] now ([EvmCancel.blocksTake]), or null when the fee cannot be read: the note that needs it is then left out. */
private suspend fun blocksTakeOrNull(reads: EvmReads, chain: EvmChain) = try {
    EvmCancel.blocksTake(reads.fees(chain, Priority.FOREGROUND))
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}
