package app.airvault.core.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.fail

/**
 * Spec 2.2 as a property of [ChainRegistry] construction (fs-657-key-scope-boundaries.md, property 1), checked on seeded random sets
 * of apps.
 *
 * [specViolations] states rules 1 to 5, 7 and 8 from the spec text and never calls the registry. Rule 6 is enforced at signing time,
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

    /**
     * The rules of spec 2.2 that [apps] break, judged from the spec text alone. Rule 5 applies to each pair of apps that does not link
     * them with sharesKeysWith, in either direction. Rule 6 is not a construction rule and is left out.
     */
    private fun specViolations(apps: List<ChainManifest>): Set<Int> {
        val broken = mutableSetOf<Int>()
        for (app in apps) {
            val coinTypes = app.networks.map { it.slip44 }.toSet()
            for (network in app.networks) {
                if (network.chainId.namespace !in SPEC_CURVES) broken += 8
                for (scope in app.keys) if (SPEC_CURVES[network.chainId.namespace] != scope.curve) broken += 8
            }
            for (scope in app.keys) for (prefix in scope.pathPrefixes) {
                val levels = prefix.parts
                if (levels.none { it.hardened }) broken += 1
                val coin = levels.getOrNull(1)
                if (coin !is PathPart.Fixed || !coin.hardened || coin.index !in coinTypes) broken += 2
                if (levels.withIndex().any { (level, part) -> part is PathPart.Wildcard && level < 2 }) broken += 3
                if (scope.curve == Curve.ED25519_SLIP10 && levels.any { !it.hardened }) broken += 4
                val purpose = levels.getOrNull(0)
                if (purpose !is PathPart.Fixed || !purpose.hardened || purpose.index !in SPEC_PURPOSES) broken += 7
            }
        }
        for ((i, a) in apps.withIndex()) for (b in apps.drop(i + 1)) {
            if (linked(a, b)) continue
            for (scopeA in a.keys) for (scopeB in b.keys) {
                if (scopeA.curve != scopeB.curve) continue
                for (prefixA in scopeA.pathPrefixes) for (prefixB in scopeB.pathPrefixes) {
                    if (startsWithBoth(prefixA, prefixB)) broken += 5
                }
            }
        }
        return broken
    }

    /** Rule 5: some path starts with both prefixes, which needs each level pair to agree on hardening, and on index when both are fixed. */
    private fun startsWithBoth(a: PathTemplate, b: PathTemplate): Boolean =
        a.parts.zip(b.parts).all { (x, y) ->
            x.hardened == y.hardened && (x !is PathPart.Fixed || y !is PathPart.Fixed || x.index == y.index)
        }

    /** Rule 5 makes a pair of apps overlap-safe only when one lists the other in sharesKeysWith. */
    private fun linked(a: ChainManifest, b: ChainManifest): Boolean = b.id in a.sharesKeysWith || a.id in b.sharesKeysWith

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

    /** Between one and four apps. Networks, coin types and key scopes come from small pools, so overlaps and breaks are common. */
    private fun randomRegistry(random: Random): List<ChainManifest> {
        var chainNumber = 0
        val networksByApp = List(random.nextInt(1, 5)) {
            val home = SPEC_CURVES.keys.random(random)
            List(random.nextInt(1, 4)) {
                val namespace = when {
                    random.nextInt(25) == 0 -> UNKNOWN_NAMESPACE
                    random.nextInt(10) == 0 -> SPEC_CURVES.keys.random(random)
                    else -> home
                }
                chainNumber++
                val chain = ChainId("$namespace:$chainNumber")
                val slip44 = COIN_POOL.random(random)
                NetworkSpec(
                    chainId = chain,
                    name = "Generated network $chainNumber",
                    testnet = true,
                    nativeAsset = AssetSpec.Native(AssetId("${chain.caip2}/slip44:$slip44"), chain, symbol = "TST", decimals = 6),
                    slip44 = slip44,
                )
            }
        }
        val ids = networksByApp.indices.map { AppId("gen-$it") }
        return networksByApp.mapIndexed { app, networks ->
            val ownCoins = networks.map { it.slip44 }.toSet()
            val foreignCoins = networksByApp.filterIndexed { other, _ -> other != app }
                .flatten().map { it.slip44 }.toSet() - ownCoins
            val home = networks.first().chainId.namespace
            ChainManifest(
                id = ids[app],
                displayName = "Generated app $app",
                apiVersion = AIRVAULT_API_VERSION,
                appVersion = "1.0.0",
                namespaces = networks.map { it.chainId.namespace }.toSet(),
                networks = networks,
                keys = List(random.nextInt(0, 4)) {
                    randomScope(random, home, ownCoins.toList(), foreignCoins.toList())
                },
                capabilities = emptySet(),
                requestTypes = listOf(UrTypeSpec("gen-$app-request", Direction.REQUEST)),
                responseTypes = listOf(UrTypeSpec("gen-$app-response", Direction.RESPONSE)),
                fields = emptyList(),
                sharesKeysWith = if (ids.size > 1 && random.nextInt(4) == 0) {
                    setOf(ids[(app + 1 + random.nextInt(ids.size - 1)) % ids.size])
                } else {
                    emptySet()
                },
            )
        }
    }

    private fun randomScope(random: Random, home: String, ownCoins: List<Int>, foreignCoins: List<Int>): KeyScope {
        val preferred = SPEC_CURVES[home]
        val curve = if (preferred != null && random.nextInt(10) < 8) preferred else Curve.entries.random(random)
        return KeyScope(
            curve = curve,
            pathPrefixes = List(random.nextInt(1, 4)) { randomPrefix(random, curve, ownCoins, foreignCoins) },
            purpose = "generated",
        )
    }

    /**
     * A prefix that follows the rules in most draws. One draw in ten is mutated, to break a rule at random. Depth is usually two to five
     * levels, and rarely zero or one.
     */
    private fun randomPrefix(random: Random, curve: Curve, ownCoins: List<Int>, foreignCoins: List<Int>): PathTemplate {
        val depth = if (random.nextInt(30) == 0) random.nextInt(0, 2) else random.nextInt(2, 6)
        val levels = MutableList(depth) { level ->
            when (level) {
                0 -> "${SPEC_PURPOSES.random(random)}'"
                1 -> "${ownCoins.random(random)}'"
                else -> {
                    val hardened = curve == Curve.ED25519_SLIP10 || random.nextBoolean()
                    val mark = if (hardened) "'" else ""
                    if (random.nextInt(5) == 0) "*$mark" else "${ACCOUNT_INDEXES.random(random)}$mark"
                }
            }
        }
        if (random.nextInt(10) == 0) mutate(random, levels, foreignCoins)
        return PathTemplate("m" + levels.joinToString(separator = "") { "/$it" })
    }

    private fun mutate(random: Random, levels: MutableList<String>, foreignCoins: List<Int>) {
        when (random.nextInt(8)) {
            0 -> if (levels.isNotEmpty()) levels[0] = levels[0].removeSuffix("'")
            1 -> if (levels.isNotEmpty()) levels[0] = "${UNLISTED_PURPOSES.random(random)}'"
            2 -> if (levels.size >= 2) levels[1] = "${(foreignCoins + UNLISTED_COINS).random(random)}'"
            3 -> if (levels.size >= 2) levels[1] = "*'"
            4 -> if (levels.size >= 2) levels[1] = levels[1].removeSuffix("'")
            5 -> if (levels.isNotEmpty()) levels[0] = "*'"
            6 -> if (levels.size >= 3) {
                val level = random.nextInt(2, levels.size)
                levels[level] = levels[level].removeSuffix("'")
            }
            else -> for (level in levels.indices) levels[level] = levels[level].removeSuffix("'")
        }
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
        const val SPEC_RULE_LIMIT = 8
        const val UNKNOWN_NAMESPACE = "cosmos"
        val CHECKED_RULES = listOf(1, 2, 3, 4, 5, 7, 8)

        /** Spec 2.2 rule 8: the one curve each namespace derives keys on. */
        val SPEC_CURVES = mapOf(
            "bip122" to Curve.SECP256K1,
            "eip155" to Curve.SECP256K1,
            "solana" to Curve.ED25519_SLIP10,
            "algorand" to Curve.ED25519_BIP32,
        )

        /** Spec 2.2 rule 7: the purpose levels BIP-44, BIP-49, BIP-84 and BIP-86. */
        val SPEC_PURPOSES = listOf(44, 49, 84, 86)
        val COIN_POOL = listOf(0, 60, 283, 501)
        val UNLISTED_COINS = listOf(1, 2, 1017)
        val UNLISTED_PURPOSES = listOf(0, 45, 48, 1017)
        val ACCOUNT_INDEXES = listOf(0, 1, 2)
        val WILDCARD_INSTANCES = listOf(0, 1)
        val SUFFIX_STEPS = listOf(Step(0, hardened = false), Step(0, hardened = true))
        val SPEC_RULE_CITATION = Regex("spec 2\\.2 rule (\\d+)")
    }
}
