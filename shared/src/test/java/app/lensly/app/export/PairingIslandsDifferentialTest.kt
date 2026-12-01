package app.lensly.app.export

import app.airvault.core.islands.Islands
import app.airvault.core.model.AddressKind
import app.airvault.core.model.ChainId
import app.airvault.core.model.Curve
import app.airvault.core.signer.AccountExport
import app.airvault.core.signer.PublicKey
import app.airvault.core.signer.SignerRef
import app.lensly.core.ur.PathStep
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The island decisions that replaced three rules of [PairingCodec] (FS-661 P1): the run continuation, the run fit and the canonical UUID.
 * Each test runs the rule it replaced and the island over the same seeded inputs, and asserts that they agree. The released pairing formats
 * are read back by the unchanged golden tests of [PairingCodecTest].
 */
class PairingIslandsDifferentialTest {
    private val fingerprint = 0x1234_5678

    private val chains = listOf(
        ChainId("eip155:1"),
        ChainId("bip122:000000000019d6689c085ae165831e93"),
        ChainId("solana:5eykt4UsFv8P8NJdTREpY1vzqKqZKvdp"),
    )

    /** The fields that [PairingCodec.continues] compares, drawn from small sets so that equal fields are common. */
    private data class RunFields(
        val chain: ChainId,
        val curve: Curve,
        val purpose: Int,
        val coin: Int,
        val suffix: List<Int>,
        val keyBytes: Int,
        val chainCode: Boolean,
    )

    private fun randomFields(random: Random): RunFields = RunFields(
        chain = chains[random.nextInt(chains.size)],
        curve = Curve.values()[random.nextInt(Curve.values().size)],
        purpose = if (random.nextBoolean()) 44 else 84,
        coin = random.nextInt(2),
        suffix = List(random.nextInt(3)) { random.nextInt(2) },
        keyBytes = 32 + random.nextInt(2),
        chainCode = random.nextBoolean(),
    )

    /** One field of [this] changed, so that the result differs from [this] in exactly that field. */
    private fun RunFields.withOneFieldChanged(random: Random): RunFields = when (random.nextInt(7)) {
        0 -> copy(chain = chains[(chains.indexOf(chain) + 1) % chains.size])
        1 -> copy(curve = Curve.values()[(Curve.values().indexOf(curve) + 1) % Curve.values().size])
        2 -> copy(purpose = purpose + 1)
        3 -> copy(coin = coin + 1)
        4 -> copy(suffix = if (suffix.isEmpty()) listOf(1) else emptyList())
        5 -> copy(keyBytes = if (keyBytes == 32) 33 else 32)
        else -> copy(chainCode = !chainCode)
    }

    private fun RunFields.exportAt(index: Int): AccountExport = AccountExport(
        chain = chain,
        signer = SignerRef(
            fingerprint = fingerprint,
            path = listOf(PathStep(purpose, true), PathStep(coin, true), PathStep(index, true)) + suffix.map { PathStep(it, false) },
        ),
        publicKey = PublicKey(curve, ByteArray(keyBytes)),
        chainCode = if (chainCode) ByteArray(32) else null,
        kind = AddressKind.DEFAULT,
    )

    /** The rule of `PairingCodec.continues` as it was before the island decided it (PairingCodec.kt:275-287). */
    private fun oldContinues(run: List<PairingAccount>, account: PairingAccount): Boolean {
        val head = run[0].export
        val next = account.export
        return next.chain == head.chain &&
            next.publicKey.curve == head.publicKey.curve &&
            next.kind == head.kind &&
            next.signer.path[0].index == head.signer.path[0].index &&
            next.signer.path[1].index == head.signer.path[1].index &&
            next.signer.path.drop(3).map { it.index } == head.signer.path.drop(3).map { it.index } &&
            next.publicKey.bytes.size == head.publicKey.bytes.size &&
            (next.chainCode == null) == (head.chainCode == null) &&
            next.signer.path[2].index.toLong() == head.signer.path[2].index.toLong() + run.size
    }

    @Test
    fun continuesMatchesTheOldRuleOn20000SeededPairs() {
        val random = Random(661_001)
        val ids = mutableMapOf<Any, Long>()
        var continuing = 0
        repeat(20_000) {
            val fields = randomFields(random)
            val first = random.nextInt(1_000)
            val run = List(1 + random.nextInt(4)) { position -> PairingAccount(fields.exportAt(first + position), "a", null, null) }
            val nextIndex = first + run.size
            val candidate = when (random.nextInt(3)) {
                // The same fields, and an index one off from the next index: -1, 0 or +1.
                0 -> fields.exportAt(nextIndex + random.nextInt(3) - 1)
                // One field changed, and an index one off from the next index.
                1 -> fields.withOneFieldChanged(random).exportAt(nextIndex + random.nextInt(3) - 1)
                // The next index, and the chain-code presence flipped.
                else -> fields.copy(chainCode = !fields.chainCode).exportAt(nextIndex)
            }
            val account = PairingAccount(candidate, "a", null, null)
            val expected = oldContinues(run, account)
            if (expected) continuing++
            assertEquals("run of ${run.size} at $first", expected, PairingCodec.continues(run, account, ids))
        }
        // Positive control: the generator makes runs that continue and runs that do not.
        assertTrue(continuing > 1_000)
        assertTrue(continuing < 19_000)
    }

    @Test
    fun isCanonicalUuidMatchesFromStringOn20000SeededIds() {
        val random = Random(661_003)
        var canonical = 0
        repeat(20_000) {
            val text = randomIdText(random)
            val expected = runCatching { UUID.fromString(text).toString() == text }.getOrDefault(false)
            if (expected) canonical++
            assertEquals("id $text", expected, Islands.isCanonicalUuid(text.toByteArray(Charsets.UTF_8)))
        }
        assertTrue(canonical > 1_000)
    }

    /** An id text from the shapes the codec must tell apart: a canonical UUID, and the forms near it that are not canonical. */
    private fun randomIdText(random: Random): String {
        val text = UUID(random.nextLong(), random.nextLong()).toString()
        val position = random.nextInt(35)
        return when (random.nextInt(10)) {
            0 -> text
            1 -> text.uppercase()
            2 -> text.replace("-", "")
            3 -> "{$text}"
            4 -> text.dropLast(1)
            5 -> text + "0"
            // Two ASCII characters become one two-byte character: 36 bytes, but not hex.
            6 -> text.substring(0, position) + "é" + text.substring(position + 2)
            7 -> text.substring(0, position) + "gz+ _:"[random.nextInt(6)] + text.substring(position + 1)
            8 -> text.replaceFirst("-", "") + "-"
            else -> String(CharArray(random.nextInt(41)) { "0123456789abcdefABCDEF-+{}:é"[random.nextInt(28)] })
        }
    }

    @Test
    fun runFitsMatchesTheDecoderOn20000SeededRunsAndTheBoundaries() {
        val random = Random(661_004)
        val boundaryFirsts = listOf(0L, 1L, INDEX_MASK, INDEX_MASK + 1)
        val boundaryCounts = listOf(0L, 1L, 512L, 513L)
        val pairs = boundaryFirsts.flatMap { first -> boundaryCounts.map { count -> first to count } } +
            List(20_000) { random.nextLong(INDEX_MASK - 600, INDEX_MASK + 3) to random.nextLong(0, 520) }
        var fitting = 0
        for ((first, count) in pairs) {
            val expected = oldRunFits(first, count)
            if (expected) fitting++
            assertEquals("first $first, count $count", expected, Islands.runFits(first, count))
        }
        // Positive and negative control: both answers occur in the generated pairs.
        assertTrue(fitting > 1_000)
        assertTrue(fitting < pairs.size - 1_000)
    }

    /**
     * The decoder's decision on a run's first index and count before the island (PairingCodec.kt:322-324): the two reads are bounded, and
     * the guard refuses an empty run or one whose last index is past the index mask.
     */
    private fun oldRunFits(first: Long, count: Long): Boolean {
        if (first !in 0..INDEX_MASK || count !in 0..PairingCodec.MAX_ACCOUNTS.toLong()) return false
        return count >= 1 && first + count - 1 <= INDEX_MASK
    }

    private companion object {
        /** The largest account index, as PairingCodec.kt declares it. */
        const val INDEX_MASK = 0x7FFF_FFFFL
    }
}
