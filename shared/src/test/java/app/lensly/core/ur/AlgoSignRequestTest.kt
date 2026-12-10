package app.lensly.core.ur

import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.AlgoSignRequestEncoder
import app.airvault.chains.algorand.AlgoSignType
import app.airvault.core.signer.UNKNOWN_REQUEST
import app.lensly.core.parse.READER_FALLBACK
import app.lensly.app.export.partsOf
import com.sparrowwallet.hummingbird.UR
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

private const val UNSUPPORTED_TYPE = "This request names a signing type Lensly does not read."

class AlgoSignRequestTest {

    private val requestId = ByteArray(16) { (0x20 + it).toByte() }
    private val signData = ByteArray(96) { (it * 3).toByte() }
    private val address = "A".repeat(58)

    private fun scanned(parts: List<String>): UR {
        val scanner = UrScanner()
        parts.forEach { scanner.receive(it) }
        return assertNotNull(scanner.result())
    }

    private fun ledgerPath(account: Int = 0) =
        listOf(PathStep(44, true), PathStep(283, true), PathStep(account, true), PathStep(0, false), PathStep(0, false))

    private fun requestOf(
        signData: ByteArray = this.signData,
        path: List<PathStep> = ledgerPath(),
        fingerprint: Int? = 0x73c5da0a,
        signType: AlgoSignType = AlgoSignType.TRANSACTION,
    ) = AlgoSignRequest(requestId, signData, path, fingerprint, address, "Lumio", signType)

    @Test
    fun aRequestReadsBackToItsFields() {
        val request = requestOf()

        val parsed = okOf(AlgoSignRequest.decode(scanned(partsOf(AlgoSignRequestEncoder.encode(request)))))

        assertContentEquals(requestId, parsed.requestId)
        assertContentEquals(signData, parsed.signData)
        assertEquals(request.derivationPath, parsed.derivationPath)
        assertEquals(0x73c5da0a, parsed.sourceFingerprint)
        assertEquals(address, parsed.address)
        assertEquals("Lumio", parsed.origin)
        assertEquals(AlgoSignType.TRANSACTION, parsed.signType)
    }

    @Test
    fun aMessageWithoutFingerprintReadsBack() {
        val request = requestOf(fingerprint = null, signType = AlgoSignType.MESSAGE)

        val parsed = okOf(AlgoSignRequest.decode(scanned(partsOf(AlgoSignRequestEncoder.encode(request)))))

        assertNull(parsed.sourceFingerprint)
        assertEquals(AlgoSignType.MESSAGE, parsed.signType)
    }

    @Test
    fun aLargeRequestIsAnAnimatedCodeThatReadsBack() {
        val large = ByteArray(900) { (it * 13).toByte() }

        val parts = partsOf(AlgoSignRequestEncoder.encode(requestOf(signData = large), maxFragment = 100))

        assertTrue(parts.size > 1)
        assertContentEquals(large, okOf(AlgoSignRequest.decode(scanned(parts))).signData)
    }

    @Test
    fun theFrameCarriesKeysOneToSixWithTheirTypes() {
        // The request is about 220 bytes, so it is an animated code. Scanning every part gives the whole payload.
        val parts = partsOf(AlgoSignRequestEncoder.encode(requestOf()))
        assertTrue(parts.first().startsWith("UR:ALGO-SIGN-REQUEST/"), parts.first())

        val root = Cbor.decode(scanned(parts).cborBytes) as Cbor.Dict
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L), root.entries.map { (it.first as Cbor.Uint).value })
        assertEquals(37L, (root.entries[0].second as Cbor.Tagged).tag)
        assertIs<Cbor.Bytes>(root.entries[1].second)
        assertEquals(304L, (root.entries[2].second as Cbor.Tagged).tag)
        assertIs<Cbor.Text>(root.entries[3].second)
        assertIs<Cbor.Text>(root.entries[4].second)
        assertEquals(1L, (root.entries[5].second as Cbor.Uint).value)
    }

    @Test
    fun aRequestThatLenslyWouldRefuseIsNotEncoded() {
        assertFailsWith<IllegalArgumentException> { AlgoSignRequestEncoder.encode(requestOf(signData = ByteArray(0))) }
        assertFailsWith<IllegalArgumentException> { AlgoSignRequestEncoder.encode(requestOf(signData = ByteArray(64 * 1024 + 1))) }
        assertFailsWith<IllegalArgumentException> { AlgoSignRequestEncoder.encode(requestOf(path = ledgerPath().dropLast(1))) }
        assertFailsWith<IllegalArgumentException> {
            AlgoSignRequestEncoder.encode(AlgoSignRequest(ByteArray(15), signData, ledgerPath(), null, address, "Lumio", AlgoSignType.TRANSACTION))
        }
    }

    @Test
    fun signTypeOneAndTwoDecodeAndOtherValuesAreRefused() {
        assertEquals(AlgoSignType.TRANSACTION, okOf(AlgoSignRequest.decode(payload(6L to Cbor.Uint(1)))).signType)
        assertEquals(AlgoSignType.MESSAGE, okOf(AlgoSignRequest.decode(payload(6L to Cbor.Uint(2)))).signType)
        // The refusal names the rule only: the scanned value never reaches the text the owner reads (#2021).
        for (wire in listOf(0L, 3L, 255L, 987_654_321L)) {
            val reason = rejectedReason(payload(6L to Cbor.Uint(wire)))
            assertEquals(UNSUPPORTED_TYPE, reason, "signType $wire")
            assertFalse(reason.contains(wire.toString()), reason)
        }
        assertNotEquals(UNSUPPORTED_TYPE, rejectedReason(payload(6L to null)))
    }

    // A repeated key is refused by the key-order check of the CBOR reader, and the scanned key never reaches the text (#2021).
    @Test
    fun aRepeatedMapKeyIsRefusedWithNoScannedValue() {
        val fields = assertIs<Cbor.Dict>(Cbor.decode(payload())).entries
        val key = Cbor.Uint(987_654_321L)

        val reason = assertIs<AlgoSignRequest.Result.Rejected>(
            AlgoSignRequest.decode(Cbor.encode(Cbor.Dict(fields + (key to Cbor.Uint(1L)) + (key to Cbor.Uint(1L))))),
        ).reason

        assertEquals("CBOR map keys are not in strictly increasing order", reason)
        assertFalse(reason.contains("987654321"), reason)
    }

    @Test
    fun everyKeyIsRequired() {
        val names = mapOf(
            1L to "requestId",
            2L to "signData",
            3L to "derivationPath",
            4L to "address",
            5L to "origin",
            6L to "signType",
        )
        for ((key, name) in names) {
            assertTrue(rejectedReason(payload(key to null)).contains("$name is missing"), name)
        }
    }

    @Test
    fun aKeyLenslyDoesNotReadIsRefusedNotIgnored() {
        assertEquals(
            "This request uses something this Lensly does not know. It may come from a newer Lumio. Nothing was signed.",
            rejectedReason(payload(8L to Cbor.Uint(0))),
        )
    }

    /** Key 7 is the cancel Lensly signs with a transaction (#2806): it reads up to its cap, and a request without it reads as before. */
    @Test
    fun aTransactionReadsItsCancelUpToTheCap() {
        val atCap = ByteArray(AlgoSignRequest.MAX_CANCEL_SIGN_DATA_BYTES) { 1 }

        assertContentEquals(atCap, okOf(AlgoSignRequest.decode(payload(7L to Cbor.Bytes(atCap)))).cancelSignData)
        assertNull(okOf(AlgoSignRequest.decode(payload())).cancelSignData)
    }

    /**
     * Lumio writes the cancel as key 7 (#2806): a transaction with a cancel reads back the same bytes, a message with a cancel is never encoded, since
     * Lensly refuses it, and a request without a cancel encodes byte for byte as before, with no key 7.
     */
    @Test
    fun theEncoderWritesTheCancelAsKey7() {
        val cancel = ByteArray(250) { (it * 7 + 1).toByte() }
        val withCancel = AlgoSignRequest(requestId, signData, ledgerPath(), 0x73c5da0a, address, "Lumio", AlgoSignType.TRANSACTION, cancel)

        val parsed = okOf(AlgoSignRequest.decode(scanned(partsOf(AlgoSignRequestEncoder.encode(withCancel)))))
        assertContentEquals(cancel, parsed.cancelSignData)
        assertContentEquals(signData, parsed.signData)

        val message = AlgoSignRequest(requestId, signData, ledgerPath(), 0x73c5da0a, address, "Lumio", AlgoSignType.MESSAGE, cancel)
        assertFailsWith<IllegalArgumentException> { AlgoSignRequestEncoder.encode(message) }

        val plain = scanned(partsOf(AlgoSignRequestEncoder.encode(requestOf()))).cborBytes
        assertNull(okOf(AlgoSignRequest.decode(plain)).cancelSignData)
        assertFalse(assertIs<Cbor.Dict>(Cbor.decode(plain)).entries.any { (key, _) -> (key as? Cbor.Uint)?.value == 7L }, "no key 7 without a cancel")
    }

    /** Any other key 7 refuses the whole request with the reader's fallback sentence, so the cancel adds no refusal text (#2806). */
    @Test
    fun aCancelThatIsNotBytesWithinTheCapOfATransactionIsRefusedWithTheFallbackSentence() {
        val cases = listOf(
            "a cancel with a message to sign" to payload(6L to Cbor.Uint(2), 7L to Cbor.Bytes(ByteArray(32) { 1 })),
            "a cancel that is not bytes" to payload(7L to Cbor.Uint(1L)),
            "an empty cancel" to payload(7L to Cbor.Bytes(ByteArray(0))),
            "a cancel one byte over the cap" to payload(7L to Cbor.Bytes(ByteArray(AlgoSignRequest.MAX_CANCEL_SIGN_DATA_BYTES + 1))),
        )
        for ((case, bytes) in cases) assertEquals(READER_FALLBACK, rejectedReason(bytes), case)
    }

    @Test
    fun aKeyOutsideTheSevenFieldsIsRefusedIncludingOneFromTheFormerReservedRange() {
        assertEquals(UNKNOWN_REQUEST, rejectedReason(payload(999L to Cbor.Uint(0))))
        assertEquals(UNKNOWN_REQUEST, rejectedReason(payload(1000L to Cbor.Uint(0))))
    }

    @Test
    fun theDerivationPathIsTheLedgerAlgorandShape() {
        assertIs<AlgoSignRequest.Result.Ok>(AlgoSignRequest.decode(payload(3L to keypath(ledgerComponents(account = 7)))))

        val refusals = mapOf(
            "Solana's coin type" to components(44L to true, 501L to true, 0L to true, 0L to false, 0L to false),
            "Ethereum's coin type" to components(44L to true, 60L to true, 0L to true, 0L to false, 0L to false),
            "a purpose of 49" to components(49L to true, 283L to true, 0L to true, 0L to false, 0L to false),
            "a non-hardened account" to components(44L to true, 283L to true, 0L to false, 0L to false, 0L to false),
            "a hardened change step" to components(44L to true, 283L to true, 0L to true, 0L to true, 0L to false),
            "a change of 1" to components(44L to true, 283L to true, 0L to true, 1L to false, 0L to false),
            "a non-hardened index step" to components(44L to true, 283L to true, 0L to true, 0L to false, 1L to false),
            "a path of four steps" to components(44L to true, 283L to true, 0L to true, 0L to false),
            "a path of six steps" to components(44L to true, 283L to true, 0L to true, 0L to false, 0L to false, 0L to false),
        )
        for ((name, path) in refusals) {
            assertIs<AlgoSignRequest.Result.Rejected>(AlgoSignRequest.decode(payload(3L to keypath(path))), name)
        }

        // A tag 305 wrapper is a wrong tag, not a keypath.
        assertTrue(rejectedReason(payload(3L to Cbor.Tagged(305, dictOf(1L to Cbor.Arr(ledgerComponents()))))).contains("tag 304"))
    }

    @Test
    fun signDataIsNonEmptyAndAtMostSixtyFourKiB() {
        assertTrue(rejectedReason(payload(2L to Cbor.Bytes(ByteArray(0)))).contains("signData is empty"))

        val atLimit = payload(2L to Cbor.Bytes(ByteArray(AlgoSignRequest.MAX_SIGN_DATA_BYTES)))
        assertEquals(AlgoSignRequest.MAX_SIGN_DATA_BYTES, okOf(AlgoSignRequest.decode(atLimit)).signData.size)

        val overLimit = payload(2L to Cbor.Bytes(ByteArray(64 * 1024 + 1)))
        assertTrue(rejectedReason(overLimit).contains("signData exceeds"))
    }

    @Test
    fun aRequestIdIsSixteenBytesUnderTag37() {
        assertTrue(rejectedReason(payload(1L to Cbor.Tagged(37, Cbor.Bytes(ByteArray(15))))).contains("16 bytes"))
        assertTrue(rejectedReason(payload(1L to Cbor.Tagged(38, Cbor.Bytes(requestId)))).contains("tag 37"))
        assertTrue(rejectedReason(payload(1L to Cbor.Bytes(requestId))).contains("tag 37"))
    }

    @Test
    fun addressAndOriginMustBeText() {
        assertTrue(rejectedReason(payload(4L to Cbor.Bytes(ByteArray(58)))).contains("address must be text"))
        assertTrue(rejectedReason(payload(5L to Cbor.Bytes(byteArrayOf(1)))).contains("origin must be text"))
    }

    @Test
    fun aUrOfAnotherTypeIsRefused() {
        assertIs<AlgoSignRequest.Result.Ok>(AlgoSignRequest.decode(UR("algo-sign-request", payload())))
        assertIs<AlgoSignRequest.Result.Rejected>(AlgoSignRequest.decode(UR("algo-signature", payload())))
        assertIs<AlgoSignRequest.Result.Rejected>(AlgoSignRequest.decode(UR("sol-sign-request", payload())))
    }

    @Test
    fun anOriginOfTheCapDecodesAndOneByteMoreIsRefused() {
        assertEquals("a".repeat(512), okOf(AlgoSignRequest.decode(payload(5L to Cbor.Text("a".repeat(512))))).origin)
        assertEquals("origin exceeds 512 bytes", rejectedReason(payload(5L to Cbor.Text("a".repeat(513)))))
        // 256 two-byte characters are 512 bytes, which is at the cap. One more ASCII byte makes 513.
        val atCap = "\u00e9".repeat(256)
        assertEquals(atCap, okOf(AlgoSignRequest.decode(payload(5L to Cbor.Text(atCap)))).origin)
        assertEquals("origin exceeds 512 bytes", rejectedReason(payload(5L to Cbor.Text(atCap + "a"))))
    }

    @Test
    fun anOriginWithACharacterTheOwnerCannotReadIsRefused() {
        // U+202E is a right-to-left override, which would reorder the line the origin is shown on. A control character is refused too.
        assertEquals(AlgoSignRequest.UNREADABLE_ORIGIN, rejectedReason(payload(5L to Cbor.Text("app.example‮"))))
        assertEquals(AlgoSignRequest.UNREADABLE_ORIGIN, rejectedReason(payload(5L to Cbor.Text("app\u0007"))))
        // U+F0000 is private use, one supplementary code point that a character-by-character check reads as two halves.
        assertEquals(AlgoSignRequest.UNREADABLE_ORIGIN, rejectedReason(payload(5L to Cbor.Text("app" + String(Character.toChars(0xF0000))))))
        // A line break or a tab could draw a row that looks like another line of the review, so both are refused.
        assertEquals(AlgoSignRequest.UNREADABLE_ORIGIN, rejectedReason(payload(5L to Cbor.Text("a.example\nType"))))
        assertEquals(AlgoSignRequest.UNREADABLE_ORIGIN, rejectedReason(payload(5L to Cbor.Text("a\tb"))))
        for (separator in listOf("\u0085", "\u2028", "\u2029")) {
            assertEquals(AlgoSignRequest.UNREADABLE_ORIGIN, rejectedReason(payload(5L to Cbor.Text("a${separator}b"))))
        }
        assertEquals("a.example", okOf(AlgoSignRequest.decode(payload(5L to Cbor.Text("a.example")))).origin)
    }

    @Test
    fun aPayloadPastTheLimitIsRefusedBeforeItIsParsed() {
        val tooBig = ByteArray(AlgoSignRequest.MAX_PAYLOAD_BYTES + 1)
        assertTrue(rejectedReason(tooBig).contains("exceeds"))
    }

    @Test
    fun malformedCborIsRefusedAndNoInputThrows() {
        val valid = payload()
        val cases = listOf(
            valid.copyOf(valid.size - 1),
            valid + byteArrayOf(0),
            byteArrayOf(),
            byteArrayOf(0x9f.toByte()),
        )
        for (bytes in cases) {
            assertIs<AlgoSignRequest.Result.Rejected>(AlgoSignRequest.decode(bytes))
        }

        val random = java.util.Random(11)
        repeat(2000) {
            val copy = valid.copyOf(random.nextInt(valid.size + 1))
            if (copy.isNotEmpty()) copy[random.nextInt(copy.size)] = random.nextInt(256).toByte()
            AlgoSignRequest.decode(copy)
        }
    }

    private fun okOf(result: AlgoSignRequest.Result): AlgoSignRequest = assertIs<AlgoSignRequest.Result.Ok>(result).request

    private fun rejectedReason(bytes: ByteArray): String =
        assertIs<AlgoSignRequest.Result.Rejected>(AlgoSignRequest.decode(bytes)).reason

    /** The fields of a valid request, keyed 1 to 6. A null in [changes] removes that key. */
    private fun defaultFields(): Map<Long, Cbor> = linkedMapOf(
        1L to Cbor.Tagged(37, Cbor.Bytes(requestId)),
        2L to Cbor.Bytes(ByteArray(32) { 1 }),
        3L to keypath(),
        4L to Cbor.Text(address),
        5L to Cbor.Text("Lumio"),
        6L to Cbor.Uint(1),
    )

    private fun payload(vararg changes: Pair<Long, Cbor?>): ByteArray {
        val fields = defaultFields().toMutableMap()
        for ((key, value) in changes) {
            if (value == null) fields.remove(key) else fields[key] = value
        }
        return Cbor.encode(Cbor.Dict(fields.map { (key, value) -> Cbor.Uint(key) to value }))
    }

    private fun ledgerComponents(account: Long = 0L): List<Cbor> =
        components(44L to true, 283L to true, account to true, 0L to false, 0L to false)

    /** The flat component list of a keypath: index, hardened flag, index, hardened flag, and so on. */
    private fun components(vararg steps: Pair<Long, Boolean>): List<Cbor> =
        steps.flatMap { (index, hardened) -> listOf(Cbor.Uint(index), Cbor.Bool(hardened)) }

    private fun keypath(components: List<Cbor> = ledgerComponents(), fingerprint: Cbor? = Cbor.Uint(0x73c5da0a)): Cbor =
        Cbor.Tagged(304, dictOf(1L to Cbor.Arr(components), 2L to fingerprint))

    private fun dictOf(vararg fields: Pair<Long, Cbor?>): Cbor.Dict =
        Cbor.Dict(fields.mapNotNull { (key, value) -> value?.let { Cbor.Uint(key) to it } })
}
