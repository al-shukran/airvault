package app.airvault.core.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.fail

/**
 * Spec 2.2 as a property of [ChainRegistry] construction (fs-657-key-scope-boundaries.md, property 1), checked on seeded random sets
 * of apps.
 *
 * [specViolations] states rules 1 to 5 and 7 to 9 from the spec text and never calls the registry. Rule 6 is enforced at signing time,
 * so it is not a construction rule here. The registry must refuse a set exactly when the spec breaks a rule, every refusal must cite
 * a rule that the set breaks, and every accepted set must keep the paths each app can request on its own scopes and its own coin types.
 */
class ChainRegistryKeyScopePropertyTest {
    @Test
    fun registryRefusesExactlyWhatSpec22Breaks() {
        val random = Random(SEED)
        var accepted = 0
        var refused = 0
        var checkedPaths = 0
        val breaches = IntArray(SPEC_RULE_LIMIT + 1)
        repeat(CASES) { case ->
            val manifests = randomRegistry(random)
            val where = "seed=$SEED case=$case: ${describe(manifests)}"
            val broken = specViolations(manifests)
            val refusal = constructionRefusal(manifests, where)
            if (broken.isEmpty()) {
                if (refusal != null) fail("$where: the registry refuses (${refusal.message}), but spec 2.2 breaks no rule")
                accepted++
                checkedPaths += checkRequestablePaths(manifests, where)
            } else {
                if (refusal == null) fail("$where: the registry accepts, but spec 2.2 breaks rules $broken")
                refused++
                for (rule in broken) breaches[rule]++
            }
        }
        if (accepted < MIN_ACCEPTED || refused < MIN_REFUSED) {
            fail("seed=$SEED: $accepted accepted and $refused refused sets; the generator must give at least $MIN_ACCEPTED of each")
        }
        for (rule in CHECKED_RULES) {
            if (breaches[rule] < MIN_BREACHES) fail("seed=$SEED: spec 2.2 rule $rule was broken in only ${breaches[rule]} sets")
        }
        if (checkedPaths < MIN_CHECKED_PATHS) fail("seed=$SEED: only $checkedPaths requestable paths were checked")
    }

    @Test
    fun everyRefusalCitesASpec22RuleThatTheSetBreaks() {
        val random = Random(SEED)
        var refused = 0
        val problems = mutableListOf<String>()
        repeat(CASES) { case ->
            val manifests = randomRegistry(random)
            val broken = specViolations(manifests)
            if (broken.isEmpty()) return@repeat
            refused++
            val where = "seed=$SEED case=$case: ${describe(manifests)}"
            val refusal = constructionRefusal(manifests, where) ?: return@repeat
            val message = refusal.message.orEmpty()
            val cited = SPEC_RULE_CITATION.findAll(message).map { it.groupValues[1].toInt() }.toSet()
            if (cited.isEmpty() || !broken.containsAll(cited)) {
                problems += "$where: refusal '$message' cites rules $cited, but spec 2.2 breaks rules $broken"
            }
        }
        if (refused < MIN_REFUSED) fail("seed=$SEED: only $refused refused sets; the generator must give at least $MIN_REFUSED")
        if (problems.isNotEmpty()) {
            fail("${problems.size} of $refused refusals do not cite the spec 2.2 rule they break. First: ${problems.take(3).joinToString("\n")}")
        }
    }

    /** The refusal that [ChainRegistry] throws for [manifests], or null when it accepts them. Any other exception fails the test. */
    private fun constructionRefusal(manifests: List<ChainManifest>, where: String): IllegalArgumentException? =
        try {
            ChainRegistry(manifests.map { FakeApp(it) })
            null
        } catch (e: IllegalArgumentException) {
            e
        } catch (e: RuntimeException) {
            fail("$where: construction threw ${e::class.simpleName}: ${e.message}")
        }

    /**
     * Property 1 for an accepted set. Every path an app can request lies under one of its own scopes, uses one of its own coin types
     * and no other app's, and lies under no scope of an unlinked app on the same curve. Returns how many paths were checked.
     */
    private fun checkRequestablePaths(manifests: List<ChainManifest>, where: String): Int {
        var checked = 0
        for (app in manifests) {
            val ownCoins = app.networks.map { it.slip44 }.toSet()
            val foreignCoins = manifests.filter { it.id != app.id }.flatMap { other -> other.networks.map { it.slip44 } }.toSet() - ownCoins
            for (scope in app.keys) for (prefix in scope.pathPrefixes) for (path in requestablePaths(prefix)) {
                checked++
                if (!covers(prefix, path)) fail("$where: ${app.id.value} requests a path that is not under ${prefix.text}")
                val coin = path[1]
                if (!coin.hardened || coin.index !in ownCoins || coin.index in foreignCoins) {
                    fail("$where: ${app.id.value} can request coin type ${coin.index} (hardened=${coin.hardened}), outside its own $ownCoins")
                }
                for (other in manifests) {
                    if (other.id == app.id || linked(app, other)) continue
                    for (otherScope in other.keys) for (otherPrefix in otherScope.pathPrefixes) {
                        if (otherScope.curve == scope.curve && covers(otherPrefix, path)) {
                            fail("$where: ${app.id.value} and ${other.id.value} both request a path under ${otherPrefix.text} on ${scope.curve}")
                        }
                    }
                }
            }
        }
        return checked
    }


    /** Whether [prefix] covers [path]: the path has at least as many steps, and each level agrees on hardening, and on index when fixed. */
    private fun covers(prefix: PathTemplate, path: List<Step>): Boolean =
        path.size >= prefix.parts.size && prefix.parts.withIndex().all { (level, part) ->
            part.hardened == path[level].hardened && (part !is PathPart.Fixed || part.index == path[level].index)
        }

    /** The paths that [prefix] lets an app request: each wildcard at 0 and at 1, then zero to two more steps. */
    private fun requestablePaths(prefix: PathTemplate): List<List<Step>> {
        val bases = prefix.parts.fold(listOf(emptyList<Step>())) { acc, part ->
            val options = when (part) {
                is PathPart.Fixed -> listOf(Step(part.index, part.hardened))
                is PathPart.Wildcard -> WILDCARD_INSTANCES.map { Step(it, part.hardened) }
            }
            acc.flatMap { steps -> options.map { steps + it } }
        }
        val suffixes = listOf(emptyList<Step>()) +
            SUFFIX_STEPS.map { listOf(it) } +
            SUFFIX_STEPS.flatMap { first -> SUFFIX_STEPS.map { listOf(first, it) } }
        return bases.flatMap { base -> suffixes.map { base + it } }
    }


    /** A step of a concrete path: a BIP-32 index and whether it is hardened. */
    private data class Step(val index: Int, val hardened: Boolean)

    private class FakeApp(override val manifest: ChainManifest) : ChainApp {
        override val addresses: AddressCodec get() = error("the registry does not read addresses")
    }

    private fun describe(manifests: List<ChainManifest>): String = manifests.joinToString(separator = " | ") { m ->
        val networks = m.networks.joinToString { "${it.chainId.caip2}/slip44=${it.slip44}" }
        val keys = m.keys.joinToString { scope -> "${scope.curve}${scope.pathPrefixes.map { it.text }}" }
        "${m.id.value}[networks: $networks; keys: $keys; sharesKeysWith: ${m.sharesKeysWith.map { it.value }}]"
    }

    private companion object {
        const val SEED = 657
        const val CASES = 2000
        const val MIN_ACCEPTED = 200
        const val MIN_REFUSED = 200
        const val MIN_BREACHES = 20
        const val MIN_CHECKED_PATHS = 10_000
        const val SPEC_RULE_LIMIT = 9
        val CHECKED_RULES = listOf(1, 2, 3, 4, 5, 7, 8, 9)

        val WILDCARD_INSTANCES = listOf(0, 1)
        val SUFFIX_STEPS = listOf(Step(0, hardened = false), Step(0, hardened = true))
        val SPEC_RULE_CITATION = Regex("spec 2\\.2 rule (\\d+)")
    }
}
