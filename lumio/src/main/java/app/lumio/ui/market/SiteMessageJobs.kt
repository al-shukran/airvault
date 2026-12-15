package app.lumio.ui.market

import androidx.compose.runtime.Composable
import app.lumio.BuildConfig
import app.lumio.market.MarketApp
import app.lumio.market.MarketApps
import app.lumio.market.MarketChainFamily
import app.lumio.market.SiteSigner
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.LenslyRequest
import app.lumio.market.sign.SiteSignJob
import app.lumio.market.sign.approval.Permit
import app.lumio.market.sign.message.EvmSignBytes
import app.lumio.market.sign.message.SignBytes
import app.lumio.market.sign.message.SignReading
import app.lumio.market.sign.message.SignRefusal
import app.lumio.market.sign.message.SolanaSignBytes
import app.lumio.market.sign.message.readPersonalSign
import app.lumio.market.sign.message.readSolanaMessage
import app.lumio.market.sign.message.readTypedData
import app.lumio.market.sign.tradingkey.SignPayload
import app.lumio.market.sign.tradingkey.TradingKeyCheck
import app.lumio.market.sign.tradingkey.TradingKeyDecision
import app.lumio.market.sign.transaction.SiteTransactionParams
import kotlinx.serialization.json.JsonElement

/**
 * The hand-off jobs of the message and typed data requests of a visit. [signer] reads what the connected account of a chain family signs with, and
 * [networkName] the name of an Ethereum chain. A request that is refused gets a job that shows why and has nothing for Lensly. A recorded
 * trading-key request gets the warning sheet or the refusal of [TradingKeyCheck], by the [apps] that are listed. A permit gets no job: the generic
 * sheet does not say what it allows, so it stays unsupported. A transaction gets a job here only when it is refused for the key it grants.
 */
internal class MessageSignJobs(
    private val signer: suspend (MarketChainFamily, String) -> SiteSigner?,
    private val networkName: suspend (Long) -> String?,
    private val apps: List<MarketApp> = MarketApps.listed(BuildConfig.DEBUG),
) {
    suspend fun job(request: SiteRequest): SiteSignJob? = when (request) {
        is SiteRequest.PersonalSign -> signer(MarketChainFamily.ETHEREUM, request.account)?.let { personal(request, it) }
        is SiteRequest.TypedData -> signer(MarketChainFamily.ETHEREUM, request.account)?.let { typed(request, it) }
        is SiteRequest.SolanaMessage -> signer(MarketChainFamily.SOLANA, request.account)?.let { solana(request, it) }
        is SiteRequest.SignTransaction -> transaction(request, "eth_signTransaction")
        is SiteRequest.SendTransaction -> transaction(request, "eth_sendTransaction")
        else -> null
    }

    private fun personal(request: SiteRequest.PersonalSign, signer: SiteSigner): SiteSignJob? {
        val reading = readPersonalSign(request, signer.accountIndex, signer.fingerprint)
        return tradingKey(request.origin, signer, reading, SignPayload::Message)
            ?: jobOf(request.origin, signer, MarketChainFamily.ETHEREUM, reading) { signature, bytesOf -> (bytesOf as EvmSignBytes).result(signature) }
    }

    private suspend fun typed(request: SiteRequest.TypedData, signer: SiteSigner): SiteSignJob? {
        val network = networkName(request.chainId) ?: "chain ${request.chainId}"
        val reading = readTypedData(request, network, signer.accountIndex, signer.fingerprint)
        tradingKey(request.origin, signer, reading, SignPayload::Typed)?.let { return it }
        val document = ((reading as? SignReading.Ready)?.request as? EvmSignBytes)?.signData
        if (document != null && Permit.read(document, request.account, request.chainId) is Permit.Read.Known) return null
        return jobOf(request.origin, signer, MarketChainFamily.ETHEREUM, reading) { signature, bytesOf -> (bytesOf as EvmSignBytes).result(signature) }
    }

    private fun solana(request: SiteRequest.SolanaMessage, signer: SiteSigner): SiteSignJob {
        val reading = readSolanaMessage(request.origin.shown, request.message, signer.solanaKeys, signer.accountIndex, signer.fingerprint)
        return jobOf(request.origin, signer, MarketChainFamily.SOLANA, reading) { signature, bytesOf -> (bytesOf as SolanaSignBytes).result(signature) }
    }

    /** The job of [reading] when the bytes it would hand to Lensly are a recorded trading-key request, and null otherwise. */
    private fun tradingKey(origin: SiteOrigin, signer: SiteSigner, reading: SignReading, payloadOf: (ByteArray) -> SignPayload): SiteSignJob? {
        val request = (reading as? SignReading.Ready)?.request as? EvmSignBytes ?: return null
        return when (val decision = TradingKeyCheck.decide(origin, signer.name, payloadOf(request.signData), apps)) {
            TradingKeyDecision.NotTradingKey -> null
            TradingKeyDecision.Unreadable -> refused(origin) { back -> RefusedSheet(origin.shown, SignRefusal.unreadable(origin.shown), back) }
            is TradingKeyDecision.Refused -> refusedKey(origin, decision)
            is TradingKeyDecision.Warn -> {
                val mark = markOf(origin.shown)
                SiteSignJob(origin, LenslyRequest.Read(request), answer = { SiteAnswer.Signed(request.result(it)) }) { show, refuse ->
                    TradingKeySheet(decision.sheet, onShow = show, onRefuse = refuse, mark = mark)
                }
            }
        }
    }

    /**
     * The refusal of a transaction that grants a key which is not allowed. A transaction has no sheet of its own here, so one that grants nothing
     * or an allowed key gets no job.
     */
    private suspend fun transaction(request: SiteRequest.Signing, method: String): SiteSignJob? {
        val params = SiteTransactionParams.parse(method, request.params, request.account, request.chainId)
        val data = (params as? SiteTransactionParams.Call)?.data ?: return null
        val signer = signer(MarketChainFamily.ETHEREUM, request.account) ?: return null
        val decision = TradingKeyCheck.decide(request.origin, signer.name, SignPayload.Transaction(data), apps)
        return (decision as? TradingKeyDecision.Refused)?.let { refusedKey(request.origin, it) }
    }

    private fun refusedKey(origin: SiteOrigin, decision: TradingKeyDecision.Refused) =
        refused(origin) { back -> TradingKeyRefusedSheet(decision.notice, back) }

    /** The job of a request that does not reach Lensly: [sheet] says why, and closing it rejects the request. */
    private fun refused(origin: SiteOrigin, sheet: @Composable (back: () -> Unit) -> Unit) =
        SiteSignJob(origin, request = null, answer = { SiteAnswer.Rejected }) { _, back -> sheet(back) }

    private fun jobOf(
        origin: SiteOrigin,
        signer: SiteSigner,
        family: MarketChainFamily,
        reading: SignReading,
        result: (ByteArray, SignBytes) -> JsonElement,
    ): SiteSignJob = when (reading) {
        is SignReading.Refused -> refused(origin) { back -> RefusedSheet(origin.shown, reading.refusal, back) }
        is SignReading.Ready -> {
            val mark = markOf(origin.shown, family)
            SiteSignJob(origin, LenslyRequest.Read(reading.request), answer = { SiteAnswer.Signed(result(it, reading.request)) }) { show, refuse ->
                SiteSignSheet(reading.sheet, signer.name, onShow = show, onRefuse = refuse, mark = mark)
            }
        }
    }
}
