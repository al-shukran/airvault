package app.lumio.btc

import app.airvault.chains.bitcoin.signer.BtcCancelShape
import app.airvault.chains.bitcoin.signer.BtcParsedScripts
import app.airvault.chains.bitcoin.signer.BtcWarning
import app.airvault.chains.bitcoin.signer.warnings
import app.airvault.chains.bitcoin.signer.toReview
import app.airvault.core.model.ChainId
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.text
import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.InternalAccount
import app.lensly.app.isolated
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.wallet.WalletKeyAccess
import app.lensly.ui.components.groupAddress
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.pair.PairFixtures
import app.lumio.send.SendAccountName
import app.lumio.send.cancel.ReplacementFee
import app.lumio.ui.kit.addressLineText
import com.sparrowwallet.hummingbird.URDecoder
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * The cancel of a pending Bitcoin send (#2805 T4), with no network: it has the shape Lensly signs as a cancel (every input of the pending attempt, in its
 * order, one output to a change address of the signing account, a higher fee, at least the replacement minimum), Lensly's own review reads it so, and the
 * line naming what Lensly shows prints its amount and fee as Lensly does.
 */
class BtcCancelTest {
    private val testnet4 = BtcNetwork.TESTNET4
    private val account = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT)
    private val watch = account.watchOnly()
    private val other = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
    private val pendingTxid = "b".repeat(64)

    private fun coin(sats: Long, index: Int, salt: Int): BtcCoin = BtcCoin(BtcFixtures.funding(account, 0, index, sats, salt), 0, 0, index)

    /** The frame's send (cancel-btc): two coins worth 0.75 BTC, 0.73 BTC sent at 627 sat over 209 vB, and a confirmed coin no send spends. */
    private val first = coin(40_000_000, 0, 1)
    private val second = coin(35_000_000, 1, 2)
    private val free = coin(100_000, 2, 3)
    private val spendable = BtcSpendable(listOf(free), nextChangeIndex = 3, heldByPendingSend = true, pendingCoins = mapOf(pendingTxid to listOf(second, first)))

    private fun attempt(
        inputs: List<BtcCoin> = listOf(first, second),
        feeSats: Long = 627,
        vsize: Long = 209,
        txid: String = pendingTxid,
        kind: AttemptKind = AttemptKind.SEND,
        index: Int = 0,
        sentAtMs: Long = 0L,
        amountSats: Long = 73_000_000,
        to: String = other,
    ) = SendAttempt(
        index = index,
        kind = kind,
        txid = txid,
        plannedFee = BigInteger.valueOf(feeSats),
        sentAtMs = sentAtMs,
        status = AttemptStatus.PENDING,
        chain = "bitcoin:testnet4",
        slot = AttemptSlot.Bitcoin(inputs.map(::outpointOf)),
        amount = BigInteger.valueOf(amountSats),
        recipient = to,
        feeDetail = AttemptFeeDetail.Bitcoin(vsize),
        sendId = "pending-send",
    )

    @Test
    fun theCancelSpendsEveryInputOfThePendingAttemptInOrderToOneChangeOutputOfTheAccount() {
        val send = attempt()
        val cancel = BtcCancel.plan(watch, spendable, listOf(send), 22.0)

        assertEquals(listOf(first, second).map(::outpointOf), cancel.tx.txIn.map { "${it.outPoint.txid}:${it.outPoint.index}" })
        assertEquals(1, cancel.tx.txOut.size, "one output")
        assertEquals(watch.changeAddress(3), cancel.recipient, "the account's next unused change address")
        assertEquals(scriptOf(testnet4, watch.changeAddress(3)).toList(), cancel.tx.txOut.single().publicKeyScript.toByteArray().toList())
        assertEquals(75_000_000L - cancel.feeSats, cancel.amountSats, "the coins' total less the fee")
        assertEquals(cancel.amountSats, cancel.tx.txOut.single().amount.sat)
        assertEquals("pending-send", cancel.sendId, "planned under the send's ID")
        // Every input signals replacement, as the send's do.
        assertTrue(cancel.tx.txIn.all { it.sequence == 0xFFFFFFFDL })

        // Lensly's own review reads it as a cancel: its one output is the account's own change, every input is verified, and the fee is the plan's.
        val review = BtcFixtures.signerOf(account, PairFixtures.seed).review(cancel.psbt)
        assertTrue(review.allInputsVerified)
        assertEquals(3, review.outputs.single().changeIndex)
        assertTrue(review.outputs.single().isOwnChange)
        assertEquals(cancel.feeSats, review.feeSats)
        assertTrue(review.feeSats!! > send.plannedFee.toLong(), "a fee above the send's")

        // Lensly signs it, and the answer is the cancel's transaction, which the interpreter accepts.
        val answer = BtcFixtures.signerOf(account, PairFixtures.seed).sign(cancel.psbt, BtcParsedScripts.of(cancel.psbt), WalletKeyAccess(PairFixtures.seed)).ur
        val tx = BtcSend.signed(cancel, URDecoder.decode(answer)).value.tx
        assertTrue(BtcFixtures.verifies(tx, listOf(first, second).map { it.previous.txOut[0] }))
    }

    @Test
    fun theCancelFeeMeetsTheReplacementMinimumOverEveryAttemptAtEveryRate() {
        // The send, then a replacement in the pool that pays more: the cancel spends the replacement's coins and pays above both.
        val send = attempt(txid = "a".repeat(64))
        val replace = attempt(feeSats = 2_090, kind = AttemptKind.REPLACE, index = 1, sentAtMs = 10L)
        val attempts = listOf(send, replace)
        for (rate in listOf(1.0, 3.0, 12.0, 22.0)) {
            val cancel = BtcCancel.plan(watch, spendable, attempts, rate)
            val least = ReplacementFee.bitcoinMinimumFee(attempts, cancel.vsize)
            assertTrue(cancel.feeSats >= least, "fee ${cancel.feeSats} at $rate below the minimum $least")
            assertTrue(cancel.feeSats >= 2_090 + cancel.vsize, "the replacement's fee plus 1 sat/vB")
            assertTrue(cancel.feeSats * 209 > 2_090 * cancel.vsize, "a rate above the replacement's")
            assertTrue(cancel.feeSats >= feeFor(cancel.vsize, rate))
        }
        // The fee sheet's range minimum is the least whole rate that pays the minimum by itself.
        val cancel = BtcCancel.plan(watch, spendable, attempts, 1.0)
        val leastRate = BtcCancel.leastRate(cancel, attempts)
        assertTrue(feeFor(cancel.vsize, leastRate) >= ReplacementFee.bitcoinMinimumFee(attempts, cancel.vsize))
        assertTrue(feeFor(cancel.vsize, leastRate - 1) < ReplacementFee.bitcoinMinimumFee(attempts, cancel.vsize))
    }

    @Test
    fun noCancelIsBuiltWhenNoAttemptsCoinsArePending() {
        val confirmed = BtcSpendable(listOf(free), nextChangeIndex = 3)
        assertFailsWith<IllegalArgumentException> { BtcCancel.plan(watch, confirmed, listOf(attempt()), 22.0) }
        // Coins held by a transaction that no attempt matches are not the send's.
        assertFailsWith<IllegalArgumentException> { BtcCancel.plan(watch, spendable, listOf(attempt(txid = "c".repeat(64))), 22.0) }
    }

    /**
     * #3457: a send no unconfirmed transaction holds (it left every pool) can still confirm while its coins are unspent. Its cancel spends every coin of
     * every attempt, the newest attempt's first, as the account's unspent coins, back to a change address of the account, above every attempt's fee.
     * A coin that is spent, or that another transaction holds, or an attempt that holds no coins, builds no cancel.
     */
    @Test
    fun aSendThatLeftThePoolIsCancelledFromItsUnspentCoins() {
        val third = coin(5_000_000, 3, 4)
        val send = attempt(inputs = listOf(first, second), txid = "a".repeat(64))
        val replace = attempt(inputs = listOf(second, third), feeSats = 2_090, kind = AttemptKind.REPLACE, index = 1, sentAtMs = 10L)
        val attempts = listOf(send, replace)
        val unspent = BtcSpendable(listOf(free, first, second, third), nextChangeIndex = 3)

        val cancel = BtcCancel.plan(watch, unspent, attempts, 1.0)
        assertEquals(listOf(second, third, first).map(::outpointOf), cancel.tx.txIn.map { "${it.outPoint.txid}:${it.outPoint.index}" })
        assertEquals(watch.changeAddress(3), cancel.recipient)
        assertEquals(80_000_000L - cancel.feeSats, cancel.amountSats, "the coins' total less the fee")
        assertTrue(cancel.feeSats >= ReplacementFee.bitcoinMinimumFee(attempts, cancel.vsize), "above every attempt's fee")
        assertEquals(replace, cancel.replacing, "the newest attempt is the one it takes the place of")
        assertEquals("pending-send", cancel.sendId)
        val review = BtcFixtures.signerOf(account, PairFixtures.seed).review(cancel.psbt)
        assertTrue(review.allInputsVerified)
        assertTrue(review.outputs.single().isOwnChange)

        // A coin of an attempt that is spent, or held by a transaction no attempt matches, is no evidence the send can still confirm.
        assertNull(BtcCancel.coinsOf(BtcSpendable(listOf(free, first, second), nextChangeIndex = 3), attempts))
        val held = BtcSpendable(listOf(free, first, second), nextChangeIndex = 3, heldByPendingSend = true, pendingCoins = mapOf("c".repeat(64) to listOf(third)))
        assertFailsWith<IllegalArgumentException> { BtcCancel.plan(watch, held, attempts, 1.0) }
        assertNull(BtcCancel.coinsOf(unspent, listOf(send, attempt(inputs = emptyList(), index = 1, sentAtMs = 10L))))
        assertNull(BtcCancel.coinsOf(unspent, emptyList()))
    }

    @Test
    fun aCancelWhoseOutputWouldBeBelowTheDustLimitIsRefused() {
        val small = coin(1_000, 4, 5)
        val pool = BtcSpendable(emptyList(), nextChangeIndex = 0, heldByPendingSend = true, pendingCoins = mapOf(pendingTxid to listOf(small)))
        val error = assertFailsWith<IllegalArgumentException> { BtcCancel.plan(watch, pool, listOf(attempt(inputs = listOf(small), feeSats = 500, vsize = 110)), 2.0) }
        assertEquals(BELOW_DUST_WORDS, error.message)
    }

    @Test
    fun theReviewAndTheLineOfWhatLenslyShowsReadAsTheFrameAndAsLenslyPrints() {
        val send = attempt()
        val cancel = BtcCancel.plan(watch, spendable, listOf(send), 22.0)
        assertEquals(178L, cancel.vsize, "the frame's cancel size")
        val copy = BtcCancel.copyOf(cancel, listOf(send), SendAccountName("Savings", "Savings"), null, "Bitcoin Testnet4")

        assertEquals("Cancel Your 0.73 BTC Send?", copy.heading)
        assertEquals("Lumio spends the same 2 coins as your send, back to your own address, with a higher fee. Only one of the two can confirm.", copy.intro)
        assertEquals("Fee 0.00000627 BTC · 3 sat/vB", copy.sendFee)
        assertEquals("0.74996084 BTC", copy.cancelValue)
        assertEquals("Both coins, less the fee, to ${isolated("Savings")}, your own address", copy.cancelTo)
        assertEquals("2 Coins", copy.slotValue)
        assertEquals("The coins your send spends", copy.slotDetail)
        assertEquals("0.00003916 BTC", copy.cancelFee)
        assertEquals("22 sat/vB, above your send's 3 sat/vB", copy.feeDetail)
        assertEquals("The 0.73 BTC stays with you: 0.74996084 BTC comes back to ${isolated("Savings")}, both coins less the cancel's fee.", copy.cancelWins)
        assertEquals("The higher fee most likely wins, but if a block already holds your send, the cancel is refused.", copy.fact)
        assertEquals(null, copy.alsoStops, "a send with one attempt has no other attempt to stop")
        assertEquals("Only one can confirm: your send or this cancel.", copy.confirming)

        // Decision 2026-12-10 (#2805 OPEN-1): the amount and fee as Lensly prints them. No account by name, not even one the pairing carries: a rename
        // on Lensly after the pairing makes it stale (#3277). The account is named by the address the cancel pays, which no rename changes.
        val backTo = addressLineText(cancel.recipient)
        assertEquals("Lensly shows: send 0.74996084 BTC back to this account ($backTo), fee 0.00003916 BTC.", copy.lenslyShows)
        val unnamed = BtcCancel.copyOf(cancel, listOf(send), SendAccountName("Wallet 0", null), null, "Bitcoin Testnet4")
        assertEquals("Lensly shows: send 0.74996084 BTC back to this account ($backTo), fee 0.00003916 BTC.", unnamed.lenslyShows)
    }

    @Test
    fun theLineOfWhatLenslyShowsPrintsEveryDecimalAsLenslysReview() {
        // At 0.75 BTC less a fee of 4,450 sat, Lumio's own words drop the trailing zeros ("0.0000445 BTC"); Lensly prints all eight places.
        val send = attempt()
        val cancel = BtcCancel.plan(watch, spendable, listOf(send), 25.0)
        assertEquals(4_450L, cancel.feeSats)
        assertEquals("0.0000445 BTC", btcText(cancel.feeSats))
        val copy = BtcCancel.copyOf(cancel, listOf(send), SendAccountName("Savings", "Savings"), null, "Bitcoin Testnet4")
        assertEquals("Lensly shows: send 0.74995550 BTC back to this account (${addressLineText(cancel.recipient)}), fee 0.00004450 BTC.", copy.lenslyShows)

        // The same texts are rows of Lensly's own review of this cancel.
        val review = BtcFixtures.signerOf(account, PairFixtures.seed).review(cancel.psbt).toReview(
            chain = ChainId("bip122:00000000da84f2bafbbc53dee25a72ae"),
            network = NetworkLabel(name = "Bitcoin Testnet4", testnet = true, detail = null),
            scriptType = "Native Segwit P2WPKH",
            from = account.receiveAddress(0),
        )
        val shown = (review.facts + review.sections.flatMap { it.rows }).map { it.value.text() }
        assertTrue("0.74995550 BTC" in shown, "Lensly's review prints the amount as $shown")
        assertTrue("0.00004450 BTC" in shown, "Lensly's review prints the fee as $shown")
        // The address the line names is the one Lensly's review shows for the cancel's one output, a change address of this account.
        val addresses = review.sections.flatMap { it.rows }.mapNotNull { (it.value as? DisplayValue.Address)?.address }
        assertTrue(cancel.recipient in addresses, "Lensly's review shows the addresses $addresses")
        assertEquals(cancel.recipient, watch.changeAddress(spendable.nextChangeIndex))
    }

    /**
     * PR #3244 review (lane B, finding 1): the attempts of one send each spend every coin of the attempt they replace, so a pool holds at most one of
     * them, and the cancel pays the replacement minimum of the one it takes the place of, not the sum of every attempt's fee. At the sum, 627 + 2,090 +
     * the cancel's size, the 3,000 sat coin would leave less than the dust limit and the cancel would be refused.
     */
    @Test
    fun theCancelOfAReplacedSendPaysAboveTheReplacementNotTheSumOfEveryAttempt() {
        val small = coin(3_000, 4, 5)
        val pool = BtcSpendable(emptyList(), nextChangeIndex = 0, heldByPendingSend = true, pendingCoins = mapOf(pendingTxid to listOf(small)))
        val send = attempt(inputs = listOf(small), txid = "a".repeat(64))
        val replace = attempt(inputs = listOf(small), feeSats = 2_090, kind = AttemptKind.REPLACE, index = 1, sentAtMs = 10L)
        val cancel = BtcCancel.plan(watch, pool, listOf(send, replace), 1.0)
        assertEquals(2_090 + cancel.vsize, cancel.feeSats, "the replacement's fee plus 1 sat/vB of the cancel's size")
        assertEquals(3_000 - cancel.feeSats, cancel.amountSats)
    }

    /**
     * PR #3244 review (lane B finding 2, lane A finding 3): the review shows the attempt the cancel takes the place of, the replacement in the pool, with
     * its amount, recipient, number, fee and rate, not the first attempt, which the replacement took the place of. When the attempt in the pool is a
     * cancel sent before, the review shows the last attempt that is not a cancel.
     */
    @Test
    fun theReviewOfAReplacedSendsCancelShowsTheReplacementInThePool() {
        val elsewhere = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 2).receiveAddress(1)
        val send = attempt(txid = "a".repeat(64))
        val replace = attempt(feeSats = 2_090, kind = AttemptKind.REPLACE, index = 1, sentAtMs = 10L, amountSats = 50_000_000, to = elsewhere)
        val attempts = listOf(send, replace)
        val cancel = BtcCancel.plan(watch, spendable, attempts, 22.0)
        val copy = BtcCancel.copyOf(cancel, attempts, SendAccountName("Savings", "Savings"), null, "Bitcoin Testnet4")
        assertEquals("Cancel Your 0.5 BTC Send?", copy.heading)
        assertEquals("Your Send · Attempt 2 · Pending", copy.eyebrow)
        assertEquals("Fee 0.0000209 BTC · 10 sat/vB", copy.sendFee)
        assertEquals(elsewhere, copy.recipient)
        assertEquals("22 sat/vB, above your send's 10 sat/vB", copy.feeDetail)
        // #3405: the first attempt spends the coins the cancel spends, so the cancel stops it too, and the cancel is one of three transactions.
        assertEquals("This cancel also stops the other attempts of this send.", copy.alsoStops)
        assertEquals("Lumio spends the same 2 coins as your send, back to your own address, with a higher fee. Only one of the attempts can confirm.", copy.intro)
        assertEquals("Only one of the attempts can confirm.", copy.confirming)

        // A cancel sent before is the attempt in the pool: the review still shows the replacement, the last attempt that is not a cancel.
        val earlier = attempt(feeSats = 3_000, kind = AttemptKind.CANCEL, index = 2, sentAtMs = 20L, amountSats = 74_997_000, to = watch.changeAddress(2))
        val again = listOf(send, replace.copyWith(txid = "d".repeat(64)), earlier)
        val raised = BtcCancel.plan(watch, spendable, again, 22.0)
        val shown = BtcCancel.copyOf(raised, again, SendAccountName("Savings", "Savings"), null, "Bitcoin Testnet4")
        assertEquals("Cancel Your 0.5 BTC Send?", shown.heading)
        assertEquals("Your Send · Attempt 2 · Pending", shown.eyebrow)
        assertEquals(elsewhere, shown.recipient)
        assertEquals("This cancel also stops the other attempts of this send.", shown.alsoStops)
    }

    /**
     * PR #3436 review (lane A, finding 1): a send with one attempt and a cancel sent before has no other attempt to stop, yet the new cancel is the
     * third transaction for its coins, so its review and sent page speak of the attempts, not of two (#3416).
     */
    @Test
    fun aCancelAfterAnEarlierCancelSpeaksOfTheAttempts() {
        val send = attempt(txid = "a".repeat(64))
        val earlier = attempt(feeSats = 3_000, kind = AttemptKind.CANCEL, index = 1, sentAtMs = 20L, amountSats = 74_997_000, to = watch.changeAddress(2))
        val attempts = listOf(send, earlier)
        val copy = BtcCancel.copyOf(BtcCancel.plan(watch, spendable, attempts, 22.0), attempts, SendAccountName("Savings", "Savings"), null, "Bitcoin Testnet4")
        assertEquals(null, copy.alsoStops)
        assertTrue(copy.intro.endsWith(". Only one of the attempts can confirm."), copy.intro)
        assertEquals("Only one of the attempts can confirm.", copy.confirming)
    }

    private fun SendAttempt.copyWith(txid: String) = attempt(
        inputs = listOf(first, second), feeSats = plannedFee.toLong(), txid = txid, kind = kind, index = index, sentAtMs = sentAtMs,
        amountSats = amount!!.toLong(), to = recipient!!,
    )

    /**
     * PR #3244 review (lane B, finding 3; Decision 2026-12-10): the cancel spends the coins the pending send spent, which the owner confirmed for that
     * send, so the review shows the send review's Coins row for its held coins, with no new tick.
     */
    @Test
    fun aCancelOfHeldCoinsCountsThemForTheReviewsCoinsRow() {
        val marked = BtcCoin(BtcFixtures.funding(account, 0, 4, 40_000_000, 6), 0, 0, 4, riskMarked = true)
        val plain = BtcCoin(BtcFixtures.funding(account, 0, 5, 35_000_000, 7), 0, 0, 5)
        val states = mapOf((plain.previous.txid.toString() to 0) to OrdState.PLAIN)
        val pool = BtcSpendable(emptyList(), nextChangeIndex = 0, heldByPendingSend = true, pendingCoins = mapOf(pendingTxid to listOf(marked, plain)), states = states)
        val attempts = listOf(attempt(inputs = listOf(marked, plain)))
        val cancel = BtcCancel.plan(watch, pool, attempts, 22.0)
        assertEquals(HeldCoins(1, 0, 40_000_000), cancel.heldSpent)
        assertEquals("1 Marked", BtcCancel.copyOf(cancel, attempts, SendAccountName("Savings", null), null, "Bitcoin Testnet4").coinsRow)
        assertEquals(null, BtcCancel.copyOf(BtcCancel.plan(watch, BtcSpendable(listOf(free), 3, true, mapOf(pendingTxid to listOf(second, first)), plainStates), listOf(attempt()), 22.0), listOf(attempt()), SendAccountName("Savings", null), null, "Bitcoin Testnet4").coinsRow)
    }

    private val plainStates = listOf(first, second, free).associate { (it.previous.txid.toString() to it.vout) to OrdState.PLAIN }

    /**
     * PR #3244 review (lane A, finding 2): a cancel whose send has no attempt pending says the send confirmed only when the network shows it; else, or when
     * that read fails, it says the send could not be prepared.
     */
    @Test
    fun aSendWithNoAttemptPendingIsSaidConfirmedOnlyWhenTheNetworkShowsIt() {
        runBlocking {
            assertEquals(BtcCancel.CONFIRMED, BtcCancel.notPendingWords({ true }, "not pending"))
            assertEquals("not pending", BtcCancel.notPendingWords({ false }, "not pending"))
            assertEquals("not pending", BtcCancel.notPendingWords({ error("no answer") }, "not pending"))
        }
    }

    /**
     * Lensly's cancel rule as merged in #3233 (BtcCancelShape.of): the cancel Lumio builds is the cancel of its send, and Lensly's own review of it has
     * none of the cancel's own cautions (fee above the limits, dust, locks).
     */
    @Test
    fun lenslysCancelRuleTakesTheCancelAsTheCancelOfItsSendWithNoCautionOfItsOwn() {
        val sendPlan = BtcSend.plan(watch, BtcSpendable(listOf(first, second), nextChangeIndex = 0, states = plainStates), other, 73_000_000, 3.0)
        val pool = BtcSpendable(emptyList(), nextChangeIndex = 1, heldByPendingSend = true, pendingCoins = mapOf(pendingTxid to sendPlan.coins))
        val cancel = BtcCancel.plan(watch, pool, listOf(attempt(inputs = sendPlan.coins, feeSats = sendPlan.feeSats, vsize = sendPlan.vsize)), 22.0)
        val signer = BtcFixtures.signerOf(account, PairFixtures.seed)
        val cancelReview = signer.review(cancel.psbt)
        assertNotNull(BtcCancelShape.of(signer.review(sendPlan.psbt), cancelReview))
        val own = cancelReview.warnings().filter {
            it is BtcWarning.HighFeeRate || it is BtcWarning.HighFeeShare || it is BtcWarning.DustOutputs || it is BtcWarning.LockTime || it is BtcWarning.RelativeLock
        }
        assertEquals(emptyList(), own)
    }

    @Test
    fun aPlanRefusalShowsOnlyTheOwnersWordsOfTheCancelsOwnChecks() {
        val fallback = "The send could not be prepared. Try again."
        for (words in listOf(BtcCancel.CONFIRMED, BELOW_DUST_WORDS)) {
            assertEquals(words, BtcCancel.notice(IllegalArgumentException(words), fallback))
        }
        assertEquals(fallback, BtcCancel.notice(IllegalArgumentException("The send does not hold its amount."), fallback))
        assertEquals(fallback, BtcCancel.notice(IllegalStateException(BELOW_DUST_WORDS), fallback))
    }

    /** A recipient whose only name looks like part of an address: the review's recipient line names its address alone and says why (#3437). */
    @Test
    fun aRecipientWhoseOnlyNameLooksLikeAnAddressIsNamedByItsAddressAndTheReviewSaysWhy() {
        val send = attempt()
        val cancel = BtcCancel.plan(watch, spendable, listOf(send), 22.0)
        val notes = AddressNotes(null, AddressBookEntry("entry", checkNotNull(send.recipient), "0x71C7656EC7ab88b098defB751B7401B5f6d8976F", null))
        val copy = BtcCancel.copyOf(cancel, listOf(send), SendAccountName("Savings", "Savings"), notes, "Bitcoin Testnet4")
        assertEquals("$ADDRESS_LIKE_NAME_REASON\nTo ${groupAddress(copy.recipient)}", copy.sendTo)
        val plain = BtcCancel.copyOf(cancel, listOf(send), SendAccountName("Savings", "Savings"), notes.copy(entry = notes.entry?.copy(name = "Lena")), "Bitcoin Testnet4")
        assertEquals("To ${groupAddress(plain.recipient)} · ${isolated("Lena")}", plain.sendTo)
        val standIn = BtcCancel.copyOf(cancel, listOf(send), SendAccountName("Savings", "Savings"), notes.copy(internal = InternalAccount("Lena", "Savings 1", null)), "Bitcoin Testnet4")
        assertEquals("$ADDRESS_LIKE_NAME_REASON\nTo ${groupAddress(standIn.recipient)} · ${isolated("Lena")}", standIn.sendTo)
    }
}
