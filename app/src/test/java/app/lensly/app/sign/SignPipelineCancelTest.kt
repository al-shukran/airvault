package app.lensly.app.sign

import app.airvault.chains.evm.signer.CancelShape
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.core.model.text
import app.lensly.core.evm.TxSigner
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.parse.inProcessSandboxParser
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.UrScanner
import app.lensly.core.wallet.HdWallet
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.shippedRegistry
import java.math.BigInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.crypto.Keys
import org.web3j.utils.Numeric

/**
 * A request that carries a cancel (#2806), as Lumio sends it, through the Parser Sandbox and the pipeline: Lensly shows and signs the cancel only
 * when it is the cancel of the send that the signing account sends to itself, and refuses the whole request otherwise.
 */
class SignPipelineCancelTest {
    @Test
    fun theReviewShowsTheCancelBesideTheSendInTheApprovedWords() {
        val ready = ready(requestCbor(SEND, CANCEL))

        assertEquals(CANCEL, ready.cancel)
        assertEquals(
            "Lensly also signs a cancel for this send: 0 ETH to this same account, nonce 41, max fee 0.000294 ETH. Whoever holds the signed " +
                "cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first.",
            ready.review.warnings.last().message,
        )
        assertNull(ready.review.warnings.last().acknowledge, "The cancel sentence has no check to tick")
        val section = ready.review.sections.last()
        assertEquals("Also Signed: Its Cancel", section.heading)
        assertEquals(
            listOf(
                "To" to "Your account · PulsarNova",
                "Value" to "0 ETH",
                "Nonce" to "41",
                "Max Fee per Gas" to "14 gwei",
                "Max Fee" to "0.000294 ETH",
            ),
            section.rows.map { it.label to it.value.text() },
        )
    }

    /** The cancel section is added after the send's review, so it follows the origin row, which follows the send's own recipient and amount. */
    @Test
    fun theCancelSectionFollowsTheOriginRowOfTheSend() {
        val ready = ready(requestCbor(SEND, CANCEL, origin = "app.example"))

        assertEquals(
            listOf("To", "Amount", "Claimed by Request (Not Verified)", "To", "Value"),
            ready.review.sections.flatMap { it.rows }.map { it.label }.filter { it in setOf("To", "Amount", "Claimed by Request (Not Verified)", "Value") },
        )
        assertEquals(CancelShape.HEADING, ready.review.sections.last().heading)
    }

    @Test
    fun aValidPairGivesTwoSignaturesThatVerifyForTheTwoHashes() {
        val fields = answerOf(ready(requestCbor(SEND, CANCEL)))

        assertEquals(ACCOUNT, TxSigner.recoverSigner(bytesOf(SEND), (fields.getValue(2L) as Cbor.Bytes).value))
        assertEquals(ACCOUNT, TxSigner.recoverSigner(bytesOf(CANCEL), (fields.getValue(4L) as Cbor.Bytes).value))
    }

    @Test
    fun aRequestWithoutACancelBehavesAsBefore() {
        val ready = ready(requestCbor(SEND, cancel = null))

        assertNull(ready.cancel)
        assertTrue(ready.review.sections.none { it.heading == CancelShape.HEADING })
        assertTrue(ready.review.warnings.none { it.code == CancelShape.WARNING_CODE })
        val fields = answerOf(ready)
        assertEquals(setOf(1L, 2L, 3L), fields.keys)
        assertEquals(ACCOUNT, TxSigner.recoverSigner(bytesOf(SEND), (fields.getValue(2L) as Cbor.Bytes).value))
    }

    /** Each field the cancel check rules on, broken alone, refuses the whole request with the reader's fallback sentence: nothing is shown or signed. */
    @Test
    fun aCancelWithAnyBrokenFieldRefusesTheWholeRequest() {
        val cases = mapOf(
            "other nonce" to CANCEL.copy(nonce = BigInteger.valueOf(42)),
            "other chain ID" to CANCEL.copy(chainId = BigInteger.valueOf(10)),
            "value 1 wei" to CANCEL.copy(value = BigInteger.ONE),
            "a data byte" to CANCEL.copy(data = "0x00"),
            "to of another address" to CANCEL.copy(to = RECIPIENT),
            "to the account of another path" to CANCEL.copy(to = Keys.toChecksumAddress(WALLET.address(1))),
            "other type" to CANCEL.copy(type = TxType.EIP2930, gasPrice = gwei(14), maxPriorityFeePerGas = null, maxFeePerGas = null),
            "a fee that is not higher" to CANCEL.copy(maxFeePerGas = SEND.maxFeePerGas),
        )
        for ((name, cancel) in cases) {
            assertEquals(READER_FALLBACK, assertIs<Prepared.Refused>(prepared(requestCbor(SEND, cancel)), name).reason, name)
        }
    }

    private fun prepared(cbor: ByteArray): Prepared = SignPipeline(shippedRegistry(), inProcessSandboxParser).prepare(cbor, VIEW)

    private fun ready(cbor: ByteArray): Prepared.Ready = assertIs<Prepared.Ready>(prepared(cbor))

    /** The fields of the eth-signature that answers [ready], signed with account 0's key. */
    private fun answerOf(ready: Prepared.Ready): Map<Long, Cbor> {
        val scanner = UrScanner()
        assertTrue(scanner.receive(signFramesOf(ready, WALLET.privateKey(0, 0)).single()))
        val ur = assertNotNull(scanner.result())
        assertEquals("eth-signature", ur.type)
        return (Cbor.decode(ur.cborBytes) as Cbor.Dict).entries.associate { (key, value) -> (key as Cbor.Uint).value to value }
    }

    /** An eth-sign-request for account 0 on Ethereum, as Lumio sends it, with [cancel] as key 8 and [origin] as key 7 when they are not null. */
    private fun requestCbor(send: UnsignedTx, cancel: UnsignedTx?, origin: String? = null): ByteArray {
        val path = listOf(44L to true, 60L to true, 0L to true, 0L to false, 0L to false)
        val fields = listOfNotNull(
            1L to Cbor.Tagged(37, Cbor.Bytes(REQUEST_ID)),
            2L to Cbor.Bytes(bytesOf(send)),
            3L to Cbor.Uint(4),
            4L to Cbor.Uint(1),
            5L to Cbor.Tagged(
                304,
                Cbor.Dict(
                    listOf(
                        Cbor.Uint(1) to Cbor.Arr(path.flatMap { (step, hardened) -> listOf(Cbor.Uint(step), Cbor.Bool(hardened)) }),
                        Cbor.Uint(2) to Cbor.Uint(WALLET.masterFingerprint.toLong() and 0xFFFFFFFFL),
                    ),
                ),
            ),
            origin?.let { 7L to Cbor.Text(it) },
            cancel?.let { 8L to Cbor.Bytes(bytesOf(it)) },
        )
        return Cbor.encode(Cbor.Dict(fields.map { (key, value) -> Cbor.Uint(key) to value }))
    }

    private companion object {
        val WALLET by lazy { HdWallet(Mnemonic.toSeed(List(23) { "abandon" } + "art")) }
        val ACCOUNT: String by lazy { Keys.toChecksumAddress(WALLET.address(0)) }
        val VIEW by lazy {
            WalletView(
                id = "wallet-mnemonic",
                masterFingerprint = WALLET.masterFingerprint,
                accountCount = 2,
                autoNameBase = "Air 1",
                accountNames = mapOf(0 to "PulsarNova"),
                addressAt = { account, index -> WALLET.address(account, index) },
            )
        }
        const val RECIPIENT = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
        val REQUEST_ID: ByteArray = Numeric.hexStringToByteArray("9b1deb4d3b7d4bad9bdd2b0d7b3dcb6d")

        /** A send of 4.85 ETH at nonce 41, and its cancel at 14 gwei, as the approved frame presign-lensly draws them. */
        val SEND by lazy {
            UnsignedTx(
                type = TxType.EIP1559,
                chainId = BigInteger.ONE,
                nonce = BigInteger.valueOf(41),
                to = RECIPIENT,
                value = BigInteger("4850000000000000000"),
                data = "0x",
                gasLimit = BigInteger.valueOf(21_000),
                gasPrice = null,
                maxPriorityFeePerGas = gwei(1),
                maxFeePerGas = BigInteger.valueOf(2_400_000_000L),
            )
        }
        val CANCEL by lazy { SEND.copy(to = ACCOUNT, value = BigInteger.ZERO, maxPriorityFeePerGas = gwei(2), maxFeePerGas = gwei(14)) }

        fun gwei(n: Long): BigInteger = BigInteger.valueOf(n).multiply(BigInteger.TEN.pow(9))

        fun bytesOf(tx: UnsignedTx): ByteArray = checkNotNull(tx.encode())
    }
}
