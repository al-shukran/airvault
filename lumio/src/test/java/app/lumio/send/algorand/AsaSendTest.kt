package app.lumio.send.algorand

import app.airvault.chains.algorand.AssetTransfer
import app.airvault.chains.algorand.signer.AlgoTxnDecoder
import app.airvault.chains.algorand.signer.AlgorandRequestCheck
import app.airvault.chains.algorand.signer.AlgorandWarning
import app.airvault.chains.algorand.signer.ORDINARY_LEASE_WINDOW_ROUNDS
import app.airvault.chains.algorand.signer.toReview
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.core.algorand.AlgoTxnEncoder
import app.lensly.core.wallet.toHex
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.AsaHolding
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.tx.AttemptSlot
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test

/** The plan of an asset send and of an asset opt-in: the rules the network applies, and the bytes Lensly is asked to sign. */
class AsaSendTest {
    private val signer = ByteArray(32) { 9 }
    private val recipient = ByteArray(32) { 8 }
    private val usdc = 10458941UL
    private val params = AlgorandSuggestedParams(
        genesisId = "testnet-v1.0",
        genesisHash = ByteArray(32) { 1 },
        lastRound = 50_000_000L,
        feePerByte = 0L,
        minFee = 1_000L,
    )

    /** The ALGO that a transfer costs: the fee, which is the minimum fee here, and the minimum balance that must stay. */
    private val transferFunds = AlgorandFunds(BigInteger.valueOf(1_000L + AlgorandSend.MIN_BALANCE), params)
    private val optInFunds = AlgorandFunds(BigInteger.valueOf(1_000L + AlgorandSend.MIN_BALANCE + ASSET_MIN_BALANCE), params)

    private fun transfer(
        funds: AlgorandFunds = transferFunds,
        amount: BigInteger = BigInteger("2500000"),
        held: BigInteger = BigInteger("3000000"),
        optedIn: Boolean = true,
    ): AsaSendPlan = AsaSend.plan(
        network = ALGORAND_TESTNET,
        funds = funds,
        fingerprint = 1L,
        accountIndex = 0,
        signer = signer,
        to = recipient,
        assetId = usdc,
        amount = amount,
        held = held,
        recipientOptedIn = optedIn,
    )

    @Test
    fun theAssetTemplateRefusesAnAmountAboveTheSignedRange() {
        val limit = BigInteger.valueOf(Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE.toULong(), AsaSend.template(params, signer, recipient, usdc, limit, fee = 0UL, lease = ByteArray(32)).amount)
        val outside = listOf(BigInteger.valueOf(-1), limit + BigInteger.ONE, BigInteger.ONE.shiftLeft(64), BigInteger.ONE.shiftLeft(64) + BigInteger.valueOf(1_000L))
        for (amount in outside) {
            assertFailsWith<IllegalArgumentException>("$amount") { AsaSend.template(params, signer, recipient, usdc, amount, fee = 0UL, lease = ByteArray(32)) }
        }
    }

    @Test
    fun aTransferToAnOptedInRecipientIsTheAssetTransferOfThePlanWithTheMinimumFee() {
        val plan = transfer()

        val expected = AssetTransfer(
            sender = signer,
            fee = 1_000UL,
            firstValid = 50_000_000UL,
            lastValid = 50_001_000UL,
            genesisId = "testnet-v1.0",
            genesisHash = ByteArray(32) { 1 },
            note = ByteArray(0),
            lease = plan.lease,
            group = null,
            rekeyTo = null,
            assetId = usdc,
            amount = 2_500_000UL,
            receiver = recipient,
            closeTo = null,
            assetSender = null,
        )
        assertContentEquals(AlgoTxnEncoder.encodeAssetTransfer(expected), plan.txnBytes)
        assertEquals(BigInteger.valueOf(1_000L), plan.fee)
        assertEquals(usdc, plan.assetId)
        assertIs<AssetTransfer>(AlgoTxnDecoder.decode(plan.txnBytes))
    }

    /** #2796: an asset send and an opt-in each carry their own 32-byte lease, which the transaction that Lensly signs holds. */
    @Test
    fun anAssetSendAndAnOptInEachCarryA32ByteLeaseThatTheSignedTransactionHolds() {
        val plans = listOf(transfer(), AsaSend.optIn(ALGORAND_TESTNET, optInFunds, fingerprint = 1L, accountIndex = 0, signer = signer, assetId = usdc))
        for (plan in plans) {
            val lease = checkNotNull(plan.lease) { "the asset send carries a lease" }
            assertEquals(32, lease.size)
            assertContentEquals(lease, (AlgoTxnDecoder.decode(plan.txnBytes) as AssetTransfer).lease, "the encoded lx is the plan's lease")
            assertEquals(AttemptSlot.Algorand(lease.toHex(), 50_000_000L, 50_001_000L), AlgorandSend.attemptSlot(plan))
        }
    }

    @Test
    fun twoAssetSendsPreparedInARowHaveDifferentLeases() {
        assertTrue(!checkNotNull(transfer().lease).contentEquals(checkNotNull(transfer().lease)), "each asset send gets a new lease")
    }

    @Test
    fun theAssetFeeCoversTheSignedSizeWithTheLease() {
        val costly = AlgorandFunds(BigInteger.valueOf(10_000_000L), params.copy(feePerByte = 10L))

        val plan = transfer(funds = costly)

        assertEquals(32, (AlgoTxnDecoder.decode(plan.txnBytes) as AssetTransfer).lease?.size, "the measured transaction holds the lease")
        val size = AlgoSignedTxn.assemble(plan.txnBytes, ByteArray(AlgoSignedTxn.SIGNATURE_BYTES)).size
        assertEquals(BigInteger.valueOf(10L * size), plan.fee, "the fee is the signed size with the lease at 10 per byte")
    }

    @Test
    fun aRecipientWhoHasNotOptedInIsRefusedWithTheOwnersWords() {
        val refused = assertFailsWith<IllegalArgumentException> { transfer(optedIn = false) }

        assertEquals(AsaSend.NOT_OPTED_IN, refused.message)
    }

    @Test
    fun anAmountThatIsNotPositiveOrMoreThanTheAccountHoldsIsRefused() {
        assertEquals(AsaSend.NOT_HELD, assertFailsWith<IllegalArgumentException> { transfer(held = BigInteger("2499999")) }.message)
        assertFailsWith<IllegalArgumentException> { transfer(amount = BigInteger.ZERO) }
    }

    @Test
    fun theTransferNeedsTheFeeAndTheMinimumBalanceAndNoMore() {
        val short = AlgorandFunds(BigInteger.valueOf(1_000L + AlgorandSend.MIN_BALANCE - 1), params)

        assertEquals(AsaSend.NOT_ENOUGH_ALGO, assertFailsWith<IllegalArgumentException> { transfer(funds = short) }.message)
        assertTrue(transfer(funds = transferFunds).txnBytes.isNotEmpty())
    }

    @Test
    fun anOptInIsAZeroTransferToTheSignerAndNeedsTheAssetsMinimumBalanceToo() {
        val plan = AsaSend.optIn(ALGORAND_TESTNET, optInFunds, fingerprint = 1L, accountIndex = 0, signer = signer, assetId = usdc)

        val optIn = assertIs<AssetTransfer>(AlgoTxnDecoder.decode(plan.txnBytes))
        assertTrue(optIn.isOptIn)
        assertContentEquals(signer, optIn.receiver)
        assertEquals(usdc, optIn.assetId)
        assertEquals(BigInteger.ZERO, plan.amount)
    }

    @Test
    fun anOptInWithoutTheAssetsExtraMinimumBalanceIsRefused() {
        val short = AlgorandFunds(BigInteger.valueOf(1_000L + AlgorandSend.MIN_BALANCE + ASSET_MIN_BALANCE - 1), params)

        assertEquals(AsaSend.NOT_ENOUGH_ALGO, assertFailsWith<IllegalArgumentException> {
            AsaSend.optIn(ALGORAND_TESTNET, short, fingerprint = 1L, accountIndex = 0, signer = signer, assetId = usdc)
        }.message)
    }

    @Test
    fun aTransferKeepsTheMinimumBalanceOfEveryAssetTheAccountHolds() {
        val held = listOf(AsaHolding(usdc, BigInteger("3000000"), frozen = false), AsaHolding(7UL, BigInteger.ONE, frozen = false))
        val short = AlgorandFunds(BigInteger.valueOf(1_000L + 3 * AlgorandSend.MIN_BALANCE - 1), params, held)
        val enough = AlgorandFunds(BigInteger.valueOf(1_000L + 3 * AlgorandSend.MIN_BALANCE), params, held)

        assertEquals(AsaSend.NOT_ENOUGH_ALGO, assertFailsWith<IllegalArgumentException> { transfer(funds = short) }.message)
        assertTrue(transfer(funds = enough).txnBytes.isNotEmpty())
    }

    @Test
    fun anOptInKeepsTheMinimumBalanceOfEveryAssetTheAccountHoldsAndTheNewOne() {
        val held = listOf(AsaHolding(usdc, BigInteger("3000000"), frozen = false), AsaHolding(7UL, BigInteger.ONE, frozen = false))
        val short = AlgorandFunds(BigInteger.valueOf(1_000L + 4 * AlgorandSend.MIN_BALANCE - 1), params, held)
        val enough = AlgorandFunds(BigInteger.valueOf(1_000L + 4 * AlgorandSend.MIN_BALANCE), params, held)

        assertEquals(AsaSend.NOT_ENOUGH_ALGO, assertFailsWith<IllegalArgumentException> {
            AsaSend.optIn(ALGORAND_TESTNET, short, fingerprint = 1L, accountIndex = 0, signer = signer, assetId = 9UL)
        }.message)
        assertTrue(AsaSend.optIn(ALGORAND_TESTNET, enough, fingerprint = 1L, accountIndex = 0, signer = signer, assetId = 9UL).isOptIn)
    }

    /**
     * The Review hint names only what Lensly's review of the same request shows (#3280). Lensly's review of an opt-in has an Asset and a Fee row, and
     * no Amount and no Receiver row, so its hint promises the asset and fee; the review of an asset send shows its amount, receiver and fee.
     */
    @Test
    fun theReviewHintNamesOnlyWhatLenslysReviewShows() {
        // Lensly signs only for a network whose genesis hash it knows: testnet's.
        val testnet = params.copy(genesisHash = java.util.Base64.getDecoder().decode("SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI="))
        val optIn = AsaSend.optIn(ALGORAND_TESTNET, AlgorandFunds(optInFunds.balance, testnet), fingerprint = 1L, accountIndex = 0, signer = signer, assetId = usdc)
        val optInRows = lenslyRows(optIn)
        assertTrue(optInRows.containsAll(listOf("Asset", "Fee")), "Lensly's review of the opt-in shows $optInRows")
        assertTrue("Amount" !in optInRows && "Receiver" !in optInRows, "Lensly's review of the opt-in shows $optInRows")
        assertEquals("Lensly shows this same asset and fee next.", algorandReviewHint(optIn))

        val send = transfer(funds = AlgorandFunds(transferFunds.balance, testnet))
        val sendRows = lenslyRows(send)
        assertTrue(sendRows.containsAll(listOf("Amount", "Receiver", "Fee")), "Lensly's review of the asset send shows $sendRows")
        assertEquals("Lensly shows this same amount, address and fee next.", algorandReviewHint(send))
    }

    /**
     * Lumio leases every send on a window of [AlgorandSend.VALID_ROUNDS] rounds, and Lensly shows the lease caution only on a window longer than
     * [ORDINARY_LEASE_WINDOW_ROUNDS] (#2798): Lensly's review of an ALGO send and of an asset send that Lumio builds carries the lease and no lease
     * caution.
     */
    @Test
    fun lenslyShowsNoLeaseCautionOnASendLumioBuilds() {
        val testnet = params.copy(genesisHash = java.util.Base64.getDecoder().decode("SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI="))
        val plans = mapOf(
            "ALGO send" to AlgorandSend.plan(
                ALGORAND_TESTNET,
                AlgorandFunds(BigInteger.valueOf(10_000_000L), testnet),
                fingerprint = 1L,
                accountIndex = 0,
                signer = signer,
                to = recipient,
                amount = BigInteger.valueOf(1_000_000L),
            ),
            "asset send" to transfer(funds = AlgorandFunds(transferFunds.balance, testnet)),
        )
        for ((name, plan) in plans) {
            val review = assertIs<AlgorandRequestCheck.Result.Ok>(AlgorandRequestCheck.checkSigner(plan.txnBytes, index = 0, signer = signer)).review
            assertNotNull(review.txn.lease, name)
            assertEquals(AlgorandSend.VALID_ROUNDS.toULong(), review.txn.lastValid - review.txn.firstValid, name)
            assertTrue(AlgorandWarning.LEASE !in review.warnings, "$name: ${review.warnings}")
        }
        assertTrue(AlgorandSend.VALID_ROUNDS.toULong() <= ORDINARY_LEASE_WINDOW_ROUNDS)
    }

    /** The labels of the rows of Lensly's review of [plan], from the bytes Lumio asks it to sign. */
    private fun lenslyRows(plan: AlgorandSendPlan): List<String> {
        val checked = AlgorandRequestCheck.checkSigner(plan.txnBytes, index = 0, signer = signer)
        return assertIs<AlgorandRequestCheck.Result.Ok>(checked).review.toReview().sections.flatMap { it.rows }.map { it.label }
    }

    @Test
    fun aPlanGivesLenslyARequestToSign() {
        val plan = transfer()

        assertTrue(AlgorandSend.requestParts(plan, ByteArray(16) { 7 }).isNotEmpty())
    }
}
