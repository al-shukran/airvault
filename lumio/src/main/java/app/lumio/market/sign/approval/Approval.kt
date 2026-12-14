package app.lumio.market.sign.approval

import app.airvault.chains.evm.signer.ContractCall
import app.lumio.evm.SendInput
import app.lumio.groupedAmount
import app.lumio.tokens.Token
import app.lumio.tokens.TokenCatalog
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.web3j.crypto.Keys

/**
 * One approval or permit read from the bytes a site sent: what its sheet shows, and the amounts it takes. [asked] is the number in those bytes.
 * [maxAmount] is the largest number their amount field holds, or null when the amount cannot be changed. [useBy] is the second until which a
 * permit's signature can be used, or null when the permit sets none.
 */
class Approval(
    val chainId: Long,
    val token: ApprovalToken,
    tokenContract: String,
    spender: String,
    val asked: BigInteger,
    private val maxAmount: BigInteger?,
    val permit: Boolean = false,
    val useBy: BigInteger? = null,
) {
    /** The token contract and the spender, as EIP-55 addresses. */
    val tokenContract: String = Keys.toChecksumAddress(tokenContract)
    val spender: String = Keys.toChecksumAddress(spender)

    val editable: Boolean get() = maxAmount != null

    /** The number that "Unlimited" stands for: the site's own when it is unlimited, so keeping it changes no byte. */
    val unlimitedAmount: BigInteger get() = if (ContractCall.isUnlimited(asked)) asked else maxAmount ?: asked

    /**
     * The amount that the text of the amount field stands for, in base units. Null, which keeps "Done" off, unless it is a number above zero with
     * no more decimals than the token has, that the amount field of the bytes holds.
     */
    fun amountOf(field: String): BigInteger? {
        val max = maxAmount ?: return null
        val amount = try {
            SendInput.amountWei(field, decimals, symbol.orEmpty())
        } catch (e: IllegalArgumentException) {
            return null
        }
        return amount.takeIf { it <= max }
    }

    private val symbol: String? get() = (token as? ApprovalToken.Named)?.symbol
    private val decimals: Int get() = (token as? ApprovalToken.Named)?.decimals ?: 0

    val title: String get() = "Let a Contract Spend Your ${symbol ?: "Token"}?"

    /** The Token row. A token that the bundled list [bundled] does not hold is marked, since any contract can give any symbol. */
    fun tokenValue(bundled: List<Token>): String {
        val name = symbol ?: return tokenContract
        val listed = TokenCatalog.isBundled(bundled, Token(chainId, tokenContract, name, name, decimals))
        return if (listed) name else TokenCatalog.customTokenValue(name)
    }

    /** Says that the amounts are base units, when they are. */
    val note: String? get() = if (token == ApprovalToken.BaseUnits) BASE_UNITS_NOTE else null

    /** The Amount row for [amount]. */
    fun amountText(amount: BigInteger): String = when {
        ContractCall.isUnlimited(amount) -> UNLIMITED
        else -> "${groupedAmount(amount, decimals)} ${symbol ?: "base units"}"
    }

    /** The warning for [amount]. */
    fun warning(amount: BigInteger): String {
        val name = symbol
        return when {
            ContractCall.isUnlimited(amount) ->
                "Unlimited. This spender can move all your ${name ?: "balance of this token"}, now and later."
            name == null -> "This spender can move up to ${amountText(amount)} of this token, now and later."
            else -> "This spender can move up to ${amountText(amount)}, now and later."
        }
    }

    /**
     * The second warning, when [amount] does not read as what [host] asked for: what was asked and, for a lower amount, what can then fail. Two
     * unlimited amounts both read "Unlimited".
     */
    fun askedWarning(host: String, amount: BigInteger): String? {
        if (amount == asked || (ContractCall.isUnlimited(amount) && ContractCall.isUnlimited(asked))) return null
        val request = "$host asked for ${amountText(asked)}."
        if (amount > asked) return request
        val risk = if (permit) "the site can refuse the signature, or the next step can fail." else "the next step on the site can fail."
        return "$request With a lower amount, $risk"
    }

    /** The Use By value of a permit, such as "14 Dec 2026, 15:02" in [zone]. A time past the year 9999 is no limit in practice. */
    fun useByText(zone: ZoneId): String {
        val second = useBy?.takeIf { it <= LAST_SECOND } ?: return NO_TIME_LIMIT
        return USE_BY.withZone(zone).format(Instant.ofEpochSecond(second.toLong()))
    }

    private companion object {
        const val UNLIMITED = "Unlimited"
        const val NO_TIME_LIMIT = "No time limit"
        const val BASE_UNITS_NOTE = "Lumio could not read this token, so amounts are in base units."
        val LAST_SECOND: BigInteger = BigInteger.valueOf(253_402_214_399L)
        val USE_BY: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH)
    }
}
