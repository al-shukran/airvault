package app.lensly.core.registry

import app.airvault.core.model.AddressGroups
import app.lensly.core.wallet.toHex
import java.math.BigInteger

/**
 * Steps for `setPreSignature(bytes,bool)` on the CoW Protocol settlement contract on Ethereum mainnet. A pre-signature lets the settlement
 * accept an order without a signature, so a solver may fill the order on its terms until it expires. The order UID is the order digest (32
 * bytes), then the owner (20 bytes), then the expiry (4 bytes), as cowprotocol/contracts has it at ea0c3659 (GPv2Order and GPv2Signing). The
 * settlement accepts a pre-signature only from the order's owner, so a UID owned by another account is shown as a warning, not as a step.
 */
internal object CowSteps {
    private const val SETTLEMENT = "0x9008d19f58aabd9ed0d60971565aa8510560ab41"
    private const val MAINNET = 1L
    private const val SELECTOR = "0xec6cb13f"
    private const val SIGNATURE = "setPreSignature(bytes,bool)"
    private const val DIGEST_BYTES = 32
    private const val OWNER_BYTES = 20
    private const val UID_BYTES = 56

    /** The steps of [call] when it is an approved CoW pre-signature on mainnet, and null for any other call. */
    fun describe(call: StepCall, selector: String, signature: String): CallSteps? {
        if (call.chainId != MAINNET || call.contract != SETTLEMENT || selector != SELECTOR || signature != SIGNATURE) return null
        val uid = call.arg(0)
        val bytes = uid.peekBytes()
        if (bytes.size != UID_BYTES) return CallSteps(Step.Unread(listOf(UNREADABLE_CALL)))
        val owner = ownerOf(bytes)
        // The settlement takes the pre-signature from its message sender, which inside a batch is the batch contract.
        if (owner != call.caller) {
            val warning = "This pre-signs an order owned by ${call.who(owner)}, not ${call.callerName}, so the call reverts"
            return CallSteps(Step.Unread(listOf(warning)))
        }
        // A revocation is not read: no revocation was in the transactions Lensly has vectors for.
        val signed = call.arg(1)
        if (!signed.peekBool()) return CallSteps(Step.Unread(listOf(UNREADABLE_CALL)))
        return CallSteps(
            line {
                shown(signed, PRE_SIGN)
                text(" CoW order ")
                shown(uid, Display.CowOrder(call))
                warning("Solvers may fill this order on its terms until it expires. Revoke it to cancel.")
            },
        )
    }

    /** The wording of the signed flag: 1 pre-signs the order. A revocation, 0, is not read, so it has no wording. */
    private val PRE_SIGN = Display.Choice(mapOf(BigInteger.ONE to "Pre-sign"))

    private fun ownerOf(uid: ByteArray): String = "0x" + uid.copyOfRange(DIGEST_BYTES, DIGEST_BYTES + OWNER_BYTES).toHex()

    /**
     * The order a UID of [UID_BYTES] bytes names, as the line shows it: its digest in full, 0x and its 64 hex digits in groups of 4, its
     * owner as [StepCall.who] names it, and its expiry, such as "0x1234 … abcd for you, valid until 2026-11-29 00:27:00 UTC" with all 16
     * groups of the digest. Each part is in full, so the text tells the UID apart from every other.
     */
    internal fun orderText(call: StepCall, uid: ByteArray): String {
        require(uid.size == UID_BYTES) { "not an order UID" }
        val digest = AddressGroups.group("0x" + uid.copyOfRange(0, DIGEST_BYTES).toHex())
        val validTo = BigInteger(1, uid.copyOfRange(DIGEST_BYTES + OWNER_BYTES, UID_BYTES))
        return "$digest for ${call.who(ownerOf(uid))}, valid until ${untilText(validTo)}"
    }
}
