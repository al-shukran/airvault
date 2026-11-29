package app.airvault.core.model

import app.airvault.core.islands.Islands
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/**
 * The checks a review asks the owner to tick: each warning's [Warning.acknowledge] label, once each, in the order the warnings name them
 * (spec 3.2). A warning with no label asks for no check.
 */
fun Review.checkLabels(): List<String> = warnings.mapNotNull { it.acknowledge }.distinct()

/**
 * The owner's approval of a [review] (spec 3.2, 8.3). It exists only when the review can be signed: no warning [stopsSigning], which is a BLOCK
 * or a DANGER with no check to tick, and every check the review names is ticked. A DANGER warning must be acknowledged by name, and a CAUTION
 * that names a check is held to the same rule, as the review screen has always held it. A sign call takes an approval, so nothing is signed
 * until this gate has passed.
 *
 * The approval is bound to the contract it was given for (#656): the wallet, the account and the exact request its review was built from. Its
 * [approvedDigest] is the SHA-256 of that contract (see [contractOf]). It signs that contract and no other, see [approves].
 */
class Approval private constructor(val review: Review, val acknowledged: List<String>, val approvedDigest: ByteArray) {
    companion object {
        /**
         * The approval of [review], which was built from the request whose encoding is [requestBytes], for the account [accountIndex] (null for a
         * key that is no account's) of the wallet [walletId], by an owner who ticked the checks [ticked]. Null while the review cannot be signed.
         */
        fun of(review: Review, ticked: Set<String>, walletId: String, accountIndex: Int?, requestBytes: ByteArray): Approval? {
            if (review.warnings.any { it.stopsSigning }) return null
            val checks = review.checkLabels()
            if (!ticked.containsAll(checks)) return null
            return Approval(review, checks, approvedDigestOf(walletId, accountIndex, requestBytes))
        }

        /** Opens every contract, so that its digest names this use and no other SHA-256 of the same bytes. */
        private val CONTRACT_TAG = "airvault-approval-v1".toByteArray(Charsets.US_ASCII)

        /**
         * The contract an approval signs, the one encoding of it: the fixed tag, then the wallet ID as a length-prefixed UTF-8 string, then the
         * account index as a presence flag (0 for none, 1 when a number follows) and, when present, four big-endian bytes. The request's encoding
         * comes last, so it needs no length.
         */
        private fun contractOf(walletId: String, accountIndex: Int?, requestBytes: ByteArray): ByteArray {
            val wallet = walletId.toByteArray(Charsets.UTF_8)
            val out = ByteArrayOutputStream()
            out.write(CONTRACT_TAG)
            out.write(fourBytes(wallet.size))
            out.write(wallet)
            if (accountIndex == null) {
                out.write(0)
            } else {
                out.write(1)
                out.write(fourBytes(accountIndex))
            }
            out.write(requestBytes)
            return out.toByteArray()
        }

        private fun approvedDigestOf(walletId: String, accountIndex: Int?, requestBytes: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(contractOf(walletId, accountIndex, requestBytes))

        private fun fourBytes(number: Int): ByteArray =
            byteArrayOf((number ushr 24).toByte(), (number ushr 16).toByte(), (number ushr 8).toByte(), number.toByte())
    }

    /**
     * True when [requestBytes] is the encoding of exactly the request this approval was given for, signed for the same wallet [walletId] and the
     * same account [accountIndex] (#656). A request that changed after its review, in its header or its body, however small the change, and a
     * request for another wallet or account, are not approved, so nothing is signed for them. The island decides the comparison of the two digests
     * (islands/src/approval.rs, FS-656 P3); this class computes only the digest of the contract.
     */
    fun approves(walletId: String, accountIndex: Int?, requestBytes: ByteArray): Boolean =
        Islands.approvalVerdict(approvedDigest, approvedDigestOf(walletId, accountIndex, requestBytes)) == Islands.APPROVED
}
