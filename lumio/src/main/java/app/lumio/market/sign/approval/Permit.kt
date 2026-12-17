package app.lumio.market.sign.approval

import app.airvault.chains.evm.signer.ContractCall
import app.airvault.chains.evm.signer.TypedData
import app.airvault.chains.evm.signer.TypedDataParser
import app.airvault.chains.evm.signer.TypedField
import app.airvault.chains.evm.signer.TypedValue
import app.lumio.tokens.Permit2
import java.math.BigInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A typed message that is a permit of a layout Lumio knows: EIP-2612, DAI-style, or Permit2's PermitSingle. A layout is recognised only when its
 * members are exactly the standard's, it names the account and the chain that are connected, and its domain names a contract. [amount] is null for
 * a DAI-style permit, which grants everything and has no amount to change.
 */
class Permit private constructor(
    val tokenContract: String,
    val spender: String,
    val amount: BigInteger?,
    val useBy: BigInteger?,
    private val chainId: Long,
    /** The path of the amount in the message, and the largest number it holds. */
    private val amountPath: List<String>,
    private val maxAmount: BigInteger?,
    private val document: ByteArray,
) {
    /** The approval this permit asks for, with the [token] read by [ApprovalToken.ofPermit]. */
    fun approval(token: ApprovalToken): Approval = Approval(
        chainId, token, tokenContract, spender, amount ?: ContractCall.MAX_UINT256, maxAmount, permit = true, useBy = useBy,
    )

    /**
     * The document to sign for [chosen]: the site's own when it is the site's number, otherwise the same JSON values with only the amount replaced.
     * Throws IllegalArgumentException for a number above zero that the field does not hold, and for any change of a permit with no amount.
     */
    fun documentFor(chosen: BigInteger): ByteArray {
        if (chosen == (amount ?: ContractCall.MAX_UINT256)) return document.copyOf()
        val max = requireNotNull(maxAmount) { "This permit has no amount." }
        require(chosen.signum() > 0 && chosen <= max) { "The amount is above zero and fits its field." }
        val root = Json.parseToJsonElement(document.decodeToString()).jsonObject
        // toString keeps every number's own text; an encoder would round a large one.
        return replaced(root, listOf("message") + amountPath, chosen).toString().encodeToByteArray()
    }

    /** [node] with the number at [path] set to [value], written as a JSON number or as text as the site wrote it. */
    private fun replaced(node: JsonObject, path: List<String>, value: BigInteger): JsonObject {
        val name = path.first()
        val old = node.getValue(name)
        val next = when {
            path.size > 1 -> replaced(old.jsonObject, path.drop(1), value)
            old.jsonPrimitive.isString -> JsonPrimitive(value.toString())
            else -> JsonPrimitive(value)
        }
        return JsonObject(node + (name to next))
    }

    /** What a typed data request is to the approval sheet. */
    sealed interface Read {
        class Known(val permit: Permit) : Read

        /** Readable, and not a permit Lumio recognises: it stays on the typed data sheet and is not edited. */
        data object NotRecognised : Read

        /** Lumio cannot read it, so it never reaches Lensly. [reason] is Lensly's refusal. */
        data class Refused(val reason: String) : Read
    }

    companion object {
        private val EIP2612 = layout("owner:address", "spender:address", "value:uint256", "nonce:uint256", "deadline:uint256")
        private val DAI = layout("holder:address", "spender:address", "nonce:uint256", "expiry:uint256", "allowed:bool")
        private val PERMIT_SINGLE = layout("details:PermitDetails", "spender:address", "sigDeadline:uint256")
        private val PERMIT_DETAILS = layout("token:address", "amount:uint160", "expiration:uint48", "nonce:uint48")
        private val MAX_UINT160: BigInteger = BigInteger.ONE.shiftLeft(160) - BigInteger.ONE

        private fun layout(vararg members: String): List<Pair<String, String>> = members.map { it.substringBefore(':') to it.substringAfter(':') }

        /** Reads [document], the typed data a site asks [account] on the chain [chainId] to sign. */
        fun read(document: ByteArray, account: String, chainId: Long): Read = when (val parsed = TypedDataParser.parse(document)) {
            is TypedDataParser.Result.Rejected -> Read.Refused(parsed.reason)
            is TypedDataParser.Result.Ok -> of(parsed.data, account, chainId, document)?.let { Read.Known(it) } ?: Read.NotRecognised
        }

        /** True when [document] is a DAI-style permit of [account] with "allowed" false: it takes a permission away and is no approval. */
        fun removesPermission(document: ByteArray, account: String, chainId: Long): Boolean {
            val typed = (TypedDataParser.parse(document) as? TypedDataParser.Result.Ok)?.data ?: return false
            return typed.domainChainId == BigInteger.valueOf(chainId) && addressOf(typed.domain, "verifyingContract") != null &&
                typed.primaryType == "Permit" && typed.types["Permit"]?.map(::member) == DAI &&
                addressOf(typed.message, "holder").equals(account, ignoreCase = true) && !flag(typed.message, "allowed")
        }

        private fun of(typed: TypedData, account: String, chainId: Long, document: ByteArray): Permit? {
            // A domain with no chain, or another one, is not the approval "on this network" that the sheet states.
            if (typed.domainChainId != BigInteger.valueOf(chainId)) return null
            val contract = addressOf(typed.domain, "verifyingContract") ?: return null
            val message = typed.message
            fun declares(name: String, layout: List<Pair<String, String>>) = typed.types[name]?.map(::member) == layout
            fun own(name: String) = addressOf(message, name).equals(account, ignoreCase = true)
            return when {
                typed.primaryType == "Permit" && declares("Permit", EIP2612) && own("owner") -> Permit(
                    contract, checkNotNull(addressOf(message, "spender")), number(message, "value"), number(message, "deadline"),
                    chainId, listOf("value"), ContractCall.MAX_UINT256, document.copyOf(),
                )
                // "allowed" false takes a permission away, so it is no approval.
                typed.primaryType == "Permit" && declares("Permit", DAI) && own("holder") && flag(message, "allowed") -> Permit(
                    contract, checkNotNull(addressOf(message, "spender")), amount = null,
                    useBy = number(message, "expiry").takeIf { it.signum() != 0 },
                    chainId, emptyList(), maxAmount = null, document.copyOf(),
                )
                typed.primaryType == "PermitSingle" && declares("PermitSingle", PERMIT_SINGLE) && declares("PermitDetails", PERMIT_DETAILS) &&
                    contract.equals(Permit2.ADDRESS, ignoreCase = true) -> {
                    val details = message.fields.getValue("details") as TypedValue.StructValue
                    Permit(
                        checkNotNull(addressOf(details, "token")), checkNotNull(addressOf(message, "spender")), number(details, "amount"),
                        number(message, "sigDeadline"), chainId, listOf("details", "amount"), MAX_UINT160, document.copyOf(),
                    )
                }
                else -> null
            }
        }

        private fun member(field: TypedField): Pair<String, String> = field.name to field.type

        private fun addressOf(struct: TypedValue.StructValue, name: String): String? =
            (struct.fields[name] as? TypedValue.BytesValue)?.bytes?.let { bytes -> "0x" + bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) } }

        private fun number(struct: TypedValue.StructValue, name: String): BigInteger = (struct.fields.getValue(name) as TypedValue.IntValue).value

        private fun flag(struct: TypedValue.StructValue, name: String): Boolean = (struct.fields.getValue(name) as TypedValue.FlagValue).value
    }
}
