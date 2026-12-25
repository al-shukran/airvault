package app.lumio.send.algorand

import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.AlgoSignResponse
import app.airvault.chains.algorand.AlgoSignType
import app.airvault.chains.algorand.Payment
import app.airvault.chains.algorand.bytesToSign
import app.airvault.chains.algorand.signer.AlgoTxnDecoder
import app.airvault.chains.algorand.wallet.AlgorandWallet
import app.airvault.chains.algorand.AlgoAddress
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.ur.AlgoSignatureEncoder
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.UrScanner
import app.lumio.BroadcastRecorder
import app.lumio.acceptedSignature
import app.lumio.data.MonotonicClock
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.AsaHolding
import app.lumio.data.provider.Http
import app.lumio.data.provider.ProviderCatalog
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.provider.algorand.AlgorandAlgod
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxStore
import app.lumio.send.Landing
import com.sparrowwallet.hummingbird.UR
import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * The Algorand send without a device: the amount and address rules, the fee and the minimum balance, the plan, the sign request that Lensly reads,
 * the signature check before anything is sent, and the broadcast against a local MockWebServer that answers as algod does. Nothing reaches a network.
 */
class AlgorandSendTest {
    private val server = MockWebServer()

    private val privateKey = Ed25519PrivateKeyParameters(ByteArray(32) { 7 }, 0)
    private val signer: ByteArray = privateKey.generatePublicKey().encoded
    private val recipient = ByteArray(32) { 0x42 }
    private val params = AlgorandSuggestedParams(
        genesisId = "testnet-v1.0",
        genesisHash = java.util.Base64.getDecoder().decode("SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI="),
        lastRound = 61_000_000L,
        feePerByte = 0L,
        minFee = 1_000L,
    )
    private val funds = AlgorandFunds(balance = BigInteger.valueOf(2_000_000L), params = params)
    private val requestId = ByteArray(16) { 1 }

    @Before
    fun start() {
        server.start()
    }

    @After
    fun stop() {
        server.close()
    }

    private fun plan(amount: BigInteger = BigInteger.valueOf(1_000_000L), at: AlgorandFunds = funds): AlgorandSendPlan =
        AlgorandSend.plan(ALGORAND_TESTNET, at, fingerprint = 0x1234_5678L, accountIndex = 3, signer = signer, to = recipient, amount = amount)

    /** An account of [balance] microAlgos that has opted in to [assets] assets, with no units of any of them. */
    private fun withAssets(balance: Long, assets: Int): AlgorandFunds = AlgorandFunds(
        balance = BigInteger.valueOf(balance),
        params = params,
        holdings = List(assets) { AsaHolding(assetId = (it + 1).toULong(), amount = BigInteger.ZERO, frozen = false) },
    )

    private fun sign(message: ByteArray): ByteArray {
        val engine = Ed25519Signer()
        engine.init(true, privateKey)
        engine.update(message, 0, message.size)
        return engine.generateSignature()
    }

    /** The algo-signature UR that Lensly would show, as the camera reads it. */
    private fun signatureUr(id: ByteArray, signature: ByteArray, publicKey: ByteArray? = signer): UR {
        val scanner = UrScanner()
        assertTrue(scanner.receive(AlgoSignatureEncoder.encode(id, signature, publicKey).first()))
        return checkNotNull(scanner.result())
    }

    /** [ur] with an extra map key that no Lensly today writes. */
    private fun withUnknownKey(ur: UR, key: Long = 1000L): UR {
        val dict = assertIs<Cbor.Dict>(Cbor.decode(ur.cborBytes))
        return UR(ur.type, Cbor.encode(Cbor.Dict(dict.entries + (Cbor.Uint(key) to Cbor.Uint(0)))))
    }

    /** An unreadable answer to a broadcast may have been accepted: the page's words must not say the network refused it. */
    @Test
    fun anUnreadableBroadcastAnswerIsNotDescribedAsRefused() {
        val unreadable = algorandFailure(ProviderError.Unreadable("The answer does not have the documented shape."), unknown = true)
        assertEquals("The answer does not have the documented shape.", unreadable.message)
        assertTrue(app.lumio.send.outcomeUnknown(ProviderError.Unreadable("x")))

        val refused = algorandFailure(ProviderError.Fatal("rejected"), unknown = false)
        assertTrue(refused.message.startsWith("The network did not accept the transaction."))
    }

    @Test
    fun aMicroAlgoAmountIsReadInAlgoWithUpToSixDecimals() {
        assertEquals(BigInteger.valueOf(1_500_000L), AlgorandSend.microAlgos("1.5"))
        assertEquals(BigInteger.ONE, AlgorandSend.microAlgos("0.000001"))
        assertEquals(BigInteger.valueOf(2_000_000L), AlgorandSend.microAlgos(" 2 "))
    }

    @Test
    fun anAmountWithMoreDecimalsOrNoPositiveValueIsRefused() {
        for (text in listOf("0.0000001", "0", "0.0", "-1", "1e3", "abc", "")) {
            assertFailsWith<IllegalArgumentException>(text) { AlgorandSend.microAlgos(text) }
        }
    }

    @Test
    fun theAmountFieldShowsTheDigitsWithoutTrailingZeros() {
        assertEquals("1.5", AlgorandSend.algoText(BigInteger.valueOf(1_500_000L)))
        assertEquals("2", AlgorandSend.algoText(BigInteger.valueOf(2_000_000L)))
        assertEquals("0.000001", AlgorandSend.algoText(BigInteger.ONE))
    }

    @Test
    fun theMostThatCanBeSentKeepsTheMinimumBalanceAndTheFee() {
        assertEquals(BigInteger.valueOf(899_000L), AlgorandSend.maxMicro(withAssets(1_000_000L, 0), BigInteger.valueOf(1_000L)))
        assertEquals(BigInteger.ZERO, AlgorandSend.maxMicro(withAssets(50_000L, 0), BigInteger.valueOf(1_000L)))
    }

    @Test
    fun theMostThatCanBeSentKeepsAnotherMinimumBalanceForEachOptedInAsset() {
        // Three assets keep 0.4 ALGO in the account, so 0.599 ALGO is the most it can send with a fee of 0.001 ALGO.
        assertEquals(BigInteger.valueOf(599_000L), AlgorandSend.maxMicro(withAssets(1_000_000L, 3), BigInteger.valueOf(1_000L)))
    }

    @Test
    fun useMaxSettlesTheFeeOfTheMaximumAmountSoTheReviewAcceptsIt() {
        // With a fee per byte, an amount of 1 microAlgo and the maximum encode to different sizes, so their fees differ.
        val costly = AlgorandFunds(balance = BigInteger.valueOf(10_000_000L), params = params.copy(feePerByte = 10L))

        val max = AlgorandSend.maxSendable(costly, signer, recipient)

        assertEquals(costly.balance - costly.minimum, max + plan(max, costly).fee)
        assertFailsWith<IllegalArgumentException> { plan(max + BigInteger.ONE, costly) }
    }

    @Test
    fun theFeeShownAfterUseMaxIsTheFeeOfTheSignedTransactionAndLeavesTheMinimumBalance() {
        val costly = AlgorandFunds(balance = BigInteger.valueOf(10_000_000L), params = params.copy(feePerByte = 10L))
        val max = AlgorandSend.maxSendable(costly, signer, recipient)
        val signed = plan(max, costly)

        // The Amount page shows the fee of the amount the owner sees after Use Max, which is the amount that is signed.
        val shown = algorandAmountFee(costly, signer, recipient, AlgorandSend.algoText(max))

        assertEquals(signed.fee, shown)
        assertEquals(costly.minimum, costly.balance - signed.amount - shown)
    }

    @Test
    fun theFeeRowPricesAThirteenDigitAmountAsTheReviewDoes() {
        // A whole part of 13 to 18 digits is an amount the review signs (#2285): the fee row prices that amount, not the fee of 1 microAlgo.
        val rich = AlgorandFunds(balance = BigInteger.TEN.pow(19), params = params.copy(feePerByte = 10L))
        for (text in listOf("1234567890123", "1234567890123.5", "9000000000000")) {
            val units = AlgorandAssets.units(text, AlgorandAssets.native.decimals, AlgorandAssets.native.symbol)
            val signed = plan(units, rich)

            val shown = algorandAmountFee(rich, signer, recipient, text)

            assertEquals(AlgorandSend.estimateFee(rich, signer, recipient, units), shown, text)
            assertEquals(signed.fee, shown, text)
            assertTrue(shown > AlgorandSend.estimateFee(rich, signer, recipient, BigInteger.ONE), text)
        }
    }

    @Test
    fun theFeeRowOfAnUnreadableAmountIsUnchanged() {
        // Text that does not parse keeps the released fallback, the fee of 1 microAlgo. An amount of 2^63 microAlgos or more is such text.
        val costly = AlgorandFunds(balance = BigInteger.TEN.pow(19), params = params.copy(feePerByte = 10L))
        val smallest = AlgorandSend.estimateFee(costly, signer, recipient, BigInteger.ONE)
        val tooLarge = AlgorandSend.algoText(BigInteger.ONE.shiftLeft(63))
        for (text in listOf("", "  ", "abc", "1.2345678", "0", tooLarge, "999999999999999999")) {
            assertEquals(smallest, algorandAmountFee(costly, signer, recipient, text), text)
        }
    }

    @Test
    fun useMaxIsTheLargestAmountThatFitsAndTheBuilderAcceptsIt() {
        // The amount and the fee are msgpack integers, and each one's width changes at 2^7, 2^8, 2^16 and 2^32 microAlgos. Each balance puts
        // the largest amount on either side of one of those sizes, so its fee changes there. A fee per byte of 260 with a minimum fee of
        // 1 makes the fee itself reach 2^8 and 2^16, so the fee's own width changes the bytes it is paid on.
        for ((feePerByte, minFee) in listOf(10L to 1_000L, 260L to 1L)) {
            for (exponent in listOf(7, 8, 14, 16, 21, 28, 32, 35)) {
                val centre = (1L shl exponent) + AlgorandSend.MIN_BALANCE + 3_000L
                for (balance in centre - 1_000L..centre + 1_000L) {
                    val costly = AlgorandFunds(
                        balance = BigInteger.valueOf(balance),
                        params = params.copy(feePerByte = feePerByte, minFee = minFee),
                    )
                    val available = costly.balance - costly.minimum
                    val feeOf = { amount: BigInteger -> AlgorandSend.estimateFee(costly, signer, recipient, amount) }
                    val max = AlgorandSend.maxSendable(costly, signer, recipient)

                    // Use Max is offered exactly when one microAlgo fits, since a larger amount fits only if that one does.
                    assertEquals(BigInteger.ONE + feeOf(BigInteger.ONE) <= available, max.signum() > 0, "at balance $balance, fee $feePerByte")
                    if (max.signum() == 0) continue

                    val signed = plan(max, costly)
                    assertEquals(max, signed.amount, "at balance $balance, fee $feePerByte")
                    assertTrue(max + feeOf(max) <= available, "at balance $balance, fee $feePerByte")
                    assertTrue(max + BigInteger.ONE + feeOf(max + BigInteger.ONE) > available, "at balance $balance, fee $feePerByte")
                }
            }
        }
    }

    @Test
    fun useMaxOnABalanceAboveTheSignedRangeFillsAnAmountTheReviewAccepts() {
        // A transaction carries an amount of at most 2^63 - 1 microAlgos. A provider that reports a balance at or above that range must not make
        // Use Max fill an amount that the plan then refuses.
        val balances = listOf(
            SIGNED_LIMIT + BigInteger.ONE,
            SIGNED_LIMIT + BigInteger.valueOf(AlgorandSend.MIN_BALANCE),
            SIGNED_LIMIT.shiftLeft(1),
        )
        for (balance in balances) {
            for (feePerByte in listOf(0L, 10L)) {
                val huge = AlgorandFunds(balance = balance, params = params.copy(feePerByte = feePerByte))
                val max = AlgorandSend.maxSendable(huge, signer, recipient)

                assertTrue(max <= SIGNED_LIMIT, "at balance $balance, fee $feePerByte: $max")
                assertTrue(max.signum() > 0, "at balance $balance, fee $feePerByte")
                assertEquals(max, plan(max, huge).amount, "at balance $balance, fee $feePerByte")
                assertTrue(AlgorandSend.maxMicro(huge, BigInteger.valueOf(1_000L)) <= SIGNED_LIMIT, "at balance $balance")
            }
        }
    }

    @Test
    fun useMaxNeverPricesANarrowedAmount() {
        // At 2^64 microAlgos or more, the low 64 bits of an amount are a different, small amount with a different fee.
        val balances = listOf(
            BigInteger.ONE.shiftLeft(64),
            BigInteger.ONE.shiftLeft(64) + BigInteger.valueOf(5_000_000L),
            BigInteger.ONE.shiftLeft(80),
        )
        for (balance in balances) {
            val huge = AlgorandFunds(balance = balance, params = params.copy(feePerByte = 10L))
            val max = AlgorandSend.maxSendable(huge, signer, recipient)
            val signed = plan(max, huge)

            assertEquals(SIGNED_LIMIT, max, "at balance $balance")
            assertEquals(signed.fee, AlgorandSend.estimateFee(huge, signer, recipient, max), "at balance $balance")
            // The Amount page prices the amount Use Max fills, 13 whole ALGO digits, as itself.
            assertEquals(signed.fee, algorandAmountFee(huge, signer, recipient, AlgorandSend.algoText(max)), "at balance $balance")
            assertEquals(max, BigInteger((AlgoTxnDecoder.decode(signed.txnBytes) as Payment).amount.toString()), "at balance $balance")
        }
    }

    @Test
    fun assetUseMaxOnAHoldingAboveTheSignedRangeFillsAnAmountTheFormAccepts() {
        // An asset's total is a uint64, so a holding of 2^63 base units or more exists on chain. Use Max fills at most 2^63 - 1 of it, an amount
        // the form and the plan accept, not the whole holding that the form refuses.
        for (decimals in listOf(0, 1, 6)) {
            for (held in listOf(SIGNED_LIMIT + BigInteger.ONE, BigInteger.ONE.shiftLeft(64) - BigInteger.ONE)) {
                val asset = AlgorandAsset(assetId = 31_566_704uL, symbol = "TOK", decimals = decimals, held = held)
                val max = checkNotNull(algorandAmountValues(funds, signer, recipient, "", asset).max)

                assertEquals(SIGNED_LIMIT, max, "held $held, decimals $decimals")
                assertEquals(null, amountError(AlgorandAssets.text(max, decimals), asset, max), "held $held, decimals $decimals")
            }
        }
    }

    @Test
    fun theFeeTemplateRefusesAnAmountAboveTheSignedRange() {
        val costly = AlgorandFunds(balance = BigInteger.valueOf(10_000_000L), params = params.copy(feePerByte = 10L))
        AlgorandSend.estimateFee(costly, signer, recipient, SIGNED_LIMIT)
        val outside = listOf(
            BigInteger.valueOf(-1),
            SIGNED_LIMIT + BigInteger.ONE,
            BigInteger.ONE.shiftLeft(64) - BigInteger.ONE,
            BigInteger.ONE.shiftLeft(64),
            BigInteger.ONE.shiftLeft(64) + BigInteger.valueOf(1_000L),
        )
        for (amount in outside) {
            assertFailsWith<IllegalArgumentException>("$amount") { AlgorandSend.estimateFee(costly, signer, recipient, amount) }
        }
    }

    @Test
    fun aValidAddressIsARecipientAndAChangedCharacterIsNot() {
        val address = AlgoAddress.encode(recipient)
        assertEquals(null, AlgorandSend.recipientError(address))
        assertContentEquals(recipient, AlgorandSend.recipientKey(address))
        val changed = address.dropLast(1) + if (address.last() == 'A') 'B' else 'A'
        assertTrue(AlgorandSend.recipientError(changed) != null)
        assertTrue(AlgorandSend.recipientError("ABC") != null)
    }

    @Test
    fun theDerivationPathIsTheLedgerAlgorandPathOfTheAccount() {
        val path = AlgorandWallet.pathOf(3)
        assertEquals(listOf(44, 283, 3, 0, 0), path.map { it.index })
        assertEquals(listOf(true, true, true, false, false), path.map { it.hardened })
    }

    @Test
    fun thePlanPaysTheRecipientFromTheCurrentRoundForAWindowOfAThousandRounds() {
        val plan = plan()

        val txn = AlgoTxnDecoder.decode(plan.txnBytes) as Payment
        assertContentEquals(signer, txn.sender)
        assertContentEquals(recipient, txn.receiver)
        assertEquals(1_000_000UL, txn.amount)
        assertEquals(61_000_000UL, txn.firstValid)
        assertEquals(61_001_000UL, txn.lastValid)
        assertEquals("testnet-v1.0", txn.genesisId)
        assertEquals(BigInteger.valueOf(1_000L), plan.fee)
        assertEquals(AlgoAddress.encode(signer), plan.fromAddress)
        assertEquals(AlgoAddress.encode(recipient), plan.toAddress)
    }

    /** #2796: every send carries its own 32-byte lease, which the transaction that Lensly signs holds, so a later cancel or replacement can reuse it. */
    @Test
    fun aSendCarriesA32ByteLeaseThatTheSignedTransactionHolds() {
        val plan = plan()

        val lease = checkNotNull(plan.lease) { "the send carries a lease" }
        assertEquals(32, lease.size)
        val txn = AlgoTxnDecoder.decode(plan.txnBytes) as Payment
        assertContentEquals(lease, txn.lease, "the encoded lx is the plan's lease")
    }

    @Test
    fun twoSendsPreparedInARowHaveDifferentLeases() {
        val first = checkNotNull(plan().lease)
        val second = checkNotNull(plan().lease)
        assertTrue(!first.contentEquals(second), "each send gets a new lease")
    }

    @Test
    fun theRecordedAttemptSlotHoldsThePlansLeaseAndRounds() {
        val plan = plan()
        val txn = AlgoTxnDecoder.decode(plan.txnBytes) as Payment

        val hex = checkNotNull(txn.lease).joinToString("") { "%02x".format(it) }
        assertEquals(AttemptSlot.Algorand(hex, 61_000_000L, 61_001_000L), AlgorandSend.attemptSlot(plan))
    }

    @Test
    fun theFeeCoversTheSignedSizeWithTheLease() {
        val costly = AlgorandFunds(balance = BigInteger.valueOf(10_000_000L), params = params.copy(feePerByte = 10L))

        val plan = plan(at = costly)

        assertEquals(32, (AlgoTxnDecoder.decode(plan.txnBytes) as Payment).lease?.size, "the measured transaction holds the lease")
        val size = AlgoSignedTxn.assemble(plan.txnBytes, ByteArray(AlgoSignedTxn.SIGNATURE_BYTES)).size
        assertEquals(BigInteger.valueOf(10L * size), plan.fee, "the fee is the signed size with the lease at 10 per byte")
        assertEquals(plan.fee, AlgorandSend.estimateFee(costly, signer, recipient, BigInteger.valueOf(1_000_000L)))
    }

    @Test
    fun theFeeIsTheMinimumFeeWhenTheFeePerByteGivesLess() {
        assertEquals(BigInteger.valueOf(1_000L), plan().fee)
    }

    @Test
    fun theFeeCoversTheSignedSizeAtTheFeePerByte() {
        val costly = AlgorandFunds(
            balance = BigInteger.valueOf(10_000_000L),
            params = params.copy(feePerByte = 10L),
        )

        val plan = plan(at = costly)

        val size = AlgoSignedTxn.assemble(plan.txnBytes, ByteArray(AlgoSignedTxn.SIGNATURE_BYTES)).size
        assertTrue(plan.fee >= BigInteger.valueOf(10L * size), "fee ${plan.fee} covers $size bytes at 10 per byte")
        assertEquals(plan.fee, AlgorandSend.estimateFee(costly, signer, recipient, BigInteger.valueOf(1_000_000L)))
    }

    @Test
    fun anAmountThatLeavesLessThanTheMinimumBalanceIsRefused() {
        // The account holds 2 ALGO and must keep 0.1 ALGO, so 1.899 ALGO is the most it can send with a fee of 0.001 ALGO.
        assertFailsWith<IllegalArgumentException> { plan(BigInteger.valueOf(1_900_000L)) }
        assertEquals(BigInteger.valueOf(1_899_000L), plan(BigInteger.valueOf(1_899_000L)).amount)
    }

    @Test
    fun anAmountThatLeavesLessThanTheMinimumBalanceForTheOptedInAssetsIsRefused() {
        // Three assets keep 0.4 ALGO, so an account with 0.2 ALGO more than the amount and fee is refused, and one with 0.4 ALGO more is not.
        assertFailsWith<IllegalArgumentException> { plan(at = withAssets(1_000_000L + 1_000L + 200_000L, 3)) }
        assertEquals(BigInteger.valueOf(1_000_000L), plan(at = withAssets(1_000_000L + 1_000L + 400_000L, 3)).amount)
    }

    @Test
    fun theSignRequestCarriesTheTransactionForLensly() {
        val plan = plan()
        val scanner = UrScanner()
        AlgorandSend.requestParts(plan, requestId).forEach { assertTrue(scanner.receive(it)) }

        val request = (AlgoSignRequest.decode(checkNotNull(scanner.result())) as AlgoSignRequest.Result.Ok).request

        assertContentEquals(plan.txnBytes, request.signData)
        assertContentEquals(requestId, request.requestId)
        assertEquals(AlgoSignType.TRANSACTION, request.signType)
        assertEquals(plan.fromAddress, request.address)
        assertEquals(AlgorandSend.ORIGIN, request.origin)
        assertEquals(0x1234_5678, request.sourceFingerprint)
        assertEquals(listOf(44, 283, 3, 0, 0), request.derivationPath.map { it.index })
        assertEquals(AlgorandWallet.pathOf(3), request.derivationPath)
    }

    @Test
    fun aSignatureOverTheTransactionIsAcceptedAndAssembled() {
        val plan = plan()
        val signature = sign(bytesToSign(plan.txnBytes))

        val signed = AlgorandSend.signed(plan, requestId, signatureUr(requestId, signature))

        assertSame(plan, signed.value.plan)
        assertContentEquals(signature, signed.value.signature)
    }

    /**
     * An unknown map key refuses the answer of a Lensly whose pairing did not announce feature 2, and is ignored when the paired Lensly did: the
     * signature, request ID and account checks of the send still decide.
     */
    @Test
    fun anUnknownMapKeyRefusesTheAnswerUnlessThePairingAnnouncedFeature2() {
        val plan = plan()
        val signature = sign(bytesToSign(plan.txnBytes))
        val ur = withUnknownKey(UR(AlgoSignResponse.UR_TYPE, AlgoSignResponse.cbor(requestId, signature, signer)))

        val refusal = assertFailsWith<IllegalArgumentException> { AlgorandSend.signed(plan, requestId, ur) }
        assertEquals("That code is not a signature from Lensly. Scan the signature that Lensly shows.", refusal.message)
        val signed = AlgorandSend.signed(plan, requestId, ur, allowUnknownKeys = true).value
        assertContentEquals(signature, signed.signature)
    }

    @Test
    fun aWrongSignatureIsRefusedBeforeItIsSent() {
        val plan = plan()
        val wrong = sign(bytesToSign(plan.txnBytes)).also { it[0] = (it[0].toInt() xor 0x40).toByte() }

        val error = assertFailsWith<IllegalArgumentException> { AlgorandSend.signed(plan, requestId, signatureUr(requestId, wrong)) }

        assertEquals("This signature does not match this transaction. Scan the signature again.", error.message)
    }

    @Test
    fun aSignatureOverTheTransactionWithoutTheTagIsRefused() {
        val plan = plan()

        val error = assertFailsWith<IllegalArgumentException> {
            AlgorandSend.signed(plan, requestId, signatureUr(requestId, sign(plan.txnBytes)))
        }

        assertEquals("This signature does not match this transaction. Scan the signature again.", error.message)
    }

    @Test
    fun aSignatureOfAnotherTransactionIsRefused() {
        val plan = plan()
        val other = plan(amount = BigInteger.valueOf(1_500_000L))
        val signature = sign(bytesToSign(other.txnBytes))

        assertFailsWith<IllegalArgumentException> { AlgorandSend.signed(plan, requestId, signatureUr(requestId, signature)) }
    }

    @Test
    fun aSignatureForAnotherRequestIsRefused() {
        val plan = plan()
        val signature = sign(bytesToSign(plan.txnBytes))

        val error = assertFailsWith<IllegalArgumentException> {
            AlgorandSend.signed(plan, ByteArray(16) { 9 }, signatureUr(requestId, signature))
        }

        assertEquals("This signature answers a different request. Scan the signature for this send.", error.message)
    }

    @Test
    fun aSignatureFromAnotherAccountIsRefused() {
        val plan = plan()
        val otherKey = Ed25519PrivateKeyParameters(ByteArray(32) { 9 }, 0).generatePublicKey().encoded
        val signature = sign(bytesToSign(plan.txnBytes))

        val error = assertFailsWith<IllegalArgumentException> {
            AlgorandSend.signed(plan, requestId, signatureUr(requestId, signature, publicKey = otherKey))
        }

        assertEquals("This signature is from another account.", error.message)
    }

    @Test
    fun aCodeOfAnotherTypeIsNotASignature() {
        val notASignature = UR("crypto-hdkey", byteArrayOf(0x01))

        val error = assertFailsWith<IllegalArgumentException> { AlgorandSend.signed(plan(), requestId, notASignature) }

        assertEquals("That code is not a signature from Lensly. Scan the signature that Lensly shows.", error.message)
    }

    @Test
    fun theBroadcastReturnsTheIdTheNetworkReportsForThePlanTransaction() = runBlocking {
        val plan = plan()
        val signature = sign(bytesToSign(plan.txnBytes))
        val signed = AlgoSignedTxn.assemble(plan.txnBytes, signature)
        server.enqueue(MockResponse.Builder().body("""{"txId":"${AlgoSignedTxn.txid(plan.txnBytes)}"}""").build())

        val txid = AlgorandSend.broadcast(scheduler(this), acceptedSignature(AlgorandSignedSend(plan, signature)))

        assertEquals(AlgoSignedTxn.txid(plan.txnBytes), txid)
        assertContentEquals(signed, server.takeRequest().body?.toByteArray() ?: ByteArray(0))
    }

    /** An accepted value that holds plan B with the signed bytes of plan A is never sent: nothing reaches the network. */
    @Test
    fun aSignedSendOfAnotherPlanIsNeverSent() = runBlocking {
        val planA = plan()
        val planB = plan(BigInteger.TEN)
        val recorder = BroadcastRecorder { AlgoSignedTxn.txid(planB.txnBytes) }
        val signedA = AlgorandSignedSend(planB, sign(bytesToSign(planA.txnBytes)))

        assertFailsWith<IllegalStateException> { AlgorandSend.broadcast(recorder.scheduler(this), acceptedSignature(signedA)) }

        assertEquals(0, recorder.sent.size)
    }

    /** The broadcast goes to the network of the plan the signature was accepted for, here mainnet. */
    @Test
    fun theBroadcastUsesTheNetworkOfItsPlan() = runBlocking {
        val plan = AlgorandSend.plan(ALGORAND_MAINNET, funds, fingerprint = 0x1234_5678L, accountIndex = 3, signer = signer, to = recipient, amount = BigInteger.ONE)
        val recorder = BroadcastRecorder { AlgoSignedTxn.txid(plan.txnBytes) }

        AlgorandSend.broadcast(recorder.scheduler(this), acceptedSignature(AlgorandSignedSend(plan, sign(bytesToSign(plan.txnBytes)))))

        assertEquals(ALGORAND_MAINNET, recorder.sent.single().net)
    }

    /** The bytes sent carry the plan's transaction ID before the call, and the ID the network reports is still compared after it. */
    @Test
    fun theAlgorandIdIsCheckedBeforeTheTransactionIsSent() = runBlocking {
        val plan = plan()
        val expected = AlgoSignedTxn.txid(plan.txnBytes)
        val accepted = acceptedSignature(AlgorandSignedSend(plan, sign(bytesToSign(plan.txnBytes))))
        val honest = BroadcastRecorder { expected }

        assertEquals(expected, AlgorandSend.broadcast(honest.scheduler(this), accepted))
        assertEquals(expected, AlgoSignedTxn.signedTxid(honest.sent.single().raw))

        val lying = BroadcastRecorder { AlgoSignedTxn.txid(plan(BigInteger.TEN).txnBytes) }
        assertFailsWith<IllegalArgumentException> { AlgorandSend.broadcast(lying.scheduler(this), accepted) }
        assertEquals(1, lying.sent.size)
    }

    @Test
    fun theBroadcastIsRefusedWhenTheNetworkReportsAnotherTransaction() = runBlocking {
        val plan = plan()
        val signed = AlgorandSignedSend(plan, sign(bytesToSign(plan.txnBytes)))
        server.enqueue(MockResponse.Builder().body("""{"txId":"${AlgoSignedTxn.txid(plan(BigInteger.TEN).txnBytes)}"}""").build())

        val error = assertFailsWith<IllegalArgumentException> { AlgorandSend.broadcast(scheduler(this), acceptedSignature(signed)) }

        assertTrue(checkNotNull(error.message).contains("different transaction id"))
    }

    private val pairingCases = 200

    /**
     * P4 for Lumio's Algorand answer. The answer is accepted only for the request the plan made and with the key of the paired account. For every seed
     * the answer names another account's key, answers another request, or names no request. Each is refused, and nothing is sent.
     */
    @Test
    fun aSignatureWithoutItsPairingIsRefusedForEverySeed() {
        val plan = plan()
        val signature = sign(bytesToSign(plan.txnBytes))
        val wrongRequest = "This signature answers a different request. Scan the signature for this send."
        val notASignature = "That code is not a signature from Lensly. Scan the signature that Lensly shows."
        for (seed in 0 until pairingCases) {
            val random = Random(seed)
            val at = random.nextInt(requestId.size)
            val otherRequest = requestId.copyOf().also { it[at] = (it[at] + 1 + random.nextInt(255)).toByte() }
            try {
                val otherKey = Ed25519PrivateKeyParameters(ByteArray(32) { (10 + random.nextInt(200)).toByte() }, 0).generatePublicKey().encoded
                val cases = listOf(
                    Triple("another account", signatureUr(requestId, signature, publicKey = otherKey), "This signature is from another account."),
                    Triple("another request", signatureUr(otherRequest, signature), wrongRequest),
                    Triple("no request ID", withoutRequestId(signatureUr(requestId, signature)), notASignature),
                )
                for ((case, ur, expected) in cases) {
                    val error = assertFailsWith<IllegalArgumentException>(case) { AlgorandSend.signed(plan, requestId, ur) }
                    assertEquals(expected, error.message, case)
                }
            } catch (failure: AssertionError) {
                throw AssertionError("The pairing property failed at seed $seed: ${failure.message}", failure)
            }
        }
    }

    /** The answer [ur] with its request ID field taken out: a message that names no request. */
    private fun withoutRequestId(ur: UR): UR {
        val fields = (Cbor.decode(ur.cborBytes) as Cbor.Dict).entries.filterNot { (field, _) -> (field as Cbor.Uint).value == 1L }
        return UR(ur.type, Cbor.encode(Cbor.Dict(fields)))
    }

    /** The unaltered signature of the plan's account, for the plan's own request, is assembled, so the property above is not vacuous. */
    @Test
    fun theUnalteredSignatureOfItsPairingIsAcceptedAsTheControl() {
        val plan = plan()
        val signature = sign(bytesToSign(plan.txnBytes))
        assertContentEquals(signature, AlgorandSend.signed(plan, requestId, signatureUr(requestId, signature)).value.signature)
    }

    @Test
    fun theExplorerIsLoraOnTheNetworkOfThePlan() {
        assertEquals("https://lora.algokit.io/testnet/transaction/ABC", AlgorandSend.explorerUrl(ALGORAND_TESTNET, "ABC"))
        assertEquals("https://lora.algokit.io/mainnet/transaction/ABC", AlgorandSend.explorerUrl(ALGORAND_MAINNET, "ABC"))
    }

    @Test
    fun aNetworkFailureShowsTheWordsOfANetworkFailure() {
        assertEquals(
            "The Algorand network could not be read. Try again.",
            AlgorandSend.ownerWords(ProviderError.Transient(), "fallback"),
        )
        assertEquals("fallback", AlgorandSend.ownerWords(IllegalStateException(), "fallback"))
    }

    /**
     * Answers the local algod as the network answers at review: the balance of an account and the next round are read at each call, so a test
     * can move the network between the read a form takes when it opens and the read a review takes.
     */
    private fun algodAt(balance: () -> Long, round: () -> Long) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.target.startsWith("/v2/accounts/") -> MockResponse.Builder().body("""{"amount":${balance()},"assets":[]}""").build()
                request.target == "/v2/transactions/params" -> MockResponse.Builder().body(
                    """{"genesis-id":"testnet-v1.0","genesis-hash":"SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI=","last-round":${round()},""" +
                        """"fee":0,"min-fee":1000}""",
                ).build()
                else -> MockResponse.Builder().code(404).build()
            }
        }
    }

    @Test
    fun theReviewPlansFromTheRoundOfTheNetworkAtReviewNotTheRoundTheFormOpenedAt() = runBlocking {
        var round = 61_000_000L
        algodAt(balance = { 2_000_000L }, round = { round })
        AlgorandSend.funds(scheduler(this), ALGORAND_TESTNET, AlgorandAccount.addressOf(signer)) // the form opens at round 61,000,000
        round = 61_001_200L // the form sits open past the 1,000-round window

        val plan = reviewPlan(
            scheduler(this), ALGORAND_TESTNET, AlgorandAccount.addressOf(signer), AlgorandAssets.native, AlgoAddress.encode(recipient),
            "1", 0x1234_5678L, 3, signer,
        ).plan.getOrThrow()

        val txn = AlgoTxnDecoder.decode(plan.txnBytes) as Payment
        assertEquals(61_001_200UL, txn.firstValid)
        assertEquals(61_002_200UL, txn.lastValid)
    }

    @Test
    fun theBalanceAtReviewDecidesTheSendNotTheBalanceTheFormOpenedWith() {
        runBlocking {
            var balance = 2_000_000L
            algodAt(balance = { balance }, round = { 61_000_000L })
            AlgorandSend.funds(scheduler(this), ALGORAND_TESTNET, AlgorandAccount.addressOf(signer)) // the form opens with 2 ALGO
            balance = 1_000_500L // the account is spent down since the form opened

            assertFailsWith<IllegalArgumentException> {
                reviewPlan(
                    scheduler(this), ALGORAND_TESTNET, AlgorandAccount.addressOf(signer), AlgorandAssets.native, AlgoAddress.encode(recipient),
                    "1", 0x1234_5678L, 3, signer,
                ).plan.getOrThrow()
            }
        }
    }

    /**
     * A pool error with no confirmed round does not end the send before its last valid round (Decision 2026-12-10): the indexer is read, and the send
     * stays pending until the indexer passes that round, or lands once the indexer holds it.
     */
    @Test
    fun aPoolErrorReadsTheIndexerAndDropsTheSendOnlyPastItsLastValidRound() = runBlocking {
        var indexerRound = 99L
        var indexed = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.target) {
                "/v2/transactions/pending/$POOL_TXID" -> MockResponse.Builder().body("""{"pool-error":"overspend"}""").build()
                "/health" -> MockResponse.Builder().body("""{"round":$indexerRound}""").build()
                "/v2/transactions/$POOL_TXID" -> if (indexed) {
                    MockResponse.Builder().body("""{"current-round":$indexerRound,"transaction":{"confirmed-round":99,"id":"$POOL_TXID"}}""").build()
                } else {
                    MockResponse.Builder().code(404).body("""{"message":"no transaction found"}""").build()
                }
                else -> MockResponse.Builder().code(404).build()
            }
        }
        val base = server.url("/").toString().trimEnd('/')
        val scheduler = Scheduler(
            providers = listOf(AlgorandAlgod(mapOf("testnet" to base), mapOf("testnet" to base))),
            configs = { ProviderCatalog.withDefaults(emptyMap()) },
            http = Http(OkHttpClient()),
            clock = MonotonicClock,
            random = Random(7),
            scope = this,
        )

        assertEquals(Landing.PENDING, AlgorandSend.landing(scheduler, ALGORAND_TESTNET, POOL_TXID, lastValid = 100UL))
        indexed = true
        assertEquals(Landing.LANDED, AlgorandSend.landing(scheduler, ALGORAND_TESTNET, POOL_TXID, lastValid = 100UL))
        indexed = false
        indexerRound = 100L
        assertEquals(Landing.DROPPED, AlgorandSend.landing(scheduler, ALGORAND_TESTNET, POOL_TXID, lastValid = 100UL))
    }

    /**
     * Answers the local algod for a send of the asset [assetId]: every account holds 5,000,000 base units of it, so the recipient has opted in, and the
     * asset's params give [decimals] places.
     */
    private fun algodWithAsset(assetId: ULong, decimals: Int) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.target.startsWith("/v2/accounts/") ->
                    MockResponse.Builder().body("""{"amount":2000000,"assets":[{"asset-id":$assetId,"amount":5000000,"is-frozen":false}]}""").build()
                request.target == "/v2/transactions/params" -> MockResponse.Builder().body(
                    """{"genesis-id":"testnet-v1.0","genesis-hash":"SGO1GKSzyE7IEPItTxCByw9x8FmnrCDexi9/cOUJOiI=","last-round":61000000,""" +
                        """"fee":0,"min-fee":1000}""",
                ).build()
                request.target == "/v2/assets/$assetId" ->
                    MockResponse.Builder().body("""{"index":$assetId,"params":{"decimals":$decimals,"unit-name":"TKN","name":"Token"}}""").build()
                else -> MockResponse.Builder().code(404).build()
            }
        }
    }

    private suspend fun reviewAsset(scope: CoroutineScope, asset: AlgorandAsset, amount: String = "1.5"): AlgorandSendPlan = reviewPlan(
        scheduler(scope), ALGORAND_TESTNET, AlgorandAccount.addressOf(signer), asset, AlgoAddress.encode(recipient), amount, 0x1234_5678L, 3, signer,
    ).plan.getOrThrow()

    /**
     * AV-017: the decimals that scale the typed amount come from one algod answer. The review reads the asset's params again and refuses when they
     * give other decimals than the form used, so a wrong scale is never signed.
     */
    @Test
    fun theReviewRefusesAnAssetWhoseDecimalsTheNetworkGivesOtherwiseAtReview() = runBlocking<Unit> {
        algodWithAsset(777UL, decimals = 2)
        val formAsset = AlgorandAsset(777UL, "TKN", decimals = 6, held = BigInteger.valueOf(5_000_000L))

        val refusal = assertFailsWith<IllegalArgumentException> { reviewAsset(this, formAsset) }
        assertEquals("Lumio could not confirm the decimal places of TKN. Open Send again.", refusal.message)
    }

    /** AV-017: an asset that Lumio's verified list holds is sent only with the list's decimals, whatever the network answers. */
    @Test
    fun theReviewRefusesAVerifiedAssetWhoseNetworkDecimalsDifferFromTheList() = runBlocking<Unit> {
        algodWithAsset(10_458_941UL, decimals = 2) // testnet USDC has 6 places on the verified list
        val formAsset = AlgorandAsset(10_458_941UL, "USDC", decimals = 2, held = BigInteger.valueOf(5_000_000L))

        assertFailsWith<IllegalArgumentException> { reviewAsset(this, formAsset) }
    }

    /**
     * AV-017: the review of an asset the verified list does not hold shows the base units the transfer carries, in Lensly's words for an asset it
     * does not know, so a wrong scale shows before the send. A verified asset, whose decimals Lumio confirms from its list, has no such row.
     */
    @Test
    fun theReviewOfAnAssetNotOnTheVerifiedListShowsItsBaseUnits() = runBlocking<Unit> {
        algodWithAsset(777UL, decimals = 6)
        val plan = reviewAsset(this, AlgorandAsset(777UL, "TKN", decimals = 6, held = BigInteger.valueOf(5_000_000L)))
        assertEquals(
            listOf("Amount" to "1.5 TKN", "Base Units" to "1500000 base units", "Asset ID" to "777"),
            algorandRows(plan, "TKN", 6, "Algorand Testnet").map { it.label to it.value }.take(3),
        )

        algodWithAsset(10_458_941UL, decimals = 6)
        val usdc = reviewAsset(this, AlgorandAsset(10_458_941UL, "USDC", decimals = 6, held = BigInteger.valueOf(5_000_000L)))
        assertEquals(listOf("Amount", "Asset ID", "Network Fee", "Network", "From"), algorandRows(usdc, "USDC", 6, "Algorand Testnet").map { it.label })
    }

    /** A pending send of [amount] base units of the asset 777 to the recipient, in a lease, planned with [decimals] places. */
    private fun pendingAssetSend(decimals: Int, amount: Long): List<SendAttempt> = listOf(
        SendAttempt(
            index = 0,
            kind = AttemptKind.SEND,
            txid = "P".repeat(52),
            plannedFee = BigInteger.valueOf(1_000L),
            sentAtMs = 0L,
            status = AttemptStatus.PENDING,
            chain = TxStore.networkKey(ALGORAND_TESTNET),
            slot = AttemptSlot.Algorand("2b".repeat(32), 61_000_000L, 61_001_000L),
            amount = BigInteger.valueOf(amount),
            asset = TxAsset(contract = "777", symbol = "TKN", name = "TKN", decimals = decimals),
            recipient = AlgoAddress.encode(recipient),
            sendId = "pending-asset-send",
            account = AlgorandAccount.addressOf(signer),
        ),
    )

    /**
     * #3780: Replace Send fills its amount with the pending send's base units written in the decimals stored with that send. When the network now
     * answers other decimals, the form and the read at review agree with each other, so the review also refuses when the stored decimals differ:
     * 150 base units at 2 places would otherwise be planned again as 1,500,000 at 6.
     */
    @Test
    fun aSendInAPendingSendsLeaseRefusesWhenThatSendWasPlannedWithOtherDecimals() = runBlocking<Unit> {
        algodWithAsset(777UL, decimals = 6)
        val formAsset = AlgorandAsset(777UL, "TKN", decimals = 6, held = BigInteger.valueOf(5_000_000L))
        val pending = pendingAssetSend(decimals = 2, amount = 150L)
        val text = AlgorandAssets.text(pending.single().amount!!, pending.single().asset!!.decimals) // what Replace Send fills in: "1.5"

        val refusal = assertFailsWith<IllegalArgumentException> {
            reviewPlan(
                scheduler(this), ALGORAND_TESTNET, AlgorandAccount.addressOf(signer), formAsset, AlgoAddress.encode(recipient), text, 0x1234_5678L, 3,
                signer, replacing = pending,
            )
        }
        assertEquals("Lumio could not confirm the decimal places of TKN. Open Send again.", refusal.message)

        // The same decimals pass the check (whatever the plan's own outcome), so only a disagreement refuses.
        reviewPlan(
            scheduler(this), ALGORAND_TESTNET, AlgorandAccount.addressOf(signer), formAsset, AlgoAddress.encode(recipient), "1.5", 0x1234_5678L, 3,
            signer, replacing = pendingAssetSend(decimals = 6, amount = 1_500_000L),
        )
    }

    /** #3780: the Replace Send review shows the Base Units row for an asset the verified list does not hold, as the review of a new send does. */
    @Test
    fun theReplacementOfAnAssetNotOnTheVerifiedListCarriesItsBaseUnits() = runBlocking<Unit> {
        algodWithAsset(777UL, decimals = 6)
        val tkn = AlgorandAsset(777UL, "TKN", decimals = 6, held = BigInteger.valueOf(5_000_000L))
        assertEquals("1500000 base units", algorandReplacementOf(reviewAsset(this, tkn), tkn).baseUnits)

        algodWithAsset(10_458_941UL, decimals = 6)
        val usdc = AlgorandAsset(10_458_941UL, "USDC", decimals = 6, held = BigInteger.valueOf(5_000_000L))
        assertEquals(null, algorandReplacementOf(reviewAsset(this, usdc), usdc).baseUnits)
    }

    private fun scheduler(scope: CoroutineScope): Scheduler = Scheduler(
        providers = listOf(AlgorandAlgod(mapOf("testnet" to server.url("/").toString().trimEnd('/')))),
        configs = { ProviderCatalog.withDefaults(emptyMap()) },
        http = Http(OkHttpClient()),
        clock = MonotonicClock,
        random = Random(7),
        scope = scope,
    )
}

/** A transaction ID in the form algod and the indexer read. */
private const val POOL_TXID = "VOLN5LOJUU2NAHUPUHYMFX5TXEZI4WIHJDUOLLXGLO6MX53SUEUA"

/** The largest amount a transaction carries: 2^63 - 1 base units. */
private val SIGNED_LIMIT: BigInteger = BigInteger.valueOf(Long.MAX_VALUE)
