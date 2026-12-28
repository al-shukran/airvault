package app.lensly.core.registry.update

import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkKind
import java.nio.charset.StandardCharsets
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test

/**
 * [PackageFormat.read] on seeded random packages. What a signed package states is read back. A package changed after it was signed, cut,
 * lengthened or made of other bytes is refused with a [RegistryUpdateException], and so is one over [PackageFormat.MAX_BYTES]. A signed
 * payload with single values replaced by other single values, or with fields and list items dropped, added or repeated, is read, or refused
 * with a [RegistryUpdateException], as is one with an object or a list for a version number or with values nested in one another many times
 * over. A failure names its seed.
 */
class PackageFormatPropertyTest {

    private class Network(
        val chainId: Long,
        val name: String,
        val symbol: String,
        val decimals: Int,
        val feeModel: FeeModel,
        val explorer: String?,
        val featured: Boolean,
        val kind: NetworkKind,
    ) {
        val parent: Long? get() = if (kind == NetworkKind.LAYER_2) PARENT else null

        fun json() = JsonObject(
            mapOf(
                "chainId" to JsonPrimitive(chainId),
                "explorerName" to (explorer?.let(::JsonPrimitive) ?: JsonNull),
                "feeModel" to JsonPrimitive(feeModel.name),
                "featured" to JsonPrimitive(featured),
                "kind" to JsonPrimitive(kind.name),
                "name" to JsonPrimitive(name),
                "nativeDecimals" to JsonPrimitive(decimals),
                "nativeSymbol" to JsonPrimitive(symbol),
                "parentChainId" to (parent?.let { JsonPrimitive(it) } ?: JsonNull),
                "testnet" to JsonPrimitive(false),
            ),
        )
    }

    private class Token(val chainId: Long, val contract: String, val symbol: String, val name: String, val decimals: Int) {
        fun json() = JsonObject(
            mapOf(
                "chainId" to JsonPrimitive(chainId),
                "contract" to JsonPrimitive(contract),
                "decimals" to JsonPrimitive(decimals),
                "name" to JsonPrimitive(name),
                "symbol" to JsonPrimitive(symbol),
            ),
        )
    }

    private class Drawn(val sequence: Long, val createdAt: String, val networks: List<Network>, val tokens: List<Token>)

    @Test(timeout = TIMEOUT_MS)
    fun whatASignedPackageStatesIsReadBack() {
        repeat(PACKAGES) { seed ->
            val sent = drawn(Random(seed))
            val payload = TestPackages.payload(
                sequence = sent.sequence,
                createdAt = sent.createdAt,
                networks = sent.networks.joinToString(",") { it.json().toString() },
                tokens = sent.tokens.joinToString(",") { it.json().toString() },
            )

            val read = PackageFormat.read(TestPackages.signed(payload), TestPackages.TRUSTED)

            assertEquals(sent.sequence, read.sequence, "seed $seed")
            assertEquals(sent.createdAt, read.createdAt, "seed $seed")
            assertEquals(
                sent.networks.sortedBy { it.chainId }.map {
                    listOf(it.chainId, it.name, it.symbol, it.decimals, it.feeModel, it.explorer, it.featured, it.kind, it.parent)
                },
                read.networks.map {
                    listOf(it.chainId, it.name, it.nativeSymbol, it.nativeDecimals, it.feeModel, it.explorerName, it.featured, it.kind, it.parentChainId)
                },
                "seed $seed",
            )
            assertEquals(
                sent.tokens.sortedWith(compareBy<Token>({ it.chainId }, { it.contract })).map {
                    listOf(it.chainId, it.contract, it.symbol, it.name, it.decimals)
                },
                read.tokens.map { listOf(it.chainId, it.contract, it.symbol, it.name, it.decimals) },
                "seed $seed",
            )
        }
    }

    @Test(timeout = TIMEOUT_MS)
    fun aPackageChangedAfterSigningOrMadeOfOtherBytesIsRefused() {
        val random = Random(SEED)
        val signed = TestPackages.signed(TestPackages.payload())
        repeat(FILES) { index ->
            val bytes = changed(random, signed)
            if (bytes.contentEquals(signed)) return@repeat

            val failure = runCatching { PackageFormat.read(bytes, TestPackages.TRUSTED) }.exceptionOrNull()

            assertIs<RegistryUpdateException>(failure, "seed $SEED, case $index, ${bytes.size} bytes: $failure")
        }
    }

    @Test(timeout = TIMEOUT_MS)
    fun aSignedPackageOverTheSizeLimitIsRefused() {
        val random = Random(SEED)
        repeat(LARGE_FILES) { index ->
            // From one byte over the limit up: the header and the signature around the payload take 80 bytes.
            val bytes = TestPackages.signedBytes(random.nextBytes(PackageFormat.MAX_BYTES - 79 + random.nextInt(1_000) * index))
            assertTrue(bytes.size > PackageFormat.MAX_BYTES, "seed $SEED, case $index, ${bytes.size} bytes")

            val failure = runCatching { PackageFormat.read(bytes, TestPackages.TRUSTED) }.exceptionOrNull()

            assertIs<RegistryUpdateException.Malformed>(failure, "seed $SEED, case $index")
        }
    }

    @Test(timeout = TIMEOUT_MS)
    fun aSignedPayloadWithOtherValuesIsReadOrRefused() {
        var read = 0
        repeat(PAYLOADS) { seed ->
            val random = Random(seed)
            var payload: JsonElement = base(random)
            repeat(random.nextInt(4)) { payload = altered(random, payload) }

            val failure = runCatching { PackageFormat.read(TestPackages.signed(payload.toString()), TestPackages.TRUSTED) }.exceptionOrNull()

            if (failure == null) read++ else assertIs<RegistryUpdateException>(failure, "seed $seed: $failure for $payload")
        }
        assertTrue(read in PAYLOADS / 10..PAYLOADS * 9 / 10, "read $read of $PAYLOADS")
    }

    @Test(timeout = TIMEOUT_MS)
    fun aSignedPayloadWithAnObjectOrListForAVersionIsRefused() {
        repeat(VERSION_SHAPES) { seed ->
            val random = Random(seed)
            val field = listOf("formatVersion", "minSchemaVersion")[seed % 2]
            val payload = JsonObject(base(random) + (field to container(random, depth = 0))).toString()

            val failure = runCatching { PackageFormat.read(TestPackages.signed(payload), TestPackages.TRUSTED) }.exceptionOrNull()

            assertIs<RegistryUpdateException.Malformed>(failure, "seed $seed: $failure for $payload")
        }
    }

    @Test(timeout = TIMEOUT_MS)
    fun aDeeplyNestedSignedPayloadIsRefused() {
        repeat(NESTED_PAYLOADS) { seed ->
            val random = Random(seed)
            val depth = DEPTHS[seed % DEPTHS.size] + random.nextInt(100)
            val payload = nested(random, seed % NESTED_PLACES, depth)
            val bytes = TestPackages.signed(payload)
            assertTrue(bytes.size <= PackageFormat.MAX_BYTES, "seed $seed, depth $depth, ${bytes.size} bytes")

            val failure = runCatching { PackageFormat.read(bytes, TestPackages.TRUSTED) }.exceptionOrNull()

            assertIs<RegistryUpdateException>(failure, "seed $seed, depth $depth: $failure")
        }
    }

    /** An object or a list of up to two values, which may be objects and lists in turn. */
    private fun container(random: Random, depth: Int): JsonElement {
        val items = List(random.nextInt(3)) { if (depth < 3 && random.nextBoolean()) container(random, depth + 1) else scalar(random) }
        return if (random.nextBoolean()) JsonArray(items) else JsonObject(items.withIndex().associate { "k${it.index}" to it.value })
    }

    /**
     * A payload, as text, holding lists, objects or tuple fields nested [depth] deep: as the whole payload, as the value of one of its
     * fields or of an unknown field, or as an argument of a whitelist entry.
     */
    private fun nested(random: Random, place: Int, depth: Int): String {
        if (place == 0) {
            val field = """{"name":"a","type":"tuple","components":["""
            val argument = field.repeat(depth) + """{"name":"a","type":"uint256"}""" + "]}".repeat(depth)
            val whitelist = TestPackages.LINEA_SWAP.replace("""{"name":"to","type":"address"}""", argument)
            return TestPackages.payload(whitelist = whitelist)
        }
        val lists = BooleanArray(depth) { random.nextBoolean() }
        val value = buildString {
            lists.forEach { append(if (it) "[" else """{"a":""") }
            append(1)
            lists.reversed().forEach { append(if (it) ']' else '}') }
        }
        if (place == 1) return value
        val base = base(random)
        val name = if (place == 2) "unknown" else base.keys.random(random)
        // The value goes in as text: building or printing a JsonElement this deep would itself recurse.
        val others = JsonObject(base - name).toString().dropLast(1)
        return """$others,"$name":$value}"""
    }

    private fun drawn(random: Random): Drawn {
        val networks = List(random.nextInt(4)) { index ->
            Network(
                chainId = PARENT + 1 + index * 1_000L + random.nextInt(1_000),
                name = text(random, NAME_CHARS),
                symbol = text(random, SYMBOL_CHARS),
                decimals = random.nextInt(37),
                feeModel = FeeModel.entries.random(random),
                explorer = if (random.nextBoolean()) text(random, NAME_CHARS) else null,
                featured = random.nextBoolean(),
                kind = NetworkKind.entries.random(random),
            )
        }.shuffled(random)
        val tokens = List(random.nextInt(4)) { index ->
            val contract = "0x" + index + List(39) { HEX.random(random) }.joinToString("")
            Token(1L + random.nextInt(100), contract, text(random, SYMBOL_CHARS), text(random, NAME_CHARS), random.nextInt(37))
        }
        val createdAt = "20${10 + random.nextInt(90)}-${10 + random.nextInt(3)}-${10 + random.nextInt(19)}"
        return Drawn(1L + random.nextLong(Long.MAX_VALUE - 1), createdAt, networks, tokens)
    }

    /** 1 to 64 characters of [alphabet], the first and last not a space. */
    private fun text(random: Random, alphabet: String): String {
        val length = 1 + random.nextInt(if (random.nextInt(8) == 0) 64 else 12)
        val end = alphabet.filterNot { it == ' ' }
        return String(CharArray(length) { if (it == 0 || it == length - 1) end.random(random) else alphabet.random(random) })
    }

    /** A payload that is read as it is and holds every optional list. */
    private fun base(random: Random): JsonObject {
        val drawn = drawn(random)
        val payload = TestPackages.payload(
            sequence = drawn.sequence,
            createdAt = drawn.createdAt,
            minSchemaVersion = PackageFormat.SCHEMA_VERSION.toInt(),
            networks = drawn.networks.joinToString(",") { it.json().toString() },
            tokens = drawn.tokens.joinToString(",") { it.json().toString() },
            whitelist = TestPackages.LINEA_SWAP,
            solanaFees = SOLANA_FEES,
            revokedKeys = listOf(TestPackages.OTHER_KEY_ID),
        )
        val lists = mapOf("denylist" to Json.parseToJsonElement("[$DENYLIST_ENTRY]"), "wallets" to Json.parseToJsonElement("[$WALLET_ENTRY]"))
        return JsonObject(Json.parseToJsonElement(payload) as JsonObject + lists)
    }

    /** [element] with one value in it replaced, one field dropped or added, or one list emptied or with an item twice. */
    private fun altered(random: Random, element: JsonElement): JsonElement = when (element) {
        is JsonObject -> {
            if (element.isEmpty() || random.nextInt(20) == 0) {
                JsonObject(element + (text(random, SYMBOL_CHARS) to scalar(random)))
            } else {
                val name = element.keys.random(random)
                if (random.nextInt(10) == 0) {
                    JsonObject(element - name)
                } else {
                    JsonObject(element + (name to altered(random, element.getValue(name))))
                }
            }
        }
        is JsonArray -> {
            if (element.isEmpty() || random.nextInt(20) == 0) {
                JsonArray(emptyList())
            } else {
                val at = random.nextInt(element.size)
                if (random.nextInt(8) == 0) {
                    JsonArray(element + element[at])
                } else {
                    JsonArray(element.toMutableList().also { it[at] = altered(random, it[at]) })
                }
            }
        }
        else -> scalar(random)
    }

    private fun scalar(random: Random): JsonPrimitive = when (random.nextInt(4)) {
        0 -> JsonPrimitive(NUMBERS.random(random))
        1 -> JsonPrimitive(TEXTS.random(random))
        2 -> JsonPrimitive(random.nextBoolean())
        else -> JsonNull
    }

    /** [signed] with bits or a run of bytes changed, cut short, lengthened, or other bytes under one of the registry magics. */
    private fun changed(random: Random, signed: ByteArray): ByteArray = when (random.nextInt(5)) {
        0 -> signed.copyOf().also { bytes ->
            repeat(1 + random.nextInt(3)) {
                val at = random.nextInt(bytes.size)
                bytes[at] = (bytes[at].toInt() xor (1 shl random.nextInt(8))).toByte()
            }
        }
        1 -> signed.copyOf().also { bytes -> random.nextBytes(bytes, random.nextInt(bytes.size)) }
        2 -> signed.copyOf(random.nextInt(signed.size))
        3 -> signed + random.nextBytes(1 + random.nextInt(100))
        else -> random.nextBytes(random.nextInt(200)).let { other ->
            if (random.nextBoolean()) other else "LRP${random.nextInt(10)}".toByteArray(StandardCharsets.US_ASCII) + other
        }
    }

    private companion object {
        const val SEED = 4399
        const val PACKAGES = 500
        const val FILES = 5_000
        const val LARGE_FILES = 8
        const val PAYLOADS = 5_000
        const val VERSION_SHAPES = 200
        const val NESTED_PAYLOADS = 200
        const val NESTED_PLACES = 4
        /** Each depth is met in every place; the deepest stays under the size limit. */
        val DEPTHS = listOf(100, 200, 400, 1_000, 15_000)
        const val PARENT = 1L
        const val TIMEOUT_MS = 120_000L
        const val HEX = "0123456789abcdef"
        const val NAME_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 .-éü中"
        const val SYMBOL_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.-é"
        const val SOLANA_FEES =
            """{"builtinUnitsPerInstruction":4000,"defaultUnitsPerInstruction":300000,"lamportsPerSignature":7000,"maxUnits":1500000}"""
        const val DENYLIST_ENTRY = """{"condition":"UNLIMITED","reason":"Test approval.","selector":"0x095ea7b3","severity":"WARN"}"""
        const val WALLET_ENTRY =
            """{"ecosystems":["EVM"],"formats":["ur:eth-sign-request"],"limitations":"Test limits.","name":"Test Wallet","note":"Test note."}"""
        val NUMBERS = listOf(Long.MIN_VALUE, -1L, 0L, 1L, 2L, 3L, 6L, 7L, 36L, 37L, 1L shl 31, 1L shl 32, Long.MAX_VALUE)

        /** Text at and over the length limits, with spaces, a line break and a direction mark, and spellings the payload gives a meaning. */
        val TEXTS = listOf(
            "", " ", "a b", "a\nb", Char(0x202E).toString(), "x".repeat(65), "y".repeat(241), "2026-13-01", "L2_ROLLUP", "LAYER_2",
            "uint256", "bytes[]", "(address,uint256)", "0x095ea7b3", "0x176211869ca2b568f2a7d4ee941e073a821ee1ff",
            "0x176211869CA2B568F2A7D4EE941E073A821EE1FF",
        )
    }
}
