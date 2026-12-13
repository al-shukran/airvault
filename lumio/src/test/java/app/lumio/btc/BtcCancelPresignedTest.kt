package app.lumio.btc

import app.airvault.chains.bitcoin.signer.BtcCancelShape
import app.airvault.chains.bitcoin.signer.BtcParsedScripts
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.wallet.WalletKeyAccess
import app.lumio.data.provider.ProviderError
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.refusedCancelsOf
import app.lumio.pair.PairFixtures
import app.lumio.send.SendAccountName
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.registry.CryptoPSBT
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.psbt.Psbt
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The cancel Lensly signs together with a Bitcoin send (#2806 T6, Lumio half), with no network: Lumio puts it in the request only when the paired Lensly
 * announced the feature, Lensly's own cancel rule (#3233, BtcCancelShape) reads and signs it, Lumio keeps it only when the answer carries it signed, and
 * Cancel uses the stored cancel only while the send has its one attempt, its coins are pending and the stored fee meets the replacement minimum.
 */
class BtcCancelPresignedTest {
    private val testnet4 = BtcNetwork.TESTNET4
    private val account = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT)
    private val watch = account.watchOnly()
    private val other = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)
    private val first = BtcCoin(BtcFixtures.funding(account, 0, 0, 40_000_000, 1), 0, 0, 0)
    private val second = BtcCoin(BtcFixtures.funding(account, 0, 1, 35_000_000, 2), 0, 0, 1)
    private val keys = WalletKeyAccess(PairFixtures.seed)
    private val signer = BtcFixtures.signerOf(account, PairFixtures.seed)

    /** The send: 0.73 BTC from both coins at 3 sat/vB, with change. */
    private val send = BtcSend.plan(watch, BtcSpendable(listOf(first, second), nextChangeIndex = 0), other, 73_000_000, 3.0)

    private fun urOf(psbt: Psbt): UR = CryptoPSBT(Psbt.write(psbt).toByteArray()).toUR()

    /** Lensly's answer to [request] as BitcoinSigner.sign makes it (#3233): the signed send, with the signed cancel under the cancel key. */
    private fun lenslyAnswer(request: Psbt): Psbt {
        val read = checkNotNull(BtcCancelShape.read(request)) { "Lensly reads the cancel of the request" }
        val signedSend = signer.sign(request, BtcParsedScripts.of(request), keys)
        val signedCancel = signer.sign(read.psbt, read.scripts, keys)
        return BtcCancelShape.answerWith(signedSend.psbt, BtcCancelShape.signedTransactionOf(signedCancel.psbt))
    }

    private fun attemptOf(
        cancel: BtcSignedCancel?,
        feeSats: Long? = null,
        kind: AttemptKind = AttemptKind.SEND,
        index: Int = 0,
        plan: BtcSendPlan = send,
    ) = SendAttempt(
        index = index,
        kind = kind,
        txid = plan.tx.txid.toString(),
        plannedFee = BigInteger.valueOf(feeSats ?: plan.feeSats),
        sentAtMs = 1_000L,
        status = AttemptStatus.PENDING,
        chain = "bitcoin:testnet4",
        slot = AttemptSlot.Bitcoin(plan.coins.map(::outpointOf)),
        amount = BigInteger.valueOf(plan.amountSats),
        recipient = other,
        feeDetail = AttemptFeeDetail.Bitcoin(plan.vsize),
        sendId = plan.sendId,
        presignedCancel = cancel?.let(BtcCancel::presignedCancelOf),
    )

    private val pool = BtcSpendable(emptyList(), nextChangeIndex = 1, heldByPendingSend = true, pendingCoins = mapOf(send.tx.txid.toString() to send.coins))

    private fun signedCancel(): BtcSignedCancel {
        val cancel = checkNotNull(BtcCancel.presigned(send, 0, 11.0, signsCancel = true))
        return checkNotNull(BtcCancel.signedCancel(cancel, urOf(lenslyAnswer(BtcCancel.requestOf(send, cancel))), 5_000L))
    }

    @Test
    fun aPairingThatDidNotAnnounceTheCancelSendsTodaysRequestBytes() {
        // A wallet paired before the update (or with a Lensly 1.3.0) has signsCancel false: no cancel, and the request is the send's PSBT byte for byte.
        assertNull(BtcCancel.presigned(send, 0, 11.0, signsCancel = false))
        assertContentEquals(Psbt.write(send.psbt).toByteArray(), Psbt.write(BtcCancel.requestOf(send, null)).toByteArray())
        assertFalse(BtcCancelShape.carries(BtcCancel.requestOf(send, null)))
        // A replacement's cancel would never be used (Cancel uses the stored cancel only for a send with one attempt), so none is asked for.
        val replacing = BtcSend.plan(watch, pool, other, 73_000_000, 6.0, null, attemptOf(null))
        assertNull(BtcCancel.presigned(replacing, 1, 11.0, signsCancel = true))
    }

    @Test
    fun withTheFeatureTheRequestCarriesTheCancelThatLenslysRuleTakesAndSigns() {
        val cancel = assertNotNull(BtcCancel.presigned(send, 0, 11.0, signsCancel = true))
        // The cancel of flow A, at send time: every coin of the send in order, one output to the account's change, the Fast stop raised to the minimum.
        assertEquals(send.tx.txIn.map { it.outPoint }, cancel.tx.txIn.map { it.outPoint })
        assertEquals(watch.changeAddress(0), cancel.recipient)
        assertEquals(send.inputSats - cancel.feeSats, cancel.tx.txOut.single().amount.sat)
        assertEquals(22.0, cancel.feeRateSatPerVb, "the Fast stop of 11 sat/vB")
        assertTrue(cancel.feeSats >= send.feeSats + cancel.vsize, "the send's fee plus 1 sat/vB of the cancel's size")
        assertEquals(send.sendId, cancel.sendId)

        val request = BtcCancel.requestOf(send, cancel)
        assertTrue(BtcCancelShape.carries(request))
        val read = assertNotNull(BtcCancelShape.read(request), "Lensly reads the cancel")
        assertNotNull(BtcCancelShape.of(signer.review(request), signer.review(read.psbt, read.scripts)), "Lensly takes it as the cancel of its send")

        val ur = urOf(lenslyAnswer(request))
        // The send itself is accepted as before, and the answer's cancel is the cancel, signed.
        BtcSend.signed(send, ur)
        val signed = assertNotNull(BtcCancel.signedCancel(cancel, ur, 5_000L))
        assertEquals(cancel.tx.txid, signed.tx.txid)
        assertTrue(BtcFixtures.verifies(signed.tx, send.coins.map { it.previous.txOut[it.vout] }))
        assertEquals(5_000L, BtcCancel.presignedCancelOf(signed).signedAtMs)
    }

    /** #3810: the cancel is priced from the rate the review shows, so a high rate must not take it away from a send whose coins cannot pay its Fast stop. */
    @Test
    fun coinsThatCannotPayTheFastStopStillGetACancelThatReplacesTheSend() {
        val small = BtcCoin(BtcFixtures.funding(account, 0, 0, 20_000, 3), 0, 0, 0)
        val dear = BtcSend.plan(watch, BtcSpendable(listOf(small), nextChangeIndex = 0), other, 5_000, 100.0)

        val cancel = assertNotNull(BtcCancel.presigned(dear, 0, dear.feeRateSatPerVb, signsCancel = true))

        assertEquals(546L, cancel.amountSats, "the dust limit is left")
        assertEquals(dear.inputSats - 546L, cancel.feeSats)
        assertTrue(cancel.feeSats < 200 * cancel.vsize, "under the Fast stop of 100 sat/vB, which the coins cannot pay")
        assertTrue(cancel.feeSats >= dear.feeSats + cancel.vsize, "it still replaces the send")
    }

    @Test
    fun aReplyWithoutTheSignedCancelStoresNoCancelAndTheSendStillGoesOut() {
        val cancel = checkNotNull(BtcCancel.presigned(send, 0, 11.0, signsCancel = true))
        val request = BtcCancel.requestOf(send, cancel)
        // A Lensly that signs only the send answers with the request's unsigned cancel still in place: it is not signed, so none is kept.
        val sendOnly = signer.sign(request, BtcParsedScripts.of(request), keys).psbt
        BtcSend.signed(send, urOf(sendOnly))
        assertNull(BtcCancel.signedCancel(cancel, urOf(sendOnly), 5_000L))
        // An answer with no cancel key keeps none either.
        val bare = sendOnly.copy(global = sendOnly.global.copy(unknown = sendOnly.global.unknown.filterNot { it.key == BtcCancelShape.KEY }))
        BtcSend.signed(send, urOf(bare))
        assertNull(BtcCancel.signedCancel(cancel, urOf(bare), 5_000L))
        // A signed transaction that is not the cancel Lumio built (another output amount) is not kept, though its signatures are Lensly's own.
        val answer = lenslyAnswer(request)
        val tx = Transaction.read(answer.global.unknown.single { it.key == BtcCancelShape.KEY }.value.toByteArray())
        val other = tx.copy(txOut = listOf(tx.txOut.single().copy(amount = Satoshi(tx.txOut.single().amount.sat - 1))))
        assertNull(BtcCancel.signedCancel(cancel.withTx(other), urOf(BtcCancelShape.answerWith(answer, other)), 5_000L))
        assertNull(BtcCancel.signedCancel(cancel, urOf(BtcCancelShape.answerWith(answer, other)), 5_000L))
    }

    /**
     * PR #3265 review (lane A, finding 2): a cancel that Lensly signed validly but with another version, lock time or input sequence than the cancel Lumio
     * built is not that cancel, and is not kept. Each variant is signed for itself, so only the identity check can refuse it.
     */
    @Test
    fun aSignedCancelWithAnotherVersionLockTimeOrSequenceIsNotKept() {
        val cancel = checkNotNull(BtcCancel.presigned(send, 0, 11.0, signsCancel = true))
        val answer = lenslyAnswer(BtcCancel.requestOf(send, cancel))
        val unsigned = cancel.tx
        val variants = listOf(
            "version" to unsigned.copy(version = unsigned.version + 1),
            "lock time" to unsigned.copy(lockTime = unsigned.lockTime + 1),
            "sequence" to unsigned.copy(txIn = unsigned.txIn.mapIndexed { i, input -> if (i == 0) input.copy(sequence = input.sequence - 1) else input }),
        )
        for ((name, variant) in variants) {
            val plan = cancel.withTx(variant)
            val tx = BtcCancelShape.signedTransactionOf(signer.sign(plan.psbt, BtcParsedScripts.of(plan.psbt), keys).psbt)
            val ur = urOf(BtcCancelShape.answerWith(answer, tx))
            assertNotNull(BtcCancel.signedCancel(plan, ur, 5_000L), "$name: the variant's signatures are valid for the variant")
            assertNull(BtcCancel.signedCancel(cancel, ur, 5_000L), "$name: not the cancel Lumio built")
        }
    }

    /** [this] with [tx]'s outputs, unsigned, so only the signatures can refuse it. */
    private fun BtcSendPlan.withTx(tx: Transaction): BtcSendPlan {
        val unsigned = tx.copy(txIn = tx.txIn.map { it.copy(signatureScript = fr.acinq.bitcoin.ByteVector.empty, witness = fr.acinq.bitcoin.ScriptWitness.empty) })
        return BtcSendPlan(network, account, recipient, amountSats, feeRateSatPerVb, coins, changeIndex, changeSats, feeSats, vsize, psbt.copy(global = psbt.global.copy(tx = unsigned)), sendId)
    }

    @Test
    fun theStoredCancelIsUsedOnlyWithOneAttemptPendingCoinsAndAFeeAtTheMinimum() {
        val signed = signedCancel()
        val stored = assertNotNull(BtcCancel.stored(watch, pool, listOf(attemptOf(signed))))
        assertEquals(signed.tx.txid, stored.tx.txid)
        assertEquals(watch.changeAddress(0), stored.plan.recipient)
        assertEquals(signed.plan.feeSats, stored.plan.feeSats)
        assertEquals(send.sendId, stored.plan.sendId)
        assertEquals(5_000L, stored.signedAtMs)

        // No cancel kept, a second attempt (after a Replace), or coins no longer pending: flow A.
        assertNull(BtcCancel.stored(watch, pool, listOf(attemptOf(null))))
        assertNull(BtcCancel.stored(watch, pool, listOf(attemptOf(signed), attemptOf(null, kind = AttemptKind.REPLACE, index = 1))))
        assertNull(BtcCancel.stored(watch, BtcSpendable(emptyList(), nextChangeIndex = 1), listOf(attemptOf(signed))))
        // #3457: a send no unconfirmed transaction holds, whose coins are still unspent, can still confirm: its stored cancel still takes its place.
        assertEquals(signed.tx.txid, assertNotNull(BtcCancel.stored(watch, BtcSpendable(send.coins, nextChangeIndex = 1), listOf(attemptOf(signed)))).tx.txid)
        // A send whose fee the stored cancel no longer replaces.
        assertNull(BtcCancel.stored(watch, pool, listOf(attemptOf(signed, feeSats = signed.plan.feeSats))))
        // Bytes whose signature no longer verifies.
        val raw = BtcCancel.presignedCancelOf(signed).raw
        val broken = raw.substring(0, raw.length - 20) + (if (raw[raw.length - 20] == '0') "1" else "0") + raw.substring(raw.length - 19)
        val tampered = attemptOf(signed).copy(presignedCancel = BtcCancel.presignedCancelOf(signed).copy(raw = broken))
        assertNull(BtcCancel.stored(watch, pool, listOf(tampered)))
    }

    /**
     * #3294: Lensly's signatures are deterministic, so after the node refused the stored cancel, a cancel planned again at the same rate to the same change
     * address would be the refused bytes. The refused bytes stay with the send's attempt, and the cancel planned again pays 1 sat more.
     */
    @Test
    fun aCancelPlannedAfterTheNodeRefusedTheStoredOneIsNeverTheRefusedBytes() {
        val signed = signedCancel()
        val attempts = listOf(attemptOf(null).copy(refusedCancels = listOf(BtcCancel.presignedCancelOf(signed).raw)))
        val sameChange = BtcSpendable(emptyList(), nextChangeIndex = 0, heldByPendingSend = true, pendingCoins = pool.pendingCoins)
        val again = BtcCancel.plan(watch, sameChange, attempts, signed.plan.feeRateSatPerVb)
        assertEquals(signed.tx.txid, again.tx.txid, "at the same rate and change address the plan is the refused transaction")

        val refused = refusedCancelsOf(attempts)
        val next = BtcCancel.unlike(again, refused)
        assertNotEquals(signed.tx.txid, next.tx.txid, "Lensly is never asked for the refused transaction again")
        assertEquals(again.feeSats + 1, next.feeSats)
        assertEquals(again.amountSats - 1, next.tx.txOut.single().amount.sat)
        assertEquals(again.tx.txIn, next.tx.txIn)
        assertEquals(again.tx.txOut.single().publicKeyScript, next.tx.txOut.single().publicKeyScript)
        assertSame(again, BtcCancel.unlike(again, emptyList()))
        assertSame(next, BtcCancel.unlike(next, refused))
    }

    @Test
    fun theStoredCancelIsLowWhenTheNormalStopIsAboveItsRate() {
        val stored = checkNotNull(BtcCancel.stored(watch, pool, listOf(attemptOf(signedCancel()))))
        val rate = stored.plan.feeSats.toDouble() / stored.plan.vsize
        assertFalse(BtcCancel.isLow(stored.plan, kotlin.math.floor(rate)))
        assertTrue(BtcCancel.isLow(stored.plan, kotlin.math.floor(rate) + 1))
    }

    /**
     * PR #3265 review (lane A finding 4, lane B finding 4; Decision 2026-12-10): the low-fee sentence shows only when the blocks rate it prints is above the
     * cancel's rate it prints, so it never reads "about 22 sat/vB now, above this cancel's 22 sat/vB".
     */
    @Test
    fun theLowFeeSentenceShowsOnlyWhenThePrintedBlocksRateIsAboveThePrintedCancelRate() {
        val attempts = listOf(attemptOf(signedCancel()))
        val stored = checkNotNull(BtcCancel.stored(watch, pool, attempts))
        val rate = stored.plan.feeSats.toDouble() / stored.plan.vsize
        val sentence = Regex("""about ([0-9.]+) sat/vB now, above this cancel's ([0-9.]+) sat/vB""")
        var lows = 0
        for (step in -300..300) {
            val copy = BtcCancel.copyOf(stored.plan, attempts, SendAccountName("Savings", null), null, "Bitcoin Testnet4", 0L, rate + step / 100.0)
            if (!copy.low) continue
            lows++
            val (blocks, cancelRate) = assertNotNull(sentence.find(copy.lowBody), copy.lowBody).destructured
            assertTrue(blocks.toDouble() > cancelRate.toDouble(), copy.lowBody)
        }
        assertTrue(lows > 0, "some Normal stops above the cancel's rate make it low")
    }

    /**
     * PR #3265 review (lane B, finding 3), refuted: the cancel's size is planned for the largest standard signature (BtcFeeRate: a 72-byte low-S DER signature
     * with its sighash byte, a 65-byte Schnorr one), and a larger one fails the standard script flags, so a signed cancel is never larger than planned. A cancel
     * whose rate the replacement minimum sets stays usable once signed, over many signatures of either length.
     */
    @Test
    fun aCancelAtTheReplacementMinimumStaysUsableOnceSigned() {
        repeat(40) { i ->
            val dear = BtcSend.plan(watch, BtcSpendable(listOf(first, second), nextChangeIndex = 0), other, 73_000_000L + i, 200.0)
            val cancel = checkNotNull(BtcCancel.presigned(dear, 0, 11.0, signsCancel = true))
            assertTrue(cancel.feeRateSatPerVb > 22.0, "the replacement minimum, not the Fast stop, sets the rate")
            val signed = checkNotNull(BtcCancel.signedCancel(cancel, urOf(lenslyAnswer(BtcCancel.requestOf(dear, cancel))), 5_000L))
            assertTrue((signed.tx.weight().toLong() + 3) / 4 <= cancel.vsize, "signed size within the planned size")
            val held = BtcSpendable(emptyList(), nextChangeIndex = 1, heldByPendingSend = true, pendingCoins = mapOf(dear.tx.txid.toString() to dear.coins))
            assertNotNull(BtcCancel.stored(watch, held, listOf(attemptOf(signed, plan = dear))), "the stored cancel meets the minimum")
        }
    }

    @Test
    fun onlyTheNodesOwnRefusalIsFinalForTheStoredCancel() {
        assertFalse(BtcCancel.storedFailure(ProviderError.BroadcastRefused(), unknown = false).retryable)
        // After an unknown outcome the bytes may be on the network; a rejected key or an unreachable server says nothing about the bytes.
        assertTrue(BtcCancel.storedFailure(ProviderError.BroadcastRefused(), unknown = true).retryable)
        assertTrue(BtcCancel.storedFailure(ProviderError.Fatal("The provider rejected the request."), unknown = false).retryable)
        assertTrue(BtcCancel.storedFailure(ProviderError.Transient(), unknown = false).retryable)
    }
}
