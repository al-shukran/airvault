package app.airvault.core.model

import app.airvault.core.islands.Islands
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * The island of spec 2.2 (islands/src/registry.rs) against the spec reference, on 1000 seeded random sets of apps. The island's rule is
 * the first rule the reference finds broken, in the order ChainRegistry checks them ([firstViolation]), and the registry refuses with that
 * rule, because its refusal text cites it. [specViolations] gives the set of rules the sets break, and the two agree on whether a set breaks
 * any rule.
 */
class ChainRegistryIslandDifferentialTest {
    @Test
    fun theIslandRefusesWithTheFirstRuleTheSpecBreaksInCodeOrder() {
        var accepted = 0
        var refused = 0
        repeat(CASES) { case ->
            val seed = SEED + case
            val manifests = randomRegistry(Random(seed))
            val where = "seed=$seed: ${manifests.map { it.id.value }}"
            val broken = specViolations(manifests)
            val first = firstViolation(manifests)
            val island = islandRule(manifests)
            if ((first == 0) != broken.isEmpty()) fail("$where: firstViolation is $first, but spec 2.2 breaks rules $broken")
            if (first != 0 && first !in broken) fail("$where: the first broken rule $first is not one the set breaks ($broken)")
            assertEquals(first, island, "$where: the island does not refuse with the first rule broken in ChainRegistry's order")
            val refusal = refusalOf(manifests)
            if (first == 0) {
                if (refusal != null) fail("$where: the registry refuses, but the island accepts")
                accepted++
            } else {
                val message = refusal?.message.orEmpty()
                if (refusal == null) fail("$where: the island refuses by rule $island, but the registry accepts")
                if (!message.endsWith("(spec 2.2 rule $island)")) fail("$where: the registry refuses with '$message', not with rule $island")
                refused++
            }
        }
        if (accepted < MIN_ACCEPTED || refused < MIN_REFUSED) {
            fail("$accepted accepted and $refused refused sets; the generator must give at least $MIN_ACCEPTED of each")
        }
    }

    /**
     * The first rule the island refuses for [manifests], in the order ChainRegistry checks them, or 0 when none. For rule 9 the island's
     * place is the first network whose coin type its namespace does not allow ([coinTypeRefusal]).
     */
    private fun islandRule(manifests: List<ChainManifest>): Int {
        val at = LongArray(4)
        for (manifest in manifests) {
            val rule = Islands.registryManifestRule(encodeManifest(manifest), at)
            if (rule == 9) {
                val first = manifest.networks.indexOfFirst { coinTypeRefusal(manifest, it) != null }
                assertEquals(first.toLong(), at[1], "${manifest.id}: the island refuses rule 9 at network ${at[1]}, not at the first one")
            }
            if (rule != 0) return rule
        }
        return Islands.registrySharedRule(encodeSet(manifests), at)
    }

    /** The refusal that [ChainRegistry] throws for [manifests], or null when it accepts them. */
    private fun refusalOf(manifests: List<ChainManifest>): IllegalArgumentException? =
        try {
            ChainRegistry(manifests.map { FakeApp(it) })
            null
        } catch (e: IllegalArgumentException) {
            e
        }

    private class FakeApp(override val manifest: ChainManifest) : ChainApp {
        override val addresses: AddressCodec get() = error("the registry does not read addresses")
    }

    private companion object {
        const val SEED = 657_000
        const val CASES = 1000
        const val MIN_ACCEPTED = 100
        const val MIN_REFUSED = 100
    }
}
