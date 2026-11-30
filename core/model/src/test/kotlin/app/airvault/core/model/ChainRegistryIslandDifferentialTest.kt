package app.airvault.core.model

import app.airvault.core.islands.Islands
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.fail

/**
 * The island of spec 2.2 (islands/src/registry.rs) against the spec reference [specViolations], on 1000 seeded random sets of apps.
 * The island refuses a set exactly when the spec breaks a rule, and the rule it reports is one the set breaks. The registry refuses
 * with that same rule, because its refusal text cites it.
 */
class ChainRegistryIslandDifferentialTest {
    @Test
    fun theIslandDecidesWhatTheSpecReferenceDecides() {
        var accepted = 0
        var refused = 0
        repeat(CASES) { case ->
            val seed = SEED + case
            val manifests = randomRegistry(Random(seed))
            val broken = specViolations(manifests)
            val island = islandRule(manifests)
            val where = "seed=$seed: ${manifests.map { it.id.value }}"
            if (broken.isEmpty()) {
                if (island != 0) fail("$where: the island refuses by rule $island, but spec 2.2 breaks no rule")
                if (refusalOf(manifests) != null) fail("$where: the registry refuses, but the island accepts")
                accepted++
            } else {
                if (island == 0) fail("$where: the island accepts, but spec 2.2 breaks rules $broken")
                if (island !in broken) fail("$where: the island refuses by rule $island, which the set does not break ($broken)")
                val refusal = refusalOf(manifests) ?: fail("$where: the island refuses by rule $island, but the registry accepts")
                if (!refusal.message.orEmpty().endsWith("(spec 2.2 rule $island)")) {
                    fail("$where: the registry refuses with '${refusal.message}', not with rule $island")
                }
                refused++
            }
        }
        if (accepted < MIN_ACCEPTED || refused < MIN_REFUSED) {
            fail("$accepted accepted and $refused refused sets; the generator must give at least $MIN_ACCEPTED of each")
        }
    }

    /** The first rule the island refuses for [manifests], in the order ChainRegistry checks them, or 0 when none. */
    private fun islandRule(manifests: List<ChainManifest>): Int {
        val at = LongArray(4)
        for (manifest in manifests) {
            val rule = Islands.registryManifestRule(encodeManifest(manifest), at)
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
