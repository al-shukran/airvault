package app.lumio.send.solana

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
import app.lensly.app.SOLANA_FAMILY
import app.lensly.app.VaultGate
import app.lensly.app.addressNotesOf
import app.lensly.core.solana.SolanaNonce
import app.lensly.core.solana.SolanaTransaction
import app.lensly.core.wallet.toHex
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.LumioApp
import app.lumio.LumioRoute
import app.lumio.LumioVault
import app.lumio.PENDING_FAILED
import app.lumio.PENDING_UNREADABLE
import app.lumio.backLabel
import app.lumio.data.asset.AssetId
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.MAX_SOLANA_HISTORY
import app.lumio.data.provider.SolanaAccountRead
import app.lumio.data.provider.SolanaAccountState
import app.lumio.data.provider.SolanaAddressHistory
import app.lumio.data.provider.SolanaSignatureStatus
import app.lumio.data.provider.SolanaTx
import app.lumio.data.provider.solana.SOLANA_DEVNET
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxStore
import app.lumio.network.NetworkMode
import app.lumio.pair.PairedWallets
import app.lumio.pair.ownAccountsOf
import app.lumio.noProviderKnows
import app.lumio.recipientOf
import app.lumio.rememberSendAgain
import app.lumio.sentAgainOnEach
import app.lumio.rememberDisplay
import app.lumio.send.Landing
import app.lumio.send.sendAccountNameOf
import app.lumio.send.solanaLanding
import app.lumio.transactions.EvmPendingSend
import app.lumio.transactions.PendingOutcome
import app.lumio.transactions.PendingSendView
import app.lumio.transactions.SolanaPendingSend
import app.lumio.ui.send.PendingNoLongerPage
import app.lumio.ui.send.PendingSendPage
import app.lumio.ui.send.SendReadingPage
import fr.acinq.bitcoin.Base58
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.web3j.utils.Numeric

/** What Pending Send of a Solana send reads: the screen, the page of a send whose nonce is used, or why it cannot be shown. */
private sealed interface SolanaPendingLoad {
    /**
     * The send's attempts as the page shows them, on [network]. [again] is the signed bytes Send Again sends, those of the send's newest attempt, while
     * no provider sees any attempt and the nonce account still holds their nonce (#3422); else null.
     */
    class Ready(val view: PendingSendView, val network: NetworkId, val again: ByteArray? = null) : SolanaPendingLoad

    /**
     * The nonce account no longer holds the send's nonce, and its history does not show an outcome a frame draws: a transaction used the nonce, one of
     * the send's or another (#3359), so no attempt can still land.
     */
    data object Used : SolanaPendingLoad

    class Failed(val notice: String) : SolanaPendingLoad
}

/**
 * Pending Send of the Solana send [sendId] from [account] of the wallet [walletId] (#2764 T5; frames pend-sol, cancelled-sol, late-sol): every attempt of
 * the send while the account's nonce account still holds the nonce value they name, with Cancel This Send, which opens the Solana cancel of the send,
 * until a cancel is out, and Replace Send. It reads again each time it comes back into view, and once the watch of one of its attempts sees that attempt
 * land or refused while it stays open.
 *
 * Lumio keeps no Solana history of its own, so the outcome comes from the chain: once the nonce account holds another value, a transaction used the
 * send's nonce, and the latest transactions of the nonce account show which one. When it is the send's cancel, or the send while a cancel was out, the
 * page shows that outcome ([SolanaPendingSend.outcomeOf]); in every other case (a replacement landed, the send landed with no cancel out, another
 * transaction took the nonce, or the history does not show it) the page says the send is no longer pending, with no claim about a fee, and shows no
 * attempt as pending. A read of the nonce account that fails shows the attempts as stored; a nonce account that is gone, or that the account cannot use,
 * shows why, with no attempt as pending, since none can land. The reads go through [readScheduler] when a test gives one,
 * else the app's scheduler of the open vault.
 */
@Composable
internal fun SolanaPendingSendRoute(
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
    val network = if (mode == NetworkMode.TESTNET) SOLANA_DEVNET else SOLANA_MAINNET
    val scheduler = readScheduler ?: app.nativeSchedulerFor(session)
    val vault = remember(session) { (gate.sessionAttachment() as? LumioVault)?.takeIf { it.session === session } }
    var reading by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { reading++ } }
    val hidden = !display.showAssets
    val load by produceState<SolanaPendingLoad?>(initialValue = null, session, walletId, account, mode, sendId, reading, hidden) {
        if (reading == 0) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val open = checkNotNull(vault) { "No vault is open." }
                val wallets = PairedWallets.list(session)
                val from = loadSolanaSend(wallets, walletId, account) ?: error("No such account.")
                val wallet = wallets.first { it.id == walletId }
                val attempts = open.attempts.attempts(sendId).filter { it.account == from.address && it.chain == TxStore.networkKey(network) }
                val own = sendAccountNameOf(wallet, wallet.solanaNames, from.index).label
                val notes = addressNotesOf(attempts.firstOrNull()?.recipient.orEmpty(), SOLANA_FAMILY, ownAccountsOf(wallets), wallet.addressBook)
                val (name, line) = recipientOf(notes)
                fun viewOf(gone: Boolean = false, sendAgain: Boolean = false) =
                    SolanaPendingSend.viewOf(attempts, own, name, line, System.currentTimeMillis(), hidden = hidden, gone = gone, sendAgain = sendAgain)
                val view = try {
                    viewOf()
                } catch (e: IllegalArgumentException) {
                    return@runCatching SolanaPendingLoad.Failed(PENDING_UNREADABLE)
                }
                val nonce = SolanaPendingSend.nonceOf(attempts)
                // A read that fails shows the attempts as stored. A nonce account that is gone, or that this account cannot use, lets no attempt land.
                val state = nonceAccountOrNull(scheduler, network, from).getOrElse { return@runCatching SolanaPendingLoad.Ready(view, network) }
                val held = heldNonceOrNull(state, from) ?: return@runCatching SolanaPendingLoad.Failed(NONCE_UNUSABLE)
                if (held == nonce) {
                    // The nonce is still unused, so the attempts can still land. When no provider sees any of them, Send Again sends the newest again
                    // (#3422); a send whose nonce has moved never reaches here.
                    val gone = noProviderKnows(scheduler, attempts.map { it.txid }, { SolanaSignatureStatus(network, it) }) { it.isSuccess && it.getOrNull() == null }
                    if (!gone) return@runCatching SolanaPendingLoad.Ready(view, network)
                    val again = attempts.last().raw?.let { raw -> runCatching { Numeric.hexStringToByteArray(raw) }.getOrNull() }
                    return@runCatching SolanaPendingLoad.Ready(viewOf(gone = true, sendAgain = again != null), network, again)
                }
                // The nonce has moved: a transaction used it. The nonce account's history shows which, when it is among the latest it holds.
                val used = usedOrNull(scheduler, network, from, nonce)
                val outcome = used?.let { tx ->
                    try {
                        SolanaPendingSend.outcomeOf(attempts, tx, own, name, line, hidden = hidden)
                    } catch (e: IllegalArgumentException) {
                        null
                    }
                }
                outcome?.let { SolanaPendingLoad.Ready(it.copy(usd = solanaUsdOrNull(app, network, attempts.first(), it)), network) } ?: SolanaPendingLoad.Used
            }.getOrElse { SolanaPendingLoad.Failed(PENDING_FAILED) }
        }
    }
    FollowSolanaAttempts(gate, vault, scheduler, (load as? SolanaPendingLoad.Ready)?.takeIf { it.view.outcome == null }) { reading++ }
    val sendAgain = rememberSendAgain { reading++ }
    fun openExplorer(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "No browser can open the explorer.", Toast.LENGTH_SHORT).show()
        }
    }
    when (val now = load) {
        null, is SolanaPendingLoad.Failed -> {
            BackHandler { navController.popBackStack() }
            SendReadingPage(
                title = EvmPendingSend.TITLE,
                notice = (now as? SolanaPendingLoad.Failed)?.notice,
                backLabel = backLabel,
                onBack = { navController.popBackStack() },
                onLock = onLock,
            )
        }
        SolanaPendingLoad.Used -> PendingNoLongerPage(
            whatHappened = SolanaPendingSend.NONCE_USED,
            onClose = { navController.popBackStack() },
            backLabel = backLabel,
            onLock = onLock,
        )
        is SolanaPendingLoad.Ready -> PendingSendPage(
            view = now.view,
            onCancel = { navController.navigate(LumioRoute.solanaCancel(walletId, account, sendId)) },
            onSendAgain = now.again?.let { raw ->
                { sendAgain { sentAgainOnEach(scheduler, now.network, raw) { Base58.encode(SolanaTransaction.firstSignature(it)) } } }
            },
            onReplace = { navController.navigate(LumioRoute.solanaReplace(walletId, account, sendId)) },
            onExplorer = { txid -> openExplorer(SolanaSend.explorerTxUrl(now.network, txid)) },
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
 * screen started for it, or a new one that reads the attempt's signature status, only while the vault that started it is still the open one. Once one of
 * them lands or is refused while the page is open, [onChange] has the page read the attempts again.
 */
@Composable
private fun FollowSolanaAttempts(gate: VaultGate, vault: LumioVault?, scheduler: Scheduler, ready: SolanaPendingLoad.Ready?, onChange: () -> Unit) {
    val txids = ready?.view?.attempts?.map { it.txid }
    LaunchedEffect(txids) {
        val now = ready ?: return@LaunchedEffect
        val open = vault ?: return@LaunchedEffect
        val watches = txids.orEmpty().map { txid ->
            open.arrivals.watch(now.network, txid, notify = false) {
                if (gate.sessionAttachment() !== open) {
                    Landing.PENDING
                } else {
                    solanaLanding(scheduler.run(SolanaSignatureStatus(now.network, txid), Priority.BACKGROUND), dropped = false)
                }
            }
        }
        if (watches.isEmpty()) return@LaunchedEffect
        val before = watches.map { it.value }
        combine(watches) { it.toList() }.first { it != before }
        onChange()
    }
}

/** The nonce account of [from] on [network] now, null when the network holds none; a failure when it cannot be read. */
private suspend fun nonceAccountOrNull(scheduler: Scheduler, network: NetworkId, from: SolanaSendAccount): Result<SolanaAccountState?> = try {
    Result.success(scheduler.run(SolanaAccountRead(network, Base58.encode(SolanaNonce.accountOf(from.key))), Priority.FOREGROUND))
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

/** The nonce value (hex) that the nonce account [state] of [from] holds, or null when there is none or [from] cannot use it. */
private fun heldNonceOrNull(state: SolanaAccountState?, from: SolanaSendAccount): String? = try {
    (SolanaSend.noncePath(state, from.key) as? SolanaNoncePath.Durable)?.nonceValue?.toHex()
} catch (e: IllegalArgumentException) {
    null
}

/**
 * The transaction that used the nonce value [nonce] (hex) of [from]'s nonce account, among the latest that touched it ([MAX_SOLANA_HISTORY]): the one
 * whose message names that value as its recent blockhash. Only one transaction can use a nonce value. Null when none of them names it, or the history
 * cannot be read.
 */
private suspend fun usedOrNull(scheduler: Scheduler, network: NetworkId, from: SolanaSendAccount, nonce: String): SolanaTx? = try {
    val value = Base58.encode(Numeric.hexStringToByteArray(nonce))
    val nonceAccount = Base58.encode(SolanaNonce.accountOf(from.key))
    scheduler.run(SolanaAddressHistory(network, nonceAccount, MAX_SOLANA_HISTORY), Priority.FOREGROUND).firstOrNull { it.recentBlockhash == value }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}

/**
 * The value in dollars of [send], the send of [view] that landed before its cancel (frame late-sol), at the price of its coin now, or null on a testnet,
 * for any other outcome, or with no price.
 */
private suspend fun solanaUsdOrNull(app: LumioApp, network: NetworkId, send: SendAttempt, view: PendingSendView): Double? {
    if (view.outcome != PendingOutcome.LATE || network.testnet) return null
    return try {
        val asset = send.asset ?: return null
        val amount = send.amount ?: return null
        val id = asset.contract?.let { AssetId.token(network, it) } ?: AssetId.Native(network)
        val price = app.prices.assetPrices(listOf(id))[id]?.usd ?: return null
        BigDecimal(amount).movePointLeft(asset.decimals).toDouble() * price
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
