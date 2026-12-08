package app.airvault.abi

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
        val ATOMICS = listOf("address", "bool", "bytes1", "bytes4", "bytes31", "bytes32") +
            (8..256 step 8).map { "uint$it" } + (8..256 step 8).map { "int$it" }
        val TEXTS = listOf("", "a", "Hello, world", "é€𝄞 ok", "x".repeat(31), "y".repeat(32), "z".repeat(33), "w".repeat(64), "v".repeat(65))
        val ALL_KINDS = setOf(
            "address", "bool", "bytesN", "uintN", "intN", "bytes", "string", "T[]", "T[k]", "static tuple", "dynamic tuple", "static tuple[k]",
        )
    }
}
