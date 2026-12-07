package app.airvault.chains.solana.signer

import app.airvault.core.signer.UNKNOWN_REQUEST
import app.lensly.core.parse.CBOR_READER_TEXTS
import app.lensly.core.parse.DECODE_TIME_UP
import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.parse.shownRefusal

/**
 * The closed list of the reasons a Solana request is refused with (#2021): the fixed sentences of the sol-sign-request, message and off-chain
 * message readers, which are shown as they are, and the fixed sentences of the check's own rules. A reader text that is not on the list is
 * shown as the fallback sentence.
 */
object SolanaRefusals {
    private val DEFAULT_LIMITS = ParserLimits().lowerTo(SOLANA_LIMITS)

    val LIST: Set<String> = CBOR_READER_TEXTS + setOf(
        READER_FALLBACK,
        DECODE_TIME_UP,
        "malformed payload",
        "signData is missing",
        "signData is empty",
        "derivationPath is missing",
        "derivationPath must be hardened at every step",
        "derivationPath must start with 44'/501'",
        "address must be 32 bytes",
        "origin exceeds ${ParserLimits.MAX_ORIGIN_BYTES} bytes",
        "signType is missing",
        "unsupported cluster",
        "requestId must use tag 37",
        "requestId must be 16 bytes",
        "malformed message",
        "the header names more accounts than the message lists as static keys",
        "the fee payer must be a writable signer",
        // The sol-sign-request reader and the parser's limits.
        SolSignRequest.WRONG_UR_TYPE,
        UNKNOWN_REQUEST,
        "payload exceeds ${SolSignRequest.MAX_PAYLOAD_BYTES} bytes",
        "payload exceeds ${DEFAULT_LIMITS.maxPayloadBytes} bytes",
        "signData exceeds ${SolSignRequest.MAX_SIGN_DATA_BYTES} bytes",
        "signData exceeds ${DEFAULT_LIMITS.maxSignDataBytes} bytes",
        "This request names a signing type Lensly does not read.",
        // The message reader.
        SolanaMessage.TOO_LARGE,
        SolanaMessage.UNREAD_VERSION,
        // The off-chain message reader.
        SolanaOffchainMessage.NOT_OFF_CHAIN,
        SolanaOffchainMessage.TRUNCATED,
        SolanaOffchainMessage.UNSUPPORTED_VERSION,
        SolanaOffchainMessage.UNSUPPORTED_FORMAT,
        SolanaOffchainMessage.NO_SIGNER,
        SolanaOffchainMessage.EMPTY_MESSAGE,
        SolanaOffchainMessage.LENGTH_MISMATCH,
        SolanaOffchainMessage.TOO_LONG,
        SolanaOffchainMessage.NOT_ASCII,
        SolanaOffchainMessage.NOT_UTF8,
        SolanaOffchainMessage.UNSHOWABLE,
        // The check's own rules.
        SolanaRequestCheck.PATH_REFUSED,
        SolanaRequestCheck.UNKNOWN_ACCOUNT,
        SolanaRequestCheck.DIFFERENT_ADDRESS,
        SolanaRequestCheck.DUPLICATE_COMPUTE_BUDGET,
        SolanaRequestCheck.UNREAD_COMPUTE_BUDGET,
        SolanaRequestCheck.LOOKUP_RECIPIENT_REFUSAL,
        SolanaRequestCheck.DUPLICATE_ACCOUNT,
        SolanaRequestCheck.NOT_A_SIGNER,
        SolanaRequestCheck.UNKNOWN_PROGRAM_REFUSAL,
        SolanaRequestCheck.TRANSACTION_AS_MESSAGE,
        SolanaRequestCheck.SIGNER_NOT_NAMED,
        SolanaRequestCheck.SIGNER_NOT_FIRST,
        SolanaRequestCheck.UNREADABLE_ORIGIN,
    )

    /** The reason shown for the reader text [readerText]: the text when it is on [LIST], or else the fallback sentence. */
    fun shown(readerText: String?): String = shownRefusal(readerText, LIST)
}
