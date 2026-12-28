package app.lumio.pair

import app.airvault.core.islands.Islands
import app.lensly.app.export.PairingCodec
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FS-661 P1, differential test DT-2: the island that decides whether a pairing's names fit Lumio's wallet record ([Islands.pairingNamesFit],
 * islands/src/pairing.rs) agrees with the record that [PairRecords.encodeMeta] writes, so the proof is about the real layout. Each case is a
 * seeded META record; it fits exactly when it encodes. A failure names its case.
 */
class PairNamesFitTest {

    @Test
    fun theIslandFitsExactlyTheRecordsThatEncode() {
        val random = Random(SEED)
        var fit = 0
        repeat(CASES) { case ->
            val meta = metaOf(random, List(3) { List(random.nextInt(0, LIST + 1)) { nameOf(random) } })
            if (agree(meta, "case $case")) fit++
        }
        assertTrue("Both answers are drawn: $fit of $CASES fit.", fit in 1 until CASES)
    }

    /** At the record's capacity: one name grows a byte at a time past the last length that fits, and the island follows the record at every step. */
    @Test
    fun theIslandFollowsTheRecordAcrossItsCapacity() {
        val random = Random(SEED + 1)
        repeat(EDGE_CASES) { case ->
            val full = List(FULL_NAMES) { "x".repeat(PairingCodec.MAX_NAME_BYTES) }
            val lists = List(3) { List(random.nextInt(0, FULL_NAMES / 3)) { nameOf(random) } }.toMutableList()
            lists[random.nextInt(3)] = full
            val shape = metaOf(random, lists)
            var last = ""
            var crossed = false
            while (last.length < PairingCodec.MAX_NAME_BYTES && !crossed) {
                last += "x"
                val meta = PairRecords.Meta(
                    shape.fingerprint, shape.createdAtMs, shape.name, shape.autoNameBase, shape.ethereumCount,
                    lists[0] + last, lists[1], lists[2], lenslyVersion = shape.lenslyVersion,
                )
                crossed = !agree(meta, "edge $case at ${last.length} bytes")
            }
        }
    }

    /** True when [meta] fits. Fails unless the island and the record agree on it. */
    private fun agree(meta: PairRecords.Meta, case: String): Boolean {
        val lengths = (meta.otherNames.flatten() + listOfNotNull(meta.lenslyVersion)).map { it.orEmpty().toByteArray(Charsets.UTF_8).size }.toIntArray()
        val island = Islands.pairingNamesFit(
            meta.name.toByteArray(Charsets.UTF_8).size,
            PairRecords.baseRoom(meta.name, meta.autoNameBase),
            lengths,
        )
        val encodes = runCatching { PairRecords.encodeMeta(meta) }.isSuccess
        assertEquals(case, encodes, island)
        return island
    }

    /** A META record of [lists] (Bitcoin, Solana, Algorand) with a random wallet name, base, Ethereum account count and Lensly version. */
    private fun metaOf(random: Random, lists: List<List<String?>>): PairRecords.Meta {
        val name = "n".repeat(random.nextInt(1, PairingCodec.MAX_NAME_BYTES + 1))
        val base = when (random.nextInt(3)) {
            0 -> name
            1 -> ""
            else -> "€".repeat(random.nextInt(0, PairingCodec.MAX_NAME_BYTES / 3 + 1))
        }
        return PairRecords.Meta(
            1L, 0L, name, base, random.nextInt(0, PairingCodec.MAX_ETHEREUM_ACCOUNTS + 1), lists[0], lists[1], lists[2],
            lenslyVersion = listOf(null, "2.1.0", "65535.65535.65535").random(random),
        )
    }

    /** An account name as the record stores it: none, an Auto-Name cut as the pairing cuts it (empty), or a custom name of 1 to 96 bytes. */
    private fun nameOf(random: Random): String? = when (random.nextInt(4)) {
        0 -> null
        1 -> ""
        2 -> "€".repeat(random.nextInt(1, PairingCodec.MAX_NAME_BYTES / 3 + 1))
        else -> "x".repeat(random.nextInt(1, PairingCodec.MAX_NAME_BYTES + 1))
    }

    private companion object {
        const val SEED = 661
        const val CASES = 20_000
        const val EDGE_CASES = 500
        const val LIST = 100

        /** 82 names of 96 bytes leave less than one more name of room under the largest wallet name and base. */
        const val FULL_NAMES = 82
    }
}
