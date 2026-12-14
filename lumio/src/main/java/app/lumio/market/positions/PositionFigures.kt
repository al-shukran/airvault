package app.lumio.market.positions

import app.lumio.data.config.Fiat
import app.lumio.home.Masking
import app.lumio.portfolio.PortfolioFormat
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.ZoneId

/** One line of a row with a position: what it is, and its figure when there is one. */
data class PositionLine(val label: String, val value: String?)

/** The value lines of an Explore row, and whether they may be less than what is held. */
data class AreaFigures(val lines: List<String>, val incomplete: Boolean)

/** What an Explore task row says about its apps' positions. */
sealed interface AreaSummary {
    /** No figure and no failure: the row names its apps, as while they are first read or when nothing is held. */
    data object Apps : AreaSummary

    /** Nothing to show and at least one app was not read. */
    data object Unread : AreaSummary

    /** Figures of [held], with the apps that [failed] and those whose figures are earlier ones ([stale], with their times). */
    data class Held(val held: List<String>, val failed: List<String>, val stale: List<Pair<String, Long>>, val positions: List<Position>) : AreaSummary
}

/** The task rows of Explore that show a position. */
enum class PositionArea { PERPS, LEND, STAKE }

/** The order, totals and texts of positions. */
object PositionFigures {
    /**
     * [apps], which are in order of use, in the order a category lists them: apps with a position, largest first and unpriced after priced, then
     * apps that were not read, then the rest. Offline and while anything is being read, the order of use stays.
     */
    fun <T> sorted(apps: List<T>, positions: Positions, nameOf: (T) -> String): List<T> {
        if (positions.offline || positions.inUseOrder || apps.any { positions.of(nameOf(it)) == PositionState.Loading }) return apps
        val (held, rest) = apps.partition { positions.of(nameOf(it)) is PositionState.Has }
        val (failed, others) = rest.partition { positions.of(nameOf(it)) == PositionState.Failed }
        return held.sortedByDescending { size((positions.of(nameOf(it)) as PositionState.Has).positions) ?: -1.0 } + failed + others
    }

    /** The dollars supplied, staked or held, or the notional of the trades. Debt does not count. Null when nothing that counts has a price. */
    private fun size(positions: List<Position>): Double? {
        val values = positions.mapNotNull {
            when (it) {
                is Position.Borrowed, is Position.HealthFactor, is Position.LoanToValue -> null
                is Position.Tokens -> listOf(it.usd)
                is Position.Perp -> listOf(it.notionalUsd)
            }
        }.flatten()
        return if (values.isEmpty()) 0.0 else values.filterNotNull().takeIf { it.isNotEmpty() }?.sum()
    }

    fun summary(apps: List<String>, positions: Positions): AreaSummary {
        val states = apps.map { it to positions.of(it) }
        // A total without an app that is still being read would read as complete.
        if (states.any { it.second == PositionState.Loading }) return AreaSummary.Apps
        val held = states.mapNotNull { (app, state) -> (state as? PositionState.Has)?.let { app to it } }
        val failed = states.filter { it.second == PositionState.Failed }.map { it.first }
        if (held.isEmpty()) return if (failed.isEmpty()) AreaSummary.Apps else AreaSummary.Unread
        return AreaSummary.Held(
            held = held.map { it.first },
            failed = failed,
            stale = held.filter { it.second.readAgainFailed }.map { it.first to it.second.atMs },
            positions = held.flatMap { it.second.positions },
        )
    }

    /** The lines that say where the figures of [summary] come from: the apps, or each one that is missing or old. */
    fun sourceLines(summary: AreaSummary.Held, nowMs: Long, zone: ZoneId): List<String> {
        val marks = listOfNotNull(summary.failed.takeIf { it.isNotEmpty() }?.let { "${it.joinToString()} could not be read" }) +
            summary.stale.map { (app, atMs) -> "$app: ${PortfolioFormat.asOf(atMs, nowMs, zone)}" }
        return marks.ifEmpty { listOf("In ${summary.held.joinToString()}") }
    }

    /** The figures of an Explore row. A missing app or a missing price marks them incomplete. */
    fun figures(area: PositionArea, summary: AreaSummary.Held, hidden: Boolean, fiat: Fiat): AreaFigures {
        var incomplete = summary.failed.isNotEmpty()
        val positions = summary.positions

        /** The sum of the known [values], or null when none is known; an unknown one among known ones marks the row. */
        fun total(values: List<Double?>): Double? {
            val known = values.filterNotNull()
            if (known.isEmpty()) return null
            if (known.size < values.size) incomplete = true
            return known.sum()
        }

        // A value that would read as zero does not stand in for its amounts.
        fun value(usd: Double?): String? = usd?.let(fiat::amount)?.takeIf { it != fiat.amount(0.0) }

        fun amounts(tokens: List<Position.Tokens>) = tokens.groupBy { it.symbol }.map { (symbol, of) -> coins(of.sumOf { it.amount }, symbol) }

        val lines = when (area) {
            PositionArea.PERPS -> {
                val trades = positions.filterIsInstance<Position.Perp>()
                val pnl = total(trades.map { it.pnlUsd })
                if (pnl == null && trades.isNotEmpty()) incomplete = true
                listOfNotNull(pnl?.let { signed(it, fiat) }).map { Masking.amount(it, hidden) } + "${trades.size} open"
            }
            PositionArea.LEND -> {
                // A token held for its yield is value supplied, as it is when the rows are sorted.
                val supplied = positions.filterIsInstance<Position.Tokens>().filter { it is Position.Supplied || it is Position.Held }
                val owed = positions.filterIsInstance<Position.Borrowed>()
                val suppliedLines = value(total(supplied.map { it.usd }))?.let(::listOf) ?: amounts(supplied)
                val owedLines = value(total(owed.map { it.usd }))?.let(::listOf) ?: amounts(owed)
                suppliedLines.map { Masking.amount(it, hidden) } + owedLines.map { "${Masking.amount(it, hidden)} owed" }
            }
            PositionArea.STAKE -> {
                val staked = positions.filterIsInstance<Position.Tokens>().filter { it is Position.Staked || it is Position.Held }
                (listOfNotNull(value(total(staked.map { it.usd }))) + amounts(staked)).map { Masking.amount(it, hidden) }
            }
        }
        return AreaFigures(lines, incomplete)
    }

    /**
     * The lines of one app's row: each token summed over the accounts, each trade, and each account's health factor by market or its loan to value. A
     * health factor line names its market, or its account, only when the row's health factors cover more than one. Hidden balances mask the figures
     * and leave out amounts and sizes.
     */
    fun lines(positions: List<Position>, hidden: Boolean, fiat: Fiat): List<PositionLine> {
        val tokens = positions.filterIsInstance<Position.Tokens>().groupBy { it.javaClass to it.symbol }.values.map { of ->
            val first = of.first()
            val amount = coins(of.sumOf { it.amount }, first.symbol)
            // A sum that misses a price would read as the whole value, so it is left out.
            val usd = of.map { it.usd }.takeIf { values -> values.all { it != null } }?.sumOf { it!! }
            val verb = when (first) {
                is Position.Supplied -> "Supplied"
                is Position.Borrowed -> "Borrowed"
                is Position.Staked -> "Staked"
                is Position.Held -> null
            }
            val label = listOfNotNull(verb, if (hidden) first.symbol.takeIf { verb == null } else amount).joinToString(" ")
            PositionLine(label, if (hidden) Masking.MASK else usd?.let(fiat::amount))
        }
        val health = positions.filterIsInstance<Position.HealthFactor>()
        val manyMarkets = health.distinctBy { it.market }.size > 1
        val manyAccounts = health.distinctBy { it.account }.size > 1
        val rest = positions.mapNotNull {
            when (it) {
                is Position.Tokens -> null
                is Position.Perp -> {
                    val side = "${it.asset} · ${if (it.long) "Long" else "Short"}"
                    val label = if (hidden) side else "$side · ${coins(it.size, it.asset)}"
                    PositionLine(label, it.pnlUsd?.let { pnl -> Masking.amount(signed(pnl, fiat), hidden) })
                }
                // Both round towards the riskier figure.
                is Position.HealthFactor -> PositionLine(
                    listOfNotNull("Health factor", it.market.takeIf { manyMarkets }, it.account.name.takeIf { manyAccounts }).joinToString(" · "),
                    // A dust debt gives a number of many digits, which is cut at a large font.
                    if (it.value > LARGEST_HEALTH_SHOWN) "> 100" else it.value.setScale(2, RoundingMode.DOWN).toPlainString(),
                )
                is Position.LoanToValue -> PositionLine("Loan to value · ${it.market} · ${it.account.name}", "${it.percent.setScale(0, RoundingMode.CEILING).toPlainString()}%")
            }
        }
        return tokens + rest
    }

    /** What each app's row says when its reader found nothing. No reader covers the whole of its app, so each text names what was read. */
    private val NOTHING_FOUND = mapOf(
        "Aave" to "No position found in the Ethereum lending markets Lumio reads",
        "Compound" to "No position found in the Ethereum lending markets Lumio reads",
        "Spark" to "No position found in SparkLend or the savings vaults Lumio reads on Ethereum",
        "Sky" to "No sUSDS or sDAI found on Ethereum",
        "Kamino" to "No position found in lending markets. Earn vaults and liquidity strategies are not read",
        "Lido" to "No stETH or wstETH found on Ethereum",
        "ether.fi" to "No eETH or weETH found on Ethereum",
        "Rocket Pool" to "No rETH found on Ethereum",
        "Ethena" to "No sUSDe found on Ethereum",
        "Ondo" to "No USDY or OUSG found on Ethereum",
        "Jito" to "No JitoSOL found on Solana",
        "Marinade" to "No mSOL found on Solana",
        "Hyperliquid" to "No open perpetual trade found outside vaults",
        "Lighter" to "No open perpetual trade found outside public pools",
        "GMX" to "No open trade found in GMX V2 on Arbitrum, Avalanche or MegaETH",
    )

    /** What an app's row says when its reader found nothing. It claims no more than what was read, also for an app with no text of its own. */
    fun nothingFound(app: String): String = NOTHING_FOUND[app] ?: "No position found in what Lumio reads"

    /** The note under the Explore rows. [unreadApps] is the number of listed apps that Lumio has no reader for. */
    fun note(positions: Positions, unreadApps: Int): String {
        val states = positions.states.values
        val off = "Positions on a switched-off network are not read.".takeIf { states.any { it is PositionState.NetworkOff } }
        val status = when {
            positions.reading || PositionState.Loading in states -> "Reading positions…"
            PositionState.Failed in states -> "Some positions could not be read."
            states.any { it is PositionState.Has && it.readAgainFailed } -> "Some positions could not be read again. They show earlier figures."
            states.any { it is PositionState.Has } -> null
            PositionState.None in states -> "No position found in what Lumio reads."
            else -> null
        }
        val unread = "Lumio cannot read positions on $unreadApps listed apps. Each is marked in its category list."
        return listOfNotNull(off, status, unread.takeIf { unreadApps > 0 }).joinToString(" ")
    }

    /** An amount that is not zero and too small for the eight decimals reads "< 0.00000001", never "0". */
    private fun coins(amount: BigDecimal, symbol: String): String {
        val text = PortfolioFormat.coins(amount)
        val shown = if (amount.signum() != 0 && text == "0") "< ${PortfolioFormat.coins(SMALLEST_SHOWN)}" else text
        return "$shown $symbol"
    }

    private val SMALLEST_SHOWN = BigDecimal("0.00000001")
    private val LARGEST_HEALTH_SHOWN = BigDecimal(100)

    private fun signed(usd: Double, fiat: Fiat): String = (if (usd > 0) "+" else "") + PortfolioFormat.signedAmount(usd, fiat)
}
