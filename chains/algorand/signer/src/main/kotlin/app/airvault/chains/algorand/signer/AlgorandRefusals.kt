package app.airvault.chains.algorand.signer

import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.core.signer.UNKNOWN_REQUEST
import app.lensly.core.parse.CBOR_READER_TEXTS
import app.lensly.core.parse.DECODE_TIME_UP
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.parse.shownRefusal

/**
 * The closed list of the reasons an Algorand request is refused with (#2021): the fixed sentences of the algo-sign-request and transaction
 * readers, which are shown as they are, and the fixed sentences of the check's own rules. A reader text that is not on the list is shown as
 * the fallback sentence.
 */
object AlgorandRefusals {
    private val DEFAULT_LIMITS = ParserLimits().lowerTo(ALGORAND_LIMITS)

    val LIST: Set<String> = CBOR_READER_TEXTS + setOf(
        READER_FALLBACK,
        DECODE_TIME_UP,
        "malformed payload",
        "requestId is missing",
        "signData is missing",
        "signData is empty",
        "derivationPath is missing",
        "address is missing",
        "origin is missing",
        "origin exceeds ${ParserLimits.MAX_ORIGIN_BYTES} bytes",
        "signType is missing",
        "derivationPath must be 44'/283'/N'/0/0",
        "derivationPath must start with 44'/283'",
        "the account step must be hardened",
        "derivationPath must end in 0/0",
        "requestId must use tag 37",
        "requestId must be 16 bytes",
        "map keys must be unique and in lexicographic order",
        "bytes follow the transaction map",
        // The algo-sign-request reader and the parser's limits.
        AlgoSignRequest.WRONG_UR_TYPE,
        AlgoSignRequest.UNREADABLE_ORIGIN,
        UNKNOWN_REQUEST,
        "payload exceeds ${AlgoSignRequest.MAX_PAYLOAD_BYTES} bytes",
        "payload exceeds ${DEFAULT_LIMITS.maxPayloadBytes} bytes",
        "signData exceeds ${AlgoSignRequest.MAX_SIGN_DATA_BYTES} bytes",
        "signData exceeds ${DEFAULT_LIMITS.maxSignDataBytes} bytes",
        "This request names a signing type Lensly does not read.",
        // The transaction reader.
        AlgoTxnDecoder.UNKNOWN_FIELD,
        AlgoTxnDecoder.UNSUPPORTED_TYPE,
        AlgoTxnDecoder.FIELD_NOT_USED,
        AlgoTxnDecoder.ZERO_OR_EMPTY,
        AlgoTxnDecoder.WRONG_LENGTH,
        AlgoTxnDecoder.NOT_UTF8,
        AlgoTxnDecoder.ROUND_ORDER,
        TOO_LONG,
        NOT_SHORTEST,
        WRONG_TYPE,
        // The check's own rules.
        AlgorandRequestCheck.PATH_REFUSED,
        AlgorandRequestCheck.UNKNOWN_ACCOUNT,
        AlgorandRequestCheck.NOT_THIS_SENDER,
        AlgorandRequestCheck.REKEY_REFUSED,
        AlgorandRequestCheck.CLAWBACK_REFUSED,
        AlgorandRequestCheck.UNKNOWN_NETWORK,
        AlgorandRequestCheck.GENESIS_HASH_MISMATCH,
        AlgorandRequestCheck.ZERO_ADDRESS_PAYMENT,
        AlgorandRequestCheck.ZERO_ADDRESS_TRANSFER,
        AlgorandRequestCheck.NOT_A_TRANSACTION,
        AlgorandRequestCheck.DIFFERENT_ADDRESS,
    )

    /** The reason shown for the reader text [readerText]: the text when it is on [LIST], or else the fallback sentence. */
    fun shown(readerText: String?): String = shownRefusal(readerText, LIST)
}
