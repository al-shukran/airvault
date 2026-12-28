package app.lumio.send.solana

import app.airvault.chains.solana.signer.SolanaCancelShape
import app.airvault.chains.solana.signer.SolanaInstruction
import app.airvault.chains.solana.signer.SolanaMessageAccount
import app.airvault.core.model.AddressGroups
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.isolated
import app.lensly.core.solana.SolanaNonce
import app.lensly.core.wallet.toHex
import app.lensly.ui.components.groupAddress
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.solana.SOLANA_DEVNET
import app.lumio.data.rpc.JsonRpc
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.send.FAILED_AFTER_UNKNOWN
import app.lumio.send.NO_LONGER_SENDABLE
import app.lumio.send.SendAccountName
import app.lumio.ui.kit.addressLineText
import app.lumio.ui.send.namedWithAddress
import fr.acinq.bitcoin.Base58
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.junit.Test

/**
 * The cancel of a pending Solana send (#2805 T3), with no network: Lensly's own check of a cancel signed with a send ([SolanaCancelShape.of], #3262)
 * accepts it, it names the send's nonce value, it is refused once that nonce has moved (the send, or another transaction with its nonce, landed), and its
 * review shows the attempt it takes the place of, a replacement included (#3253).
 */
class SolanaCancelTest {
    private val key: ByteArray = Ed25519PrivateKeyParameters(ByteArray(32) { 7 }, 0).generatePublicKey().encoded
    private val account = SolanaSendAccount(index = 0, key = key, sourceFingerprint = 0x1234)
    private val nonceValue = ByteArray(32) { 0x17 }
    private val first = ByteArray(32) { 0x21 }
    private val second = ByteArray(32) { 0x22 }
    private val balance = BigInteger.valueOf(3_000_000_000_000L)
    private val sol = TxAsset(contract = null, symbol = "SOL", name = "Solana", decimals = 9)

    private fun send(recipient: ByteArray, lamports: Long, priority: Boolean = true): SolanaSendPlan =
        SolanaSend.plan(SOLANA_DEVNET, account, recipient, lamports, balance, nonceValue, ByteArray(16) { 1 }, priority)

    /** [plan] as it is stored once broadcast: attempt [index] of the send [sendId], of [kind], sent at [sentAtMs]. */
    private fun attemptOf(plan: SolanaSendPlan, index: Int, kind: AttemptKind, sendId: String, sentAtMs: Long) = SendAttempt(
        index = index, kind = kind, txid = "tx$index", plannedFee = BigInteger.valueOf(plan.feeLamports), sentAtMs = sentAtMs,
        status = AttemptStatus.PENDING, chain = "solana", slot = AttemptSlot.Solana(plan.blockhash.toHex()),
        amount = BigInteger.valueOf(plan.lamports), asset = sol, recipient = plan.recipientAddress,
        feeDetail = AttemptFeeDetail.Solana(plan.priorityFeeLamports), sendId = sendId, account = plan.senderAddress,
    )

    private fun cancelOf(attempts: List<SendAttempt>, priority: Boolean = true, held: ByteArray = nonceValue, funds: BigInteger = balance) =
        SolanaCancel.plan(SOLANA_DEVNET, account, attempts, funds, held, priority, ByteArray(16) { 2 })

    @Test
    fun lenslysCancelShapeAcceptsTheCancelOfTheSend() {
        for (priority in listOf(true, false)) {
            val sent = send(first, 2_400_000_000_000L)
            val cancel = cancelOf(listOf(attemptOf(sent, 0, AttemptKind.SEND, sent.sendId, 1L)), priority)
            val sendReview = reviewOf(sent, listOf(key))
            val cancelReview = reviewOf(cancel, listOf(key))
            assertTrue(cancelReview.isCancel, "Lensly reads it as a cancel (priority $priority)")
            assertNotNull(SolanaCancelShape.of(sendReview, cancelReview), "Lensly's cancel shape accepts it (priority $priority)")
            assertEquals(sent.sendId, cancel.sendId, "the cancel is planned under the send's ID")
            assertEquals(0L, cancel.lamports)
            assertTrue(cancel.recipient.contentEquals(key), "0 SOL goes back to the account")
        }
    }

    @Test
    fun theCancelNamesTheSendsNonceValueAndAdvancesItFirst() {
        val sent = send(first, 1_000_000L)
        val cancel = cancelOf(listOf(attemptOf(sent, 0, AttemptKind.SEND, sent.sendId, 1L)))
        assertTrue(cancel.message.contentEquals(SolanaNonce.cancelMessage(key, nonceValue, priority = true)))
        val review = reviewOf(cancel, listOf(key))
        assertTrue(assertNotNull(review.message).recentBlockhash.contentEquals(nonceValue), "the recent blockhash is the send's nonce value")
        // A cancel at a fresh blockhash is not one of this send: Lensly refuses it.
        val stale = cancelOf(listOf(attemptOf(sent, 0, AttemptKind.SEND, sent.sendId, 1L)), held = nonceValue).let {
            SolanaSendPlan(it.network, it.account, it.recipient, 0L, it.feeLamports, it.priorityFeeLamports, ByteArray(32) { 5 }, it.requestId,
                SolanaNonce.cancelMessage(key, ByteArray(32) { 5 }, priority = true), sendId = it.sendId)
        }
        assertNull(SolanaCancelShape.of(reviewOf(sent, listOf(key)), reviewOf(stale, listOf(key))))
    }

    @Test
    fun aSendWhoseNonceHasMovedOffersNoCancel() {
        val sent = send(first, 1_000_000L)
        val error = assertFailsWith<IllegalArgumentException> {
            cancelOf(listOf(attemptOf(sent, 0, AttemptKind.SEND, sent.sendId, 1L)), held = ByteArray(32) { 0x18 })
        }
        assertEquals(SolanaCancel.NONCE_USED, error.message)
    }

    @Test
    fun aBalanceBelowTheFeeAndTheReserveIsRefused() {
        val sent = send(first, 1_000_000L)
        val attempts = listOf(attemptOf(sent, 0, AttemptKind.SEND, sent.sendId, 1L))
        val least = BigInteger.valueOf(SOLANA_FEE_LAMPORTS + SolanaSend.sendPriorityFee(true) + SOLANA_RENT_RESERVE_LAMPORTS)
        cancelOf(attempts, funds = least)
        val error = assertFailsWith<IllegalArgumentException> { cancelOf(attempts, funds = least - BigInteger.ONE) }
        assertEquals(SolanaCancel.LOW_BALANCE, error.message)
    }

    @Test
    fun afterAReplacementTheReviewShowsTheReplacement() {
        val sent = send(first, 2_400_000_000_000L)
        val replacement = send(second, 5_000_000_000L, priority = false)
        val attempts = listOf(attemptOf(sent, 0, AttemptKind.SEND, sent.sendId, 1L), attemptOf(replacement, 1, AttemptKind.REPLACE, sent.sendId, 2L))
        val cancel = cancelOf(attempts)
        val copy = SolanaCancel.copyOf(cancel, attempts, SendAccountName("Sol 0", "Sol 0"), null, "Solana Devnet")
        assertEquals("Cancel Your 5 SOL Send?", copy.heading)
        assertEquals("Your Send · Attempt 2 · Pending", copy.eyebrow)
        assertEquals(replacement.recipientAddress, copy.recipient)
        assertEquals("Fee 0.000005 SOL", copy.sendFee)
        assertNotNull(SolanaCancelShape.of(reviewOf(replacement, listOf(key)), reviewOf(cancel, listOf(key))))
        // #3405: the first send names the same nonce value, so the cancel stops it too, and the cancel is one of three transactions.
        assertEquals("This cancel also stops the other attempts of this send.", copy.alsoStops)
        assertEquals("Lumio sends 0 SOL to your own address with the same nonce as your send. Only one of the attempts can land.", copy.intro)
        assertEquals("Only one of the attempts can land.", copy.confirming)
    }

    @Test
    fun theWordsMatchTheFrameAndWhatLenslyShows() {
        val sent = send(first, 2_400_000_000_000L)
        val attempts = listOf(attemptOf(sent, 0, AttemptKind.SEND, sent.sendId, 1L))
        val cancel = cancelOf(attempts)
        val copy = SolanaCancel.copyOf(cancel, attempts, SendAccountName("Sol 0", "Sol 0"), null, "Solana Devnet")
        assertEquals("Cancel Your 2,400 SOL Send?", copy.heading)
        assertEquals("Lumio sends 0 SOL to your own address with the same nonce as your send. Only one of the two can land.", copy.intro)
        assertNull(copy.alsoStops)
        assertEquals("Only one can land: your send or this cancel.", copy.confirming)
        val from = namedWithAddress("Sol 0", Base58.encode(key))
        assertEquals("To $from, your own address", copy.cancelTo)
        assertEquals("The 2,400 SOL stays in $from. You pay only the cancel's fee, 0.0000059 SOL.", copy.cancelWins)
        assertEquals("Fee 0.0000059 SOL", copy.sendFee)
        assertEquals("0.0000059 SOL", copy.cancelFee)
        assertEquals("Priority fee 0.0000009 SOL", copy.feeDetail)
        assertEquals("Same Nonce", copy.slotLabel)
        val nonceAccount = Base58.encode(SolanaNonce.accountOf(key))
        assertEquals(AddressGroups.ends(nonceAccount), copy.slotValue)
        // Lensly's facts for a cancel name its nonce account and its max fee; the line says what they say.
        val lensly = reviewOf(cancel, listOf(key))
        val maxFee = (if (lensly.priorityFeeIsBound) "up to " else "") + "${lensly.maxFeeLamports} lamports"
        // No account by name, not even one the pairing carries: a rename on Lensly after the pairing makes it stale (#3277). The account is named by its
        // address, which Lensly's review shows as the To of the cancel's transfer.
        val own = Base58.encode(key)
        val transfer = lensly.instructions.filterIsInstance<SolanaInstruction.SystemTransfer>().single()
        assertEquals(SolanaMessageAccount.Static(own), transfer.to)
        assertEquals("Lensly shows: send 0 SOL back to this account (${addressLineText(own)}), nonce account ${copy.slotValue}, max fee $maxFee.", copy.lenslyShows)
        val unnamed = SolanaCancel.copyOf(cancelOf(attempts, priority = false), attempts, SendAccountName("Sol 0", null), null, "Solana Devnet")
        val plain = reviewOf(cancelOf(attempts, priority = false), listOf(key))
        assertFalse(plain.priorityFeeIsBound)
        assertEquals("Lensly shows: send 0 SOL back to this account (${addressLineText(own)}), nonce account ${unnamed.slotValue}, max fee ${plain.maxFeeLamports} lamports.", unnamed.lenslyShows)
        assertEquals("", unnamed.feeDetail)
    }

    @Test
    fun aRefusalOfTheMovedNonceIsFinal() {
        val refused = ProviderError.Fatal(JsonRpc.BLOCKHASH_REFUSED_MESSAGE)
        val known = SolanaCancel.failure(refused, unknown = false)
        assertEquals(SolanaCancel.NONCE_USED, known.message)
        assertFalse(known.retryable)
        // After an unknown outcome the cancel itself may have landed: the words do not say the send did.
        val afterUnknown = SolanaCancel.failure(refused, unknown = true)
        assertEquals(NO_LONGER_SENDABLE, afterUnknown.message)
        assertFalse(afterUnknown.retryable)
        assertTrue(SolanaCancel.failure(ProviderError.Transient(), unknown = false).retryable)
        // The line under the body: the cancel never left before a refusal with a known outcome; after an unknown one it may have reached the network.
        assertEquals(NO_LONGER_SENDABLE, SolanaCancel.whatHappened(known.message))
        assertEquals(FAILED_AFTER_UNKNOWN, SolanaCancel.whatHappened(afterUnknown.message))
    }

    /** A cancel moves nothing and is stored under the send it stops, so a new send in the same nonce names the send, not the cancel (DeepSeek, #3279). */
    @Test
    fun aNewSendInTheNonceNamesTheSendNotItsCancel() {
        val sent = send(first, 2_400_000_000_000L)
        val sendAttempt = attemptOf(sent, 0, AttemptKind.SEND, sent.sendId, 1L)
        val cancel = cancelOf(listOf(sendAttempt))
        val attempts = listOf(sendAttempt, attemptOf(cancel, 1, AttemptKind.CANCEL, sent.sendId, 2L))
        assertEquals(sendAttempt, reusedNonceAttempt(attempts, nonceValue))
    }

    /**
     * PR #3436 review (lane A, finding 1): a send with one attempt and a cancel sent before has no other attempt to stop, yet the new cancel is the
     * third transaction with the nonce value, so its review and sent page speak of the attempts, not of two (#3416).
     */
    @Test
    fun aCancelAfterAnEarlierCancelSpeaksOfTheAttempts() {
        val sent = send(first, 2_400_000_000_000L)
        val sendAttempt = attemptOf(sent, 0, AttemptKind.SEND, sent.sendId, 1L)
        val attempts = listOf(sendAttempt, attemptOf(cancelOf(listOf(sendAttempt)), 1, AttemptKind.CANCEL, sent.sendId, 2L))
        val copy = SolanaCancel.copyOf(cancelOf(attempts), attempts, SendAccountName("Sol 0", "Sol 0"), null, "Solana Devnet")
        assertNull(copy.alsoStops)
        assertEquals("Lumio sends 0 SOL to your own address with the same nonce as your send. Only one of the attempts can land.", copy.intro)
        assertEquals("Only one of the attempts can land.", copy.confirming)
    }

    /** Only a refusal worded for the owner reaches the page; a stored attempt that lacks a part gives the route's own words (DeepSeek, #3279). */
    @Test
    fun onlyTheOwnersWordsReachThePage() {
        val sent = send(first, 2_400_000_000_000L)
        val whole = attemptOf(sent, 0, AttemptKind.SEND, sent.sendId, 1L)
        val noId = assertFailsWith<IllegalArgumentException> { cancelOf(listOf(whole.copy(sendId = null))) }
        assertEquals(FALLBACK, SolanaCancel.notice(noId, FALLBACK))
        val noAsset = assertFailsWith<IllegalArgumentException> {
            SolanaCancel.copyOf(cancelOf(listOf(whole)), listOf(whole.copy(asset = null)), SendAccountName("Sol 0", null), null, "Solana Devnet")
        }
        assertEquals(FALLBACK, SolanaCancel.notice(noAsset, FALLBACK))
        val moved = assertFailsWith<IllegalArgumentException> { cancelOf(listOf(whole), held = ByteArray(32) { 0x18 }) }
        assertEquals(SolanaCancel.NONCE_USED, SolanaCancel.notice(moved, FALLBACK))
        val low = assertFailsWith<IllegalArgumentException> { cancelOf(listOf(whole), funds = BigInteger.ONE) }
        assertEquals(SolanaCancel.LOW_BALANCE, SolanaCancel.notice(low, FALLBACK))
        assertEquals(NONCE_UNUSABLE, SolanaCancel.notice(IllegalArgumentException(NONCE_UNUSABLE), FALLBACK))
        assertEquals(FALLBACK, SolanaCancel.notice(IllegalStateException(SolanaCancel.NONCE_USED), FALLBACK))
    }

    /** A recipient whose only name looks like part of an address: the review's recipient line names its address alone and says why (#3437). */
    @Test
    fun aRecipientWhoseOnlyNameLooksLikeAnAddressIsNamedByItsAddressAndTheReviewSaysWhy() {
        val sent = send(first, 2_400_000_000_000L)
        val attempts = listOf(attemptOf(sent, 0, AttemptKind.SEND, sent.sendId, 1L))
        val notes = AddressNotes(null, AddressBookEntry("entry", sent.recipientAddress, "0x71C7656EC7ab88b098defB751B7401B5f6d8976F", null))
        fun sendTo(notes: AddressNotes?) = SolanaCancel.copyOf(cancelOf(attempts), attempts, SendAccountName("Sol 0", "Sol 0"), notes, "Solana Devnet").sendTo
        val to = "To ${groupAddress(sent.recipientAddress)}"
        assertEquals("$ADDRESS_LIKE_NAME_REASON\n$to", sendTo(notes))
        // DeepSeek review of #3445, lane A: a plain name is shown, and a plain account name that stands in for the dropped entry name is shown with the reason.
        assertEquals("$to · ${isolated("Lena")}", sendTo(notes.copy(entry = notes.entry?.copy(name = "Lena"))))
        assertEquals("$ADDRESS_LIKE_NAME_REASON\n$to · ${isolated("Lena")}", sendTo(notes.copy(internal = InternalAccount("Lena", "Sol 1 0", null))))
    }

    private companion object {
        const val FALLBACK = "The send could not be prepared. Try again."
    }
}
