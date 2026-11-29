package app.airvault.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApprovalTest {
    private val chain = ChainId("algorand:wGHE2Pwdvd7S12BL5FaOP20EGYesN73k")
    private val body = "the request bytes the review was built from".toByteArray()

    private fun review(vararg warnings: Warning) = Review(
        title = "Review",
        chain = chain,
        network = NetworkLabel("Algorand Testnet", testnet = true, detail = null),
        summary = listOf(SummaryPart.Text("Sends 1 ALGO.")),
        facts = emptyList(),
        sections = emptyList(),
        warnings = warnings.toList(),
        coverage = Coverage(decoded = emptySet(), excluded = emptyMap()),
    )

    private val unlimited = Warning(
        Danger.DANGER,
        "evm.unlimited",
        "This approves an unlimited amount.",
        acknowledge = UNLIMITED_CHECK,
    )
    private val unknown = Warning(Danger.CAUTION, "evm.unknown", "This call is unknown.", acknowledge = UNKNOWN_CHECK)

    @Test
    fun aReviewWithNoCheckIsApprovableAtOnce() {
        assertNotNull(Approval.of(review(), emptySet(), body))
    }

    @Test
    fun aDangerWithACheckCannotBeApprovedUntilItIsTicked() {
        val dangerous = review(unlimited)

        assertNull(Approval.of(dangerous, emptySet(), body))
        val approval = assertNotNull(Approval.of(dangerous, setOf(UNLIMITED_CHECK), body))
        assertEquals(listOf(UNLIMITED_CHECK), approval.acknowledged)
    }

    @Test
    fun aDangerWithNoCheckCannotBeApprovedEvenWhenEveryOtherCheckIsTicked() {
        val unnamed = Warning(Danger.DANGER, "evm.unnamed", "This cannot be acknowledged.")

        assertNull(Approval.of(review(unnamed), emptySet(), body))
        assertNull(Approval.of(review(unnamed, unlimited), setOf(UNLIMITED_CHECK), body))
    }

    @Test
    fun aCautionThatNamesACheckIsHeldToItTooAsTheReviewScreenHasAlwaysHeldIt() {
        assertNull(Approval.of(review(unknown), emptySet(), body))
    }

    @Test
    fun everyCheckTheReviewNamesMustBeTicked() {
        val both = review(unlimited, unknown)

        assertNull(Approval.of(both, setOf(UNLIMITED_CHECK), body))
        assertNotNull(Approval.of(both, setOf(UNLIMITED_CHECK, UNKNOWN_CHECK), body))
    }

    @Test
    fun twoWarningsSharingACheckAskForOneTick() {
        val twice = review(unlimited, unlimited.copy(message = "A second approval is unlimited."))

        assertEquals(listOf(UNLIMITED_CHECK), twice.checkLabels())
        assertNotNull(Approval.of(twice, setOf(UNLIMITED_CHECK), body))
    }

    @Test
    fun aBlockIsNeverApprovableEvenWhenEveryCheckIsTicked() {
        val block = Warning(Danger.BLOCK, "coverage", "This request has fields the app did not show.")

        assertNull(Approval.of(review(unlimited, block), setOf(UNLIMITED_CHECK), body))
    }

    @Test
    fun ticksForChecksTheReviewDoesNotNameDoNoHarm() {
        assertNotNull(Approval.of(review(), setOf("I understand something else."), body))
    }

    /** The approval signs the request bytes it was given for, and not a request that differs by one byte or by a suffix (#656). */
    @Test
    fun anApprovalSignsOnlyTheRequestBytesItWasGivenFor() {
        val approval = assertNotNull(Approval.of(review(), emptySet(), body))
        val oneByteChanged = body.copyOf().also { it[0] = (it[0] + 1).toByte() }

        assertTrue(approval.approves(body))
        assertTrue(approval.approves(body.copyOf()))
        assertFalse(approval.approves(oneByteChanged))
        assertFalse(approval.approves(body + byteArrayOf(0)))
        assertFalse(approval.approves(ByteArray(0)))
    }

    /** The digest is the SHA-256 of the request bytes, so the check is a fixed function of them and of nothing the approval holds. */
    @Test
    fun theRequestDigestIsTheSha256OfTheRequestBytes() {
        val approval = assertNotNull(Approval.of(review(), emptySet(), "abc".toByteArray()))

        assertEquals(SHA256_OF_ABC, approval.requestDigest.joinToString("") { "%02x".format(it.toInt() and 0xff) })
    }

    private companion object {
        const val UNLIMITED_CHECK = "I understand this approval is unlimited."
        const val UNKNOWN_CHECK = "I understand this call."
        const val SHA256_OF_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    }
}
