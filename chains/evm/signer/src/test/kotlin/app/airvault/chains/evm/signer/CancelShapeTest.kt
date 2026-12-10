package app.airvault.chains.evm.signer

import app.airvault.chains.evm.evmManifest
import app.airvault.core.model.Approval
import app.airvault.core.model.ChainId
import app.airvault.core.model.Coverage
import app.airvault.core.model.Curve
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.NetworkLabel
import app.airvault.core.model.Review
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.text
import app.airvault.core.signer.AppRequest
import app.airvault.core.signer.EcdsaSignature
import app.airvault.core.signer.KeyAccess
import app.airvault.core.signer.Path
import app.airvault.core.signer.PublicKey
import app.airvault.core.signer.RequestHeader
import app.airvault.core.signer.RequestKind
import app.airvault.core.signer.SignerRef
import app.lensly.core.evm.Secp256k1
import app.lensly.core.evm.TxSigner
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.PathStep
import java.math.BigInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric

/**
 * The cancel Lensly signs with a send (#2806): [CancelShape.of] accepts only the cancel of the send, from the key that signs it to that key's own
 * address, and [EvmSigner] signs it with the send in one answer, or refuses the whole request before any key is read.
 */
class CancelShapeTest {
    @Test
    fun theCancelOfTheSendIsAccepted() {
        assertEquals(CANCEL, shapeOf(SEND, bytesOf(CANCEL), DataType.TYPED_TRANSACTION, SENDER))
        assertEquals(CANCEL, shapeOf(SEND, bytesOf(CANCEL), DataType.TYPED_TRANSACTION, SENDER.lowercase()))
    }

    @Test
    fun aCancelThatChangesAnyRuledFieldIsRefused() {
        val cases = mapOf(
            "other nonce" to CANCEL.copy(nonce = BigInteger.valueOf(42)),
            "other chain ID" to CANCEL.copy(chainId = BigInteger.TEN),
            "value 1 wei" to CANCEL.copy(value = BigInteger.ONE),
            "a data byte" to CANCEL.copy(data = "0x00"),
            "to another address" to CANCEL.copy(to = OTHER),
            "a contract creation" to CANCEL.copy(to = null),
            "other type" to CANCEL.copy(type = TxType.EIP2930, gasPrice = gwei(14), maxPriorityFeePerGas = null, maxFeePerGas = null),
            "an access list" to CANCEL.copy(accessList = listOf(AccessListEntry(SENDER, emptyList()))),
            "the send's max fee per gas" to CANCEL.copy(maxFeePerGas = SEND.maxFeePerGas),
            "the send's priority fee" to CANCEL.copy(maxPriorityFeePerGas = SEND.maxPriorityFeePerGas),
        )
        for ((name, cancel) in cases) {
            assertNull(shapeOf(SEND, bytesOf(cancel), DataType.TYPED_TRANSACTION, SENDER), name)
        }
    }

    /** A legacy or EIP-2930 cancel pays by gas price: a higher one is accepted, the send's own is refused, and the review shows "Gas Price". */
    @Test
    fun aLegacyOrEip2930CancelMustPayAHigherGasPriceAndShowsIt() {
        for ((type, dataType) in listOf(TxType.LEGACY_EIP155 to DataType.TRANSACTION, TxType.EIP2930 to DataType.TYPED_TRANSACTION)) {
            val send = UnsignedTx(type, BigInteger.ONE, BigInteger.valueOf(41), OTHER, BigInteger.TEN, "0x", BigInteger.valueOf(21_000), gwei(20), null, null)
            val cancel = send.copy(to = SENDER, value = BigInteger.ZERO, gasPrice = gwei(22))

            assertEquals(cancel, shapeOf(send, bytesOf(cancel), dataType, SENDER), "$type")
            assertNull(shapeOf(send, bytesOf(cancel.copy(gasPrice = gwei(20))), dataType, SENDER), "$type")
            val section = CancelShape.shownIn(reviewOf(), cancel, "PulsarNova", null).sections.single { it.heading == CancelShape.HEADING }
            assertEquals(
                listOf("To" to "Your account · PulsarNova", "Value" to "0 base units", "Nonce" to "41", "Gas Price" to "22 gwei", "Max Fee" to "462000000000000 base units"),
                section.rows.map { it.label to it.value.text() },
                "$type",
            )
        }
    }

    @Test
    fun bytesThatDoNotReadAsATransactionOfTheRequestsTypeAreRefused() {
        assertNull(shapeOf(SEND, bytesOf(CANCEL), DataType.TRANSACTION, SENDER))
        assertNull(shapeOf(SEND, bytesOf(CANCEL) + 0x00, DataType.TYPED_TRANSACTION, SENDER))
    }

    /** The cancel's bytes must be the canonical form of its fields, as a send's must: the reader refuses a nonce written in the long form. */
    @Test
    fun bytesThatAreNotTheCanonicalFormOfTheirFieldsAreRefused() {
        val canonical = bytesOf(CANCEL)
        // 0x02, a one-byte list header, the chain ID 0x01, then the nonce 41 as the single byte 0x29, written here as 0x81 0x29.
        val long = byteArrayOf(canonical[0], (canonical[1] + 1).toByte(), canonical[2], 0x81.toByte()) + canonical.copyOfRange(3, canonical.size)

        assertNull(shapeOf(SEND, long, DataType.TYPED_TRANSACTION, SENDER))
    }

    @Test
    fun theReviewShowsTheCancelInTheApprovedWords() {
        val review = CancelShape.shownIn(reviewOf(), CANCEL, "PulsarNova", null)

        assertEquals(
            "Lensly also signs a cancel for this send: 0 base units to this same account, nonce 41, max fee 294000000000000 base units. " +
                "Whoever holds the signed cancel can send it. It moves no funds away from you, and it can stop this send only if it confirms first.",
            review.warnings.single { it.code == CancelShape.WARNING_CODE }.message,
        )
        val section = review.sections.single { it.heading == "Also Signed: Its Cancel" }
        assertEquals(
            listOf("To" to "Your account · PulsarNova", "Value" to "0 base units", "Nonce" to "41", "Max Fee per Gas" to "14 gwei", "Max Fee" to "294000000000000 base units"),
            section.rows.map { it.label to it.value.text() },
        )
        assertTrue(CancelShape.isShownIn(review, CANCEL.nonce))
    }

    @Test
    fun aValidPairGivesTwoSignaturesThatVerifyForTheTwoHashes() {
        val request = requestOf(cancel = bytesOf(CANCEL))
        val keys = FakeKeys(KEY)

        val fields = fieldsOf(EvmSigner.sign(EvmSigner.decode(request), approvalOf(shownCancel = true), keys).cbor)

        assertEquals(SENDER, TxSigner.recoverSigner(bytesOf(SEND), (fields.getValue(2L) as Cbor.Bytes).value))
        assertEquals(SENDER, TxSigner.recoverSigner(bytesOf(CANCEL), (fields.getValue(4L) as Cbor.Bytes).value))
        assertEquals(listOf(SIGNING_PATH, SIGNING_PATH), keys.signedPaths, "One key path signs both")
    }

    /** The signer's decode reads the cancel, before any key is opened, so its sign reads no bytes under the keys (#1910). */
    @Test
    fun theSignersDecodeReadsTheCancel() {
        assertEquals(CANCEL, EvmSigner.decode(requestOf(cancel = bytesOf(CANCEL))).cancel)
        assertNull(EvmSigner.decode(requestOf(cancel = bytesOf(CANCEL) + 0x00)).cancel)
        assertNull(EvmSigner.decode(requestOf(cancel = null)).cancel)
    }

    @Test
    fun aRequestWithoutACancelIsAnsweredAsBefore() {
        val keys = FakeKeys(KEY)

        val response = EvmSigner.sign(EvmSigner.decode(requestOf(cancel = null)), approvalOf(shownCancel = false), keys)

        val signature = (fieldsOf(response.cbor).getValue(2L) as Cbor.Bytes).value
        assertContentEquals(EvmSignResponse.cbor(REQUEST_ID, signature), response.cbor)
        assertEquals(1, keys.signedPaths.size)
    }

    @Test
    fun aCancelTheApprovedReviewDoesNotShowIsRefusedBeforeAnyKeyIsRead() {
        assertRefusedWithoutAKey(requestOf(cancel = bytesOf(CANCEL)), approvalOf(shownCancel = false))
    }

    @Test
    fun aCancelOfAnotherShapeIsRefusedAtSigningBeforeAnyKeyIsRead() {
        assertRefusedWithoutAKey(requestOf(cancel = bytesOf(CANCEL.copy(to = OTHER))), approvalOf(shownCancel = true))
        assertRefusedWithoutAKey(requestOf(cancel = bytesOf(CANCEL.copy(nonce = BigInteger.valueOf(40)))), approvalOf(shownCancel = true))
    }

    /** The signer signs the cancel only when the approved review shows that cancel: its section with the same nonce, and its one banner sentence. */
    @Test
    fun aReviewThatShowsAnotherCancelOrNotItsOneSentenceIsRefusedBeforeAnyKeyIsRead() {
        val shown = CancelShape.shownIn(reviewOf(), CANCEL, "PulsarNova", null)
        val cases = mapOf(
            "another nonce" to CancelShape.shownIn(reviewOf(), CANCEL.copy(nonce = BigInteger.valueOf(40)), "PulsarNova", null),
            "no banner sentence" to shown.copy(warnings = shown.warnings.filterNot { it.code == CancelShape.WARNING_CODE }),
            "the banner sentence twice" to shown.copy(warnings = shown.warnings + shown.warnings),
        )
        for ((name, review) in cases) {
            val approval = requireNotNull(Approval.of(review, emptySet(), "wallet", 0, ByteArray(0))) { name }
            assertRefusedWithoutAKey(requestOf(cancel = bytesOf(CANCEL)), approval, name)
        }
    }

    private fun assertRefusedWithoutAKey(request: AppRequest, approval: Approval, case: String = "") {
        val keys = FakeKeys(KEY)

        val refusal = assertFailsWith<IllegalArgumentException>(case) { EvmSigner.sign(EvmSigner.decode(request), approval, keys) }

        assertEquals(READER_FALLBACK, refusal.message, case)
        assertEquals(0, keys.publicKeyReads, "A refusal reads no key: $case")
        assertTrue(keys.signedPaths.isEmpty(), "A refused request signs nothing: $case")
    }

    /** The cancel that [bytes] hold when it is the cancel of [send] that [signer] sends to itself, as the app checks it: read, then ruled on. */
    private fun shapeOf(send: UnsignedTx, bytes: ByteArray, dataType: DataType, signer: String): UnsignedTx? =
        CancelShape.decode(bytes, dataType)?.let { CancelShape.of(send, it, signer) }

    private fun requestOf(cancel: ByteArray?): AppRequest {
        val request = EthSignRequest(REQUEST_ID, bytesOf(SEND), DataType.TYPED_TRANSACTION, 1L, SIGNING_PATH.steps, null, null, null, cancel)
        val header = RequestHeader(evmManifest.id, CHAIN, RequestKind.TRANSACTION, listOf(SignerRef(null, SIGNING_PATH.steps)), REQUEST_ID)
        return AppRequest(header, EvmRequestBody.encode(EvmRequestParser.parsedOf(request)))
    }

    /** The approval of a review whose From is [SENDER], with the cancel shown when [shownCancel]. The sign port checks the request bytes. */
    private fun approvalOf(shownCancel: Boolean): Approval {
        val review = if (shownCancel) CancelShape.shownIn(reviewOf(), CANCEL, "PulsarNova", null) else reviewOf()
        return requireNotNull(Approval.of(review, emptySet(), "wallet", 0, ByteArray(0)))
    }

    private fun reviewOf(): Review = Review(
        title = "Native Transfer",
        chain = CHAIN,
        network = NetworkLabel(name = "Ethereum", testnet = false, detail = null),
        summary = emptyList(),
        facts = emptyList(),
        sections = listOf(ReviewSection("Transaction", listOf(ReviewRow(FROM_LABEL, DisplayValue.Address(CHAIN, SENDER), null)))),
        warnings = emptyList(),
        coverage = Coverage(decoded = emptySet(), excluded = emptyMap()),
    )

    private fun fieldsOf(cbor: ByteArray): Map<Long, Cbor> =
        assertIs<Cbor.Dict>(Cbor.decode(cbor)).entries.associate { (key, value) -> (key as Cbor.Uint).value to value }

    /** Key access that holds [key] for every path, and records each public key read and the path of each digest it signs. */
    private class FakeKeys(private val key: ByteArray) : KeyAccess {
        val signedPaths = mutableListOf<Path>()
        var publicKeyReads = 0

        override fun publicKey(curve: Curve, path: Path): PublicKey {
            publicKeyReads++
            return PublicKey(curve, Sign.CURVE_PARAMS.g.multiply(BigInteger(1, key)).normalize().getEncoded(true))
        }

        override fun signEcdsaSecp256k1(path: Path, digest32: ByteArray): EcdsaSignature {
            signedPaths += path
            return Secp256k1.sign(digest32, key)
        }

        override fun signSchnorrBip340(path: Path, digest32: ByteArray, tweak: ByteArray?): ByteArray = error("not used by EVM")

        override fun signEd25519(curve: Curve, path: Path, message: ByteArray): ByteArray = error("not used by EVM")
    }

    private companion object {
        /** The EIP-155 specification's example key, which has never held funds. */
        val KEY: ByteArray = Numeric.hexStringToByteArray("0x" + "46".repeat(32))
        val SENDER: String = Keys.toChecksumAddress(Keys.getAddress(ECKeyPair.create(KEY).publicKey))
        const val OTHER = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
        val CHAIN = ChainId("eip155:1")
        val REQUEST_ID: ByteArray = Numeric.hexStringToByteArray("9b1deb4d3b7d4bad9bdd2b0d7b3dcb6d")
        val SIGNING_PATH = Path(listOf(PathStep(44, true), PathStep(60, true), PathStep(0, true), PathStep(0, false), PathStep(0, false)))

        /** A send of 4.85 ETH at nonce 41, and its cancel at 14 gwei, as the approved frame presign-lensly draws them. */
        val SEND = UnsignedTx(
            type = TxType.EIP1559,
            chainId = BigInteger.ONE,
            nonce = BigInteger.valueOf(41),
            to = OTHER,
            value = BigInteger("4850000000000000000"),
            data = "0x",
            gasLimit = BigInteger.valueOf(21_000),
            gasPrice = null,
            maxPriorityFeePerGas = gwei(1),
            maxFeePerGas = BigInteger.valueOf(2_400_000_000L),
        )
        val CANCEL = SEND.copy(to = SENDER, value = BigInteger.ZERO, maxPriorityFeePerGas = gwei(2), maxFeePerGas = gwei(14))

        fun gwei(n: Long): BigInteger = BigInteger.valueOf(n).multiply(BigInteger.TEN.pow(9))

        fun bytesOf(tx: UnsignedTx): ByteArray = checkNotNull(tx.encode())
    }
}
