package app.lumio.market.sign

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lensly.core.vault.VaultSession
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.ProviderError
import app.lumio.data.rpc.JsonRpc
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxAttemptStore
import app.lumio.data.tx.afterBroadcast
import app.lumio.data.tx.recordBroadcast
import app.lumio.evm.EvmOwnPending
import app.lumio.evm.EvmReads
import app.lumio.evm.EvmSend
import app.lumio.evm.EvmSentNonces
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.ProviderFailure
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.sign.transaction.SiteTransaction
import app.lumio.send.SubmitFailure
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import app.lumio.send.causes
import app.lumio.transactions.evmNetwork
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import org.web3j.crypto.Keys

/**
 * The transaction a site asked Lumio to send, on [network] by name. [broadcast] sends the signed bytes and returns the hash the network reported; it
 * sends the same bytes on every call, so a retry never signs again.
 */
class SiteBroadcast(val network: String, val broadcast: suspend () -> String)

/**
 * The sends of the transactions a site asked Lumio to send (#3872). A send the network accepted is answered with its hash. A failed one is answered
 * with an error only once its signed bytes cannot be sent again (#3972): when the person leaves its page, or at once when no retry is offered.
 * The error of a send that may have left says so, and never that the network did not take it. Call everything on one thread; [scope] runs the sends.
 */
class SiteSend(private val scope: CoroutineScope) {
    /** A send while its page is open. */
    class Sending(val host: String, val network: String, val machine: SubmitMachine<SiteBroadcast, String>) {
        internal val answer = CompletableDeferred<SiteAnswer>()
    }

    /** The host and network of a send the network accepted. */
    class Sent(val host: String, val network: String)

    var sending: Sending? by mutableStateOf(null)
        private set

    /** True while the bytes of a send are on their way, also after its page was closed: no second send starts before that one ends. */
    private var inFlight = false

    /** True while a send has its page open or its bytes are on their way. */
    val busy: Boolean get() = sending != null || inFlight

    /** The last send the network accepted, until the person closes that line. */
    var sent: Sent? by mutableStateOf(null)
        private set

    /** Sends [transaction] for the site on [host] and returns the site's answer. @throws ProviderFailure when the site is told that it was not sent. */
    suspend fun send(host: String, transaction: SiteBroadcast): SiteAnswer {
        if (busy) throw PageProvider.alreadyOpen()
        sent = null
        val open = Sending(host, transaction.network, SubmitMachine(transaction, { it.broadcast() }, ::failure))
        sending = open
        attempt(open)
        return open.answer.await()
    }

    /** Sends the same signed bytes again. */
    fun tryAgain() {
        sending?.let(::attempt)
    }

    /**
     * Back to the site from the page of a failed send, which gives the send up. One the network did not take is answered as that, any other as not
     * confirmed. It does nothing while the bytes are on their way: a tap on that page can still arrive just after a retry started.
     */
    fun leave() {
        val open = sending ?: return
        val failed = open.machine.state.value as? SubmitState.Failed ?: return
        fail(open, if (failed.unknown) notConfirmed(open) else "${open.network} did not take the transaction.")
        sending = null
    }

    /**
     * Back to the site from the page of a send that is on its way. The bytes may still reach the network, so the site is told that the send is not
     * confirmed, never that it failed or succeeded. The send goes on. A send that already failed is left as [leave] does.
     */
    fun close() {
        val open = sending ?: return
        if (open.machine.state.value is SubmitState.Failed) return leave()
        fail(open, notConfirmed(open))
        sending = null
    }

    private fun notConfirmed(open: Sending) = "Lumio could not confirm that the transaction was sent. It may have reached ${open.network}."

    private fun fail(open: Sending, words: String) {
        open.answer.completeExceptionally(ProviderFailure(PageProvider.INTERNAL, words))
    }

    fun closeSent() {
        sent = null
    }

    private fun attempt(open: Sending) {
        scope.launch {
            // The page was left before this ran: the site has its answer, so nothing more is sent.
            if (sending !== open) return@launch
            inFlight = true
            try {
                open.machine.submit()
            } finally {
                inFlight = false
            }
            when (val state = open.machine.state.value) {
                is SubmitState.Sent -> {
                    sent = Sent(open.host, open.network)
                    if (sending === open) sending = null
                    open.answer.complete(SiteAnswer.Signed(JsonPrimitive(state.id)))
                }
                // While Try Again is offered the send can still happen, so the site waits. With none, its page says that the site was told.
                is SubmitState.Failed -> if (!state.retryable) fail(open, if (state.unknown) notConfirmed(open) else "${open.network} did not take the transaction.")
                else -> Unit
            }
        }
    }

    /**
     * The words under "What the network said". Lumio keeps none of an endpoint's own words, so only a refusal it can name has any: the balance.
     */
    private fun failure(error: Throwable, unknown: Boolean): SubmitFailure = SubmitFailure(
        JsonRpc.INSUFFICIENT_FUNDS_MESSAGE.takeIf { words -> causes(error).any { it is ProviderError.Fatal && it.message == words } }.orEmpty(),
    )
}

/**
 * Sends [raw], the signed bytes of [transaction], as Lumio's own send does, and returns its hash. Once the network accepted it, or may hold it, its
 * nonce is recorded for the wallet [walletId], so a later send with it warns, and it is stored as an attempt of the send [sendId], once. A plain send
 * of the network's coin is stored with what it moves; a contract call is stored without, so no page rebuilds it as a transfer.
 */
suspend fun broadcastSiteTransaction(
    session: VaultSession,
    walletId: String,
    reads: EvmReads,
    attempts: TxAttemptStore,
    transaction: SiteTransaction,
    raw: ByteArray,
    sendId: String = UUID.randomUUID().toString(),
): String = EvmOwnPending.recordingBroadcast(
    record = {
        val tx = transaction.tx
        val chain = transaction.chain
        val nonce = tx.nonce.toLong()
        // The attempt is history only: a failure to read or write it still records the nonce, so a later send with it warns.
        afterBroadcast {
            val txid = EvmSend.txidOf(raw)
            if (attempts.attempts(sendId).any { it.txid == txid }) return@afterBroadcast
            val plain = tx.data == "0x"
            val maxFeePerGas = checkNotNull(tx.maxFeePerGas)
            val network: NetworkId = evmNetwork(chain)
            attempts.recordBroadcast(
                sendId, transaction.from, network, txid, transaction.maxFeeWei, AttemptSlot.Evm(nonce),
                amount = tx.value.takeIf { plain },
                asset = TxAsset(contract = null, symbol = chain.symbol, name = chain.name, decimals = chain.decimals).takeIf { plain },
                recipient = tx.to?.takeIf { plain }?.let(Keys::toChecksumAddress),
                feeDetail = AttemptFeeDetail.Evm(checkNotNull(tx.maxPriorityFeePerGas), tx.gasLimit, legacy = false),
                maxFeePerGas = maxFeePerGas,
                raw = raw,
            )
        }
        EvmSentNonces.add(session, walletId, chain.chainId, transaction.from, nonce)
    },
    broadcast = { EvmSend.reportedHashOf(raw, reads.broadcast(transaction.chain, raw)) },
)
