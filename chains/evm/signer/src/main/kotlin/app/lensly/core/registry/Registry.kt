package app.lensly.core.registry

/**
 * Immutable lookup over the baked-in network and token catalogs, the Registry Whitelist, the denylist of known-dangerous requests
 * and the Wallet Compatibility Registry.
 *
 * Unknown chain IDs, tokens absent from the registry and whitelist misses return null; the vault treats null as a refusal.
 * A whitelist holds at most one entry per chain, contract and selector, so a lookup has one answer. The denylist is not a lookup:
 * a request can match several of its entries.
 */
class Registry constructor(
    networks: List<NetworkEntry>,
    tokens: List<TokenEntry>,
    whitelist: List<WhitelistEntry> = emptyList(),
    /** The catalog sequence the build ships. An installed package replaces the signed lists only when its sequence is higher. */
    val catalogSequence: Long = 0,
    /** True when an installed package was found but failed verification, so the baked whitelist is in force. */
    val installedUpdateUnverified: Boolean = false,
    denylist: List<DenylistEntry> = emptyList(),
    wallets: List<WalletEntry> = emptyList(),
    /** The network constants behind a Solana review's fee. An installed package that carries its own replaces them. */
    val solanaFees: SolanaFees = SolanaFees.DEFAULT,
) {
    private val networkList: List<NetworkEntry> = networks.sortedBy { it.chainId }
    private val tokenList: List<TokenEntry> =
        tokens.sortedWith(compareBy<TokenEntry>({ it.chainId }, { it.contract }))
    private val whitelistList: List<WhitelistEntry> =
        whitelist.sortedWith(compareBy<WhitelistEntry>({ it.chainId }, { it.contract }, { it.selector }))
    private val denylistList: List<DenylistEntry> = denylist
    private val walletList: List<WalletEntry> = wallets
    private val networksById: Map<Long, NetworkEntry> = networkList.associateBy { it.chainId }
    private val tokensByKey: Map<Pair<Long, String>, TokenEntry> =
        tokenList.associateBy { it.chainId to it.contract }
    private val whitelistByKey: Map<Triple<Long, String, String>, WhitelistEntry> =
        whitelistList.associateBy { Triple(it.chainId, it.contract, it.selector) }

    /** How many tokens of each chain have each symbol, ignoring case. */
    private val symbolCounts: Map<Pair<Long, String>, Int> = tokenList.groupingBy { it.chainId to it.symbol.lowercase() }.eachCount()

    init {
        require(networksById.size == networkList.size) { "duplicate chainId in registry" }
        require(tokensByKey.size == tokenList.size) { "duplicate token in registry" }
        for (token in tokenList) {
            require(networksById.containsKey(token.chainId)) {
                "token ${token.symbol} references unknown chainId ${token.chainId}"
            }
        }
        for (network in networkList) {
            network.parentChainId?.let { parent ->
                require(networksById.containsKey(parent)) { "network ${network.chainId} names unknown parent chain $parent" }
            }
        }
        require(whitelistByKey.size == whitelistList.size) { "duplicate whitelist entry in registry" }
        for (entry in whitelistList) {
            require(networksById.containsKey(entry.chainId)) {
                "whitelist entry ${entry.signature} references unknown chainId ${entry.chainId}"
            }
        }
        require(walletList.map { it.name }.toSet().size == walletList.size) { "duplicate wallet name in registry" }
    }

    /** The network for [chainId], or null when the chain is not in the registry. */
    fun network(chainId: Long): NetworkEntry? = networksById[chainId]

    /** The token at [contract] on [chainId]. [contract] is matched case-insensitively. */
    fun token(chainId: Long, contract: String): TokenEntry? =
        tokensByKey[chainId to contract.lowercase()]

    /**
     * The symbol of the token at [contract] on [chainId] when it names that token alone: no other token of the chain and not the chain's
     * native coin has it, ignoring case. Null for an unregistered token and for a symbol that names more than one.
     */
    internal fun uniqueSymbol(chainId: Long, contract: String): String? {
        val symbol = token(chainId, contract)?.symbol ?: return null
        val native = networksById[chainId]?.nativeSymbol
        return symbol.takeIf { symbolCounts[chainId to it.lowercase()] == 1 && !it.equals(native, ignoreCase = true) }
    }

    /**
     * The whitelist entry that approves [selector] on [contract] on [chainId], or null when that pair is not on the whitelist.
     * [contract] is matched case-insensitively, and [selector] is 0x and 8 hexadecimal digits.
     */
    fun whitelist(chainId: Long, contract: String, selector: String): WhitelistEntry? =
        whitelistByKey[Triple(chainId, contract.lowercase(), selector.lowercase())]

    /** Whether the whitelist approves any call on [contract] on [chainId]. [contract] is matched case-insensitively. */
    fun isListed(chainId: Long, contract: String): Boolean =
        whitelistList.any { it.chainId == chainId && it.contract == contract.lowercase() }

    /** The denylist entries that a call with [calldata] to [contract] on [chainId] matches, in the order the denylist holds them. */
    fun denylistMatches(chainId: Long, contract: String, calldata: ByteArray): List<DenylistEntry> =
        matchingDenylist(denylistList, chainId, contract, calldata)

    /**
     * The denylist entries that typed data of [primaryType] matches. Its domain names [chainId], and [verifyingContract] when the domain
     * names one, and whose message holds [parties] as address values. A null [chainId] is typed data that names no chain,
     * which matches the entries of every chain.
     */
    fun typedDenylistMatches(
        chainId: Long?,
        verifyingContract: String?,
        primaryType: String,
        parties: List<String> = emptyList(),
    ): List<DenylistEntry> = matchingTypedDenylist(denylistList, chainId, verifyingContract, primaryType, parties)

    fun networks(): List<NetworkEntry> = networkList

    fun tokens(): List<TokenEntry> = tokenList

    fun whitelistEntries(): List<WhitelistEntry> = whitelistList

    fun denylistEntries(): List<DenylistEntry> = denylistList

    fun walletEntries(): List<WalletEntry> = walletList

    /**
     * This registry with the networks and tokens of an installed package merged in. The signed lists are kept. An
     * entry with the chain ID of a network already present, or the chain and contract of a token already present, replaces it when it keeps
     * the name, symbol and decimals; any other entry is added. A replacement that names no icon keeps the icon of the entry it replaces.
     *
     * @throws IllegalArgumentException when [builtInChange] finds a change. A caller checks that first and refuses the package.
     */
    fun withPackageEntries(packageNetworks: List<NetworkEntry>, packageTokens: List<TokenEntry>): Registry {
        builtInChange(packageNetworks, packageTokens)?.let { throw IllegalArgumentException(it) }
        val merged = networkList.associateByTo(LinkedHashMap()) { it.chainId }
        for (entry in packageNetworks) merged[entry.chainId] = entry.copy(icon = entry.icon ?: merged[entry.chainId]?.icon)
        val mergedTokens = tokenList.associateByTo(LinkedHashMap()) { it.chainId to it.contract }
        for (entry in packageTokens) {
            val key = entry.chainId to entry.contract
            mergedTokens[key] = entry.copy(icon = entry.icon ?: mergedTokens[key]?.icon)
        }
        return copy(networks = merged.values.toList(), tokens = mergedTokens.values.toList())
    }

    /**
     * The first package entry that gives a network or token of this registry another name, symbol or number of decimals, as a sentence
     * that names it, or null when none does. A package may restate an entry, and may change its other fields.
     */
    fun builtInChange(packageNetworks: List<NetworkEntry>, packageTokens: List<TokenEntry>): String? {
        for (entry in packageNetworks) {
            val present = network(entry.chainId) ?: continue
            if (entry.name != present.name || entry.nativeSymbol != present.nativeSymbol || entry.nativeDecimals != present.nativeDecimals) {
                return "chain ${entry.chainId} is built in, and its name, symbol and decimals cannot change"
            }
        }
        for (entry in packageTokens) {
            val present = token(entry.chainId, entry.contract) ?: continue
            if (entry.name != present.name || entry.symbol != present.symbol || entry.decimals != present.decimals) {
                return "token ${entry.contract} on chain ${entry.chainId} is built in, and its name, symbol and decimals cannot change"
            }
        }
        return null
    }

    /**
     * This registry with its whitelist replaced by [entries]. A signed package replaces the whole whitelist, so the entries
     * that were here before are gone.
     */
    fun withWhitelist(entries: List<WhitelistEntry>): Registry = copy(whitelist = entries)

    /** This registry with its denylist replaced by [entries]. A signed package replaces the whole denylist. */
    fun withDenylist(entries: List<DenylistEntry>): Registry = copy(denylist = entries)

    /** This registry with its wallets replaced by [entries]. A signed package replaces the whole Wallet Compatibility Registry. */
    fun withWallets(entries: List<WalletEntry>): Registry = copy(wallets = entries)

    /** This registry with the Solana fee constants [fees], which a signed package carries. */
    fun withSolanaFees(fees: SolanaFees): Registry = copy(solanaFees = fees)

    /**
     * This registry with the flag that says an installed package could not be verified. The baked whitelist stays in force,
     * and Settings shows that the built-in catalog is in use.
     */
    fun withInstalledUpdateUnverified(): Registry = copy(installedUpdateUnverified = true)

    private fun copy(
        networks: List<NetworkEntry> = networkList,
        tokens: List<TokenEntry> = tokenList,
        whitelist: List<WhitelistEntry> = whitelistList,
        installedUpdateUnverified: Boolean = this.installedUpdateUnverified,
        denylist: List<DenylistEntry> = denylistList,
        wallets: List<WalletEntry> = walletList,
        solanaFees: SolanaFees = this.solanaFees,
    ): Registry = Registry(networks, tokens, whitelist, catalogSequence, installedUpdateUnverified, denylist, wallets, solanaFees)
}
