package app.lensly.core.ur

import app.lensly.core.parse.DecodeBudget
import app.lensly.core.parse.ParserLimits
import app.lensly.core.wallet.toHex
import app.lensly.fuzz.FuzzSeeds
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

class CborTest {

    @Test
    fun integersUseShortestForm() {
        assertEquals("182c", Cbor.encode(Cbor.Uint(44)).toHex())
        assertEquals("1903e8", Cbor.encode(Cbor.Uint(1000)).toHex())
        assertEquals("1ae9181cf3", Cbor.encode(Cbor.Uint(0xe9181cf3L)).toHex())
        assertEquals("1b0000000100000000", Cbor.encode(Cbor.Uint(1L shl 32)).toHex())
    }

    @Test
    fun reencodingDecodedItemIsIdentical() {
        val item = Cbor.Dict(
            listOf(
                Cbor.Uint(1) to Cbor.Tagged(37, Cbor.Bytes(ByteArray(16) { it.toByte() })),
                Cbor.Uint(2) to Cbor.Bool(true),
                Cbor.Uint(3) to Cbor.Arr(listOf(Cbor.Text("héllo"), Cbor.Bool(false), Cbor.Uint(7))),
            ),
        )
        val encoded = Cbor.encode(item)
        assertEquals(encoded.toHex(), Cbor.encode(Cbor.decode(encoded)).toHex())
    }

    @Test
    fun rejectsUnsupportedOrTruncatedInput() {
        val cases = mapOf(
            "indefinite-length array" to "9f00ff",
            "negative integer" to "20",
            "half-precision float" to "f90000",
            "null" to "f6",
            "truncated bytes" to "58050102",
            "reserved length encoding" to "1c",
            "trailing bytes" to "0000",
            "invalid UTF-8 text" to "61ff",
            "integer past 2^63" to "1b8000000000000000",
            "byte string length past input" to "5bffffffffffffffff00",
            "array count past input" to "9b00000000ffffffff00",
            "truncated head" to "19",
            "empty input" to "",
        )
        for ((name, hex) in cases) {
            assertFailsWith<MalformedPayloadException>(name) { Cbor.decode(Numeric.hexStringToByteArray(hex)) }
        }
    }

    // Additional information 28 to 30 is refused by the canonical check of the islands CBOR reader, before the Kotlin reader and its
    // "unsupported CBOR length encoding" text; scripts/ci/check-refusal-echo.sh guards that text. Neither names the scanned value (#2021).
    @Test
    fun aReservedLengthEncodingIsRefusedWithNoScannedValue() {
        for (hex in listOf("1c", "1d", "1e")) {
            val error = assertFailsWith<MalformedPayloadException>(hex) { Cbor.decode(Numeric.hexStringToByteArray(hex)) }
            assertEquals("unsupported CBOR type or simple value", error.message, hex)
        }
    }

    @Test
    fun rejectsNestingDeeperThanEight() {
        // Nine array headers put the leaf at depth 9; eight are allowed.
        assertFailsWith<MalformedPayloadException> {
            Cbor.decode(Numeric.hexStringToByteArray("81".repeat(9) + "00"))
        }
        Cbor.decode(Numeric.hexStringToByteArray("81".repeat(8) + "00"))
    }

    @Test
    fun refusesMoreItemsThanTheCountLimitWithAReason() {
        // An array header plus 255 items is exactly the limit; one more item is refused.
        Cbor.decode(Cbor.encode(Cbor.Arr(List(ParserLimits.MAX_CBOR_ITEMS - 1) { Cbor.Uint(0) })))
        val error = assertFailsWith<MalformedPayloadException> {
            Cbor.decode(Cbor.encode(Cbor.Arr(List(ParserLimits.MAX_CBOR_ITEMS) { Cbor.Uint(0) })))
        }
        assertEquals("CBOR has more than ${ParserLimits.MAX_CBOR_ITEMS} items", error.message)
    }

    @Test
    fun stopsWhenTheDecodeBudgetIsSpent() {
        // Each clock read advances ten units, so the budget of 100 runs out after about ten items.
        var now = 0L
        val budget = DecodeBudget("CBOR", ParserLimits.MAX_CBOR_ITEMS, maxNanos = 100) { now += 10; now }
        val payload = Cbor.encode(Cbor.Arr(List(20) { Cbor.Uint(it.toLong()) }))
        val error = assertFailsWith<MalformedPayloadException> { Cbor.decode(payload, budget) }
        assertTrue(error.message!!.contains("time budget"), error.message)
    }

    // #1806: the reader accepted an argument that was not in its shortest form, for example 0x18 0x05 for 5.
    @Test
    fun refusesEveryArgumentThatIsNotInItsShortestForm() {
        val cases = mapOf(
            "one-byte integer" to "1805",
            "two-byte integer" to "190005",
            "four-byte integer" to "1a00000005",
            "eight-byte integer" to "1b0000000000000005",
            "one-byte array count" to "9800",
            "one-byte byte string length" to "5800",
            "one-byte tag number" to "d80100",
        )
        for ((name, hex) in cases) {
            assertFailsWith<MalformedPayloadException>(name) { Cbor.decode(Numeric.hexStringToByteArray(hex)) }
        }
        assertEquals(24L, (Cbor.decode(Numeric.hexStringToByteArray("1818")) as Cbor.Uint).value)
    }

    // #1806: the reader accepted map keys in any order and repeated keys. The canonical order is requested by the request payloads.
    @Test
    fun decodeRequestRefusesUnsortedAndDuplicateKeys() {
        val unsorted = Numeric.hexStringToByteArray("a202000100") // {2: 0, 1: 0}
        val duplicate = Numeric.hexStringToByteArray("a201000100") // {1: 0, 1: 0}
        assertEquals(2, (Cbor.decode(unsorted) as Cbor.Dict).entries.size)
        assertEquals(2, (Cbor.decode(duplicate) as Cbor.Dict).entries.size)
        val unsortedError = assertFailsWith<MalformedPayloadException> { Cbor.decodeRequest(unsorted) }
        assertEquals("CBOR map keys are not in strictly increasing order", unsortedError.message)
        assertFailsWith<MalformedPayloadException> { Cbor.decodeRequest(duplicate) }
    }

    @Test
    fun decodeRequestComparesTheEncodingsOfKeys() {
        // RFC 8949 section 4.2.1 sorts by the encoded bytes: "b" (61 62) before "aa" (62 61 61), and 1 (01) before 24 (18 18).
        Cbor.decodeRequest(Numeric.hexStringToByteArray("a261620162616102"))
        Cbor.decodeRequest(Numeric.hexStringToByteArray("a20100181800"))
        assertFailsWith<MalformedPayloadException> {
            Cbor.decodeRequest(Numeric.hexStringToByteArray("a262616101616202"))
        }
        assertFailsWith<MalformedPayloadException> {
            Cbor.decodeRequest(Numeric.hexStringToByteArray("a21818000100"))
        }
    }

    // FS-659 P4.1b: an order by length first (RFC 7049) answers these two maps the other way round, so the order is by the bytes alone.
    @Test
    fun decodeRequestOrdersKeysByTheirBytesNotByTheirLength() {
        Cbor.decodeRequest(Numeric.hexStringToByteArray("a21864006000")) // {100: 0, "": 0}: 18 64 before 60
        assertFailsWith<MalformedPayloadException> {
            Cbor.decodeRequest(Numeric.hexStringToByteArray("a26000186400")) // {"": 0, 100: 0}
        }
    }

    // FS-659 P4.1b: the first byte at which two keys differ decides, read as an unsigned byte: 18 7f before 18 80, and 61 61 before 61 62.
    @Test
    fun decodeRequestComparesKeysAtTheirFirstDifferentByteAsUnsigned() {
        Cbor.decodeRequest(Numeric.hexStringToByteArray("a2187f00188000")) // {127: 0, 128: 0}
        Cbor.decodeRequest(Numeric.hexStringToByteArray("a2616100616200")) // {"a": 0, "b": 0}
        assertFailsWith<MalformedPayloadException> {
            Cbor.decodeRequest(Numeric.hexStringToByteArray("a2188000187f00")) // {128: 0, 127: 0}
        }
        assertFailsWith<MalformedPayloadException> {
            Cbor.decodeRequest(Numeric.hexStringToByteArray("a2616200616100")) // {"b": 0, "a": 0}
        }
    }

    // FS-659 P4.1b: each key is compared with the key before it, not with the first, and in a map inside a map or an array too.
    @Test
    fun decodeRequestChecksEachKeyAgainstTheKeyBeforeItInEveryMap() {
        Cbor.decodeRequest(Numeric.hexStringToByteArray("a3010002000300")) // {1: 0, 2: 0, 3: 0}
        Cbor.decodeRequest(Numeric.hexStringToByteArray("a101a201000200")) // {1: {1: 0, 2: 0}}
        Cbor.decodeRequest(Numeric.hexStringToByteArray("81a201000200")) // [{1: 0, 2: 0}]
        assertFailsWith<MalformedPayloadException> {
            Cbor.decodeRequest(Numeric.hexStringToByteArray("a3010003000200")) // {1: 0, 3: 0, 2: 0}
        }
        assertFailsWith<MalformedPayloadException> {
            Cbor.decodeRequest(Numeric.hexStringToByteArray("a101a202000100")) // {1: {2: 0, 1: 0}}
        }
        assertFailsWith<MalformedPayloadException> {
            Cbor.decodeRequest(Numeric.hexStringToByteArray("81a202000100")) // [{2: 0, 1: 0}]
        }
    }

    // Released Lensly 1.3.0 wrote an Address Book entry with a label as keys 1, 2, 3, 5, 4. Its pairing still reads by default.
    @Test
    fun releasedUnsortedPairingKeysStillDecodeByDefault() {
        val released = Cbor.Dict(
            listOf(
                Cbor.Uint(1) to Cbor.Text("id"),
                Cbor.Uint(2) to Cbor.Text("address"),
                Cbor.Uint(3) to Cbor.Text("name"),
                Cbor.Uint(5) to Cbor.Text(""),
                Cbor.Uint(4) to Cbor.Text("label"),
            ),
        )
        val bytes = Cbor.encode(released)
        assertEquals(5, (Cbor.decode(bytes) as Cbor.Dict).entries.size)
        assertFailsWith<MalformedPayloadException> { Cbor.decodeRequest(bytes) }
    }

    @Test
    fun everyAcceptedSeedIsWrittenBackByteForByte() {
        // #659 P2: an item the reader accepts re-encodes to the bytes it was read from.
        var accepted = 0
        for (seed in FuzzSeeds.bytes("cbor")) {
            val item = try {
                Cbor.decode(seed)
            } catch (e: MalformedPayloadException) {
                continue
            }
            assertEquals(seed.toHex(), Cbor.encode(item).toHex())
            accepted++
        }
        assertTrue(accepted > 0, "no seed was accepted")
    }
}
