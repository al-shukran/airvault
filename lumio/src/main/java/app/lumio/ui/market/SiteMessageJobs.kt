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
import app.lumio.market.sign.tradingkey.TradingKeyRefusal
import kotlinx.serialization.json.JsonElement

/**
 * The hand-off jobs of the message and typed data requests of a visit. [signer] reads what the connected account of a chain family signs with, and
 * [networkName] the name of an Ethereum chain. A request that is refused gets a job that shows why and has nothing for Lensly. A recorded
 * trading-key request gets the warning sheet or the refusal of [TradingKeyCheck], by the [apps] that are listed. A permit that grants gets no
 * job: the generic sheet does not say what it allows. A permit of 0 gets the generic sheet with its own warning, [PERMIT_ZERO_WARNING].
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
        else -> null
    }

    private fun personal(request: SiteRequest.PersonalSign, signer: SiteSigner): SiteSignJob? {
        val reading = readPersonalSign(request, signer.accountIndex, signer.fingerprint, signer.mayAddSignatureKeys)
        return tradingKey(request.origin, signer, request.account, reading, SignPayload::Message)
            ?: jobOf(request.origin, signer, request.account, MarketChainFamily.ETHEREUM, reading) { signature, bytesOf -> (bytesOf as EvmSignBytes).result(signature) }
    }

    private suspend fun typed(request: SiteRequest.TypedData, signer: SiteSigner): SiteSignJob? {
        val network = networkName(request.chainId) ?: "chain ${request.chainId}"
        val reading = readTypedData(request, network, signer.accountIndex, signer.fingerprint, signer.mayAddSignatureKeys)
        tradingKey(request.origin, signer, request.account, reading, SignPayload::Typed)?.let { return it }
        val document = ((reading as? SignReading.Ready)?.request as? EvmSignBytes)?.signData
        val permit = document?.let { Permit.read(it, request.account, request.chainId) as? Permit.Read.Known }?.permit
        // A permit of 0 removes an allowance and has no approval sheet. A DAI-style permit has no amount and grants everything.
        if (permit != null && permit.amount?.signum() != 0) return null
        return jobOf(request.origin, signer, request.account, MarketChainFamily.ETHEREUM, reading) { signature, bytesOf -> (bytesOf as EvmSignBytes).result(signature) }
    }

    private fun solana(request: SiteRequest.SolanaMessage, signer: SiteSigner): SiteSignJob {
        val reading = readSolanaMessage(request.origin.shown, request.message, signer.solanaKeys, signer.accountIndex, signer.fingerprint, signer.mayAddSignatureKeys)
        return jobOf(request.origin, signer, request.account, MarketChainFamily.SOLANA, reading) { signature, bytesOf -> (bytesOf as SolanaSignBytes).result(signature) }
    }

    /** The job of [reading] when the bytes it would hand to Lensly are a recorded trading-key request, and null otherwise. */
    private fun tradingKey(origin: SiteOrigin, signer: SiteSigner, address: String, reading: SignReading, payloadOf: (ByteArray) -> SignPayload): SiteSignJob? {
        val ready = reading as? SignReading.Ready ?: return null
        val request = ready.request as? EvmSignBytes ?: return null
        return when (val decision = TradingKeyCheck.decide(origin, signer.name, payloadOf(request.signData), apps)) {
            TradingKeyDecision.NotTradingKey -> null
            TradingKeyDecision.Unreadable -> refusedJob(origin) { back -> RefusedSheet(origin.shown, SignRefusal.unreadable(origin.shown), back) }
            is TradingKeyDecision.Refused -> refusedKeyJob(origin, decision.notice)
            is TradingKeyDecision.Warn -> {
                val mark = markOf(origin.shown)
                SiteSignJob(origin, LenslyRequest.Read(request), answer = { SiteAnswer.Signed(request.result(it)) }) { show, refuse ->
                    TradingKeySheet(decision.sheet, address, onShow = show, onRefuse = refuse, mark = mark, more = ready.sheet.warnings)
                }
            }
        }
    }

    private fun jobOf(
        origin: SiteOrigin,
        signer: SiteSigner,
        address: String,
        family: MarketChainFamily,
        reading: SignReading,
        result: (ByteArray, SignBytes) -> JsonElement,
    ): SiteSignJob = when (reading) {
        is SignReading.Refused -> refusedJob(origin) { back -> RefusedSheet(origin.shown, reading.refusal, back) }
        is SignReading.Ready -> {
            val mark = markOf(origin.shown, family)
            SiteSignJob(origin, LenslyRequest.Read(reading.request), answer = { SiteAnswer.Signed(result(it, reading.request)) }) { show, refuse ->
                SiteSignSheet(reading.sheet, signer.name, address, onShow = show, onRefuse = refuse, mark = mark)
            }
        }
    }
}

/** The job of a request that does not reach Lensly: [sheet] says why, and closing it rejects the request. */
private fun refusedJob(origin: SiteOrigin, sheet: @Composable (back: () -> Unit) -> Unit) =
    SiteSignJob(origin, request = null, answer = { SiteAnswer.Rejected }) { _, back -> sheet(back) }

/** The job of a trading-key request that is refused. */
internal fun refusedKeyJob(origin: SiteOrigin, notice: TradingKeyRefusal) =
    refusedJob(origin) { back -> TradingKeyRefusedSheet(notice, back) }
