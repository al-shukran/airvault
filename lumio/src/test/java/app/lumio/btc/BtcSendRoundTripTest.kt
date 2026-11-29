package app.lumio.btc

import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.airvault.chains.bitcoin.signer.BtcPsbt
import app.airvault.chains.bitcoin.signer.BtcReview
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.airvault.chains.bitcoin.signer.toReview
import app.airvault.core.model.Approval
import app.airvault.core.model.ChainId
import app.airvault.core.model.Danger
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.lensly.core.btc.ScriptType
import app.lumio.pair.PairFixtures
import com.sparrowwallet.hummingbird.UR
import com.sparrowwallet.hummingbird.URDecoder
import com.sparrowwallet.hummingbird.UREncoder
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.psbt.Input
import fr.acinq.bitcoin.psbt.Psbt
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The Lumio request, Lensly's signature and Lumio's finalization, end to end: each Script Type's request is reviewed and signed by the
 * Lensly signer from :shared with the test seed, and the answer is finalized into a transaction the interpreter accepts.
 */
class BtcSendRoundTripTest {
    private val testnet4 = BtcNetwork.TESTNET4

    /** The account of [type] on testnet4 with the test seed, and a coin of 100,000 sat at its receive address 0. */
    private fun funded(type: ScriptType): Pair<BtcAccount, BtcCoin> {
        val account = BtcAccount.fromSeed(PairFixtures.seed, testnet4, type)
        return account to BtcCoin(BtcFixtures.funding(account, 0, 0, 100_000L), 0, 0, 0)
    }

    /** A request of [amount] from [coin] to receive address 5 of account 1, with change to change address 0, at 2 sat/vB. */
    private fun planOf(account: BtcAccount, coin: BtcCoin, amount: Long = 30_000L): BtcSendPlan {
        val recipient = BtcAccount.fromSeed(PairFixtures.seed, testnet4, account.scriptType, accountIndex = 1).receiveAddress(5)
        return BtcSend.plan(account.watchOnly(), BtcSpendable(listOf(coin), nextChangeIndex = 0), recipient, amount, 2.0)
    }

    @Test
    fun everyScriptTypeIsSignedByLenslyAndFinalizedToATransactionTheInterpreterAccepts() {
        for (type in ScriptType.entries) {
            val (account, coin) = funded(type)
            val plan = planOf(account, coin)
            assertTrue(BtcPsbt.hasCompanionMarker(plan.psbt), type.name)

            val answer = URDecoder.decode(BtcFixtures.signerOf(account, PairFixtures.seed).sign(plan.psbt).ur)
            val tx = BtcSend.signed(plan, answer)
            val prevouts = listOf(coin.previous.txOut[0])
            assertTrue(BtcFixtures.verifies(tx, prevouts), "${type.name}: the interpreter rejects the signed transaction")
            assertEquals(plan.tx.txOut, tx.txOut, type.name)
            assertEquals(plan.tx.txIn.map { it.outPoint }, tx.txIn.map { it.outPoint }, type.name)
            assertEquals(plan.inputSats - plan.tx.txOut.sumOf { it.amount.sat }, plan.feeSats, type.name)

            // Lensly's own review reads the request as the plan made it: verified amounts, the same fee, and the change it expects.
            val review = BtcFixtures.signerOf(account, PairFixtures.seed).review(plan.psbt)
            assertTrue(review.allInputsVerified, type.name)
            assertEquals(plan.feeSats, review.feeSats, type.name)
            assertEquals(plan.changeIndex, review.outputs.single { it.isOwnChange }.changeIndex, type.name)
            assertEquals(plan.recipient, review.outputs[0].address, type.name)

            // Negative control: an output changed after signing fails the interpreter, so the check above means something.
            val tampered = tx.copy(txOut = tx.txOut.mapIndexed { i, out -> if (i == 0) out.copy(amount = Satoshi(out.amount.sat + 1)) else out })
            assertFalse(BtcFixtures.verifies(tampered, prevouts), "${type.name}: a changed output still verifies")
        }
    }

    /** Lensly's review of [request] as the app shows it: testnet4, Native Segwit, and the account's first receive address as the sender. */
    private fun reviewOf(request: BtcReview, account: BtcAccount): Review = request.toReview(
        chain = ChainId("bip122:00000000da84f2bafbbc53dee25a72ae"),
        network = NetworkLabel(name = "Bitcoin Testnet4", testnet = true, detail = null),
        scriptType = "Native Segwit P2WPKH",
        from = account.receiveAddress(0),
    )

    @Test
    fun aMarkedInputIsMarkedInTheRequestKeptBySigningAndReachesLenslyAsADanger() {
        val (account, coin) = funded(ScriptType.NATIVE_SEGWIT)
        val plan = planOf(account, BtcCoin(coin.previous, 0, 0, 0, riskMarked = true))
        assertEquals(listOf(BtcPsbt.RISK_MARK), plan.psbt.inputs.single().unknown)

        val signer = BtcFixtures.signerOf(account, PairFixtures.seed)
        val review = reviewOf(signer.review(plan.psbt), account)
        assertEquals(Danger.DANGER, review.warnings.single { it.code == "bitcoin.risk-marked" }.level)
        assertNull(Approval.of(review, emptySet(), ByteArray(0)), "the owner ticks the mark before the request signs")

        val answer = URDecoder.decode(signer.sign(plan.psbt).ur)
        assertEquals(listOf(BtcPsbt.RISK_MARK), BtcPsbt.fromUr(answer).inputs.single().unknown)
        assertTrue(BtcFixtures.verifies(BtcSend.signed(plan, answer), listOf(coin.previous.txOut[0])))
    }

    @Test
    fun anUnmarkedInputIsOnlyACautionForLensly() {
        val (account, coin) = funded(ScriptType.NATIVE_SEGWIT)
        val plan = planOf(account, coin)
        assertEquals(emptyList(), plan.psbt.inputs.single().unknown)
        val review = reviewOf(BtcFixtures.signerOf(account, PairFixtures.seed).review(plan.psbt), account)
        assertTrue(review.warnings.none { it.level == Danger.DANGER })
        assertTrue(review.warnings.any { it.code == "bitcoin.risk-unchecked" && it.level == Danger.CAUTION })
    }

    @Test
    fun aSignedAnswerForAnotherRequestIsRefused() {
        val (account, coin) = funded(ScriptType.NATIVE_SEGWIT)
        val plan = planOf(account, coin, amount = 30_000L)
        val other = planOf(account, coin, amount = 31_000L)
        val answer = URDecoder.decode(BtcFixtures.signerOf(account, PairFixtures.seed).sign(other.psbt).ur)
        val refusal = assertFailsWith<IllegalArgumentException> { BtcSend.signed(plan, answer) }
        assertEquals("This signature is for a different transaction.", refusal.message)
    }

    /** [psbt] with the previous output of its one input replaced by [previous], as a wallet that states that output would send it. */
    private fun withPreviousOutput(psbt: Psbt, previous: TxOut): Psbt = psbt.copy(
        inputs = psbt.inputs.map { input -> (input as Input.WitnessInput.PartiallySignedWitnessInput).copy(txOut = previous) },
    )

    /**
     * A signature over a previous output that states another amount than the coin does. The unsigned transaction is the plan's, and the
     * signature verifies under the stated output, so Lumio must refuse it before it finalizes the answer.
     */
    @Test
    fun aSignatureOverAPreviousOutputOfAnotherAmountIsRefused() {
        val (account, coin) = funded(ScriptType.NATIVE_SEGWIT)
        val plan = planOf(account, coin)
        val real = coin.previous.txOut[0]
        val request = BtcFixtures.psbt(listOf(BtcFixtures.Spend(coin.previous, account, 0, 0)), plan.tx.txOut, withPreviousTransaction = false)
        val forged = withPreviousOutput(request, TxOut(Satoshi(real.amount.sat + 1), real.publicKeyScript))
        val signer = BtcFixtures.signerOf(account, PairFixtures.seed, inputPolicy = InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING)
        // The owner ticks the unverified amounts, as the review asks, before Lensly signs an amount it cannot check.
        val answer = URDecoder.decode(signer.sign(forged, unverifiedAmountsConfirmed = true).ur)

        val refusal = assertFailsWith<IllegalArgumentException> { BtcSend.signed(plan, answer) }
        assertEquals("This signature is for a different transaction.", refusal.message)
    }

    /**
     * A signature by a key of another account over the script of that account, on the coin the plan spends. The signature verifies under the
     * stated output, but the key is not the stored account's, so Lumio must refuse it.
     */
    @Test
    fun aSignatureByAnotherAccountOverItsOwnScriptOnThePlannedCoinIsRefused() {
        val (account, coin) = funded(ScriptType.NATIVE_SEGWIT)
        val plan = planOf(account, coin)
        val other = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1)
        val real = coin.previous.txOut[0]
        val otherScript = BtcFixtures.funding(other, 0, 0, real.amount.sat).txOut[0].publicKeyScript
        val request = BtcFixtures.psbt(listOf(BtcFixtures.Spend(coin.previous, other, 0, 0)), plan.tx.txOut, withPreviousTransaction = false)
        val forged = withPreviousOutput(request, TxOut(real.amount, otherScript))
        val signer = BtcFixtures.signerOf(other, PairFixtures.seed, inputPolicy = InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING)
        // The owner ticks the unverified amounts, as the review asks, before Lensly signs an amount it cannot check.
        val answer = URDecoder.decode(signer.sign(forged, unverifiedAmountsConfirmed = true).ur)

        val refusal = assertFailsWith<IllegalArgumentException> { BtcSend.signed(plan, answer) }
        assertEquals("This signature is for a different transaction.", refusal.message)
    }

    @Test
    fun anUnsignedRequestIsRefusedAsAnAnswer() {
        val (account, coin) = funded(ScriptType.NATIVE_SEGWIT)
        val plan = planOf(account, coin)
        assertFailsWith<IllegalArgumentException> { BtcSend.signed(plan, URDecoder.decode(BtcPsbt.encodeUr(plan.psbt))) }
    }

    private val pairingCases = 200

    /**
     * P4 for Lumio's Bitcoin answer. The answer is accepted only when its inputs spend the stored account's coin under the request the plan made. For
     * every seed the answer is signed by another account over that account's own script on the planned coin, or it answers another request. Each is refused.
     */
    @Test
    fun aSignatureWithoutItsPairingIsRefusedForEverySeed() {
        val (account, coin) = funded(ScriptType.NATIVE_SEGWIT)
        val plan = planOf(account, coin)
        val real = coin.previous.txOut[0]
        for (seed in 0 until pairingCases) {
            val random = Random(seed)
            val other = BtcAccount.fromSeed(PairFixtures.seed, testnet4, ScriptType.NATIVE_SEGWIT, accountIndex = 1 + random.nextInt(3))
            val otherScript = BtcFixtures.funding(other, 0, 0, real.amount.sat).txOut[0].publicKeyScript
            val request = BtcFixtures.psbt(listOf(BtcFixtures.Spend(coin.previous, other, 0, 0)), plan.tx.txOut, withPreviousTransaction = false)
            val forged = withPreviousOutput(request, TxOut(real.amount, otherScript))
            val otherSigner = BtcFixtures.signerOf(other, PairFixtures.seed, inputPolicy = InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING)
            val anotherAccount = URDecoder.decode(otherSigner.sign(forged, unverifiedAmountsConfirmed = true).ur)
            val anotherRequest = planOf(account, coin, amount = 30_000L + 1 + random.nextInt(5_000))
            val answerToAnotherRequest = URDecoder.decode(BtcFixtures.signerOf(account, PairFixtures.seed).sign(anotherRequest.psbt).ur)
            try {
                for ((case, answer) in listOf("another account" to anotherAccount, "another request" to answerToAnotherRequest)) {
                    val refusal = assertFailsWith<IllegalArgumentException>(case) { BtcSend.signed(plan, answer) }
                    assertEquals("This signature is for a different transaction.", refusal.message, case)
                }
            } catch (failure: AssertionError) {
                throw AssertionError("The pairing property failed at seed $seed: ${failure.message}", failure)
            }
        }
    }

    /** The unaltered answer of the stored account, for the plan's own request, is accepted and finalizes, so the property above is not vacuous. */
    @Test
    fun theUnalteredAnswerOfItsPairingIsAcceptedAsTheControl() {
        val (account, coin) = funded(ScriptType.NATIVE_SEGWIT)
        val plan = planOf(account, coin)
        val answer = URDecoder.decode(BtcFixtures.signerOf(account, PairFixtures.seed).sign(plan.psbt).ur)
        assertTrue(BtcFixtures.verifies(BtcSend.signed(plan, answer), listOf(coin.previous.txOut[0])))
    }

    @Test
    fun aUrThatIsNotAPsbtIsRefused() {
        val (account, coin) = funded(ScriptType.NATIVE_SEGWIT)
        val plan = planOf(account, coin)
        val other = UREncoder.encode(UR("eth-signature", byteArrayOf(0x01, 0x02)))
        val refusal = assertFailsWith<IllegalArgumentException> {
            BtcSend.signed(plan, URDecoder.decode(other))
        }
        assertEquals("This code is not a signed request from Lensly.", refusal.message)
    }
}
