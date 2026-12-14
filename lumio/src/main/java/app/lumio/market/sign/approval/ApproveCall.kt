package app.lumio.market.sign.approval

import app.airvault.chains.evm.signer.ContractCall
import java.math.BigInteger

/**
 * A transaction that is a token approval: no coin, and data that is exactly approve(address,uint256), as Lensly's own reader takes it. Any other
 * transaction, including one with the same call and a coin or more bytes, is not one, and its sheet shows everything it does.
 */
class ApproveCall private constructor(val tokenContract: String, val spender: String, val amount: BigInteger, private val data: ByteArray) {
    /** The approval this call asks for, on the chain [chainId] with the [token] read by [ApprovalToken.ofApprove]. */
    fun approval(chainId: Long, token: ApprovalToken): Approval =
        Approval(chainId, token, tokenContract, spender, amount, maxAmount = ContractCall.MAX_UINT256)

    /**
     * The data to sign for [chosen]: the site's own, with only the 32-byte amount word replaced. Throws IllegalArgumentException unless [chosen]
     * is the site's number or one above zero that fits the word.
     */
    fun dataFor(chosen: BigInteger): ByteArray {
        if (chosen == amount) return data.copyOf()
        require(chosen.signum() > 0 && chosen <= ContractCall.MAX_UINT256) { "The amount is above zero and fits 256 bits." }
        return checkNotNull(ContractCall.Approve(spender, chosen).encode())
    }

    companion object {
        private val ADDRESS = Regex("0x[0-9a-fA-F]{40}")

        fun of(to: String?, value: BigInteger, data: ByteArray): ApproveCall? {
            if (to == null || !ADDRESS.matches(to) || value.signum() != 0) return null
            val call = ContractCall.decode(data) as? ContractCall.Approve ?: return null
            return ApproveCall(to.lowercase(), call.spender, call.value, data.copyOf())
        }
    }
}
