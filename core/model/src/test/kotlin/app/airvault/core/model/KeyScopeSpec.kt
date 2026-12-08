package app.airvault.core.model

import kotlin.random.Random

// The spec 2.2 reference of the key-scope property (FS-657 property 1), shared by ChainRegistryKeyScopePropertyTest and the island
// differential test. specViolations states rules 1 to 5 and 7 to 9 from the spec text and never calls the registry.

/**
 * The rules of spec 2.2 that [apps] break, judged from the spec text alone. Rule 5 applies to each pair of apps that does not link
 * them with sharesKeysWith, in either direction. Rule 6 is not a construction rule and is left out.
 */
internal fun specViolations(apps: List<ChainManifest>): Set<Int> {
    val broken = mutableSetOf<Int>()
    for (app in apps) {
        val coinTypes = app.networks.map { it.slip44 }.toSet()
        for (network in app.networks) {
            if (network.slip44 !in SPEC_COIN_TYPES[network.chainId.namespace].orEmpty()) broken += 9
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

/**
 * The first rule of spec 2.2 that [apps] break, in the order `ChainRegistry` checks them: for each app in order, rule 9 on each network,
 * then rules 1, 2, 3, 4 and 7 on
 * each prefix (scope by scope), then rule 8 on each network and each key scope; then rule 5 on each pair of apps, in order, that does not
 * link its keys, with the scopes of the pair in order and then their prefixes. Returns 0 when no rule is broken.
 */
internal fun firstViolation(apps: List<ChainManifest>): Int {
    for (app in apps) {
        val coinTypes = app.networks.map { it.slip44 }.toSet()
        if (app.networks.any { it.slip44 !in SPEC_COIN_TYPES[it.chainId.namespace].orEmpty() }) return 9
        for (scope in app.keys) for (prefix in scope.pathPrefixes) {
            firstPrefixViolation(scope.curve, prefix, coinTypes)?.let { return it }
        }
        for (network in app.networks) {
            if (network.chainId.namespace !in SPEC_CURVES) return 8
            for (scope in app.keys) if (SPEC_CURVES[network.chainId.namespace] != scope.curve) return 8
        }
    }
    for ((i, a) in apps.withIndex()) for (b in apps.drop(i + 1)) {
        if (linked(a, b)) continue
        for (scopeA in a.keys) for (scopeB in b.keys) {
            if (scopeA.curve != scopeB.curve) continue
            for (prefixA in scopeA.pathPrefixes) for (prefixB in scopeB.pathPrefixes) {
                if (startsWithBoth(prefixA, prefixB)) return 5
            }
        }
    }
    return 0
}

/** The first of rules 1, 2, 3, 4 and 7 that [prefix] breaks on a key scope of [curve], or null when it breaks none. */
private fun firstPrefixViolation(curve: Curve, prefix: PathTemplate, coinTypes: Set<Int>): Int? {
    val levels = prefix.parts
    if (levels.none { it.hardened }) return 1
    val coin = levels.getOrNull(1)
    if (coin !is PathPart.Fixed || !coin.hardened || coin.index !in coinTypes) return 2
    if (levels.withIndex().any { (level, part) -> part is PathPart.Wildcard && level < 2 }) return 3
    if (curve == Curve.ED25519_SLIP10 && levels.any { !it.hardened }) return 4
    val purpose = levels.getOrNull(0)
    if (purpose !is PathPart.Fixed || !purpose.hardened || purpose.index !in SPEC_PURPOSES) return 7
    return null
}

/** Rule 5: some path starts with both prefixes, which needs each level pair to agree on hardening, and on index when both are fixed. */
internal fun startsWithBoth(a: PathTemplate, b: PathTemplate): Boolean =
    a.parts.zip(b.parts).all { (x, y) ->
        x.hardened == y.hardened && (x !is PathPart.Fixed || y !is PathPart.Fixed || x.index == y.index)
    }

/** Rule 5 makes a pair of apps overlap-safe only when one lists the other in sharesKeysWith. */
internal fun linked(a: ChainManifest, b: ChainManifest): Boolean = b.id in a.sharesKeysWith || a.id in b.sharesKeysWith

/** Between one and four apps. Networks, coin types and key scopes come from small pools, so overlaps and breaks are common. */
internal fun randomRegistry(random: Random): List<ChainManifest> {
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
            // Most networks take a coin type their namespace allows (rule 9); one in ten takes any from the pool.
            val allowed = SPEC_COIN_TYPES[namespace]
            val slip44 = if (allowed == null || random.nextInt(10) == 0) COIN_POOL.random(random) else allowed.random(random)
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

internal fun randomScope(random: Random, home: String, ownCoins: List<Int>, foreignCoins: List<Int>): KeyScope {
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
internal fun randomPrefix(random: Random, curve: Curve, ownCoins: List<Int>, foreignCoins: List<Int>): PathTemplate {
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

internal fun mutate(random: Random, levels: MutableList<String>, foreignCoins: List<Int>) {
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

private const val UNKNOWN_NAMESPACE = "cosmos"
/** Spec 2.2 rule 8: the one curve each namespace derives keys on. */
private val SPEC_CURVES = mapOf(
    "bip122" to Curve.SECP256K1,
    "eip155" to Curve.SECP256K1,
    "solana" to Curve.ED25519_SLIP10,
    "algorand" to Curve.ED25519_BIP32,
)

/** Spec 2.2 rule 9: the coin types each namespace allows its networks. */
private val SPEC_COIN_TYPES = mapOf(
    "bip122" to listOf(0, 1),
    "eip155" to listOf(60),
    "solana" to listOf(501),
    "algorand" to listOf(283),
)

/** Spec 2.2 rule 7: the purpose levels BIP-44, BIP-49, BIP-84 and BIP-86. */
private val SPEC_PURPOSES = listOf(44, 49, 84, 86)
private val COIN_POOL = listOf(0, 60, 283, 501, Int.MAX_VALUE)
private val UNLISTED_COINS = listOf(1, 2, 1017)
private val UNLISTED_PURPOSES = listOf(0, 45, 48, 1017)
private val ACCOUNT_INDEXES = listOf(0, 1, 2, Int.MAX_VALUE)
