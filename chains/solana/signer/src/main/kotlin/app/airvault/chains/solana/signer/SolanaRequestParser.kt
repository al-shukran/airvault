package app.airvault.chains.solana.signer

import app.airvault.chains.solana.SOLANA_DEVNET
import app.airvault.chains.solana.SOLANA_MAINNET
import app.airvault.chains.solana.SOLANA_TESTNET
import app.airvault.chains.solana.solanaManifest
import app.airvault.core.model.ChainId
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.ParseOutcome
import app.airvault.core.signer.RequestHeader
import app.airvault.core.signer.RequestKind
import app.airvault.core.signer.RequestParser
import app.airvault.core.signer.SignerRef
import app.lensly.core.parse.ParserLimits

/** The limits Solana asks for: the codec's own. The parser lowers the core's limits to these, so it reads no more than either allows. */
internal val SOLANA_LIMITS = ParserLimits(
    maxSignDataBytes = SolSignRequest.MAX_SIGN_DATA_BYTES,
    maxPayloadBytes = SolSignRequest.MAX_PAYLOAD_BYTES,
)

/**
 * The parser of sol-sign-request (spec 3.2). It reads the request, and then its sign data: a transaction must parse as a transaction,
 * and a message must parse as a Solana off-chain message. A request names its cluster, and one that names none is for mainnet-beta.
 * The sign data is kept as the body, which the Solana review reads again.
 */
object SolanaRequestParser : RequestParser {
    override val refusals: Set<String> get() = SolanaRefusals.LIST

    override fun parse(urType: String, cbor: ByteArray, limits: ParserLimits): ParseOutcome {
        if (urType != SolSignRequest.UR_TYPE) return ParseOutcome.Refused(SolSignRequest.WRONG_UR_TYPE)
        val effective = limits.lowerTo(SOLANA_LIMITS)
        if (cbor.size > effective.maxPayloadBytes) return ParseOutcome.Refused("payload exceeds ${effective.maxPayloadBytes} bytes")
        val request = when (val decoded = SolSignRequest.decode(cbor)) {
            is SolSignRequest.Result.Ok -> decoded.request
            is SolSignRequest.Result.Rejected -> return ParseOutcome.Refused(SolanaRefusals.shown(decoded.reason))
        }
        val kind = when (request.signType) {
            SolSignType.TRANSACTION -> RequestKind.TRANSACTION
            SolSignType.MESSAGE -> RequestKind.MESSAGE
        }
        val header = RequestHeader(
            app = solanaManifest.id,
            chain = clusterChain(request.cluster),
            kind = kind,
            signers = listOf(SignerRef(request.sourceFingerprint, request.derivationPath)),
            requestId = request.requestId,
        )
        // A refusal of the sign data names the request it read, so the sign flow records it under the wallet.
        if (request.signData.size > effective.maxSignDataBytes) {
            return ParseOutcome.Refused("signData exceeds ${effective.maxSignDataBytes} bytes", AppRequest(header, cbor))
        }
        val rejection = when (request.signType) {
            SolSignType.TRANSACTION -> (SolanaMessage.decode(request.signData) as? SolanaMessage.Result.Rejected)?.let { SolanaRefusals.shown(it.reason) }
            SolSignType.MESSAGE -> (SolanaOffchainMessage.parse(request.signData) as? SolanaOffchainMessage.Result.Rejected)?.let { SolanaRefusals.shown(it.reason) }
        }
        if (rejection != null) return ParseOutcome.Refused(rejection, AppRequest(header, cbor))
        return ParseOutcome.Parsed(AppRequest(header, cbor))
    }

    /** The chain of [cluster]. A request that names none is for mainnet-beta. */
    private fun clusterChain(cluster: SolCluster?): ChainId = when (cluster) {
        null, SolCluster.MAINNET_BETA -> SOLANA_MAINNET
        SolCluster.DEVNET -> SOLANA_DEVNET
        SolCluster.TESTNET -> SOLANA_TESTNET
    }
}
