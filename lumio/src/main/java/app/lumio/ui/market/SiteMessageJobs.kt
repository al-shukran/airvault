package app.lumio.ui.market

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
import app.lumio.market.sign.message.SolanaSignBytes
import app.lumio.market.sign.message.readPersonalSign
import app.lumio.market.sign.message.readSolanaMessage
import app.lumio.market.sign.message.readTypedData
import app.lumio.market.sign.tradingkey.SignPayload
import app.lumio.market.sign.tradingkey.TradingKeyCheck
import app.lumio.market.sign.tradingkey.TradingKeyDecision
import kotlinx.serialization.json.JsonElement

/**
 * The hand-off jobs of the message and typed data requests of a visit. [signer] reads what the connected account of a chain family signs with, and
 * [networkName] the name of an Ethereum chain. A request that is refused gets a job that shows why and has nothing for Lensly. A request that is a
 * trading-key approval or a permit gets no job: the generic sheet does not say what those allow, so they stay unsupported.
 */
internal class MessageSignJobs(
    private val signer: suspend (MarketChainFamily, String) -> SiteSigner?,
    private val networkName: suspend (Long) -> String?,
) {
    suspend fun job(request: SiteRequest): SiteSignJob? = when (request) {
        is SiteRequest.PersonalSign -> signer(MarketChainFamily.ETHEREUM, request.account)?.let { personal(request, it) }
        is SiteRequest.TypedData -> signer(MarketChainFamily.ETHEREUM, request.account)?.let { typed(request, it) }
        is SiteRequest.SolanaMessage -> signer(MarketChainFamily.SOLANA, request.account)?.let { solana(request, it) }
        else -> null
    }

    private fun personal(request: SiteRequest.PersonalSign, signer: SiteSigner): SiteSignJob? {
        val reading = readPersonalSign(request, signer.accountIndex, signer.fingerprint)
        val bytes = ((reading as? SignReading.Ready)?.request as? EvmSignBytes)?.signData
        if (bytes != null && isTradingKey(request.origin, signer, SignPayload.Message(bytes))) return null
        return jobOf(request.origin, signer, MarketChainFamily.ETHEREUM, reading) { signature, bytesOf -> (bytesOf as EvmSignBytes).result(signature) }
    }

    private suspend fun typed(request: SiteRequest.TypedData, signer: SiteSigner): SiteSignJob? {
        val network = networkName(request.chainId) ?: "chain ${request.chainId}"
        val reading = readTypedData(request, network, signer.accountIndex, signer.fingerprint)
        val document = ((reading as? SignReading.Ready)?.request as? EvmSignBytes)?.signData
        if (document != null) {
            if (isTradingKey(request.origin, signer, SignPayload.Typed(document))) return null
            if (Permit.read(document, request.account, request.chainId) is Permit.Read.Known) return null
        }
        return jobOf(request.origin, signer, MarketChainFamily.ETHEREUM, reading) { signature, bytesOf -> (bytesOf as EvmSignBytes).result(signature) }
    }

    private fun solana(request: SiteRequest.SolanaMessage, signer: SiteSigner): SiteSignJob {
        val reading = readSolanaMessage(request.origin.shown, request.message, signer.solanaKeys, signer.accountIndex, signer.fingerprint)
        return jobOf(request.origin, signer, MarketChainFamily.SOLANA, reading) { signature, bytesOf -> (bytesOf as SolanaSignBytes).result(signature) }
    }

    private fun isTradingKey(origin: SiteOrigin, signer: SiteSigner, payload: SignPayload) =
        TradingKeyCheck.decide(origin, signer.name, payload) != TradingKeyDecision.NotTradingKey

    private fun jobOf(
        origin: SiteOrigin,
        signer: SiteSigner,
        family: MarketChainFamily,
        reading: SignReading,
        result: (ByteArray, SignBytes) -> JsonElement,
    ): SiteSignJob = when (reading) {
        is SignReading.Refused -> SiteSignJob(origin, request = null, answer = { SiteAnswer.Rejected }) { _, back ->
            RefusedSheet(origin.shown, reading.refusal, back)
        }
        is SignReading.Ready -> {
            val mark = markOf(origin.shown, family)
            SiteSignJob(origin, LenslyRequest.Read(reading.request), answer = { SiteAnswer.Signed(result(it, reading.request)) }) { show, refuse ->
                SiteSignSheet(reading.sheet, signer.name, onShow = show, onRefuse = refuse, mark = mark)
            }
        }
    }
}
