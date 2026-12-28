package app.lumio.send.algorand

import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.Payment
import app.airvault.chains.algorand.signer.AlgoTxnDecoder
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.isolated
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.ui.components.groupAddress
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxStore
import app.lumio.pair.PairedWallet
import app.lumio.send.Landing
import app.lumio.send.SendAccountName
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import app.lumio.send.sendAccountNameOf
import app.lumio.send.cancel.ReplacementFee
import app.lumio.transactions.AlgorandPendingFrames
import app.lumio.ui.send.AlgorandCancelCopy
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import app.lumio.ui.send.namedWithAddress
import org.junit.Test

/**
 * The cancel of a pending Algorand send (#2797, T2): it is built in the send's lease and rounds at ten times the network's minimum fee, it is refused with
 * words when it cannot take the send's place, and no word on a cancel ever calls a send expired after a broadcast whose outcome is unknown (#3135).
 */
class AlgorandCancelTest {
    private val signer = ByteArray(32) { 9 }
    private val recipient = ByteArray(32) { 8 }
    private val params = AlgorandSuggestedParams(
        genesisId = "testnet-v1.0",
        genesisHash = ByteArray(32) { 1 },
        lastRound = 50_000_000L,
        feePerByte = 0L,
        minFee = 1_000L,
    )
    private val funds = AlgorandFunds(BigInteger.valueOf(10_000_000_000L), params)
    private val account = AlgorandSlot.Account(ALGORAND_TESTNET, AlgoAddress.encode(signer), signer, fingerprint = 1L, accountIndex = 0)

    /** The pending send: 2 ALGO to [recipient] at the minimum fee, with its own lease. */
    private val send: AlgorandPaymentPlan = AlgorandSend.plan(ALGORAND_TESTNET, funds, 1L, 0, signer, recipient, BigInteger.valueOf(2_000_000L))

    private fun attempt(
        index: Int = 0,
        slot: AttemptSlot = AlgorandSend.attemptSlot(send),
        plannedFee: BigInteger = send.fee,
    ) = SendAttempt(
        index = index,
        kind = if (index == 0) AttemptKind.SEND else AttemptKind.CANCEL,
        txid = "TX$index",
        plannedFee = plannedFee,
        sentAtMs = 1_000L + index,
        status = AttemptStatus.PENDING,
        chain = TxStore.networkKey(ALGORAND_TESTNET),
        slot = slot,
        amount = BigInteger.valueOf(2_000_000L),
        asset = TxAsset(null, "ALGO", "Algorand", 6),
        recipient = AlgoAddress.encode(recipient),
        sendId = send.sendId,
        account = AlgoAddress.encode(signer),
    )

    private fun AlgorandFunds.at(lastRound: Long) = AlgorandFunds(balance, params.copy(lastRound = lastRound), holdings)

    private fun build(attempts: List<SendAttempt> = listOf(attempt()), at: AlgorandFunds = funds, landing: Landing = Landing.PENDING) =
        runBlocking { AlgorandCancel.build(attempts, account, at, reads = { landing }) }

    private fun refusalOf(attempts: List<SendAttempt> = listOf(attempt()), at: AlgorandFunds = funds, landing: Landing = Landing.PENDING): String =
        assertFailsWith<IllegalArgumentException> { build(attempts, at, landing) }.message.orEmpty()

    /**
     * #3360: a send placed in the pending send's lease is stored as the send's REPLACE attempt. The cancel review names the newest attempt that is not a
     * cancel, the transaction the cancel competes with (as #3253 decided): its amount, recipient, number and fee, not the first send's.
     */
    @Test
    fun theReviewOfACancelAfterALeaseSendNamesTheNewestAttemptThatIsNotACancel() {
        val other = AlgoAddress.encode(ByteArray(32) { 6 })
        val replace = attempt(index = 1, plannedFee = BigInteger.valueOf(2_000L))
            .copy(kind = AttemptKind.REPLACE, amount = BigInteger.valueOf(3_000_000L), recipient = other)
        val attempts = listOf(attempt(), replace, attempt(index = 2, plannedFee = BigInteger.valueOf(5_000L)))

        val copy = AlgorandCancel.copyOf(build(attempts), attempts, SendAccountName("Algo 0", null), null, "Algorand Testnet")

        assertEquals("3 ALGO", copy.amount)
        assertEquals(other, copy.recipient)
        assertEquals(2, copy.attempt)
        assertEquals("0.002 ALGO", copy.sendFeeText)
        assertEquals("This cancel also stops the other attempts of this send.", copy.alsoStops, "the cancel takes the lease of both the SEND and the REPLACE attempt")
        // #3416: the cancel is one of four transactions in the lease, so its first line does not speak of two.
        assertEquals("Lumio sends 0 ALGO to your own address with your send's lease and rounds, and a higher fee. Only one of the attempts can confirm.", copy.intro)
        assertEquals("Only one of the attempts can confirm.", copy.confirming)
    }

    /** #3382: the line that the cancel also stops other attempts shows only when the send has another attempt that is not a cancel. */
    @Test
    fun aSendWithOneAttemptHasNoLineAboutOtherAttempts() {
        val one = listOf(attempt())
        val alone = AlgorandCancel.copyOf(build(one), one, SendAccountName("Algo 0", null), null, "Algorand Testnet")
        assertNull(alone.alsoStops)
        assertTrue(alone.intro.endsWith(". Only one of the two can confirm."), alone.intro)
        assertEquals("Only one can confirm: your send or this cancel.", alone.confirming)

        // A cancel sent before is no attempt of the send, but it holds the lease too: the new cancel is one of three, so the words speak of the attempts (#3416).
        val withCancel = listOf(attempt(), attempt(index = 1, plannedFee = BigInteger.valueOf(5_000L)))
        val again = AlgorandCancel.copyOf(build(withCancel), withCancel, SendAccountName("Algo 0", null), null, "Algorand Testnet")
        assertNull(again.alsoStops)
        assertTrue(again.intro.endsWith(". Only one of the attempts can confirm."), again.intro)
    }

    /**
     * The code page's "Lensly shows" line names no account (#3155): an Auto-Name is no evidence of the name Lensly shows, and a Display Name the pairing
     * carries can be renamed on Lensly after the pairing. Lumio's own lines name the account by the carried name, else its Auto-Name (#3159).
     */
    @Test
    fun theCancelsLenslyLineNamesNoAccountEvenForARenamedAccount() {
        val wallet = PairedWallet(
            id = "w", name = "Savings", autoNameBase = "Algo", fingerprint = 1L, createdAtMs = 0L, bitcoin = emptyList(), algorand = listOf(signer, recipient),
        )
        val unnamed = AlgorandCancel.copyOf(build(), listOf(attempt()), sendAccountNameOf(wallet, wallet.algorandNames, 0), null, "Algorand Testnet")
        assertEquals("Algo 0", unnamed.ownName)
        assertEquals("Lensly shows: send 0 ALGO, fee ${unnamed.cancelFee}.", unnamed.lenslyShows)
        val named = wallet.copy(algorandNames = listOf("Payroll", null))
        val payroll = AlgorandCancel.copyOf(build(), listOf(attempt()), sendAccountNameOf(named, named.algorandNames, 0), null, "Algorand Testnet")
        assertEquals("Payroll", payroll.ownName)
        assertEquals("Lensly shows: send 0 ALGO, fee ${payroll.cancelFee}.", payroll.lenslyShows)
    }

    @Test
    fun theCancelKeepsTheLeaseAndRoundsAndPaysTenTimesTheMinimumFee() {
        val cancel = build()
        val txn = assertIs<Payment>(AlgoTxnDecoder.decode(cancel.txnBytes))

        assertContentEquals(send.txn.lease, txn.lease, "the cancel holds the send's lease")
        assertEquals(send.txn.firstValid, txn.firstValid)
        assertEquals(send.txn.lastValid, txn.lastValid)
        assertContentEquals(signer, txn.receiver, "the cancel pays the sender")
        assertEquals(0UL, txn.amount)
        assertEquals(10_000UL, txn.fee, "ten times the network's minimum fee of 1,000 microAlgos")
        assertEquals(send.sendId, cancel.sendId, "the cancel is stored under the send's ID")
    }

    /**
     * A network whose fee per byte rose since the send: the cancel pays at least that fee for its signed size, and stays above every attempt's fee
     * (Decision 2026-12-10, #3154). It was refused with "The fee is below the network's fee for this transaction.".
     */
    @Test
    fun theFeeCoversTheNetworksFeePerByte() {
        val dear = AlgorandFunds(funds.balance, params.copy(feePerByte = 60L), funds.holdings)
        val cancel = build(at = dear)
        val txn = assertIs<Payment>(AlgoTxnDecoder.decode(cancel.txnBytes))
        val size = AlgoSignedTxn.assemble(cancel.txnBytes, ByteArray(AlgoSignedTxn.SIGNATURE_BYTES)).size
        assertEquals(cancel.fee.toLong().toULong(), txn.fee)
        assertTrue(cancel.fee >= BigInteger.valueOf(60L * size), "fee ${cancel.fee} for $size bytes")
        assertTrue(cancel.fee > BigInteger.valueOf(10_000L), "raised above ten times the minimum fee")
        assertTrue(cancel.fee > send.fee)
        assertEquals(cancel.fee, build(listOf(attempt(), attempt(index = 1, plannedFee = BigInteger.valueOf(10_000L))), at = dear).fee)
    }

    /** Only a cancel past its last valid round is final: its page offers no new try (#3157). Every other failure keeps Try Again. */
    @Test
    fun onlyACancelPastItsLastRoundIsFinal() {
        val errors = listOf(
            AlgorandSendExpired(),
            ProviderError.Fatal("transaction rejected"),
            ProviderError.Unreadable("The answer does not have the documented shape."),
            IllegalArgumentException("bad"),
            java.io.IOException("down"),
        )
        for (error in errors) {
            for (unknown in listOf(false, true)) {
                assertEquals(error !is AlgorandSendExpired, AlgorandCancel.failure(error, unknown).retryable, "$error, unknown $unknown")
            }
        }
    }

    @Test
    fun theFeeIsRaisedAboveAnAttemptThatAlreadyPaysTenTimesTheMinimum() {
        assertEquals(BigInteger.valueOf(10_000L), ReplacementFee.algorandCancelFee(1_000L, listOf(attempt())))
        val dear = listOf(attempt(), attempt(index = 1, plannedFee = BigInteger.valueOf(10_000L)))
        assertEquals(BigInteger.valueOf(10_001L), ReplacementFee.algorandCancelFee(1_000L, dear))
        assertEquals(10_001UL, assertIs<Payment>(AlgoTxnDecoder.decode(build(dear).txnBytes)).fee)
    }

    @Test
    fun aCancelThatCannotTakeTheSendsPlaceIsRefusedWithWords() {
        val noLease = attempt(slot = AttemptSlot.Algorand(null, send.firstValid.toLong(), send.lastValid.toLong()))
        val refusals = mapOf(
            "no lease" to refusalOf(listOf(noLease)),
            "confirmed" to refusalOf(landing = Landing.LANDED),
            "past the last round" to refusalOf(at = funds.at(lastRound = send.lastValid.toLong())),
            "not enough ALGO" to refusalOf(at = AlgorandFunds(BigInteger.valueOf(105_000L), params)),
            "no attempt" to refusalOf(emptyList()),
        )
        assertEquals("This send has no lease, so nothing can take its place.", refusals["no lease"])
        assertEquals(AlgorandCancel.CONFIRMED, refusals["confirmed"])
        assertEquals(AsaSend.NOT_ENOUGH_ALGO, refusals["not enough ALGO"])
        // A confirmed send often leaves too little ALGO, and its window may have passed: the owner is still told it confirmed.
        assertEquals(AlgorandCancel.CONFIRMED, refusalOf(at = AlgorandFunds(BigInteger.valueOf(105_000L), params), landing = Landing.LANDED))
        assertEquals(AlgorandCancel.CONFIRMED, refusalOf(at = funds.at(lastRound = send.lastValid.toLong()), landing = Landing.LANDED))
        for ((case, words) in refusals) {
            assertTrue(words.isNotBlank(), case)
            assertFalse(words.contains("xpired"), "$case: $words")
        }
    }

    /** Every attempt refused past the last round, with no proof every broadcast was stored: the cancel is refused, and no word says Expired (#3135). */
    @Test
    fun aSendPastItsWindowIsNeverCalledExpired() {
        val words = refusalOf(at = funds.at(lastRound = send.lastValid.toLong() + 5), landing = Landing.REFUSED)
        assertFalse(words.contains("xpired"), words)
        val landing = runBlocking { AlgorandSlot.landingOf(listOf(attempt()), send.lastValid.toLong() + 5, everyBroadcastStored = false) { Landing.REFUSED } }
        assertEquals(AlgorandSlot.AttemptLanding.NOT_CONFIRMED, landing.getValue(0))
    }

    /** A cancel broadcast whose outcome is unknown, then past its last round on Try Again, reads as unknown and never as expired (#3135, #3141). */
    @Test
    fun anUnknownCancelBroadcastNeverReadsAsExpired() {
        var tries = 0
        val machine = SubmitMachine<Unit, String>(
            signed = Unit,
            broadcast = {
                tries++
                if (tries == 1) throw ProviderError.Unreadable("The answer does not have the documented shape.") else throw AlgorandSendExpired()
            },
            describe = AlgorandCancel::failure,
        )
        runBlocking { machine.submit() }
        assertTrue(assertIs<SubmitState.Failed>(machine.state.value).unknown)
        runBlocking { machine.submit() }

        val failed = assertIs<SubmitState.Failed>(machine.state.value)
        assertEquals(2, tries)
        assertTrue(failed.unknown, "the earlier unknown outcome stays unknown")
        assertFalse(failed.retryable)
        assertEquals(AlgorandCancel.NO_LONGER_SENDABLE, failed.message)
        assertFalse(failed.message.contains("xpired"))
        assertFalse(AlgorandCancel.failure(AlgorandSendExpired(), unknown = false).message.contains("xpired"))
    }

    /** The words of the cancel review and its sent page, with the frames' sample data (cancel-algo, csent-algo). */
    @Test
    fun theWordsAreTheFramesWords() {
        val to = "MXQ43KBN63OXX7N34XFVXRWAHZMOXMECCLRR3WY5QRY5BOO4K3CQEIKKEQ"
        val copy = AlgorandCancelCopy(
            amount = "18,000 ALGO", token = null, attempt = 1, sendFeeText = "0.001 ALGO", recipient = to, recipientName = null, ownName = "Algo 0",
            ownAddress = AlgorandPendingFrames.ME, leaseStart = "K7f2 Qm9x", lastValid = 47_812_340L, cancelFee = "0.01 ALGO", above = true, network = "Algorand Mainnet",
        )
        val grouped = "MXQ4 3KBN 63OX X7N3 4XFV XRWA HZMO XMEC CLRR 3WY5 QRY5 BOO4 K3CQ EIKK EQ"
        assertEquals("Cancel Your 18,000 ALGO Send?", copy.heading)
        assertEquals(
            "Lumio sends 0 ALGO to your own address with your send's lease and rounds, and a higher fee. Only one of the two can confirm.",
            copy.intro,
        )
        assertEquals("Your Send · Attempt 1 · Pending", copy.eyebrow)
        assertEquals("Fee 0.001 ALGO", copy.sendFee)
        assertEquals("To $grouped · Not in address book", copy.sendTo)
        assertEquals("0 ALGO", copy.cancelValue)
        val from = namedWithAddress("Algo 0", AlgorandPendingFrames.ME)
        assertEquals("To $from, your own address", copy.cancelTo)
        assertEquals("Same Lease", copy.slotLabel)
        assertEquals("K7f2 Qm9x …", copy.slotValue)
        assertEquals("Your send's lease, until round 47,812,340", copy.slotDetail)
        assertEquals("Above your send's 0.001 ALGO", copy.feeDetail)
        assertEquals("The 18,000 ALGO stays in $from. You pay only the cancel's fee, 0.01 ALGO.", copy.cancelWins)
        assertEquals("The cancel is refused and costs nothing. The 18,000 ALGO reaches $grouped.", copy.sendWins)
        assertEquals("Only one can confirm, until round 47,812,340.", copy.fact)
        assertEquals("If it confirms first, your 18,000 ALGO send to $grouped can no longer confirm.", copy.sentSummary)
        assertEquals("18,000 ALGO Stays With You", copy.staysTitle)
    }

    @Test
    fun theCopyOfABuiltCancelNamesItsFeeAndTheSendsLeaseAndLastRound() {
        val cancel = build()
        val copy = AlgorandCancel.copyOf(cancel, listOf(attempt()), SendAccountName("Algo 0", null), null, "Algorand Testnet")
        assertEquals("2 ALGO", copy.amount)
        assertEquals("0.01 ALGO", copy.cancelFee)
        assertEquals("Fee 0.001 ALGO", copy.sendFee)
        assertEquals(java.util.Base64.getEncoder().encodeToString(send.txn.lease).take(8).chunked(4).joinToString(" "), copy.leaseStart)
        assertEquals("Only one can confirm, until round ${"%,d".format(java.util.Locale.US, send.lastValid.toLong())}.", copy.fact)
    }
    /**
     * After a refusal, the cancel reads where the send's attempts stand: one that confirmed makes the refusal final with the confirmed words (#3193). An
     * answer that cannot be read is no refusal, so nothing is read for it, and a read that fails, or finds nothing confirmed, leaves the refusal as it is.
     */
    @Test
    fun aRefusalIsFinalOnlyWhenAnAttemptReadsAsConfirmed(): Unit = runBlocking {
        val refusal = ProviderError.Fatal("overlapping lease")
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val final = assertFailsWith<AlgorandCancel.SendConfirmed> { AlgorandCancel.broadcast({ reads.incrementAndGet() > 0 }) { throw refusal } }
        assertEquals(AlgorandCancel.CONFIRMED, AlgorandCancel.failure(final, unknown = false).message)
        assertFalse(AlgorandCancel.failure(final, unknown = true).retryable)

        assertEquals(refusal, assertFailsWith<ProviderError.Fatal> { AlgorandCancel.broadcast({ false }) { throw refusal } })
        assertEquals(refusal, assertFailsWith<ProviderError.Fatal> { AlgorandCancel.broadcast({ error("no read") }) { throw refusal } })
        val unreadable = ProviderError.Unreadable("The answer does not have the documented shape.")
        assertEquals(unreadable, assertFailsWith<ProviderError.Unreadable> { AlgorandCancel.broadcast({ reads.incrementAndGet() > 0 }) { throw unreadable } })
        assertEquals(1, reads.get(), "an unreadable answer reads nothing")
        assertTrue(AlgorandCancel.failure(refusal, unknown = false).retryable)
    }

    @Test
    fun anyConfirmedReadsEveryAttempt(): Unit = runBlocking {
        val attempts = listOf(attempt(), attempt(index = 1, plannedFee = BigInteger.valueOf(10_000L)))
        assertFalse(AlgorandCancel.anyConfirmed(attempts) { Landing.PENDING })
        assertTrue(AlgorandCancel.anyConfirmed(attempts) { txid -> if (txid == "TX1") Landing.LANDED else Landing.PENDING })
        assertFalse(AlgorandCancel.anyConfirmed(attempts) { Landing.REFUSED })
    }

    @Test
    fun aPrepareRefusalShowsOnlyTheOwnersWordsOfTheCancelsOwnChecks() {
        val fallback = "The send could not be prepared. Try again."
        for (words in listOf(AlgorandCancel.CONFIRMED, AsaSend.NOT_ENOUGH_ALGO, AlgorandSlot.SEND_EXPIRED_WORDS)) {
            assertEquals(words, AlgorandCancel.notice(IllegalArgumentException(words), fallback))
        }
        assertEquals(fallback, AlgorandCancel.notice(IllegalArgumentException("The send does not hold its asset."), fallback))
        assertEquals(fallback, AlgorandCancel.notice(IllegalStateException(AsaSend.NOT_ENOUGH_ALGO), fallback))
    }

    /** A recipient whose only name looks like part of an address: the review's recipient line names its address alone and says why (#3437). */
    @Test
    fun aRecipientWhoseOnlyNameLooksLikeAnAddressIsNamedByItsAddressAndTheReviewSaysWhy() {
        val send = attempt()
        val notes = AddressNotes(null, AddressBookEntry("entry", checkNotNull(send.recipient), "0x71C7656EC7ab88b098defB751B7401B5f6d8976F", null))
        fun sendTo(notes: AddressNotes?) = AlgorandCancel.copyOf(build(), listOf(send), SendAccountName("Algo 0", null), notes, "Algorand Testnet").sendTo
        val to = "To ${groupAddress(checkNotNull(send.recipient))}"
        assertEquals("$ADDRESS_LIKE_NAME_REASON\n$to", sendTo(notes))
        // DeepSeek review of #3445, lane A: a plain name is shown, and a plain account name that stands in for the dropped entry name is shown with the reason.
        assertEquals("$to · ${isolated("Lena")}", sendTo(notes.copy(entry = notes.entry?.copy(name = "Lena"))))
        assertEquals("$ADDRESS_LIKE_NAME_REASON\n$to · ${isolated("Lena")}", sendTo(notes.copy(internal = InternalAccount("Lena", "Algo 1 0", null))))
    }
}
