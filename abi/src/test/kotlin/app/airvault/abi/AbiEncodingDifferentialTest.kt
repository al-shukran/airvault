package app.airvault.abi

import app.lensly.core.parse.DecodeBudget
import app.lensly.core.parse.ParserLimits
import app.lensly.core.wallet.toHex
import java.nio.ByteBuffer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * [AbiDecoder.encode], which web3j's `FunctionEncoder` writes, against [reference], the head-and-tail layout of the Solidity ABI spec
 * written out here. The types are random over every kind [AbiTypes] accepts (words of every width, bytes, string, dynamic and fixed
 * arrays, static and dynamic tuples, nested three deep), and so are the values, with edge lengths and edge words. A type [AbiTypes]
 * refuses is drawn again, so this checks web3j on exactly the shapes Lensly accepts (FS-656, FS-660).
 *
 * The same generators run [AbiDecoder.decode] and [AbiTypes] on input that no encoder wrote, with a time limit on each test.
 */
class AbiEncodingDifferentialTest {

    @Test
    fun web3jEncodesEveryAcceptedShapeAsTheSpecLaysItOut() {
        val random = Random(SEED)
        val kinds = HashSet<String>()
        var decodedSequences = 0
        repeat(SEQUENCES) { index ->
            val types = List(1 + random.nextInt(4)) { acceptedType(random, fixedEdge = index % 10 == 0) }
            val values = types.map { value(random, it) }
            types.forEach { kindsOf(it, kinds) }
            val params = types.mapIndexed { i, type -> DecodedParam(WhitelistParam("p$i", type.canonical), values[i]) }
            val expected = reference(types, values)
            assertEquals(expected.toHex(), AbiDecoder.encode(params)?.toHex(), types.joinToString(" ") { it.canonical })
            // Within the value budget, the decoder reads the spec's bytes back to the same values, and its canonical check (web3j) passes.
            if (values.sumOf(::count) <= ParserLimits.MAX_ABI_VALUES) {
                val decoded = assertIs<CallDecode.Ok>(AbiDecoder.decode(ByteArray(SELECTOR_BYTES) + expected, params.map { it.param }))
                assertEquals(values, decoded.params.map { it.value })
                decodedSequences++
            }
        }
        assertTrue(kinds.containsAll(ALL_KINDS), "kinds drawn: ${kinds.sorted()}")
        assertTrue(decodedSequences > SEQUENCES * 9 / 10, "decoded $decodedSequences")
    }

    @Test
    fun aFixedArrayOfStaticTuplesIsEncodedAsTheSpecLaysItOut() {
        val random = Random(SEED)
        // The array alone, before a dynamic argument, inside a dynamic array, inside a dynamic tuple and inside a static tuple.
        val sequences = listOf(
            listOf("(uint256,uint256)[2]"),
            listOf("(address)[1]"),
            listOf("((uint256,bool),address)[2]"),
            listOf("(uint256,uint256)[2]", "bytes"),
            listOf("address", "(uint256,uint256)[2]", "bytes"),
            listOf("(uint256,uint256)[2][]"),
            listOf("((uint256,uint256)[2],bytes)"),
            listOf("(address,(uint256,uint256)[2])"),
            listOf("(address,((uint256,bool),address)[2])", "string"),
        )
        for (spelled in sequences) {
            repeat(FIXED_REPEATS) {
                val types = spelled.map { assertNotNull(AbiTypes.parse(it), it) }
                val values = types.map { value(random, it) }
                val params = types.mapIndexed { i, type -> DecodedParam(WhitelistParam("p$i", type.canonical), values[i]) }
                val expected = reference(types, values)
                assertEquals(expected.toHex(), AbiDecoder.encode(params)?.toHex(), spelled.joinToString(" "))
                val decoded = assertIs<CallDecode.Ok>(AbiDecoder.decode(ByteArray(SELECTOR_BYTES) + expected, params.map { it.param }))
                assertEquals(values, decoded.params.map { it.value })
            }
        }
    }

    /**
     * The encoding of random values with a bit or a word changed, cut short or lengthened, or read as other types, and plain random bytes: each is
     * decoded or refused with one of the decoder's reasons, never with an exception. What is decoded holds no more values than the limit, and
     * encodes back to the same bytes.
     */
    @org.junit.Test(timeout = TIMEOUT_MS)
    fun everyCalldataIsDecodedOrRefusedAndWhatIsDecodedEncodesBack() {
        val random = Random(SEED)
        var decoded = 0
        var refused = 0
        repeat(CALLS) { index ->
            val types = List(1 + random.nextInt(4)) { acceptedType(random, fixedEdge = index % 10 == 0) }
            val calldata = ByteArray(SELECTOR_BYTES) + reference(types, types.map { value(random, it) })
            val others = List(1 + random.nextInt(4)) { acceptedType(random, fixedEdge = false) }
            val cases = List(CHANGES) { changed(random, calldata) to types } + (calldata to others)
            cases.forEachIndexed { case, (data, readAs) ->
                if (isDecoded(data, paramsOf(readAs), "seed $SEED, call $index, case $case")) decoded++ else refused++
            }
        }
        assertTrue(decoded > CALLS / 10 && refused > CALLS, "decoded $decoded, refused $refused")
    }

    @org.junit.Test(timeout = TIMEOUT_MS)
    fun aCallIsDecodedUpToTheValueLimitAndRefusedOverIt() {
        val random = Random(SEED)
        val max = ParserLimits.MAX_ABI_VALUES
        // The array is one value and each item is one more.
        for (items in listOf(max - 2, max - 1, max, max + 1) + List(20) { random.nextInt(2 * max) }) {
            val type = ArrayType(AtomicType("uint8"), null)
            val value = AbiValue.Items(List(items) { AbiValue.Word(word(random, "uint8").toHex()) })
            val calldata = ByteArray(SELECTOR_BYTES) + reference(listOf(type), listOf(value))
            assertEquals(items < max, isDecoded(calldata, paramsOf(listOf(type)), "seed $SEED, $items items"), "$items items")
        }
    }

    /** Text near a type or a signature: the parser answers without an exception, and what it accepts is spelled as it was given. */
    @org.junit.Test(timeout = TIMEOUT_MS)
    fun everyTextIsParsedAsItIsSpelledOrNotAtAll() {
        val random = Random(SEED)
        var accepted = 0
        repeat(SPELLINGS) { index ->
            val text = spelling(random)
            val inputs = "seed $SEED, case $index: $text"
            AbiTypes.parse(text)?.let {
                assertEquals(text, it.canonical, inputs)
                assertTrue(it.depth <= ParserLimits.MAX_ABI_DEPTH, inputs)
                accepted++
            }
            AbiTypes.signature(text)?.let { (name, types) -> assertEquals(text, name + types.joinToString(",", "(", ")") { it.canonical }, inputs) }
        }
        assertTrue(accepted in SPELLINGS / 20..SPELLINGS * 19 / 20, "accepted $accepted of $SPELLINGS")
        for (nesting in listOf(ParserLimits.MAX_ABI_DEPTH, ParserLimits.MAX_ABI_DEPTH + 1, 100_000)) {
            val within = nesting <= ParserLimits.MAX_ABI_DEPTH
            assertEquals(within, AbiTypes.parse("(".repeat(nesting) + "bool" + ")".repeat(nesting)) != null, "$nesting tuples")
            assertEquals(within, AbiTypes.parse("bool" + "[]".repeat(nesting)) != null, "$nesting arrays")
        }
    }

    private fun paramsOf(types: List<AbiType>): List<WhitelistParam> = types.mapIndexed { i, type -> WhitelistParam("p$i", type.canonical) }

    /** Whether [calldata] is decoded as [params]. Fails on an exception, an unknown reason, too many values or another encoding. */
    private fun isDecoded(calldata: ByteArray, params: List<WhitelistParam>, inputs: String): Boolean {
        val result = runCatching { AbiDecoder.decode(calldata, params) }
            .getOrElse { throw AssertionError("$inputs: $it for ${calldata.toHex()} as ${params.map { param -> param.type }}", it) }
        return when (result) {
            is CallDecode.Ok -> {
                assertTrue(result.params.sumOf { count(it.value) } <= ParserLimits.MAX_ABI_VALUES, inputs)
                assertEquals(calldata.copyOfRange(SELECTOR_BYTES, calldata.size).toHex(), AbiDecoder.encode(result.params)?.toHex(), inputs)
                true
            }
            is CallDecode.Refused -> {
                assertTrue(result.reason in REASONS, "$inputs: ${result.reason}")
                false
            }
        }
    }

    /** [calldata] with a bit or a word changed, cut short or lengthened, or random bytes in its place. */
    private fun changed(random: Random, calldata: ByteArray): ByteArray = when (random.nextInt(5)) {
        0 -> calldata.copyOf().also {
            val at = random.nextInt(it.size)
            it[at] = (it[at].toInt() xor (1 shl random.nextInt(8))).toByte()
        }
        1 -> calldata.copyOf(random.nextInt(calldata.size))
        2 -> calldata + random.nextBytes(1 + random.nextInt(2 * WORD))
        3 -> calldata.copyOf().also {
            val words = (it.size - SELECTOR_BYTES) / WORD
            if (words > 0) edgeWord(random, it.size).copyInto(it, SELECTOR_BYTES + random.nextInt(words) * WORD)
        }
        else -> random.nextBytes(random.nextInt(SELECTOR_BYTES + 8 * WORD))
    }

    /** A word at the edges of an offset or a length: near the size of the calldata, near a power of two, or all ones. */
    private fun edgeWord(random: Random, size: Int): ByteArray = when (random.nextInt(3)) {
        0 -> wordOf(random.nextInt(size + 2 * WORD).toLong())
        1 -> wordOf(longArrayOf(1L shl 31, 1L shl 32, (1L shl 62) - 1, 1L shl 62, Long.MAX_VALUE).random(random))
        else -> ByteArray(WORD) { -1 }
    }

    /** An accepted type or a signature of one, with a piece put in or taken out in half of the draws, or pieces in any order. */
    private fun spelling(random: Random): String {
        if (random.nextInt(4) == 0) return List(random.nextInt(12)) { PIECES.random(random) }.joinToString("")
        val type = acceptedType(random, fixedEdge = true).canonical
        val text = if (random.nextInt(4) == 0) "f($type,bool)" else type
        if (random.nextBoolean()) return text
        val at = random.nextInt(text.length + 1)
        return if (random.nextBoolean() && at < text.length) text.removeRange(at, at + 1) else text.substring(0, at) + PIECES.random(random) + text.substring(at)
    }

    /** The values [value] counts against the decoder's budget: itself, and each item or field in it. */
    private fun count(value: AbiValue): Int = 1 + ((value as? AbiValue.Items)?.items?.sumOf(::count) ?: 0)

    /** A random type that [AbiTypes] accepts, drawn again until it is one. */
    private fun acceptedType(random: Random, fixedEdge: Boolean): AbiType {
        while (true) {
            AbiTypes.parse(type(random, depth = 0, fixedEdge = fixedEdge).canonical)?.let { return it }
        }
    }

    private fun type(random: Random, depth: Int, fixedEdge: Boolean): AbiType = when (if (depth >= MAX_DEPTH) random.nextInt(2) else random.nextInt(5)) {
        0 -> AtomicType(ATOMICS[random.nextInt(ATOMICS.size)])
        1 -> DynamicBytes(if (random.nextBoolean()) "bytes" else "string")
        2 -> ArrayType(type(random, depth + 1, fixedEdge), null)
        3 -> ArrayType(type(random, depth + 1, fixedEdge), if (fixedEdge && random.nextInt(4) == 0) 32 else 1 + random.nextInt(3))
        else -> TupleType(List(1 + random.nextInt(4)) { type(random, depth + 1, fixedEdge) })
    }

    private fun value(random: Random, type: AbiType): AbiValue = when (type) {
        is AtomicType -> AbiValue.Word(word(random, type.canonical).toHex())
        is DynamicBytes -> AbiValue.Dynamic(
            if (type.canonical == "string") {
                TEXTS[random.nextInt(TEXTS.size)].toByteArray().toHex()
            } else {
                ByteArray(listOf(0, 1, 4, 31, 32, 33, 64, 65, random.nextInt(100)).random(random)).also { random.nextBytes(it) }.toHex()
            },
        )
        is ArrayType -> AbiValue.Items(List(type.length ?: random.nextInt(4)) { value(random, type.element) })
        is TupleType -> AbiValue.Items(type.components.map { value(random, it) })
    }

    /** A valid word of the atomic [type]: random, all ones, or zero within its width, sign-extended for an intN. */
    private fun word(random: Random, type: String): ByteArray {
        val word = ByteArray(WORD)
        val width = type.takeLastWhile { it in '0'..'9' }.toIntOrNull()
        when {
            type == "address" -> random.nextBytes(word, WORD - 20, WORD)
            type == "bool" -> word[WORD - 1] = random.nextInt(2).toByte()
            type.startsWith("uint") -> edge(random, word, WORD - width!! / 8)
            type.startsWith("int") -> {
                val from = WORD - width!! / 8
                edge(random, word, from)
                val negative = word[from].toInt() and 0x80 != 0
                for (i in 0 until from) word[i] = if (negative) -1 else 0
            }
            else -> random.nextBytes(word, 0, width!!)
        }
        return word
    }

    private fun edge(random: Random, word: ByteArray, from: Int) = when (random.nextInt(4)) {
        0 -> Unit
        1 -> word.fill(-1, from, WORD)
        else -> random.nextBytes(word, from, WORD)
    }

    private fun kindsOf(type: AbiType, into: MutableSet<String>) {
        when (type) {
            is AtomicType -> into += type.canonical.replace(Regex("[0-9]+"), "N")
            is DynamicBytes -> into += type.canonical
            is ArrayType -> {
                into += if (type.length == null) "T[]" else "T[k]"
                if (type.length != null && type.element is TupleType) into += "static tuple[k]"
                kindsOf(type.element, into)
            }
            is TupleType -> {
                into += if (type.dynamic) "dynamic tuple" else "static tuple"
                type.components.forEach { kindsOf(it, into) }
            }
        }
    }

    /** The Solidity ABI spec's encoding of [values] under [types]: the heads, where a dynamic value is its offset, then the tails. */
    private fun reference(types: List<AbiType>, values: List<AbiValue>): ByteArray {
        val headSize = types.sumOf { if (it.dynamic) WORD.toLong() else it.headBytes }
        var heads = ByteArray(0)
        var tails = ByteArray(0)
        for ((type, value) in types.zip(values)) {
            if (type.dynamic) {
                heads += wordOf(headSize + tails.size)
                tails += referenceValue(type, value)
            } else {
                heads += referenceValue(type, value)
            }
        }
        return heads + tails
    }

    private fun referenceValue(type: AbiType, value: AbiValue): ByteArray = when (type) {
        is AtomicType -> hexBytesOrNull((value as AbiValue.Word).hex)!!
        is DynamicBytes -> hexBytesOrNull((value as AbiValue.Dynamic).hex)!!.let { data ->
            wordOf(data.size.toLong()) + data + ByteArray((WORD - data.size % WORD) % WORD)
        }
        is ArrayType -> (value as AbiValue.Items).items.let { items ->
            val encoded = reference(List(items.size) { type.element }, items)
            if (type.length == null) wordOf(items.size.toLong()) + encoded else encoded
        }
        is TupleType -> reference(type.components, (value as AbiValue.Items).items)
    }

    private fun wordOf(value: Long): ByteArray = ByteArray(WORD - Long.SIZE_BYTES) + ByteBuffer.allocate(Long.SIZE_BYTES).putLong(value).array()

    private companion object {
        const val SEED = 6562
        const val SEQUENCES = 20_000
        const val FIXED_REPEATS = 50
        const val MAX_DEPTH = 3
        const val WORD = 32
        const val SELECTOR_BYTES = 4
        const val CALLS = 2_000
        const val CHANGES = 8
        const val SPELLINGS = 20_000
        const val TIMEOUT_MS = 120_000L
        val PIECES = listOf("(", ")", "[", "]", ",", " ", "0", "1", "8", "33", "256", "999999999999", "uint", "int", "bytes", "address", "bool", "string", "f", "_", "é")

        /** Every reason [AbiDecoder.decode] refuses with. */
        val REASONS = with(AbiDecoder) {
            setOf(
                LENGTH_REFUSAL, SHORT_REFUSAL, OFFSET_REFUSAL, LENGTH_RUN_REFUSAL, RANGE_REFUSAL, BOOL_REFUSAL, PADDING_REFUSAL, TEXT_REFUSAL,
                CANONICAL_REFUSAL,
            )
        } + DecodeBudget.overReason("ABI", ParserLimits.MAX_ABI_VALUES) + DecodeBudget.timeUpReason("ABI")
        val ATOMICS = listOf("address", "bool", "bytes1", "bytes4", "bytes31", "bytes32") +
            (8..256 step 8).map { "uint$it" } + (8..256 step 8).map { "int$it" }
        val TEXTS = listOf("", "a", "Hello, world", "é€𝄞 ok", "x".repeat(31), "y".repeat(32), "z".repeat(33), "w".repeat(64), "v".repeat(65))
        val ALL_KINDS = setOf(
            "address", "bool", "bytesN", "uintN", "intN", "bytes", "string", "T[]", "T[k]", "static tuple", "dynamic tuple", "static tuple[k]",
        )
    }
}
