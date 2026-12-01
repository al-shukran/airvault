package app.airvault.chains.solana.signer

import app.lensly.core.ur.PathStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * An off-chain message is signed only when this account is its first signer and appears nowhere else in the list (FS-656, I15). The
 * review shows this account as "Signer" and the rest as "Other Signer" rows, so any other position would look the same on screen.
 */
class SolanaOffchainSignerTest {
    private val account = ByteArray(32) { 9 }
    private val other = ByteArray(32) { 2 }

    /** A version 0 off-chain envelope for the text "hello" in the restricted ASCII format, naming [signers] in that order. */
    private fun offchainEnvelope(signers: List<ByteArray>): ByteArray {
        val domain = byteArrayOf(0xff.toByte()) + "solana offchain".toByteArray()
        val text = "hello".toByteArray()
        return domain + byteArrayOf(0) + ByteArray(32) + byteArrayOf(0, signers.size.toByte()) +
            signers.fold(ByteArray(0), ByteArray::plus) + byteArrayOf(text.size.toByte(), 0) + text
    }

    /** The check of a sol-sign-request for account 0, whose key is [account], over an off-chain message naming [signers]. */
    private fun checked(vararg signers: ByteArray): SolanaRequestCheck.Result = SolanaRequestCheck.check(
        SolSignRequest(
            requestId = null,
            signData = offchainEnvelope(signers.toList()),
            derivationPath = listOf(PathStep(44, true), PathStep(501, true), PathStep(0, true)),
            sourceFingerprint = null,
            address = null,
            origin = null,
            signType = SolSignType.MESSAGE,
        ),
        accountKeys = listOf(account),
    )

    private fun refusal(vararg signers: ByteArray): String = assertIs<SolanaRequestCheck.Result.Refused>(checked(*signers)).reason

    @Test
    fun thisAccountFirstIsReviewed() {
        assertIs<SolanaRequestCheck.Result.Ok>(checked(account))
        assertIs<SolanaRequestCheck.Result.Ok>(checked(account, other))
    }

    @Test
    fun thisAccountAfterAnotherSignerIsRefused() {
        assertEquals(SolanaRequestCheck.SIGNER_NOT_FIRST, refusal(other, account))
    }

    @Test
    fun thisAccountNamedAgainLaterIsRefused() {
        assertEquals(SolanaRequestCheck.SIGNER_NOT_FIRST, refusal(account, other, account))
        assertEquals(SolanaRequestCheck.SIGNER_NOT_FIRST, refusal(account, account))
    }

    @Test
    fun aMessageThatNeverNamesThisAccountKeepsItsReason() {
        assertEquals(SolanaRequestCheck.SIGNER_NOT_NAMED, refusal(other))
    }
}
