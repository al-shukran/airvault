package app.lumio.evm

import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmSigned
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.chains.evm.signer.signedFields
import app.lensly.app.export.partsOf
import app.lensly.core.evm.EvmFixtures
import app.lensly.core.evm.TxSigner
import app.lensly.core.ur.EthSignRequestEncoder
import app.lensly.core.ur.EthSignatureEncoder
import app.lensly.core.ur.UrScanner
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.HdWallet
import app.lensly.core.wallet.Mnemonic
import app.lumio.send.cancel.EvmFee
import app.lumio.send.cancel.ReplacementFee
import com.sparrowwallet.hummingbird.UR
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The cancel Lumio asks Lensly to sign with an EVM send (#2806 T4): the request carries it only when the paired Lensly announced that it signs one, and
 * Lumio keeps the cancel signature of the reply only when it signs the cancel Lumio built, by the account that sends. Any other reply keeps no cancel,
 * and the send itself still goes out. The signatures are made with the test key of the "abandon ... art" mnemonic.
 */
class EvmSendPresignedCancelTest {
    private val sepolia = EvmChain(chainId = 11155111L, name = "Sepolia", symbol = "ETH", decimals = 18, testnet = true, explorerUrl = null)
    private val from = AccountAddresses.addressAt(HdWallet(Mnemonic.toSeed(EvmFixtures.artMnemonic)).accountXpub(), 0)
    private val key = EvmFixtures.artKey
    private val otherKey = HdWallet(Mnemonic.toSeed(List(23) { "zoo" } + "vote")).privateKey(0)
    private val requestId = ByteArray(16) { 0x44 }
    private val fingerprint = 0x12345678L

    /** The network's suggested fee for the send, as the amount page read it. */
    private val suggested = EvmFee(maxFeePerGas = BigInteger.valueOf(3_500_000_000L), maxPriorityFeePerGas = BigInteger.valueOf(1_500_000_000L))

    private val send = PreparedSend(
        chain = sepolia,
        index = 0,
        from = from,
        to = RECIPIENT,
        valueWei = BigInteger.TEN.pow(16),
        nonce = 41,
        gasLimit = BigInteger.valueOf(21_000),
        maxFeePerGas = suggested.maxFeePerGas,
        maxPriorityFeePerGas = suggested.maxPriorityFeePerGas,
        balanceWei = BigInteger.TEN.pow(18),
    )

    private fun signatureOf(tx: PreparedSend, signingKey: ByteArray = key): ByteArray =
        TxSigner.signatureOf(tx.payload, EvmSigned(tx.tx.signedFields()), EvmFixtures.singleKeySigner(signingKey))

    /** Lensly's reply to [requestId]: the send's signature, and [cancelSignature] as key 4 when it is not null. */
    private fun reply(cancelSignature: ByteArray?): UR {
        val parts = partsOf(EthSignatureEncoder.encode(requestId, signatureOf(send), cancelSignature = cancelSignature))
        val scan = SignatureScan()
        return assertNotNull(parts.map { scan.onText(it) }.filterIsInstance<SignatureStep.Complete>().firstOrNull()).ur
    }

    /** The QR frames of the request for [send] with [cancel], as the Show page draws them. */
    private fun requestBytes(cancel: PreparedSend?): ByteArray =
        partsOf(EthSignRequestEncoder.encode(EvmSend.request(send, fingerprint, requestId, cancel))).joinToString("\n").encodeToByteArray()

    private fun readRequest(bytes: ByteArray): EthSignRequest {
        val scanner = UrScanner()
        bytes.decodeToString().split("\n").forEach { scanner.receive(it) }
        return assertIs<EthSignRequest.Result.Ok>(EthSignRequest.decode(assertNotNull(scanner.result()))).request
    }

    @Test
    fun aWalletWhosePairingAnnouncedNoCancelSendsTodaysRequestBytes() {
        val cancel = EvmCancel.presigned(send, suggested, signsCancel = false)

        assertNull(cancel)
        assertContentEquals(requestBytes(cancel = null), requestBytes(cancel))
        assertNull(readRequest(requestBytes(cancel)).cancelSignData)
    }

    @Test
    fun aWalletThatSignsCancelsGetsTheCancelOfTheSendInKey8() {
        val cancel = assertNotNull(EvmCancel.presigned(send, suggested, signsCancel = true))

        val request = readRequest(requestBytes(cancel))
        assertContentEquals(cancel.payload, request.cancelSignData)
        assertContentEquals(send.payload, request.signData)
        val tx = assertIs<UnsignedTx.Result.Ok>(UnsignedTx.decode(assertNotNull(request.cancelSignData), request.dataType)).tx
        assertEquals(TxType.EIP1559, tx.type)
        assertEquals(send.tx.chainId, tx.chainId)
        assertEquals(BigInteger.valueOf(41), tx.nonce)
        assertEquals(from, tx.to)
        assertEquals(BigInteger.ZERO, tx.value)
        assertEquals("0x", tx.data)
        assertEquals(BigInteger.valueOf(EvmSend.TRANSFER_GAS), tx.gasLimit)
        // The Fast stop of the suggested fee, which is above the replacement minimum over the send here.
        val fast = ReplacementFee.evmFast(suggested)
        assertEquals(fast.maxFeePerGas, tx.maxFeePerGas)
        assertEquals(fast.maxPriorityFeePerGas, tx.maxPriorityFeePerGas)
        assertTrue(EvmCancel.isCancelOf(cancel, send))
    }

    @Test
    fun theCancelFeeIsRaisedToTheReplacementMinimumOverASendThatPaysMoreThanFast() {
        val rich = send.withFees(41, send.gasLimit, BigInteger.valueOf(10_000_000_000L), BigInteger.valueOf(5_000_000_000L))

        val cancel = assertNotNull(EvmCancel.presigned(rich, suggested, signsCancel = true))

        assertEquals(ReplacementFee.evmMinimum(rich.maxFeePerGas), cancel.maxFeePerGas)
        assertEquals(ReplacementFee.evmMinimum(rich.maxPriorityFeePerGas), cancel.maxPriorityFeePerGas)
        assertTrue(EvmCancel.isCancelOf(cancel, rich))
    }

    /** A cancel replaces its send, so the send's amount is still there to pay it: a send of the whole balance keeps a cancel Cancel can use. */
    @Test
    fun theCancelOfASendOfTheWholeBalanceIsCoveredByTheBalance() {
        val whole = PreparedSend(
            sepolia, 0, from, RECIPIENT, send.balanceWei - send.maxCostWei + send.valueWei, 41, send.gasLimit, send.maxFeePerGas,
            send.maxPriorityFeePerGas, send.balanceWei,
        )
        assertEquals(whole.balanceWei, whole.maxCostWei)

        assertNull(EvmCancel.refusal(assertNotNull(EvmCancel.presigned(whole, suggested, signsCancel = true))))
    }

    @Test
    fun aCancelSignedByTheSendingAccountIsKeptWithTheSend() {
        val cancel = assertNotNull(EvmCancel.presigned(send, suggested, signsCancel = true))
        val cancelSignature = signatureOf(cancel)

        val signed = EvmSend.signed(send, requestId, reply(cancelSignature), cancel, nowMs = 1_234L).value

        val kept = assertNotNull(signed.cancel)
        assertContentEquals(assertNotNull(cancel.tx.encodeSigned(cancelSignature)), kept.raw)
        assertContentEquals(cancelSignature, kept.signature)
        assertEquals(1_234L, kept.signedAtMs)
        assertSame(cancel, kept.cancel)
        assertContentEquals(assertNotNull(send.tx.encodeSigned(signatureOf(send))), signed.raw)
    }

    @Test
    fun aReplyWithoutACancelSignatureKeepsNoCancelAndTheSendGoesOn() {
        val cancel = assertNotNull(EvmCancel.presigned(send, suggested, signsCancel = true))

        val signed = EvmSend.signed(send, requestId, reply(cancelSignature = null), cancel).value

        assertNull(signed.cancel)
        assertContentEquals(assertNotNull(send.tx.encodeSigned(signatureOf(send))), signed.raw)
    }

    @Test
    fun aCancelSignatureThatDoesNotMatchTheCancelLumioBuiltIsDiscarded() {
        val cancel = assertNotNull(EvmCancel.presigned(send, suggested, signsCancel = true))
        val otherFee = EvmCancel.withFees(cancel, cancel.withFees(41, cancel.gasLimit, cancel.maxFeePerGas + BigInteger.ONE, cancel.maxPriorityFeePerGas))
        val otherNonce = PreparedSend(sepolia, 0, from, from, BigInteger.ZERO, 42, cancel.gasLimit, cancel.maxFeePerGas, cancel.maxPriorityFeePerGas, cancel.balanceWei)
        val cases = listOf(
            "signed by another key" to signatureOf(cancel, otherKey),
            "a signature of another cancel" to signatureOf(otherFee),
            "a signature of a cancel in another nonce" to signatureOf(otherNonce),
            "the send's own signature" to signatureOf(send),
            "not an EIP-1559 signature" to signatureOf(cancel).also { it[64] = 27 },
        )
        for ((name, cancelSignature) in cases) {
            val signed = EvmSend.signed(send, requestId, reply(cancelSignature), cancel).value

            assertNull(signed.cancel, name)
            assertContentEquals(assertNotNull(send.tx.encodeSigned(signatureOf(send))), signed.raw, name)
        }
    }

    @Test
    fun aCancelThatIsNotTheCancelOfTheSendIsNotKeptEvenWhenItsSignatureVerifies() {
        val good = assertNotNull(EvmCancel.presigned(send, suggested, signsCancel = true))
        fun like(nonce: Long = 41, to: String = from, value: BigInteger = BigInteger.ZERO, maxFee: BigInteger = good.maxFeePerGas, tip: BigInteger = good.maxPriorityFeePerGas) =
            PreparedSend(sepolia, 0, from, to, value, nonce, good.gasLimit, maxFee, tip, good.balanceWei)
        val cases = listOf(
            "another nonce" to like(nonce = 42),
            "to another address" to like(to = RECIPIENT),
            "a value of 1 wei" to like(value = BigInteger.ONE),
            "the send's own fee cap" to like(maxFee = send.maxFeePerGas),
            "the send's own priority fee" to like(tip = send.maxPriorityFeePerGas),
        )
        for ((name, cancel) in cases) {
            val signed = EvmSend.signed(send, requestId, reply(signatureOf(cancel)), cancel).value

            assertNull(signed.cancel, name)
        }
    }

    @Test
    fun aCancelSignatureForARequestThatCarriedNoCancelIsDiscarded() {
        val cancel = assertNotNull(EvmCancel.presigned(send, suggested, signsCancel = true))

        assertNull(EvmSend.signed(send, requestId, reply(signatureOf(cancel)), cancel = null).value.cancel)
    }

    private companion object {
        const val RECIPIENT = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
    }
}
