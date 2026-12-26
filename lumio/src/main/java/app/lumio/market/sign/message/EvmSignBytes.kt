package app.lumio.market.sign.message

import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmRequestBody
import app.airvault.chains.evm.signer.EvmRequestParser
import app.airvault.chains.evm.signer.ParsedRequest
import app.airvault.chains.evm.wallet.EvmWallet
import app.lensly.app.export.partsOf
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.WireException
import app.lensly.core.ur.EthSignRequestEncoder
import app.lensly.core.ur.EthSignature
import com.sparrowwallet.hummingbird.UR
import java.math.BigInteger
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.web3j.crypto.ECDSASignature
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric

/**
 * A personal message or typed data for the Ethereum account [from]: `signData` goes to Lensly, and the reply must be a signature by [from] over
 * [digest], which is computed from the same bytes.
 */
class EvmSignBytes internal constructor(
    private val from: String,
    private val accountIndex: Int,
    private val fingerprint: Long,
    private val chainId: Long?,
    private val dataType: DataType,
    internal val signData: ByteArray,
    private val digest: ByteArray,
    private val origin: String,
    private val mayAddSignatureKeys: Boolean = false,
) : SignBytes {
    override fun parts(requestId: ByteArray): List<String> =
        partsOf(EthSignRequestEncoder.encode(ethRequest(requestId, from, accountIndex, fingerprint, chainId, dataType, signData, origin)))

    override fun signature(requestId: ByteArray, reply: UR): ByteArray {
        val answer = (EthSignature.decode(reply, allowUnknownKeys = mayAddSignatureKeys) as? EthSignature.Result.Ok)?.signature ?: throw IllegalArgumentException(NOT_A_SIGNATURE)
        val signer = signerOf(digest, answer.signature)
        requireAccepted(answer.requestId.contentEquals(requestId), verifies = signer != null, paired = signer.equals(from, ignoreCase = true))
        return answer.signature
    }

    /** What the site gets for [signature]. */
    fun result(signature: ByteArray): JsonElement = JsonPrimitive(Numeric.toHexString(signature))
}

internal fun ethRequest(
    requestId: ByteArray,
    from: String,
    accountIndex: Int,
    fingerprint: Long,
    chainId: Long?,
    dataType: DataType,
    signData: ByteArray,
    origin: String,
) = EthSignRequest(
    requestId = requestId,
    signData = signData,
    dataType = dataType,
    chainId = chainId,
    derivationPath = EvmWallet.pathOf(accountIndex),
    sourceFingerprint = fingerprint.toInt(),
    address = Numeric.hexStringToByteArray(from),
    origin = origin,
)

/**
 * [request] as Lensly's parser reads it, or null when Lensly would refuse the request itself: no bytes, too many of them, or a parsed result that
 * does not fit the body Lensly's parser writes it to.
 */
internal fun readAsLensly(request: EthSignRequest): ParsedRequest? = try {
    EthSignRequestEncoder.encode(request)
    EvmRequestParser.parsedOf(request).takeIf { EvmRequestBody.encode(it).size <= ParserLimits.MAX_APP_BODY_BYTES }
} catch (e: IllegalArgumentException) {
    null
} catch (e: WireException) {
    null
}

/** The address whose key made [signature], r || s || v with v of 27 or 28, over [digest]. Null for anything else. */
internal fun signerOf(digest: ByteArray, signature: ByteArray): String? {
    if (signature.size != 65) return null
    val recovery = signature[64] - 27
    if (recovery !in 0..1) return null
    val parts = ECDSASignature(BigInteger(1, signature.copyOfRange(0, 32)), BigInteger(1, signature.copyOfRange(32, 64)))
    val key = try {
        Sign.recoverFromSignature(recovery, parts, digest)
    } catch (e: RuntimeException) {
        null
    } ?: return null
    return "0x" + Keys.getAddress(key)
}
