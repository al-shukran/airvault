package app.airvault.core.model

import app.airvault.core.islands.Islands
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
 * The approval is also bound to the exact request its review was built from, by [requestDigest] (#656): the SHA-256 of that request's encoding,
 * its header and its body together. It signs that request and no other, see [approves].
 */
class Approval private constructor(val review: Review, val acknowledged: List<String>, val requestDigest: ByteArray) {
    companion object {
        /**
         * The approval of [review], which was built from the request whose encoding is [requestBytes], by an owner who ticked the checks [ticked], or
         * null while the review cannot be signed. The encoding covers the whole request, its header and its body.
         */
        fun of(review: Review, ticked: Set<String>, requestBytes: ByteArray): Approval? {
            if (review.warnings.any { it.stopsSigning }) return null
            val checks = review.checkLabels()
            if (!ticked.containsAll(checks)) return null
            return Approval(review, checks, digestOf(requestBytes))
        }

        private fun digestOf(requestBytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(requestBytes)
    }

    /**
     * True when [requestBytes] is the encoding of exactly the request this approval was given for (#656). A request that changed after its review,
     * in its header or its body, however small the change, is not approved, so nothing is signed for it. The island decides the comparison of the
     * two digests (islands/src/approval.rs, FS-656 P3); this class computes only the digest of the request.
     */
    fun approves(requestBytes: ByteArray): Boolean = Islands.approvalVerdict(requestDigest, digestOf(requestBytes)) == Islands.APPROVED
}
