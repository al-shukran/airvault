package app.airvault.core.model

import app.airvault.core.islands.Islands

private val UR_TYPE_FORMAT = Regex("[a-z0-9-]+")

/** The curves each CAIP-2 namespace derives keys on (spec 2.2). A namespace missing here is refused. */
private val CURVES_BY_NAMESPACE: Map<String, Set<Curve>> = mapOf(
    "bip122" to setOf(Curve.SECP256K1),
    "eip155" to setOf(Curve.SECP256K1),
    "solana" to setOf(Curve.ED25519_SLIP10),
    "algorand" to setOf(Curve.ED25519_BIP32),
)

/**
 * The coin types (SLIP-44) each CAIP-2 namespace allows its networks (spec 2.2 rule 9): the values the bundled apps use. A namespace
 * missing here is refused, so a new namespace or coin type needs its entry added here.
 */
private val COIN_TYPES_BY_NAMESPACE: Map<String, Set<Int>> = mapOf(
    "bip122" to setOf(0, 1),
    "eip155" to setOf(60),
    "solana" to setOf(501),
    "algorand" to setOf(283),
)

/** The purpose levels a key path may start with: BIP-44, BIP-49, BIP-84 and BIP-86 (spec 2.2). */
private val PURPOSE_LEVELS = setOf(44, 49, 84, 86)

/**
 * The apps one phone app is built with, indexed for lookup (spec 2.4). Lensly uses `ChainRegistry<SignerApp>` and
 * Lumio uses `ChainRegistry<WalletApp>`.
 *
 * Construction checks every manifest against spec 2.2 and 6.1, and the uniqueness rules of spec 9.1. A broken manifest
 * throws [IllegalArgumentException] that names the rule it breaks. Lookups return null for an unknown id, because their
 * inputs come from QR payloads and addresses, which are untrusted.
 */
class ChainRegistry<A : ChainApp>(private val apps: List<A>) {
    private val chainIndex: Map<ChainId, A>
    private val requestIndex: Map<String, A>

    init {
        val manifests = apps.map { it.manifest }
        manifests.forEach { checkManifest(it) }
        requireUnique("app id", manifests.map { it.id })
        requireUnique("CAIP-2 chain id", manifests.flatMap { m -> m.networks.map { it.chainId } })
        requireUnique("UR type", manifests.flatMap { m -> (m.requestTypes + m.responseTypes).map { it.type } })
        checkSharedKeys(manifests)
        chainIndex = apps.flatMap { app -> app.manifest.networks.map { it.chainId to app } }.toMap()
        requestIndex = apps.flatMap { app -> app.manifest.requestTypes.map { it.type to app } }.toMap()
    }

    /** The app that serves [id], or null when no installed app does. */
    fun byChain(id: ChainId): A? = chainIndex[id]

    /** Every app that declares [namespace], such as `eip155`, in install order. */
    fun byNamespace(namespace: String): List<A> = apps.filter { namespace in it.manifest.namespaces }

    /** The app that parses QR requests of [urType], or null when no installed app parses that type. */
    fun byRequestType(urType: String): A? = requestIndex[urType]

    /** Every network of every installed app, in install order. */
    fun networks(): List<NetworkSpec> = apps.flatMap { it.manifest.networks }

    private fun checkManifest(m: ChainManifest) {
        require(m.apiVersion == AIRVAULT_API_VERSION) {
            "${m.id}: apiVersion ${m.apiVersion} is not supported; the core supports $AIRVAULT_API_VERSION"
        }
        require(m.networks.count { it.primary && it.testnet } <= 1) { "${m.id}: more than one primary testnet" }
        require(m.networks.count { it.primary && !it.testnet } <= 1) { "${m.id}: more than one primary mainnet" }
        if (m.requiresPrimary) {
            require(m.networks.any { it.primary && it.testnet }) { "${m.id}: no primary testnet" }
            require(m.networks.any { it.primary && !it.testnet }) { "${m.id}: no primary mainnet" }
        }
        for (network in m.networks) {
            require(network.chainId.namespace in m.namespaces) {
                "${m.id}: network ${network.chainId} uses a namespace the app does not declare"
            }
            val asset = network.nativeAsset
            require(asset.chain == network.chainId) {
                "${m.id}: network ${network.chainId} has its native asset on ${asset.chain}"
            }
            if (asset is AssetSpec.Native) {
                require(asset.decimals in 0..36) { "${m.id}: native asset ${asset.symbol} has ${asset.decimals} decimals" }
            }
        }
        for (type in m.requestTypes + m.responseTypes) {
            require(UR_TYPE_FORMAT.matches(type.type)) { "${m.id}: UR type ${type.type} is malformed (spec 7.2)" }
        }
        checkKeyScopes(m)
        checkFields(m)
    }

    /**
     * Spec 2.2 rule 9, then rules 1 to 4, 7 and 8, for one manifest. The island `Islands.registryManifestRule` decides the first rule that
     * the manifest breaks and where it breaks (islands/src/registry.rs). This builds the refusal text from that place.
     */
    private fun checkKeyScopes(m: ChainManifest) {
        val at = LongArray(4)
        val rule = Islands.registryManifestRule(encodeManifest(m), at)
        manifestRefusal(m, rule, at)?.let { throw it }
    }

    /**
     * Spec 2.2 rule 5 across the installed apps. The island `Islands.registrySharedRule` decides the first overlap of two apps that
     * do not link their keys, and where it is (islands/src/registry.rs). This builds the refusal text from that place.
     */
    private fun checkSharedKeys(manifests: List<ChainManifest>) {
        val at = LongArray(4)
        val rule = Islands.registrySharedRule(encodeSet(manifests), at)
        sharedRefusal(manifests, rule, at)?.let { throw it }
    }

    private fun checkFields(m: ChainManifest) {
        requireUnique("field key in ${m.id}", m.fields.map { it.key })
        for (field in m.fields) {
            require(field.label.isNotBlank()) { "${m.id}: field ${field.key} has no label" }
            val kind = field.kind
            if (kind is FieldKind.MemoBytes) {
                val max = kind.maxBytes
                val fixed = kind.fixedLength
                require(max == null || max >= 0) { "${m.id}: field ${field.key} has a negative maxBytes" }
                require(fixed == null || fixed >= 0) { "${m.id}: field ${field.key} has a negative fixedLength" }
                require(fixed == null || max == null || fixed <= max) {
                    "${m.id}: field ${field.key} has fixedLength $fixed above maxBytes $max"
                }
            }
        }
    }

    private fun <T> requireUnique(what: String, values: List<T>) {
        val duplicate = values.groupingBy { it }.eachCount().entries.firstOrNull { it.value > 1 }?.key
        require(duplicate == null) { "duplicate $what: $duplicate" }
    }
}

/** The island's verdict for a manifest or a set that breaks no rule. */
internal const val ACCEPTED = 0

/**
 * The island's verdict for an encoding that does not parse. The encoder never produces one, so it is a defect of the encoder. It is not 9,
 * which is spec 2.2 rule 9.
 */
internal const val MALFORMED = 15

/**
 * The island's verdicts for input beyond the limits it decides (CAPACITY_* in islands/src/registry.rs), and those limits. The limits are
 * product limits, and they sit well above the shipped registry.
 */
internal const val CAPACITY_APPS = 10
internal const val CAPACITY_NETWORKS = 11
internal const val CAPACITY_SCOPES = 12
internal const val CAPACITY_PREFIXES = 13
internal const val CAPACITY_LEVELS = 14
internal const val MAX_APPS = 16
internal const val MAX_NETWORKS = 8
internal const val MAX_SCOPES = 4
internal const val MAX_PREFIXES = 16
internal const val MAX_LEVELS = 8

/** The plain message for an app beyond one of its per-app limits, with the limit it breaks. */
internal fun capacityMessage(rule: Int, id: String): String = when (rule) {
    CAPACITY_NETWORKS -> "$id: a chain app holds at most $MAX_NETWORKS networks"
    CAPACITY_SCOPES -> "$id: a chain app holds at most $MAX_SCOPES key scopes"
    CAPACITY_PREFIXES -> "$id: a key scope holds at most $MAX_PREFIXES key paths"
    CAPACITY_LEVELS -> "$id: a key path holds at most $MAX_LEVELS levels"
    else -> error("the island returned rule $rule, which is not a per-app limit")
}

/** The island's location for a part that does not apply (NONE in islands/src/registry.rs). */
private const val NO_LOCATION = -1L

/** Bit 32 of a level in the island's encoding: the level is hardened. */
private const val HARDENED_BIT = 1L shl 32

/** Bit 33 of a level in the island's encoding: the level is a wildcard. */
private const val WILDCARD_BIT = 1L shl 33

/**
 * The refusal that the island's verdict [rule] for [m] names, or null when [rule] is ACCEPTED. [at] is the location the island reports; it
 * is read only for a verdict that names one, so a malformed verdict is refused before any location is used. The function does not call
 * the island, so each verdict is tested on its own (ChainRegistryRefusalTest).
 */
internal fun manifestRefusal(m: ChainManifest, rule: Int, at: LongArray): IllegalArgumentException? = when (rule) {
    ACCEPTED -> null
    MALFORMED -> IllegalArgumentException("${m.id}: the registry encoding of this chain app is malformed (islands/src/registry.rs)")
    CAPACITY_NETWORKS, CAPACITY_SCOPES, CAPACITY_PREFIXES, CAPACITY_LEVELS -> IllegalArgumentException(capacityMessage(rule, m.id.value))
    9 -> coinTypeRefusal(m, m.networks[at[1].toInt()])
        ?: throw IllegalStateException("the island returned rule 9 for network ${at[1]} of ${m.id}, whose coin type is allowed")
    8 -> curveRefusal(m, scope = at[0], network = at[1].toInt())
    1, 2, 3, 4, 7 -> IllegalArgumentException(keyPathMessage(rule, m, keyPrefixes(m)[at[0].toInt()].second))
    else -> throw IllegalStateException("the island returned rule $rule for a chain app")
}

/** The refusal that the island's verdict [rule] for the installed apps names, or null when [rule] is ACCEPTED (see [manifestRefusal]). */
internal fun sharedRefusal(manifests: List<ChainManifest>, rule: Int, at: LongArray): IllegalArgumentException? = when (rule) {
    ACCEPTED -> null
    MALFORMED -> IllegalArgumentException("the registry encoding of the installed apps is malformed (islands/src/registry.rs)")
    CAPACITY_APPS -> IllegalArgumentException("The registry holds at most $MAX_APPS chain apps")
    5 -> {
        val a = manifests[at[0].toInt()]
        val b = manifests[at[1].toInt()]
        val (scopeA, pa) = keyPrefixes(a)[at[2].toInt()]
        val pb = keyPrefixes(b)[at[3].toInt()].second
        IllegalArgumentException("${a.id} and ${b.id} overlap on ${scopeA.curve}: ${pa.text}, ${pb.text} (spec 2.2 rule 5)")
    }
    else -> throw IllegalStateException("the island returned rule $rule for the installed apps")
}

/** Spec 2.2 rule 9 for [network]: whether COIN_TYPES_BY_NAMESPACE lists its coin type for its namespace. */
private fun coinTypeAllowed(network: NetworkSpec): Boolean =
    COIN_TYPES_BY_NAMESPACE[network.chainId.namespace]?.contains(network.slip44) == true

/**
 * The refusal of spec 2.2 rule 9 for [network] of [m]: the refusal when its namespace has no entry in COIN_TYPES_BY_NAMESPACE or the entry
 * does not list its coin type, or null when it lists it. The island decides rule 9, before rules 1 to 8, from the `ok` word that
 * [encodeManifest] writes.
 */
internal fun coinTypeRefusal(m: ChainManifest, network: NetworkSpec): IllegalArgumentException? {
    if (coinTypeAllowed(network)) return null
    val chain = network.chainId
    val namespace = chain.namespace
    val allowed = COIN_TYPES_BY_NAMESPACE[namespace]
        ?: return IllegalArgumentException(
            "${m.id}: network $chain uses namespace $namespace, which has no coin type in COIN_TYPES_BY_NAMESPACE (spec 2.2 rule 9)",
        )
    return IllegalArgumentException(
        "${m.id}: network $chain has coin type ${network.slip44}, which namespace $namespace does not allow; it allows $allowed (spec 2.2 rule 9)",
    )
}

/** Spec 2.2 rule 8 for network [network] of [m]: its namespace has a key curve, and key scope [scope] uses one of them (NO_LOCATION: none). */
private fun curveRefusal(m: ChainManifest, scope: Long, network: Int): IllegalArgumentException {
    val chain = m.networks[network].chainId
    val namespace = chain.namespace
    val curves = CURVES_BY_NAMESPACE[namespace]
    if (scope == NO_LOCATION || curves == null) {
        return IllegalArgumentException(
            "${m.id}: network $chain uses namespace $namespace, which has no key curve in CURVES_BY_NAMESPACE (spec 2.2 rule 8)",
        )
    }
    return IllegalArgumentException(
        "${m.id}: key scope ${m.keys[scope.toInt()].curve} is not allowed on namespace $namespace, which allows $curves (spec 2.2 rule 8)",
    )
}

/** The prefixes of [m] in the island's order: scope by scope, each with its key scope. */
private fun keyPrefixes(m: ChainManifest): List<Pair<KeyScope, PathTemplate>> =
    m.keys.flatMap { scope -> scope.pathPrefixes.map { scope to it } }

/** The refusal text of spec 2.2 rules 1 to 4 and 7 for [prefix] of [m]. */
private fun keyPathMessage(rule: Int, m: ChainManifest, prefix: PathTemplate): String {
    val where = "${m.id}: key path ${prefix.text}"
    return when (rule) {
        1 -> "$where has no hardened level (spec 2.2 rule 1)"
        2 -> "$where: the coin-type level must be hardened and one of ${m.networks.map { it.slip44 }.toSet()} (spec 2.2 rule 2)"
        3 -> "$where: a wildcard is allowed only at the account level and below (spec 2.2 rule 3)"
        4 -> "$where: ED25519_SLIP10 paths must be hardened at every level (spec 2.2 rule 4)"
        7 -> "$where: the purpose level must be hardened and one of $PURPOSE_LEVELS (spec 2.2 rule 7)"
        else -> error("the registry encoding of ${m.id} is malformed (island rule $rule)")
    }
}

/** The code of a curve in the island's encoding (islands/src/registry.rs): the codes that ScopedKeyAccess uses too. */
private fun Curve.islandCode(): Long = when (this) {
    Curve.SECP256K1 -> 0L
    Curve.ED25519_SLIP10 -> 1L
    Curve.ED25519_BIP32 -> 2L
}

/** The curves that a namespace allows, as a bit mask over the island codes; 0 for a namespace with no entry. */
private fun allowedCurves(namespace: String): Long =
    CURVES_BY_NAMESPACE[namespace]?.fold(0L) { mask, curve -> mask or (1L shl curve.islandCode().toInt()) } ?: 0L

/** A level in the island's encoding: the index, with bit 32 set when hardened, or bit 33 set for a wildcard (whose index is 0). */
private fun levelWord(part: PathPart): Long = when (part) {
    is PathPart.Fixed -> part.index.toLong() or (if (part.hardened) HARDENED_BIT else 0L)
    is PathPart.Wildcard -> WILDCARD_BIT or (if (part.hardened) HARDENED_BIT else 0L)
}

/**
 * One manifest in the island's encoding (islands/src/registry.rs): the number of networks, their coin types, the curves their
 * namespaces allow, their `ok` words (1 when COIN_TYPES_BY_NAMESPACE lists the coin type for the namespace, otherwise 0: spec 2.2
 * rule 9), the number of key scopes, their curves, their prefix counts, and then each prefix as its level count and levels.
 */
internal fun encodeManifest(m: ChainManifest): LongArray {
    val words = mutableListOf<Long>()
    words += m.networks.size.toLong()
    m.networks.forEach { words += it.slip44.toLong() and 0xFFFF_FFFFL }
    m.networks.forEach { words += allowedCurves(it.chainId.namespace) }
    m.networks.forEach { words += if (coinTypeAllowed(it)) 1L else 0L }
    words += m.keys.size.toLong()
    m.keys.forEach { words += it.curve.islandCode() }
    m.keys.forEach { words += it.pathPrefixes.size.toLong() }
    for (scope in m.keys) {
        for (prefix in scope.pathPrefixes) {
            words += prefix.parts.size.toLong()
            prefix.parts.forEach { words += levelWord(it) }
        }
    }
    return words.toLongArray()
}

/**
 * A set of apps in the island's encoding (islands/src/registry.rs): the number of apps, the word count of each, the apps, and the
 * pairs of apps that link their keys with sharesKeysWith, each as (i, j) with i < j.
 */
internal fun encodeSet(manifests: List<ChainManifest>): LongArray {
    val apps = manifests.map { encodeManifest(it) }
    val words = mutableListOf(apps.size.toLong())
    apps.forEach { words += it.size.toLong() }
    apps.forEach { app -> app.forEach { words += it } }
    val links = mutableListOf<Pair<Int, Int>>()
    for (i in manifests.indices) {
        for (j in i + 1 until manifests.size) {
            val a = manifests[i]
            val b = manifests[j]
            if (b.id in a.sharesKeysWith || a.id in b.sharesKeysWith) links += i to j
        }
    }
    words += links.size.toLong()
    links.forEach { (i, j) ->
        words += i.toLong()
        words += j.toLong()
    }
    return words.toLongArray()
}
