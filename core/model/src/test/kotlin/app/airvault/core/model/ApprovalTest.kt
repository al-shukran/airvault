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
        assertNotNull(Approval.of(review(), emptySet(), WALLET, ACCOUNT, body))
    }

    @Test
    fun aDangerWithACheckCannotBeApprovedUntilItIsTicked() {
        val dangerous = review(unlimited)

        assertNull(Approval.of(dangerous, emptySet(), WALLET, ACCOUNT, body))
        val approval = assertNotNull(Approval.of(dangerous, setOf(UNLIMITED_CHECK), WALLET, ACCOUNT, body))
        assertEquals(listOf(UNLIMITED_CHECK), approval.acknowledged)
    }

    @Test
    fun aDangerWithNoCheckCannotBeApprovedEvenWhenEveryOtherCheckIsTicked() {
        val unnamed = Warning(Danger.DANGER, "evm.unnamed", "This cannot be acknowledged.")

        assertNull(Approval.of(review(unnamed), emptySet(), WALLET, ACCOUNT, body))
        assertNull(Approval.of(review(unnamed, unlimited), setOf(UNLIMITED_CHECK), WALLET, ACCOUNT, body))
    }

    @Test
    fun aCautionThatNamesACheckIsHeldToItTooAsTheReviewScreenHasAlwaysHeldIt() {
        assertNull(Approval.of(review(unknown), emptySet(), WALLET, ACCOUNT, body))
    }

    @Test
    fun everyCheckTheReviewNamesMustBeTicked() {
        val both = review(unlimited, unknown)

        assertNull(Approval.of(both, setOf(UNLIMITED_CHECK), WALLET, ACCOUNT, body))
        assertNotNull(Approval.of(both, setOf(UNLIMITED_CHECK, UNKNOWN_CHECK), WALLET, ACCOUNT, body))
    }

    @Test
    fun twoWarningsSharingACheckAskForOneTick() {
        val twice = review(unlimited, unlimited.copy(message = "A second approval is unlimited."))

        assertEquals(listOf(UNLIMITED_CHECK), twice.checkLabels())
        assertNotNull(Approval.of(twice, setOf(UNLIMITED_CHECK), WALLET, ACCOUNT, body))
    }

    @Test
    fun aBlockIsNeverApprovableEvenWhenEveryCheckIsTicked() {
        val block = Warning(Danger.BLOCK, "coverage", "This request has fields the app did not show.")

        assertNull(Approval.of(review(unlimited, block), setOf(UNLIMITED_CHECK), WALLET, ACCOUNT, body))
    }

    @Test
    fun ticksForChecksTheReviewDoesNotNameDoNoHarm() {
        assertNotNull(Approval.of(review(), setOf("I understand something else."), WALLET, ACCOUNT, body))
    }

    /** The approval signs the request bytes it was given for, and not a request that differs by one byte or by a suffix (#656). */
    @Test
    fun anApprovalSignsOnlyTheRequestBytesItWasGivenFor() {
        val approval = assertNotNull(Approval.of(review(), emptySet(), WALLET, ACCOUNT, body))
        val oneByteChanged = body.copyOf().also { it[0] = (it[0] + 1).toByte() }

        assertTrue(approval.approves(WALLET, ACCOUNT, body))
        assertTrue(approval.approves(WALLET, ACCOUNT, body.copyOf()))
        assertFalse(approval.approves(WALLET, ACCOUNT, oneByteChanged))
        assertFalse(approval.approves(WALLET, ACCOUNT, body + byteArrayOf(0)))
        assertFalse(approval.approves(WALLET, ACCOUNT, ByteArray(0)))
    }

    /** The approval is for one wallet: the same request of another wallet, with identical bytes, is not approved (#656). */
    @Test
    fun anApprovalForOneWalletRefusesTheSameRequestOfAnotherWallet() {
        val approval = assertNotNull(Approval.of(review(), emptySet(), WALLET, ACCOUNT, body))

        assertFalse(approval.approves("another wallet", ACCOUNT, body))
    }

    /**
     * The approval is for one account, or for no account when none signs. The same request of another account, or of no account, with identical
     * bytes, is not approved (#656).
     */
    @Test
    fun anApprovalForOneAccountRefusesTheSameRequestOfAnotherAccount() {
        val approval = assertNotNull(Approval.of(review(), emptySet(), WALLET, ACCOUNT, body))
        val forNoAccount = assertNotNull(Approval.of(review(), emptySet(), WALLET, null, body))

        assertFalse(approval.approves(WALLET, ACCOUNT + 1, body))
        assertFalse(approval.approves(WALLET, null, body))
        assertFalse(forNoAccount.approves(WALLET, ACCOUNT, body))
    }

    /**
     * The approved digest is the SHA-256 of the contract: the tag "airvault-approval-v1", the wallet as a length (00 00 00 06) and its UTF-8 bytes,
     * the account as a presence flag (01) and a number (00 00 00 07), then the request bytes "abc" (#656). The vector pins the layout.
     */
    @Test
    fun theApprovedDigestIsTheSha256OfTheDomainSeparatedContract() {
        val approval = assertNotNull(Approval.of(review(), emptySet(), "wallet", 7, "abc".toByteArray()))

        assertEquals(SHA256_OF_CONTRACT, approval.approvedDigest.joinToString("") { "%02x".format(it.toInt() and 0xff) })
    }

    private companion object {
        const val WALLET = "wallet"
        const val ACCOUNT = 0
        const val UNLIMITED_CHECK = "I understand this approval is unlimited."
        const val UNKNOWN_CHECK = "I understand this call."
        const val SHA256_OF_CONTRACT = "5322c44a249daf06dddd763afaa4334fd561b6c56e4daf3dd338f66cae33e052"
    }
}
