package app.airvault.chains.evm.signer

import app.airvault.chains.evm.evmManifest
import app.airvault.core.model.ChainId
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.ParseOutcome
import app.airvault.core.signer.RequestHeader
import app.airvault.core.signer.RequestKind
import app.airvault.core.signer.RequestParser
import app.airvault.core.signer.SignerRef
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.WireException
import org.web3j.utils.Numeric

/** The limits EVM asks for: the codec's own. The parser lowers the core's limits to these, so it reads no more than either allows. */
internal val EVM_LIMITS = ParserLimits(
    maxSignDataBytes = EthSignRequest.MAX_SIGN_DATA_BYTES,
    maxPayloadBytes = EthSignRequest.MAX_PAYLOAD_BYTES,
)

/** The chain a request names none for: Ethereum mainnet. A personal message carries no chain id. */
internal const val DEFAULT_CHAIN_ID = 1L

/**
 * The chain a request is read on: the chain it names. A personal message names none and is read on [DEFAULT_CHAIN_ID]. Typed data that
 * names none is read on the chain its domain names, or on [DEFAULT_CHAIN_ID] when the domain names none. A transaction that names none is
 * read on the chain its own signed bytes name: the EIP-155 chain of a legacy transaction, the chain field of a typed one (#1950). A
 * transaction whose bytes name no chain, or none that fits a Long, has no chain, and the review refuses it.
 */
internal fun readChainId(parsed: ParsedRequest): Long? {
    val request = parsed.request
    request.chainId?.let { return it }
    return when (request.dataType) {
        DataType.PERSONAL_MESSAGE -> DEFAULT_CHAIN_ID
        DataType.TYPED_DATA -> (parsed.typed as? TypedDataParser.Result.Ok)?.data?.domainChainId?.longValueExact() ?: DEFAULT_CHAIN_ID
        DataType.TRANSACTION, DataType.TYPED_TRANSACTION -> txChainId(parsed)
    }
}

/** The chain the decoded transaction of [parsed] names, or null when it did not decode or its chain does not fit a Long. */
private fun txChainId(parsed: ParsedRequest): Long? =
    (parsed.tx as? UnsignedTx.Result.Ok)?.tx?.chainId?.takeIf { it.bitLength() < Long.SIZE_BITS }?.toLong()

/** The reason [UnsignedTx.decode] rejects a transaction whose chain is 0 with. */
private const val CHAIN_NOT_POSITIVE = "chainId must be positive"

/**
 * True when the transaction of [parsed] names a chain that is not a valid eip155 chain Lensly reads on: 0, which the transaction reader
 * rejects, or one that does not fit a Long or a CAIP-2 reference. False when it names a valid chain or none.
 */
private fun namesAnInvalidChain(parsed: ParsedRequest): Boolean = when (val tx = parsed.tx) {
    is UnsignedTx.Result.Ok -> txChainId(parsed)?.let { runCatching { ChainId("eip155:$it") }.isFailure } ?: true
    // The reader's text is read through the closed list, as every reader text in this file is (check-refusal-echo.sh).
    is UnsignedTx.Result.Rejected -> EvmRefusals.shown(tx.reason) == CHAIN_NOT_POSITIVE
    null -> false
}

/**
 * The chain a review of [parsed] is built on: the chain its typed-data domain names, when it names one, or else the chain it is read on
 * ([readChainId]). The review and the sign-time check of the approval both read it here, so they agree. Null when no chain is named.
 */
internal fun reviewChainId(parsed: ParsedRequest): Long? =
    (parsed.typed as? TypedDataParser.Result.Ok)?.data?.domainChainId?.longValueExact() ?: readChainId(parsed)

/**
 * The refusal of [parsed] when [reviewChainId] names no chain. A transaction that did not decode names none, and is refused with the
 * transaction reader's reason, as the same request with the chain field is; any other request is refused as naming no network (#2933).
 */
internal fun noChainRefusal(parsed: ParsedRequest): String =
    (parsed.tx as? UnsignedTx.Result.Rejected)?.let { EvmRefusals.shown(it.reason) } ?: NO_NETWORK

/**
 * The parser of eth-sign-request (spec 3.2). It reads the request and parses its data: a transaction as RLP, typed data as EIP-712 and a
 * call or multicall inside the transaction. The result is kept as the body, which the app reads back with [EvmRequestBody.decode]. A request
 * that a parse refuses still carries the refusal in its body, so the review shows it.
 */
object EvmRequestParser : RequestParser {
    /** The refusal of a chain ID that is not a valid CAIP-2 reference. It names the rule only, never the scanned value (#2021). */
    internal const val INVALID_CHAIN_ID = "This request names a chain ID that is not valid."

    /**
     * The refusal of a request that breaks a size or nesting limit of the body. The exception text is not used: it can hold a size read
     * from the request (#2021).
     */
    internal const val TOO_LARGE = "This request is larger or more deeply nested than Lensly reads."

    override val refusals: Set<String> get() = EvmRefusals.LIST

    override fun parse(urType: String, cbor: ByteArray, limits: ParserLimits): ParseOutcome {
        if (urType != EthSignRequest.UR_TYPE) return ParseOutcome.Refused(EthSignRequest.WRONG_UR_TYPE)
        val effective = limits.lowerTo(EVM_LIMITS)
        if (cbor.size > effective.maxPayloadBytes) return ParseOutcome.Refused("payload exceeds ${effective.maxPayloadBytes} bytes")
        val request = when (val decoded = EthSignRequest.decode(cbor)) {
            is EthSignRequest.Result.Ok -> decoded.request
            is EthSignRequest.Result.Rejected -> return ParseOutcome.Refused(EvmRefusals.shown(decoded.reason))
        }
        if (request.signData.size > effective.maxSignDataBytes) {
            return ParseOutcome.Refused("signData exceeds ${effective.maxSignDataBytes} bytes")
        }
        // No scanned request reaches this refusal: a CBOR unsigned integer is at most 2^63-1, which is always a valid CAIP-2
        // reference. It stays so a wider chain ID type fails closed; scripts/ci/check-refusal-echo.sh guards its text.
        request.chainId?.let { id ->
            runCatching { ChainId("eip155:$id") }.getOrNull() ?: return ParseOutcome.Refused(INVALID_CHAIN_ID)
        }
        val kind = when (request.dataType) {
            DataType.TRANSACTION, DataType.TYPED_TRANSACTION -> RequestKind.TRANSACTION
            DataType.TYPED_DATA -> RequestKind.TYPED_DATA
            DataType.PERSONAL_MESSAGE -> RequestKind.MESSAGE
        }
        val parsed = try {
            parsedOf(request)
        } catch (_: WireException) {
            return ParseOutcome.Refused(TOO_LARGE)
        }
        val chain = ChainId("eip155:${readChainId(parsed) ?: DEFAULT_CHAIN_ID}")
        val header = RequestHeader(
            app = evmManifest.id,
            chain = chain,
            kind = kind,
            signers = listOf(SignerRef(request.sourceFingerprint, request.derivationPath)),
            requestId = request.requestId,
        )
        val body = try {
            EvmRequestBody.encode(parsed)
        } catch (_: WireException) {
            return ParseOutcome.Refused(TOO_LARGE)
        }
        // A transaction that names no chain is read on the chain of its own bytes (readChainId), so that chain is checked as the header's is.
        // The refusal names the request it read, so the sign flow records it under the wallet, as it records a refusal of the review.
        if (request.chainId == null && kind == RequestKind.TRANSACTION && namesAnInvalidChain(parsed)) {
            return ParseOutcome.Refused(INVALID_CHAIN_ID, AppRequest(header, body))
        }
        return ParseOutcome.Parsed(AppRequest(header, body))
    }

    /**
     * The transaction [request]'s data decodes to, and the call its calldata is. Typed data is parsed as EIP-712. A personal
     * message has neither.
     */
    fun parsedOf(request: EthSignRequest): ParsedRequest {
        if (request.dataType == DataType.TYPED_DATA) {
            return ParsedRequest(request, tx = null, call = null, typed = TypedDataParser.parse(request.signData))
        }
        if (request.dataType != DataType.TRANSACTION && request.dataType != DataType.TYPED_TRANSACTION) {
            return ParsedRequest(request, tx = null, call = null)
        }
        val tx = UnsignedTx.decode(request.signData, request.dataType)
        val calldata = (tx as? UnsignedTx.Result.Ok)?.tx?.data?.let { Numeric.hexStringToByteArray(it) }
        val call = calldata?.takeIf { it.isNotEmpty() }?.let { ContractCall.decode(it) }
        val multicall = calldata?.let { multicallOf(it) }
        return ParsedRequest(request, tx, call, multicall)
    }
}
