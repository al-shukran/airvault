package app.lumio.market.sign.transaction

import app.lumio.evm.SendInput
import java.math.BigInteger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.web3j.crypto.Keys
import org.web3j.utils.Numeric

/** Why a site's transaction does not reach Lensly, in the words of its refusal sheet. Nothing is signed. */
sealed interface TransactionRefusal {
    /** The reason the sheet shows for the site at [host]. */
    fun reason(host: String): String

    /** The line under the reason, or null when the sheet has none. */
    val note: String? get() = "Nothing was signed."

    data object RawHash : TransactionRefusal {
        override fun reason(host: String) =
            "$host asked for a signature on a raw hash. Lumio cannot show what a hash stands for, so it did not pass it to Lensly."

        override val note: String? = null
    }

    data object NewContract : TransactionRefusal {
        override fun reason(host: String) =
            "$host asked to create a new contract. Lensly does not sign that, so Lumio did not pass it to Lensly."
    }

    data object Unreadable : TransactionRefusal {
        override fun reason(host: String) = "Lumio could not read what $host asked you to sign, so it did not pass it to Lensly."
    }

    /** A check that Lensly also runs refuses the transaction. [message] is that check's own reason. */
    data class Check(val message: String) : TransactionRefusal {
        override fun reason(host: String) = message
    }
}

/** What a site's transaction asks for: the target, the value and the data. The site's own nonce, gas and fees are not used. */
sealed interface SiteTransactionParams {
    /** [to] is the EIP-55 address, [value] is in wei. */
    class Call(val to: String, val value: BigInteger, val data: ByteArray) : SiteTransactionParams

    class Refused(val refusal: TransactionRefusal) : SiteTransactionParams

    companion object {
        private val METHODS = setOf("eth_signTransaction", "eth_sendTransaction")
        private val ADDRESS = Regex("0x[0-9a-fA-F]{40}")
        private val QUANTITY = Regex("0x[0-9a-fA-F]{1,64}")
        private val BYTES = Regex("0x(?:[0-9a-fA-F]{2})*")

        /** Fields of transaction types that Lumio does not build. A request that fills one is not read. */
        private val UNSUPPORTED = listOf("authorizationList", "blobVersionedHashes", "blobs", "maxFeePerBlobGas")
        private const val MAX_TYPE = 2L
        private const val OTHER_CHAIN = "The transaction and the request are for different chains."

        /** Reads the [params] of [method], as a page on [chainId] sent them for its connected [account]. */
        fun parse(method: String, params: JsonArray, account: String, chainId: Long): SiteTransactionParams {
            if (method == "eth_sign") return Refused(TransactionRefusal.RawHash)
            val tx = params.singleOrNull() as? JsonObject
            if (method !in METHODS || tx == null) return unreadable()
            if (UNSUPPORTED.any { tx[it].isFilled() }) return unreadable()
            val type = tx["type"].orNull()?.let { numberOf(it) ?: return unreadable() }
            if (type != null && type > BigInteger.valueOf(MAX_TYPE)) return unreadable()
            val from = tx["from"].orNull()
            if (from != null && !stringOf(from).equals(account, ignoreCase = true)) return unreadable()
            val value = tx["value"].orNull()?.let { quantityOf(it) ?: return unreadable() } ?: BigInteger.ZERO
            val data = tx["data"].orNull()?.let { bytesOf(it) ?: return unreadable() }
            val input = tx["input"].orNull()?.let { bytesOf(it) ?: return unreadable() }
            if (data != null && input != null && !data.contentEquals(input)) return unreadable()
            val to = tx["to"].orNull()?.let { addressOf(it) ?: return unreadable() }
            val chain = tx["chainId"].orNull()?.let { numberOf(it) ?: return unreadable() }
            if (chain != null && chain != BigInteger.valueOf(chainId)) return Refused(TransactionRefusal.Check(OTHER_CHAIN))
            if (to == null) return Refused(TransactionRefusal.NewContract)
            return Call(to, value, data ?: input ?: ByteArray(0))
        }

        private fun unreadable() = Refused(TransactionRefusal.Unreadable)

        private fun JsonElement?.orNull(): JsonElement? = takeUnless { it == JsonNull }

        private fun JsonElement?.isFilled(): Boolean = orNull() != null && (this as? JsonArray)?.isEmpty() != true

        private fun stringOf(element: JsonElement): String? = (element as? JsonPrimitive)?.takeIf { it.isString }?.content

        private fun quantityOf(element: JsonElement): BigInteger? =
            stringOf(element)?.takeIf(QUANTITY::matches)?.let { BigInteger(it.substring(2), 16) }

        /** A chain ID or a type: a hex quantity, or a whole JSON number. */
        private fun numberOf(element: JsonElement): BigInteger? {
            val primitive = element as? JsonPrimitive ?: return null
            return if (primitive.isString) quantityOf(primitive) else primitive.longOrNull?.takeIf { it >= 0 }?.let(BigInteger::valueOf)
        }

        private fun bytesOf(element: JsonElement): ByteArray? = stringOf(element)?.takeIf(BYTES::matches)?.let(Numeric::hexStringToByteArray)

        /** The EIP-55 form of an address. Mixed capitals that do not match the checksum are not read. */
        private fun addressOf(element: JsonElement): String? = stringOf(element)
            ?.takeIf { ADDRESS.matches(it) && !SendInput.checksumMismatch(it) }
            ?.let(Keys::toChecksumAddress)
    }
}
