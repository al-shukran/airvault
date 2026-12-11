package app.airvault.chains.evm.signer

import app.lensly.core.wallet.toHex
import java.math.BigInteger
import org.web3j.utils.Numeric

/**
 * Permit2's revoke (#3407): a call of Uniswap's Permit2 at [ADDRESS] to `approve(address token, address spender, uint160 amount, uint48 expiration)`
 * with amount 0 and expiration 0, which Lumio's Token Approvals builds (`Permit2.revoke`). Lensly reads this one call and no other Permit2 call.
 * [token] and [spender] are lowercase 0x addresses. That the call only removes the caller's allowance is an outside fact about the contract at
 * [ADDRESS] (FS-656 O6).
 */
class Permit2Revoke private constructor(val token: String, val spender: String) {

    /** The calldata of this revoke: the selector, the token and the spender as address words, then an amount word and an expiration word of 0. */
    val calldata: ByteArray
        get() = Numeric.hexStringToByteArray(SELECTOR + ADDRESS_PAD + token.removePrefix("0x") + ADDRESS_PAD + spender.removePrefix("0x") + ZERO_WORDS)

    companion object {
        /** Permit2's address, lowercase. It is the same on every chain it is deployed to. */
        const val ADDRESS = "0x000000000022d473030f116ddee9f6b43ac78ba3"

        /** The signature of the call, which the review's Function row shows. */
        const val SIGNATURE = "approve(address,address,uint160,uint48)"

        private const val SELECTOR = "87517c45"
        private const val ADDRESS_PAD = "000000000000000000000000"
        private val ZERO_WORDS = "0".repeat(128)

        /** Where the token's and the spender's 40 hex digits start in the calldata's hex, and its whole length in hex digits. */
        private const val TOKEN_AT = 8 + 24
        private const val SPENDER_AT = 8 + 64 + 24
        private const val HEX_LENGTH = 8 + 4 * 64

        /**
         * The revoke a transaction to [to] that sends [value] with [calldata] makes, or null for any other transaction. It is a revoke only when
         * [to] is [ADDRESS] in any letter case, [value] is 0, and [calldata] is exactly the [calldata] of its token and spender: the selector, two
         * address words whose top 12 bytes are 0, and two words of 0, with no byte more or less.
         */
        fun of(to: String, value: BigInteger, calldata: ByteArray): Permit2Revoke? {
            if (!to.equals(ADDRESS, ignoreCase = true) || value.signum() != 0) return null
            val hex = calldata.toHex()
            if (hex.length != HEX_LENGTH) return null
            val revoke = Permit2Revoke("0x" + hex.substring(TOKEN_AT, TOKEN_AT + 40), "0x" + hex.substring(SPENDER_AT, SPENDER_AT + 40))
            return revoke.takeIf { it.calldata.contentEquals(calldata) }
        }
    }
}
