package app.lumio.approvals

import app.lensly.core.registry.Amounts
import app.lensly.app.withAddressLikeReason
import app.lensly.ui.components.groupAddress
import app.lumio.evm.EvmFormat
import app.lumio.evm.PreparedSend
import app.lumio.tokens.Permit2
import app.lumio.tokens.TokenCatalog
import app.lumio.ui.kit.addressLineText
import app.lumio.ui.send.namedWithAddress
import java.math.BigInteger

/** Where the name of a spender comes from, which the spender card says under it. */
enum class SpenderSource(val detail: String) {
    /** The bundled spender list (#2762 D3). */
    LIST("Named in Lumio's spender list"),

    /** The owner's address book. */
    BOOK("Named in your address book"),

    /** One of the owner's own accounts. */
    OWN("One of your own accounts"),

    /** Nothing Lumio holds names it: "Unknown Spender". */
    UNKNOWN("No list Lumio holds names this address"),
}

/**
 * The words of the revoke of one approval (#2762 T6; frames t-revoke and t-revoke-sent of the approved package, and the 14 states of the D4 round), word
 * for word. [symbol] and [tokenName] name the token, [network] and [chainId] its network, and [coin] the network's coin. [spender] is the spender's name,
 * "Unknown Spender" when nothing names it ([source]), and [spenderAddress] its address. [account], [index], [walletName] and [owner] are the account that
 * holds the approval. Every sentence that is not about an allowance read of 0 says the spender may still be able to move the token. A [permit2] revoke
 * is of an allowance held inside Permit2 (#3341). [accountAddressLike] and [spenderAddressLike]: the account's Display Name, or the name Lumio holds
 * for the spender, is not shown because it looks like part of an address, so the From row and the spender card say why (#3386). [customContract] is
 * the contract of a token only the owner added, which no list of Lumio's holds: the Token row marks it and a Contract row names it (#3724).
 */
class RevokeCopy(
    val symbol: String,
    val tokenName: String,
    val decimals: Int,
    val network: String,
    val chainId: Long,
    val coin: String,
    val coinDecimals: Int,
    val spender: String,
    val source: SpenderSource,
    val spenderAddress: String,
    val account: String,
    val index: Int?,
    val walletName: String,
    val owner: String,
    val permit2: Boolean = false,
    val accountAddressLike: Boolean = false,
    val spenderAddressLike: Boolean = false,
    val customContract: String? = null,
) {
    private val spenderWithAddress: String get() = "$spender ${groupAddress(spenderAddress)}"
    private val mayStillMove: String get() = "$spenderWithAddress may still be able to move your $symbol."

    // The review (t-revoke, rv-*).
    val heading: String get() = "Revoke This $symbol Approval?"
    val networkValue: String get() = "$network · ID $chainId"

    /** The Token row's value: the symbol, marked as a custom token that is not verified for a [customContract], as a send's review marks it (#1896). */
    val tokenValue: String get() = if (customContract != null) TokenCatalog.customTokenValue(symbol) else symbol

    /** The Contract row's value, the full [customContract] in groups, or null for a token Lumio lists, which has no Contract row. */
    val contractValue: String? get() = customContract?.let(::groupAddress)
    val fromTitle: String get() = index?.let { "$account #$it" } ?: account
    val fromDetail: String get() = withAddressLikeReason(listOf(walletName, addressLineText(owner)).filter { it.isNotEmpty() }.joinToString(" · "), accountAddressLike)

    /** The line under the spender's name on the spender card: where the name comes from ([source]). */
    val spenderDetail: String get() = withAddressLikeReason(source.detail, spenderAddressLike)

    /** The Allowance row's value before the arrow: "Unlimited" or the amount. */
    fun allowanceValue(allowance: BigInteger): String = allowanceText(allowance, symbol, decimals)
    val allowanceAfter: String get() = "0 $symbol"

    /** The label of the Allowance row, which names Permit2 for an allowance held inside it. */
    val allowanceLabel: String get() = if (permit2) PERMIT2_ALLOWANCE else ALLOWANCE

    /**
     * The line above Show to Lensly. Lensly reads a Permit2 revoke only from the version after 1.3.0 on (#3407), and Lumio pairs with 1.3.0, which
     * shows it as an unknown call, so a Permit2 revoke says what each does.
     */
    val next: String get() = if (permit2) PERMIT2_NEXT else NEXT
    fun maxFee(send: PreparedSend): String = EvmFormat.amount(send.maxFeeWei, coinDecimals, coin)

    val readFailedBody: String get() = "Lumio could not read what this revoke needs from $network, so it did not build it. Nothing was signed or sent."

    /** The body of a refused estimate: the reason when the endpoint estimated too much ([app.lumio.evm.EvmRevoke.ESTIMATE_TOO_HIGH]), else no estimate. */
    fun noEstimateBody(words: String?): String =
        words ?: "Lumio got no gas estimate for it from $network, so it could fail and still cost a fee. Nothing was signed or sent."
    val noFundsTitle: String get() = "Not Enough $coin for the Network Fee"
    fun noFundsBody(send: PreparedSend): String =
        "This account holds ${Amounts.format(send.balanceWei, coinDecimals)} $coin on $network, and the revoke can cost up to " +
            "${Amounts.format(send.maxFeeWei, coinDecimals)} $coin. Add $coin, then try again."
    /** Nothing to Revoke. A Permit2 allowance that expired reads 0 too, so a Permit2 revoke says what Permit2 lets the spender move, not what it holds. */
    val zeroBody: String get() = if (permit2) {
        "$spenderWithAddress can move none of your $symbol through Permit2 on $network now. There is no fee to pay."
    } else {
        "$spenderWithAddress has an allowance of 0 for your $symbol on $network now. There is no fee to pay."
    }

    // The sent page (t-revoke-sent, rs-done, rs-unread, rs-notzero).
    val summary: String get() = "$symbol on $network, for $spenderWithAddress"
    val revokedHeading: String get() = "Your $symbol Approval Is Revoked"
    val allowanceZero: String get() = "$spender's allowance for your $symbol is 0"
    fun stillOpenDetail(allowance: BigInteger): String = "It reads ${allowanceValue(allowance)}, so the spender can still move your $symbol."

    // The outcome pages (rs-reverted, rs-dropped, rs-nottaken, rs-unknown).
    val revertedBody: String get() = "The revoke did not run, so it changed nothing. $mayStillMove"
    val droppedBody: String get() = "Another transaction used its nonce, so this revoke can no longer confirm. $mayStillMove"
    fun droppedHappened(nonce: Long): String = "A confirmed transaction from ${namedWithAddress(account, owner)} used nonce $nonce. This revoke was dropped, and you paid no fee for it."
    val notTakenBody: String get() = "The network did not take this revoke, so it changed nothing. $mayStillMove"
    val unknownBody: String get() = "Your revoke may have reached the network. Until it confirms, $mayStillMove"

    // The pages a send shares, in a revoke's words (D4 section 5).
    /** A Permit2 revoke is checked by the contract Lensly shows it calls, Permit2, which every Lensly version shows for it. */
    val mismatchNext: String get() = if (permit2) {
        "On Lensly, check that it shows a call to Permit2 ${groupAddress(Permit2.ADDRESS)}, then scan its reply again."
    } else {
        "On Lensly, check that it shows $spenderWithAddress and an allowance of 0 for $symbol, then scan its reply again."
    }

    companion object {
        const val TITLE = "Revoke Approval"
        const val NOTE = "Revoking sets this approval to 0 once it confirms. It does not undo spends that already happened."
        const val NEXT = "Lensly shows this spender, token and new allowance of 0 next."
        const val SHOW = "Show to Lensly"
        const val CANCEL = "Cancel"
        const val TRY_AGAIN = "Try Again"
        const val SPENDER = "Spender"
        const val TOKEN = "Token"
        const val NETWORK = "Network"
        const val CONTRACT = "Contract"
        const val FROM = "From"
        const val ALLOWANCE = "Allowance"
        const val PERMIT2_ALLOWANCE = "Permit2 Allowance"
        const val PERMIT2_NEXT =
            "Lensly 1.3.0 cannot read this call to Permit2. It warns before it signs it, or refuses it when Unknown Contract Calls is set to Refuse. " +
                "Later versions show this spender, token and new allowance of 0 next."
        const val MAX_FEE = "Max Fee"
        const val READ_FAILED_TITLE = "Lumio Could Not Prepare This Revoke"
        const val NO_ESTIMATE_TITLE = "Lumio Did Not Build This Revoke"
        const val ZERO_TITLE = "Nothing to Revoke"
        const val BACK = "Back to Token Approvals"
        const val SENT_HEADING = "Your Revoke Is on Its Way"
        const val UNREAD_HEADING = "Your Allowance Is Not Checked Yet"
        const val STILL_OPEN_HEADING = "The Approval Is Still Open"
        const val BECOMES_ZERO = "Allowance Becomes 0"
        const val IS_ZERO = "Allowance Is 0"
        const val IS_NOT_ZERO = "Allowance Is Not 0"
        const val CHECKING = "Checking the Allowance"
        const val UNREAD_DETAIL = "Lumio could not read it yet. It may still be above 0."
        const val CLOSE_LINE = "You can close this screen. Lumio keeps watching and will tell you when it lands."
        const val UNREAD_LINE = "You can close this screen. Lumio keeps trying until it reads the allowance or you lock Lumio."
        const val NEW_REVOKE = "A new revoke shows every detail again before Lensly signs it."
        const val REVOKE_AGAIN = "Revoke Again"
        const val REVERTED_HEADING = "It Did Not Go Through"
        const val REVERTED_HAPPENED = "The network took the revoke, then did not complete it. You still paid the network fee."
        const val REVERTED_NEXT = "The explorer shows the reason. $NEW_REVOKE"
        const val DROPPED_HEADING = "Your Revoke Did Not Confirm"
        const val DROPPED_NEXT = "Check the account's activity to see what used the nonce. $NEW_REVOKE"
        const val NOT_TAKEN_HEADING = "Nothing Was Sent"
        const val NOT_TAKEN_NEXT = "Try Again sends the same signed transaction. Lensly does not need to sign it again."
        const val UNKNOWN_HEADING = "We Couldn't Confirm It Was Sent"
        const val UNKNOWN_NEXT =
            "Check the account's activity before you try again. Try Again sends the same signed transaction, and the network may answer that it already has it."
        const val SCAN_BODY = "Lumio sends the revoke the moment it reads the whole reply. There is nothing else to tap."
        const val MISMATCH_HEADING = "This Signature Is for a Different Revoke"
        const val MISMATCH_BODY = "Nothing was sent, and the approval is not changed by this try."
        const val CANCEL_REVOKE = "Cancel Revoke"
    }
}
