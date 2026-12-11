package app.airvault.chains.evm.signer

import app.lensly.core.wallet.toHex
import java.math.BigInteger
import org.web3j.abi.FunctionEncoder
import org.web3j.abi.datatypes.Address
import org.web3j.abi.datatypes.Bool
import org.web3j.abi.datatypes.Type
import org.web3j.abi.datatypes.generated.Uint256
import org.web3j.utils.Numeric

/**
 * A contract call Lensly decodes for review before it signs. Calldata whose selector is not in [decode] is refused, and the
 * refusal shows its raw bytes. [name] and [signature] are the ABI names. Arguments keep calldata order, and an address is a
 * lowercase 0x string. A call says nothing about the registry: the caller decides what the contract is.
 */
sealed class ContractCall(val name: String, val signature: String) {

    /** `transfer(address to, uint256 value)`. */
    class Transfer(val to: String, val value: BigInteger) : ContractCall("transfer", "transfer(address,uint256)")

    /** `approve(address spender, uint256 value)`. */
    class Approve(val spender: String, val value: BigInteger) : ContractCall("approve", "approve(address,uint256)") {
        /** True when [value] is an unlimited allowance. */
        val unlimited: Boolean get() = isUnlimited(value)
    }

    /** `transferFrom(address from, address to, uint256 value)`. An ERC-20 transfer, or an ERC-721 token id. */
    class TransferFrom(val from: String, val to: String, val value: BigInteger) :
        ContractCall("transferFrom", "transferFrom(address,address,uint256)")

    /** `increaseAllowance(address spender, uint256 addedValue)`. */
    class IncreaseAllowance(val spender: String, val addedValue: BigInteger) :
        ContractCall("increaseAllowance", "increaseAllowance(address,uint256)") {
        /** True when [addedValue] makes the allowance unlimited. */
        val unlimited: Boolean get() = isUnlimited(addedValue)
    }

    /** `decreaseAllowance(address spender, uint256 subtractedValue)`. */
    class DecreaseAllowance(val spender: String, val subtractedValue: BigInteger) :
        ContractCall("decreaseAllowance", "decreaseAllowance(address,uint256)")

    /** `setApprovalForAll(address operator, bool approved)`, the ERC-721 and ERC-1155 operator grant. */
    class SetApprovalForAll(val operator: String, val approved: Boolean) :
        ContractCall("setApprovalForAll", "setApprovalForAll(address,bool)")

    /** `safeTransferFrom(address from, address to, uint256 tokenId)`, an ERC-721 transfer. */
    class SafeTransferFrom(val from: String, val to: String, val tokenId: BigInteger) :
        ContractCall("safeTransferFrom", "safeTransferFrom(address,address,uint256)")

    /**
     * The calldata of this call, rebuilt from its arguments the way [decode] reads them: the selector, then the arguments as web3j's
     * `FunctionEncoder` writes them, one 32-byte word each. Comparing it with the signed calldata shows that the labels are what is
     * signed. Null for an address that is not 20 bytes of hex, or for a value that does not fit in 256 bits.
     */
    fun encode(): ByteArray? {
        val (selector, arguments) = encoding()
        return Numeric.hexStringToByteArray(selector + FunctionEncoder.encodeConstructor(arguments.map { (_, value) -> value ?: return null }))
    }

    /** The name of each argument [encode] writes, in calldata order. The review's decoded set names each one (FS-656-P1). */
    internal val argumentNames: List<String> get() = encoding().second.map { (name, _) -> name }

    /** The selector, then each argument by name with its web3j value, which is null when the argument does not fit its type. */
    private fun encoding(): Pair<String, List<Pair<String, Type<*>?>>> = when (this) {
        is Transfer -> TRANSFER to listOf("to" to addressArg(to), "value" to uintArg(value))
        is Approve -> APPROVE to listOf("spender" to addressArg(spender), "value" to uintArg(value))
        is TransferFrom -> TRANSFER_FROM to listOf("from" to addressArg(from), "to" to addressArg(to), "value" to uintArg(value))
        is IncreaseAllowance -> INCREASE_ALLOWANCE to listOf("spender" to addressArg(spender), "addedValue" to uintArg(addedValue))
        is DecreaseAllowance -> DECREASE_ALLOWANCE to listOf("spender" to addressArg(spender), "subtractedValue" to uintArg(subtractedValue))
        is SetApprovalForAll -> SET_APPROVAL_FOR_ALL to listOf("operator" to addressArg(operator), "approved" to Bool(approved))
        is SafeTransferFrom -> SAFE_TRANSFER_FROM to listOf("from" to addressArg(from), "to" to addressArg(to), "tokenId" to uintArg(tokenId))
    }

    /** True when this call encodes to exactly [calldata]: the bytes it was decoded from, or the bytes a review checks it against. */
    fun encodesTo(calldata: ByteArray): Boolean = encode()?.contentEquals(calldata) == true

    companion object {
        /** 2^256 - 1, the "unlimited allowance" value most contracts use. */
        val MAX_UINT256: BigInteger = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)

        /**
         * The start of the warning on an unlimited approval, which names the spender and the token after it. The review and the
         * Permit2 steps build that warning from this start, so the review can recognise it.
         */
        const val UNLIMITED_APPROVAL_PREFIX = "Unlimited approval:"

        /** 2^160 - 1, the least allowance that counts as unlimited. No token supply comes near it, and it is the largest Permit2 amount. */
        private val UNLIMITED_FROM: BigInteger = BigInteger.ONE.shiftLeft(160).subtract(BigInteger.ONE)

        /** True when [amount] is an unlimited allowance: 2^160 - 1 or more. */
        fun isUnlimited(amount: BigInteger): Boolean = amount >= UNLIMITED_FROM

        private const val SELECTOR_BYTES = 4
        private const val WORD_BYTES = 32
        private const val TRANSFER = "a9059cbb"
        private const val APPROVE = "095ea7b3"
        private const val TRANSFER_FROM = "23b872dd"
        private const val INCREASE_ALLOWANCE = "39509351"
        private const val DECREASE_ALLOWANCE = "a457c2d7"
        private const val SET_APPROVAL_FOR_ALL = "a22cb465"
        private const val SAFE_TRANSFER_FROM = "42842e0e"

        /**
         * Decodes calldata with one of the selectors above. Returns null for any other selector, for an argument count other
         * than the signature's, for an address word whose top 12 bytes are not zero, for a bool word that is not 0 or 1, and for
         * calldata that the decoded call does not encode back to exactly ([encodesTo]).
         */
        fun decode(data: ByteArray): ContractCall? {
            if (data.size < SELECTOR_BYTES) return null
            val call = when (data.copyOfRange(0, SELECTOR_BYTES).toHex()) {
                TRANSFER -> argsOf(data, 2)?.let { (to, value) -> address(to)?.let { Transfer(it, uint(value)) } }
                APPROVE -> argsOf(data, 2)?.let { (spender, value) -> address(spender)?.let { Approve(it, uint(value)) } }
                TRANSFER_FROM -> argsOf(data, 3)?.let { (from, to, value) ->
                    address(from)?.let { f -> address(to)?.let { t -> TransferFrom(f, t, uint(value)) } }
                }
                INCREASE_ALLOWANCE -> argsOf(data, 2)?.let { (spender, value) ->
                    address(spender)?.let { IncreaseAllowance(it, uint(value)) }
                }
                DECREASE_ALLOWANCE -> argsOf(data, 2)?.let { (spender, value) ->
                    address(spender)?.let { DecreaseAllowance(it, uint(value)) }
                }
                SET_APPROVAL_FOR_ALL -> argsOf(data, 2)?.let { (operator, approved) ->
                    address(operator)?.let { op -> bool(approved)?.let { SetApprovalForAll(op, it) } }
                }
                SAFE_TRANSFER_FROM -> argsOf(data, 3)?.let { (from, to, tokenId) ->
                    address(from)?.let { f -> address(to)?.let { t -> SafeTransferFrom(f, t, uint(tokenId)) } }
                }
                else -> null
            }
            // A call is decoded only when its encoding is exactly the calldata, so the labels shown are the bytes that get signed.
            return call?.takeIf { it.encodesTo(data) }
        }

        /** The [count] 32-byte words after the selector, or null unless the calldata holds exactly that many. */
        private fun argsOf(data: ByteArray, count: Int): List<ByteArray>? {
            if (data.size != SELECTOR_BYTES + count * WORD_BYTES) return null
            return List(count) { index ->
                val start = SELECTOR_BYTES + index * WORD_BYTES
                data.copyOfRange(start, start + WORD_BYTES)
            }
        }

        /** The address in a word: its low 20 bytes as 0x hex, or null when the top 12 bytes are not zero. */
        private fun address(word: ByteArray): String? =
            if (word.copyOfRange(0, WORD_BYTES - 20).all { it == 0.toByte() }) {
                "0x" + word.copyOfRange(WORD_BYTES - 20, WORD_BYTES).toHex()
            } else {
                null
            }

        private val ADDRESS = Regex("0x[0-9a-fA-F]{40}")

        private fun addressArg(address: String): Type<*>? = if (ADDRESS.matches(address)) Address(address) else null

        private fun uintArg(value: BigInteger): Type<*>? = if (value.signum() < 0 || value.bitLength() > 256) null else Uint256(value)

        private fun uint(word: ByteArray): BigInteger = BigInteger(1, word)

        private fun bool(word: ByteArray): Boolean? = when (uint(word)) {
            BigInteger.ZERO -> false
            BigInteger.ONE -> true
            else -> null
        }
    }
}

/**
 * Whether Lumio's send review shows the Calldata Hash row for a transaction whose data is [calldata]: the data is not empty and
 * [ContractCall.decode] cannot read it. Lensly shows the row for such a call unless the signed whitelist approves it or, from the version after
 * 1.3.0 on, it is Permit2's revoke ([Permit2Revoke]). Lumio's send review builds only native and token sends, which Lensly reads, so a send it
 * builds shows no hash row on either app. This is not Lensly's condition for any other call, and it cannot be: Lensly 1.3.0 shows the row for
 * Permit2's revoke and later versions do not, so no review whose call Lensly may read outside [ContractCall.decode] uses it.
 */
fun showsCalldataHash(calldata: ByteArray): Boolean = calldata.isNotEmpty() && ContractCall.decode(calldata) == null
