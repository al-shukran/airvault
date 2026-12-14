package app.lumio.ui.screenshot

import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionState
import app.lumio.market.positions.Positions
import java.math.BigDecimal

/** The positions of the approved Explore frames, for both themes' goldens. */
internal object ExplorePositions {
    /** The apps with a reader in the frames, whose note counts 22 apps without one. */
    val READERS = setOf(
        "Hyperliquid", "Lighter", "GMX", "Aave", "Spark", "Compound", "Sky", "Kamino", "Lido", "ether.fi", "Rocket Pool", "Ethena", "Ondo", "Jito", "Marinade",
    )

    private val account = PositionAccount("Demo 0", "0x1")

    private fun has(vararg positions: Position) = PositionState.Has(positions.toList(), atMs = 1L)

    private fun supplied(symbol: String, amount: String, usd: Double) = Position.Supplied(account, symbol, BigDecimal(amount), usd)

    private fun borrowed(amount: String, usd: Double) = Position.Borrowed(account, "USDC", BigDecimal(amount), usd)

    private fun perp(asset: String, long: Boolean, size: String, pnl: Double) = Position.Perp(account, asset, long, BigDecimal(size), pnl, null, null)

    private fun all(state: PositionState) = READERS.associateWith { state }

    val HELD = Positions(
        all(PositionState.None) + mapOf(
            "Hyperliquid" to has(perp("ETH", true, "2", 214.30), perp("SOL", false, "10", -36.80)),
            "Aave" to has(supplied("WETH", "3", 12857.10), borrowed("4000", 4000.0), Position.HealthFactor(account, "V3 Core", BigDecimal("2.678"))),
            "Compound" to has(supplied("USDC", "2500", 2500.0)),
            "Kamino" to has(supplied("SOL", "10", 1842.0), borrowed("500", 500.0), Position.LoanToValue(account, "Main Market", BigDecimal("27"))),
            "Lido" to has(Position.Staked(account, "stETH", BigDecimal("4"), 17142.80)),
        ),
    )

    val LOADING = Positions(all(PositionState.Loading))

    val FAILED = Positions(HELD.states + mapOf("Hyperliquid" to PositionState.Failed, "Aave" to PositionState.Failed, "Lido" to PositionState.Failed))

    val NONE = Positions(all(PositionState.None))

    /** 13:42 UTC, and two minutes later. */
    private const val AT = 49_320_000L
    const val NOW = AT + 120_000L

    /** [HELD], where the last read of Hyperliquid, Aave and Lido failed and their figures of 13:42 stay. */
    val EARLIER = Positions(
        HELD.states + listOf("Hyperliquid", "Aave", "Lido").associateWith { (HELD.states.getValue(it) as PositionState.Has).copy(atMs = AT, readAgainFailed = true) },
    )
}
