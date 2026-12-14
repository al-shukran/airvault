package app.lumio.market

/**
 * The chips of the marketplace: All, or the apps and sites of one chain family. Explore opens on All, and the chip is not stored.
 */
enum class MarketChip(val label: String) {
    ALL("All"),
    ETHEREUM("Ethereum"),
    SOLANA("Solana");

    /** Whether an app or site of [family] shows under this chip. */
    fun holds(family: MarketChainFamily): Boolean = when (this) {
        ALL -> true
        ETHEREUM -> family == MarketChainFamily.ETHEREUM
        SOLANA -> family == MarketChainFamily.SOLANA
    }
}

/** The apps of [category] that show under [chip], in the order of [apps]. An empty result means the task row is not shown. */
fun appsUnder(apps: List<MarketApp>, category: MarketCategory, chip: MarketChip): List<MarketApp> =
    apps.filter { it.category == category && chip.holds(it.chainFamily) }

/**
 * The names a task row names: the first three, then "and N more" for the rest, as in "Uniswap, PancakeSwap, 1inch and 12 more". Three names or fewer
 * are all named.
 */
fun namesLine(names: List<String>): String =
    if (names.size <= NAMED) names.joinToString(", ") else names.take(NAMED).joinToString(", ") + " and ${names.size - NAMED} more"

private const val NAMED = 3
