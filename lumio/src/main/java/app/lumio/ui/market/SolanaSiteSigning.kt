package app.lumio.ui.market

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.airvault.chains.solana.signer.SolanaTokenList
import app.lensly.core.solana.SolanaTransaction
import app.lumio.BuildConfig
import app.lumio.data.provider.ProviderError
import app.lumio.data.rpc.JsonRpc
import app.lumio.market.MarketApp
import app.lumio.market.MarketChainFamily
import app.lumio.market.MarketApps
import app.lumio.market.provider.PageProvider
import app.lumio.market.provider.ProviderFailure
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.SiteSignFlow
import app.lumio.market.sign.SiteSignJob
import app.lumio.market.sign.SolanaReading
import app.lumio.market.provider.solanaMessageOf
import app.lumio.market.sign.message.SignRefusal
import app.lumio.market.sign.tradingkey.SignPayload
import app.lumio.market.sign.tradingkey.TradingKeyCheck
import app.lumio.market.sign.tradingkey.TradingKeyDecision
import app.lumio.market.sign.tradingkey.TradingKeyRefusal
import app.lumio.market.sign.tradingkey.TradingKeyWarning
import app.lumio.market.sign.tradingkey.solanaGrantAlone
import app.lumio.market.sign.readSolanaTransaction
import app.lumio.market.solanaSiteWallet
import app.lumio.pair.PairedWallet
import app.lumio.send.SubmitFailure
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import fr.acinq.bitcoin.Base58
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * A Solana transaction of a site: its refusal or its sheet, the hand-off to Lensly through [signing], and, when the site asked Lumio to send, the
 * send of the signed bytes by [broadcast]. [wallet] is the current wallet and [tokens] the bundled list the sheet names a mint from. A recorded
 * trading-key grant is decided by [TradingKeyCheck] on the [apps] that are listed, before Lensly's check. Call everything on one thread.
 */
internal class SolanaSiteSigning(
    private val signing: SiteSignFlow,
    private val scope: CoroutineScope,
    private val wallet: suspend () -> PairedWallet?,
    private val tokens: suspend () -> SolanaTokenList = { SolanaTokenList.EMPTY },
    private val apps: List<MarketApp> = MarketApps.listed(BuildConfig.DEBUG),
    private val broadcast: suspend (ByteArray) -> String,
) {
    /** A transaction that did not reach Lensly, while its sheet is open. [key] is set when it is a trading key that is refused, and its sheet is shown. */
    class Refusal(val origin: SiteOrigin, val refusal: SignRefusal, val key: TradingKeyRefusal? = null) {
        internal val closed = CompletableDeferred<Unit>()
    }

    /** The send of a signed transaction, while its page is open. A retry sends the same bytes. */
    class Sending(val host: String, val machine: SubmitMachine<ByteArray, String>) {
        internal val answer = CompletableDeferred<SiteAnswer>()
    }

    var refused: Refusal? by mutableStateOf(null)
        private set

    var sending: Sending? by mutableStateOf(null)
        private set

    /** The host whose transaction the network accepted, until the person closes that line. */
    var sentFor: String? by mutableStateOf(null)
        private set

    /** Whether a refusal or the page of a send is open. */
    val busy: Boolean get() = refused != null || sending != null || inFlight

    /** True while the bytes of a send are on their way, also after its page was closed: no second send starts before that one ends. */
    private var inFlight = false

    /** A transaction that is ready for Lensly, for the account named [account]. [keyWarning] is set when it grants a trading key, and its sheet is shown. */
    class Read(val reading: SolanaReading.Ready, val account: String, val keyWarning: TradingKeyWarning? = null)

    /**
     * Reads the transaction of [request]. One that does not reach Lensly shows its refusal until it is closed, then throws. Cancelling the call, as
     * leaving the page does, closes the refusal.
     */
    suspend fun read(request: SiteRequest.SignSolanaTransaction): Read {
        sentFor = null
        val open = wallet()
        val accounts = open?.solanaSiteWallet()?.accounts.orEmpty()
        val index = accounts.indexOfFirst { it.address == request.account }
        if (open == null || index < 0) throw ProviderFailure(PageProvider.UNAUTHORIZED, "The connected account is not in this wallet.")
        val host = request.origin.shown
        val message = solanaMessageOf(request.transaction)
        val decision = message?.let { TradingKeyCheck.decide(request.origin, accounts[index].name, SignPayload.SolanaTransaction(it), apps) }
        // The warning says nothing of a payment or of another call, so a grant that comes with one is refused like a site that is not allowed.
        val notice = when (decision) {
            is TradingKeyDecision.Refused -> decision.notice
            is TradingKeyDecision.Warn -> TradingKeyRefusal(host, listed = true).takeIf { !solanaGrantAlone(checkNotNull(message)) }
            else -> null
        }
        if (notice != null) refuse(Refusal(request.origin, SignRefusal(notice.body), notice))
        return when (val reading = readSolanaTransaction(host, request.transaction, open.solana, index, open.fingerprint, tokens(), open.mayAddSignatureKeys)) {
            is SolanaReading.Refused -> refuse(Refusal(request.origin, reading.refusal))
            is SolanaReading.Ready -> Read(reading, accounts[index].name, (decision as? TradingKeyDecision.Warn)?.sheet)
        }
    }

    /** Shows why, and answers the site with an error once the person closed the sheet. */
    private suspend fun refuse(refusal: Refusal): Nothing {
        refused = refusal
        try {
            refusal.closed.await()
        } finally {
            refused = null
        }
        throw ProviderFailure(PageProvider.INVALID_PARAMS, "Lumio did not pass this transaction to Lensly.")
    }

    fun closeRefusal() {
        refused?.closed?.complete(Unit)
    }

    /** Hands [read] to Lensly and, when the site asked Lumio to send, sends the signed bytes. It opens the sheet before it first waits. */
    suspend fun handOff(request: SiteRequest.SignSolanaTransaction, read: Read): SiteAnswer {
        val reading = read.reading
        val account = read.account
        val host = request.origin.shown
        var signed: ByteArray? = null
        val answer = signing.handOff(
            SiteSignJob(
                origin = request.origin,
                request = reading.request,
                answer = { signature ->
                    val transaction = reading.signed(signature)
                    signed = transaction
                    output("signedTransaction", transaction)
                },
                sheet = { show, refuse ->
                    val warning = read.keyWarning
                    if (warning == null) {
                        SolanaSignSheet(host, account, request.account, reading.sheet, show, refuse)
                    } else {
                        TradingKeySheet(warning, request.account, show, refuse, markOf(host, MarketChainFamily.SOLANA), reading.sheet.warnings) {
                            SolanaFeeRows(reading.sheet)
                        }
                    }
                },
            ),
        )
        val transaction = signed
        if (!request.send || transaction == null) return answer
        // The site asked Lumio to send, so the line says what became of the send and not that the site has a signature.
        signing.closeSigned()
        val open = Sending(host, SubmitMachine(transaction, ::send, ::failure))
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
    fun leaveSend() {
        val open = sending ?: return
        val failed = open.machine.state.value as? SubmitState.Failed ?: return
        fail(open, if (failed.unknown) NOT_CONFIRMED else NOT_TAKEN)
        sending = null
    }

    /**
     * Back to the site from the page of a send that is on its way. The bytes may still reach the network, so the site is told that the send is not
     * confirmed, never that it failed or succeeded. The send goes on. A send that already failed is left as [leaveSend] does.
     */
    fun closeSending() {
        val open = sending ?: return
        if (open.machine.state.value is SubmitState.Failed) return leaveSend()
        fail(open, NOT_CONFIRMED)
        sending = null
    }

    private fun fail(open: Sending, words: String) {
        open.answer.completeExceptionally(ProviderFailure(PageProvider.INTERNAL, words))
    }

    fun closeSent() {
        sentFor = null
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
                    sentFor = open.host
                    if (sending === open) sending = null
                    open.answer.complete(output("signature", SolanaTransaction.firstSignature(open.machine.signed)))
                }
                // While Try Again is offered the send can still happen, so the site waits. With none, its page says that the site was told.
                is SubmitState.Failed -> if (!state.retryable) fail(open, if (state.unknown) NOT_CONFIRMED else NOT_TAKEN)
                else -> Unit
            }
        }
    }

    private suspend fun send(transaction: ByteArray): String {
        val reported = broadcast(transaction)
        if (reported != Base58.encode(SolanaTransaction.firstSignature(transaction))) {
            // The server took the bytes, so they may be on the network.
            throw ProviderError.Unreadable("The server reported a different signature.")
        }
        return reported
    }

    /** The words of the node's answer, when it gave one. A blockhash it does not know will not be known later, so these bytes are not sent again. */
    private fun failure(error: Throwable, unknown: Boolean): SubmitFailure {
        val words = (error as? ProviderError.Fatal)?.message.orEmpty()
        return SubmitFailure(words, retryable = words != JsonRpc.BLOCKHASH_REFUSED_MESSAGE)
    }

    private fun output(name: String, bytes: ByteArray) = SiteAnswer.Signed(
        buildJsonObject {
            putJsonArray("outputs") { addJsonObject { put(name, Base64.getEncoder().encodeToString(bytes)) } }
        },
    )

    private companion object {
        const val NOT_TAKEN = "Solana did not take the transaction."
        const val NOT_CONFIRMED = "Lumio could not confirm that the transaction was sent. It may have reached Solana."
    }
}
