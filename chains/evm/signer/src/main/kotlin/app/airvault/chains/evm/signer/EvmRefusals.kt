package app.airvault.chains.evm.signer

import app.airvault.abi.AbiDecoder
import app.airvault.core.signer.UNKNOWN_REQUEST
import app.lensly.core.parse.CANNOT_BE_READ
import app.lensly.core.parse.CBOR_READER_TEXTS
import app.lensly.core.parse.DECODE_TIME_UP
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.parse.shownRefusal

/**
 * The closed list of the reasons an EVM request is refused with (#2021): the fixed sentences of the eth-sign-request, transaction, typed-data
 * and calldata readers, which are shown as they are, and the fixed sentences of the review's own rules. A reader text that is not on the list
 * is shown as the fallback sentence. A denylist BLOCK shows the reason of its registry entry, which is signed registry text and not on the list.
 */
object EvmRefusals {
    private val DEFAULT_LIMITS = ParserLimits().lowerTo(EVM_LIMITS)

    val LIST: Set<String> = CBOR_READER_TEXTS + setOf(
        READER_FALLBACK,
        DECODE_TIME_UP,
        "malformed payload",
        "signData is missing",
        "signData is empty",
        "dataType is missing",
        "derivationPath is missing",
        "address must be 20 bytes",
        "origin exceeds ${ParserLimits.MAX_ORIGIN_BYTES} bytes",
        "requestId must use tag 37",
        "requestId must be 16 bytes",
        "malformed transaction",
        "legacy payload is not an RLP list",
        "only EIP-2930 (type 0x01) and EIP-1559 (type 0x02) typed transactions are supported",
        "access list must be an RLP list",
        "access list entry must be an RLP list",
        "access list entry must hold an address and its storage keys",
        "storage keys must be an RLP list",
        "expected a string field",
        "integer field exceeds 32 bytes",
        "integer field has a leading zero",
        "chainId must be positive",
        "to must be 20 bytes, or empty for contract creation",
        "calldata is larger than ${ParserLimits.MAX_CALLDATA_BYTES} bytes",
        "trailing bytes after RLP item",
        "truncated RLP",
        "single byte below 0x80 must not be length-prefixed",
        "truncated RLP length",
        // The eth-sign-request reader and the parser's limits.
        EthSignRequest.WRONG_UR_TYPE,
        UNKNOWN_REQUEST,
        "payload exceeds ${EthSignRequest.MAX_PAYLOAD_BYTES} bytes",
        "payload exceeds ${DEFAULT_LIMITS.maxPayloadBytes} bytes",
        "signData exceeds ${EthSignRequest.MAX_SIGN_DATA_BYTES} bytes",
        "signData exceeds ${DEFAULT_LIMITS.maxSignDataBytes} bytes",
        "This request names a signing type Lensly does not read.",
        EvmRequestParser.INVALID_CHAIN_ID,
        EvmRequestParser.TOO_LARGE,
        // The transaction reader.
        "This request marks a transaction with a signing type that is not for transactions.",
        "EIP-155 r and s placeholders must be zero",
        "RLP is larger than ${ParserLimits.MAX_SIGN_DATA_BYTES} bytes",
        "RLP nested deeper than ${ParserLimits.MAX_RLP_DEPTH}",
        "RLP length has a leading zero",
        "RLP length should use the short form",
        // The typed-data reader: its fixed sentences only, since every other text it builds is answered with NOT_MATCHING_ITS_TYPES.
        TypedDataParser.NOT_MATCHING_ITS_TYPES,
        CANNOT_BE_READ,
        "The domain chain ID must be a uint256",
        "The domain chain ID is outside the range Lensly reads",
        // The calldata decoder of whitelisted calls.
        AbiDecoder.LENGTH_REFUSAL,
        AbiDecoder.SHORT_REFUSAL,
        AbiDecoder.OFFSET_REFUSAL,
        AbiDecoder.LENGTH_RUN_REFUSAL,
        AbiDecoder.RANGE_REFUSAL,
        AbiDecoder.BOOL_REFUSAL,
        AbiDecoder.PADDING_REFUSAL,
        AbiDecoder.TEXT_REFUSAL,
        AbiDecoder.CANONICAL_REFUSAL,
        // The review's own rules.
        SIGN_DATA_TOO_LARGE,
        UNREADABLE_ORIGIN,
        NO_NETWORK,
        CHAIN_MISMATCH,
        NONCE_TOO_LARGE,
        CONTRACT_CREATION,
        TOKEN_CALL_VALUE,
        TOO_DEEP_REFUSAL,
        TOO_MANY_CALLS_REFUSAL,
        VALUE_MISMATCH_REFUSAL,
        UNATTRIBUTED_VALUE_REFUSAL,
        UNKNOWN_CALL_REFUSAL,
        BOUND_PROXY_REFUSAL,
        ANY_PROXY_REFUSAL,
    )

    /** The reason shown for the reader text [readerText]: the text when it is on [LIST], or else the fallback sentence. */
    fun shown(readerText: String?): String = shownRefusal(readerText, LIST)
}
