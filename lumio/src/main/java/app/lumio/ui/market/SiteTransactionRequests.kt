package app.lumio.ui.market

import app.airvault.chains.evm.signer.MulticallShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lensly.core.registry.Registry
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.toHex
import app.lumio.BuildConfig
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmOwnPending
import app.lumio.evm.EvmReads
import app.lumio.evm.OwnPendingCheck
import app.lumio.evm.RpcFailure
import app.lumio.market.MarketApp
import app.lumio.market.MarketApps
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.ProviderFailure
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.LenslyRequest
import app.lumio.market.sign.SiteSignJob
import app.lumio.market.sign.tradingkey.SignPayload
import app.lumio.market.sign.tradingkey.TradingKeyCheck
import app.lumio.market.sign.tradingkey.TradingKeyDecision
import app.lumio.market.sign.tradingkey.TradingKeyRefusal
import app.lumio.market.sign.transaction.SiteTransaction
import app.lumio.market.sign.transaction.SiteTransactionParams
import app.lumio.market.sign.transaction.SiteTransactionResult
import app.lumio.market.sign.transaction.SiteTransactions
import app.lumio.market.sign.transaction.TransactionDetails
import app.lumio.ui.home.AssetIconSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive

/** The account that signs a site's request: its name, its account number, and the fingerprint of its wallet. */
internal class SiteSigner(val name: String, val index: Int, val fingerprint: Long)

/** A request that does not reach Lensly, in the words of the Request Refused sheet. */
internal class RefusedRequest(val host: String, val reason: String, val note: String?)

/**
 * Reads a site's Ethereum transaction requests (#3871): [job] gives the hand-off its sheet and Lensly's request, or shows why there is none
 * on [refused] and answers the site with an error. Call it on the main thread. Cancelling [job], as leaving the page does, closes the refusal.
 */
internal class SiteTransactionRequests(
    private val session: VaultSession,
    private val reads: EvmReads,
    /** The network with a chain ID that is switched on, or null. */
    private val chainOf: (Long) -> EvmChain?,
    /** The account of the current wallet with this address, or null. */
    private val signerOf: (String) -> SiteSigner?,
    /** Lensly's registry, as [app.lumio.market.sign.transaction.lenslyRegistry] reads it. */
    private val registry: () -> Registry,
    private val tokenIconOf: (EvmChain, String, String) -> AssetIconSpec,
    private val apps: List<MarketApp> = MarketApps.listed(BuildConfig.DEBUG),
) {
    /** The refusal on screen, or null. */
    var refused: RefusedRequest? by mutableStateOf(null)
        private set

    private var closed: CompletableDeferred<Unit>? = null

    /** "Back to {host}" on the refusal. */
    fun close() {
        closed?.complete(Unit)
    }

    /** The job of a transaction or raw hash request, or null for a request of another kind. */
    suspend fun job(request: SiteRequest.Signing): SiteSignJob? {
        val method = when (request) {
            is SiteRequest.SignTransaction -> "eth_signTransaction"
            is SiteRequest.SendTransaction -> "eth_sendTransaction"
            is SiteRequest.SignHash -> "eth_sign"
            else -> return null
        }
        val host = request.origin.shown
        val call = when (val params = SiteTransactionParams.parse(method, request.params, request.account, request.chainId)) {
            is SiteTransactionParams.Call -> params
            is SiteTransactionParams.Refused -> refuse(host, params.refusal.reason(host), params.refusal.note, PageProvider.UNSUPPORTED)
        }
        // A grant of a trading key is decided before anything is read from the network. The account's name is set once the signer is known.
        val key = TradingKeyCheck.decide(request.origin, "", SignPayload.Transaction(call.data), apps)
        // The trading-key warning says nothing of a payment or of another call, so only a single call that sends nothing gets it.
        val keyWarning = (key as? TradingKeyDecision.Warn)?.sheet?.takeIf { call.value.signum() == 0 && MulticallShape.of(call.data) == null }
        if (key != TradingKeyDecision.NotTradingKey && keyWarning == null) {
            return refusedKeyJob(request.origin, (key as? TradingKeyDecision.Refused)?.notice ?: TradingKeyRefusal(host, listed = true))
        }
        val prepared = try {
            withContext(Dispatchers.IO) { prepare(request, call) }
        } catch (e: IllegalArgumentException) {
            refuse(host, e.message.orEmpty(), NOTHING_SIGNED, PageProvider.INTERNAL)
        } catch (e: RpcFailure) {
            // The endpoint's words stay on the phone: the site is told only what Lumio did.
            refuse(host, "$NOT_BUILT ${e.message}", NOTHING_SIGNED, PageProvider.INTERNAL, siteMessage = NOT_BUILT)
        }
        val transaction = when (val result = prepared.result) {
            is SiteTransactionResult.Ready -> result.transaction
            is SiteTransactionResult.Refused -> refuse(host, result.refusal.reason(host), result.refusal.note, PageProvider.UNSUPPORTED)
        }
        val ownPending = withContext(Dispatchers.IO) { ownPendingOf(transaction) }
        val token = (transaction.details as? TransactionDetails.Call)?.let { details ->
            details.token?.let { tokenIconOf(transaction.chain, details.contract, it) }
        }
        val signer = prepared.signer
        return SiteSignJob(
            origin = request.origin,
            request = LenslyRequest.Ethereum(request.account, signer.index, signer.fingerprint, request.chainId, transaction.payload),
            answer = { signature ->
                val raw = transaction.signedTransaction(signature)
                // Sending to the network is #3872. Until then a send is not answered with a hash of a transaction that no network has.
                if (method == "eth_sendTransaction") throw ProviderFailure(PageProvider.INTERNAL, NOT_SENT)
                SiteAnswer.Signed(JsonPrimitive("0x" + raw.toHex()))
            },
            sheet = { show, refuse ->
                if (keyWarning == null) {
                    SiteTransactionSheet(host, signer.name, transaction, ownPending, token, onShow = show, onRefuse = refuse)
                } else {
                    val warnings = transactionWarnings(transaction, ownPending)
                    TradingKeySheet(keyWarning.copy(accountName = signer.name), show, refuse, markOf(host), warnings) {
                        TransactionRows(transaction, token)
                    }
                }
            },
        )
    }

    private class Prepared(val signer: SiteSigner, val result: SiteTransactionResult)

    private suspend fun prepare(request: SiteRequest.Signing, call: SiteTransactionParams.Call): Prepared {
        val chain = requireNotNull(chainOf(request.chainId)) { "Lumio does not have this network, or it is switched off." }
        val signer = signerOf(request.account) ?: throw ProviderFailure(PageProvider.UNAUTHORIZED, "Connect to Lumio first.")
        return Prepared(signer, SiteTransactions.prepare(reads, registry(), chain, request.account, signer.index, signer.fingerprint, call))
    }

    /** A record that cannot be read is not a clear nonce. */
    private fun ownPendingOf(transaction: SiteTransaction): String? = try {
        transaction.ownPendingWarning(session)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        EvmOwnPending.warningOf(OwnPendingCheck.UNREADABLE, transaction.tx.nonce.toLong())
    }

    /** Shows the refusal until it is closed, then answers the site with [code]. */
    private suspend fun refuse(host: String, reason: String, note: String?, code: Int, siteMessage: String = reason): Nothing {
        val waiting = CompletableDeferred<Unit>()
        closed = waiting
        refused = RefusedRequest(host, reason, note)
        try {
            waiting.await()
        } finally {
            closed = null
            refused = null
        }
        throw ProviderFailure(code, siteMessage)
    }

    private companion object {
        const val NOTHING_SIGNED = "Nothing was signed."
        const val NOT_BUILT = "Lumio did not build the transaction."
        const val NOT_SENT = "Lumio does not send a transaction to the network yet. Nothing was sent."
    }
}
