package app.airvault.chains.bitcoin.signer

import app.lensly.core.parse.ParserLimits
import app.lensly.core.parse.READER_FALLBACK

/**
 * The closed list of the reasons a Bitcoin request is refused with when its PSBT cannot be read, or by a rule that names no input (#2021). The
 * PSBT reader's own texts are never shown: a PSBT it refuses is refused as [NOT_A_PSBT]. A rule that names the position of an input
 * ("Input {n} ...") is outside the list: the number is a position Lensly counts, the one its review shows, and not a value the request wrote.
 */
object BitcoinRefusals {
    private val DEFAULT_LIMITS = ParserLimits().lowerTo(BITCOIN_LIMITS)

    val LIST: Set<String> = setOf(
        READER_FALLBACK,
        BitcoinRequestParser.WRONG_UR_TYPE,
        "payload exceeds ${DEFAULT_LIMITS.maxPayloadBytes} bytes",
        NOT_A_PSBT,
        "The PSBT is larger than ${DEFAULT_LIMITS.maxSignDataBytes} bytes.",
        BitcoinRequestParser.TOO_MANY_ACCOUNTS,
        BtcRefusal.SourceExcluded.reason,
        BtcRefusal.ConfirmationRequired.reason,
        BtcRefusal.OutputsExceedInputs.reason,
        BtcRefusal.AmountOutOfRange.reason,
        BtcRefusal.NothingToSign.reason,
        BtcRefusal.NoStoredAccount.reason,
        BtcRefusal.NetworkMismatch.reason,
        BtcRefusal.SeveralAccounts.reason,
        BtcRefusal.NotAPsbt.reason,
    )
}
