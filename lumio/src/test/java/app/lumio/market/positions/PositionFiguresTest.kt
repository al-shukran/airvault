package app.lumio.market.positions

import app.lumio.data.config.Fiat
import app.lumio.data.config.FiatCurrency
import app.lumio.data.config.FiatRate
import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSettings
import app.lumio.market.positions.lending.AaveReader
import app.lumio.market.positions.lending.CompoundReader
import app.lumio.market.positions.lending.KaminoReader
import app.lumio.market.positions.lending.SkyReader
import app.lumio.market.positions.lending.SparkReader
import app.lumio.market.positions.perps.perpsReaders
import app.lumio.market.positions.tokens.TokenPositions
import java.math.BigDecimal
import java.time.ZoneId
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

class PositionFiguresTest {
    private val one = PositionAccount("Demo 0", "0x1020")
    private val two = PositionAccount("Demo 1", "0x3040")
    private val zone = ZoneId.of("UTC")
    private val at = 49_320_000L // 13:42 UTC

    private fun supplied(usd: Double?, symbol: String = "WETH", amount: String = "3", account: PositionAccount = one) =
        Position.Supplied(account, symbol, BigDecimal(amount), usd)

    private fun borrowed(usd: Double?) = Position.Borrowed(one, "USDC", BigDecimal("4000"), usd)

    private fun has(vararg positions: Position, failed: Boolean = false) = PositionState.Has(positions.toList(), at, failed)

    private fun summary(vararg states: Pair<String, PositionState>) = PositionFigures.summary(states.map { it.first }, Positions(states.toMap()))

    private fun figures(area: PositionArea, summary: AreaSummary, hidden: Boolean = false) =
        PositionFigures.figures(area, summary as AreaSummary.Held, hidden, Fiat.USD)

    @Test
    fun appsSortByValueThenUnpricedThenFailedThenTheRest() {
        val positions = Positions(
            mapOf(
                "none" to PositionState.None,
                "failed" to PositionState.Failed,
                "small" to has(supplied(10.0), borrowed(1_000_000.0)),
                "unpriced" to has(supplied(null)),
                "large" to has(supplied(20.0), failed = true),
                "perps" to has(Position.Perp(one, "ETH", true, BigDecimal.ONE, 1.0, 15.0, null)),
            ),
        )
        val used = listOf("none", "failed", "small", "unpriced", "unread", "large", "perps")
        assertEquals(listOf("large", "perps", "small", "unpriced", "failed", "none", "unread"), PositionFigures.sorted(used, positions) { it })
    }

    @Test
    fun aLiquidationPriceOfACheapAssetKeepsItsDigits() {
        fun liquidation(usd: Double, fiat: Fiat = Fiat.USD) =
            PositionFigures.detail(listOf(Position.Perp(one, "kPEPE", true, BigDecimal.ONE, null, null, usd)), false, fiat)
                .single().blocks.single().lines.single { it.label == "Liquidation price" }.value

        assertEquals("$0.004123", liquidation(0.0041234))
        assertEquals("$0.1836", liquidation(0.18364))
        assertEquals("$0.50", liquidation(0.5))
        assertEquals("$1.00", liquidation(0.99996))
        assertEquals("$231.50", liquidation(231.5))
        assertEquals("$3,410.00", liquidation(3410.0))
        val yen = Fiat.of(FiatCurrency.JPY, FiatRate(FiatCurrency.JPY, 150.0))
        assertEquals("¥45.68", liquidation(0.304521, yen))
        assertEquals("¥1,500", liquidation(10.0, yen))
    }

    @Test
    fun theOrderOfUseStaysWhileReadingAndOffline() {
        val used = listOf("a", "b")
        val states = mapOf("a" to PositionState.None, "b" to has(supplied(1.0)))
        assertEquals(used, PositionFigures.sorted(used, Positions(states + ("c" to PositionState.None), offline = true)) { it })
        assertEquals(listOf("a", "b", "c"), PositionFigures.sorted(used + "c", Positions(states + ("c" to PositionState.Loading))) { it })
    }

    @Test
    fun aTotalMissingAnAppOrAPriceIsMarkedIncomplete() {
        val complete = summary("Aave" to has(supplied(12857.1), borrowed(4000.0)), "Compound" to has(supplied(2500.0, "USDC", "2500")), "Morpho" to PositionState.NotRead)
        assertEquals(AreaFigures(listOf("$15,357.10", "$4,000.00 owed"), incomplete = false), figures(PositionArea.LEND, complete))

        val missingApp = summary("Aave" to PositionState.Failed, "Compound" to has(supplied(2500.0)))
        assertEquals(true, figures(PositionArea.LEND, missingApp).incomplete)
        assertEquals(listOf("Aave could not be read"), PositionFigures.sourceLines(missingApp as AreaSummary.Held, at, zone))

        val missingPrice = summary("Aave" to has(supplied(100.0), supplied(null, "XYZ")))
        assertEquals(AreaFigures(listOf("$100.00"), incomplete = true), figures(PositionArea.LEND, missingPrice))
    }

    @Test
    fun aHeldTokenCountsInTheTotalOfItsArea() {
        fun held(usd: Double?, symbol: String) = Position.Held(one, symbol, BigDecimal("2"), usd)
        val lent = summary("Aave" to has(supplied(100.0)), "Sky" to has(held(50.0, "sUSDS")))
        assertEquals(AreaFigures(listOf("$150.00"), incomplete = false), figures(PositionArea.LEND, lent))
        val staked = summary("Rocket Pool" to has(held(50.0, "rETH")))
        assertEquals(AreaFigures(listOf("$50.00", "2 rETH"), incomplete = false), figures(PositionArea.STAKE, staked))
    }

    @Test
    fun withNoPriceTheTokenAmountShowsAlone() {
        val lent = summary("Aave" to has(supplied(null), borrowed(null)))
        assertEquals(AreaFigures(listOf("3 WETH", "4,000 USDC owed"), incomplete = false), figures(PositionArea.LEND, lent))
        val staked = summary("Lido" to has(Position.Staked(one, "stETH", BigDecimal("4"), null)))
        assertEquals(AreaFigures(listOf("4 stETH"), incomplete = false), figures(PositionArea.STAKE, staked))
    }

    @Test
    fun aNonzeroAmountNeverReadsAsZero() {
        val wei = BigDecimal("0.000000000000000001")
        val staked = Position.Staked(one, "stETH", wei, null)
        val trade = Position.Perp(one, "ETH", true, BigDecimal("0.000000005"), null, null, null)
        assertEquals(
            listOf(PositionLine("Staked < 0.00000001 stETH", null), PositionLine("ETH · Long · < 0.00000001 ETH", null)),
            PositionFigures.lines(listOf(staked, trade), hidden = false, Fiat.USD),
        )
        assertEquals(listOf("< 0.00000001 stETH"), figures(PositionArea.STAKE, summary("Lido" to has(staked))).lines)
        val lent = summary("Aave" to has(supplied(null, amount = "0.000000001"), Position.Borrowed(one, "USDC", wei, null)))
        assertEquals(listOf("< 0.00000001 WETH", "< 0.00000001 USDC owed"), figures(PositionArea.LEND, lent).lines)
        // The smallest amount that eight decimals show stays a figure.
        assertEquals(
            listOf(PositionLine("Supplied 0.00000001 WETH", null)),
            PositionFigures.lines(listOf(supplied(null, amount = "0.000000006")), hidden = false, Fiat.USD),
        )
    }

    @Test
    fun aValueThatReadsAsZeroDoesNotStandInForTheAmount() {
        val wei = BigDecimal("0.000000000000000001")
        val lent = summary("Aave" to has(supplied(3e-15, amount = wei.toPlainString()), Position.Borrowed(one, "USDC", BigDecimal("0.000001"), 1e-6)))
        assertEquals(listOf("< 0.00000001 WETH", "0.000001 USDC owed"), figures(PositionArea.LEND, lent).lines)
        val staked = summary("Lido" to has(Position.Staked(one, "stETH", BigDecimal("0.000001"), 0.003)))
        assertEquals(listOf("0.000001 stETH"), figures(PositionArea.STAKE, staked).lines)
        // A value that reads as one cent stands.
        assertEquals(listOf("$0.01"), figures(PositionArea.LEND, summary("Aave" to has(supplied(0.006, amount = "0.000002")))).lines)
    }

    @Test
    fun perpsShowProfitAndTheNumberOpen() {
        fun trade(pnl: Double?) = Position.Perp(one, "ETH", true, BigDecimal("2"), pnl, 1.0, null)
        assertEquals(AreaFigures(listOf("+$177.50", "2 open"), false), figures(PositionArea.PERPS, summary("H" to has(trade(214.3), trade(-36.8)))))
        assertEquals(AreaFigures(listOf("1 open"), true), figures(PositionArea.PERPS, summary("H" to has(trade(null)))))
    }

    @Test
    fun accountsWithTheSameNameAreToldApartByAddress() {
        val first = PositionAccount("Main", "0x1020304050607080901020304050607080901020")
        val second = PositionAccount("Main", "0x3040506070809010203040506070809010203040")
        fun labels(vararg positions: Position) = PositionFigures.lines(positions.toList(), hidden = false, Fiat.USD).map { it.label }
        assertEquals(
            listOf("Health factor · Main · 0x1020…1020", "Health factor · Main · 0x3040…3040"),
            labels(Position.HealthFactor(first, "V3 Core", BigDecimal("2")), Position.HealthFactor(second, "V3 Core", BigDecimal("2"))),
        )
        assertEquals(
            listOf("Loan to value · V3 Core · Main · 0x1020…1020", "Loan to value · V3 Core · Main · 0x3040…3040"),
            labels(Position.LoanToValue(first, "V3 Core", BigDecimal("50")), Position.LoanToValue(second, "V3 Core", BigDecimal("50"))),
        )
        assertEquals(
            listOf("Health factor · Main · 0x1020…1020", "Loan to value · V3 Core · Main · 0x3040…3040"),
            labels(Position.HealthFactor(first, "V3 Core", BigDecimal("2")), Position.LoanToValue(second, "V3 Core", BigDecimal("50"))),
        )
    }

    @Test
    fun noFigureShowsForWhatWasNotRead() {
        assertEquals(AreaSummary.Unread, summary("Aave" to PositionState.Failed, "Sky" to PositionState.None))
        assertEquals(AreaSummary.Loading, summary("Aave" to has(supplied(1.0)), "Sky" to PositionState.Loading))
        assertEquals(AreaSummary.Apps, summary("Sky" to PositionState.None, "Morpho" to PositionState.NotRead))
    }

    @Test
    fun earlierFiguresShowTheirTime() {
        val stale = summary("Aave" to has(supplied(1.0), failed = true)) as AreaSummary.Held
        assertEquals(listOf("Aave: as of 13:42"), PositionFigures.sourceLines(stale, at, zone))
    }

    @Test
    fun rowLinesSumTheAccountsAndKeepHealthFactor() {
        val positions = listOf(
            supplied(100.0, amount = "1"),
            supplied(200.0, amount = "2", account = two),
            borrowed(4000.0),
            Position.HealthFactor(one, "V3 Core", BigDecimal("2.679")),
            Position.LoanToValue(one, "Main Market", BigDecimal("26.2")),
        )
        assertEquals(
            listOf(
                PositionLine("Supplied 3 WETH", "$300.00"),
                PositionLine("Borrowed 4,000 USDC", "$4,000.00"),
                PositionLine("Health factor", "2.67"),
                PositionLine("Loan to value · Main Market · ${one.name}", "27%"),
            ),
            PositionFigures.lines(positions, hidden = false, Fiat.USD),
        )
        assertEquals(
            listOf(
                PositionLine("Supplied", "••••••"),
                PositionLine("Borrowed", "••••••"),
                PositionLine("Health factor", "2.67"),
                PositionLine("Loan to value · Main Market · ${one.name}", "27%"),
            ),
            PositionFigures.lines(positions, hidden = true, Fiat.USD),
        )
    }

    @Test
    fun aHealthFactorNamesItsMarketAndAccountOnlyWhenTheRowHasMoreThanOne() {
        fun health(account: PositionAccount, market: String) = Position.HealthFactor(account, market, BigDecimal("2"))
        fun labels(vararg positions: Position) = PositionFigures.lines(positions.toList(), hidden = false, Fiat.USD).map { it.label }
        assertEquals(listOf("Health factor"), labels(health(two, "V3 Core")))
        assertEquals(listOf("Health factor · V3 Core", "Health factor · V2"), labels(health(one, "V3 Core"), health(one, "V2")))
        assertEquals(listOf("Health factor · Demo 0 · 0x1020", "Health factor · Demo 1 · 0x3040"), labels(health(one, "V3 Core"), health(two, "V3 Core")))
        assertEquals(listOf("Health factor · V3 Core · Demo 0 · 0x1020", "Health factor · V2 · Demo 1 · 0x3040"), labels(health(one, "V3 Core"), health(two, "V2")))
    }

    @Test
    fun aHealthFactorOverOneHundredIsNotPrintedInFull() {
        fun value(health: String) = PositionFigures.lines(listOf(Position.HealthFactor(one, "V3 Core", BigDecimal(health))), false, Fiat.USD).single().value
        assertEquals("100.00", value("100"))
        assertEquals("> 100", value("100.000000000000000001"))
        assertEquals("> 100", value("12345678901234567890.5"))
    }

    @Test
    fun theAddressDisclosureNamesEveryAppServerThatReceivesTheAddresses() {
        val two = "Opening Explore sends every Ethereum account address to Hyperliquid and Lighter, so Lumio can read your positions there."
        assertEquals(two, PositionFigures.addressDisclosure(listOf("Hyperliquid", "Lighter")))
        assertEquals("Opening Explore sends every Ethereum account address to Hyperliquid, so Lumio can read your positions there.", PositionFigures.addressDisclosure(listOf("Hyperliquid")))
        assertEquals("Opening Explore sends every Ethereum account address to Hyperliquid, Lighter and GMX, so Lumio can read your positions there.", PositionFigures.addressDisclosure(listOf("Hyperliquid", "Lighter", "GMX")))
        assertEquals("", PositionFigures.addressDisclosure(emptyList()))
        val loading = Positions(mapOf("Hyperliquid" to PositionState.Loading), reading = true)
        assertEquals("$two Reading positions…", PositionFigures.note(loading, 0, listOf("Hyperliquid", "Lighter")))
        assertEquals("Reading positions…", PositionFigures.note(loading, 0))
    }

    @Test
    fun theNoteSaysThatPositionsAreBeingReadAgain() {
        val states = mapOf("a" to has(supplied(1.0), failed = true), "b" to PositionState.Failed)
        assertEquals("Reading positions…", PositionFigures.note(Positions(states, reading = true), 0))
    }

    @Test
    fun theNoteSaysThatASwitchedOffNetworkIsNotReadBeforeTheRest() {
        val off = PositionState.NetworkOff(listOf("Ethereum"))
        val unread = "Lumio cannot read positions on 2 listed apps. Each is marked in its category list."
        val sentence = "Positions on a switched-off network are not read."
        assertEquals("$sentence $unread", PositionFigures.note(Positions(mapOf("a" to off)), 2))
        assertEquals("$sentence Some positions could not be read.", PositionFigures.note(Positions(mapOf("a" to off, "b" to PositionState.Failed)), 0))
        assertEquals(listOf("b", "a", "c"), PositionFigures.sorted(listOf("a", "b", "c"), Positions(mapOf("a" to off, "b" to has(supplied(1.0))))) { it })
    }

    @Test
    fun hiddenBalancesMaskEveryFigureButCounts() {
        val trade = Position.Perp(one, "SOL", false, BigDecimal("10"), -36.8, 1.0, null)
        assertEquals(listOf(PositionLine("SOL · Short · 10 SOL", "−$36.80")), PositionFigures.lines(listOf(trade), false, Fiat.USD))
        assertEquals(listOf(PositionLine("SOL · Short", "••••••")), PositionFigures.lines(listOf(trade), true, Fiat.USD))
        assertEquals(listOf("••••••", "1 open"), figures(PositionArea.PERPS, summary("H" to has(trade)), hidden = true).lines)
        val lent = summary("Aave" to has(supplied(1.0), borrowed(null)))
        assertEquals(listOf("••••••", "•••••• owed"), figures(PositionArea.LEND, lent, hidden = true).lines)
    }

    @Test
    fun theNoteSaysWhatWasRead() {
        val unread = "Lumio cannot read positions on 22 listed apps. Each is marked in its category list."
        fun note(vararg states: PositionState) = PositionFigures.note(Positions(states.withIndex().associate { "${it.index}" to it.value }), 22)
        assertEquals("Reading positions… $unread", note(PositionState.Loading, PositionState.Failed))
        assertEquals("Some positions could not be read. $unread", note(PositionState.Failed, has(failed = true)))
        assertEquals("Some positions could not be read again. They show earlier figures. $unread", note(has(failed = true)))
        // No reader covers the whole of its app, so the note claims no more than what was read.
        assertEquals("No position found in what Lumio reads. $unread", note(PositionState.None, PositionState.NotRead))
        assertEquals(unread, note(has(), PositionState.None))
    }

    @Test
    fun everyAppWithAReaderNamesWhatWasRead() {
        val texts = mapOf(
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
        val reads = object : ContractReads {
            override suspend fun call(chain: EvmChain, to: String, data: String): String = error("Asked.")
        }
        val settings = { EvmSettings(enabled = setOf(1L)) }
        val readers = listOf(
            AaveReader(reads, settings) { emptyMap() },
            CompoundReader(reads, settings) { emptyMap() },
            SparkReader(reads, settings) { emptyMap() },
            SkyReader(reads, settings) { emptyMap() },
            KaminoReader({ emptyList() }, { emptyList() }, { emptyMap() }),
        ) + TokenPositions.readers(reads, settings, { emptyList() }, { emptyMap() }) + perpsReaders(true, OkHttpClient(), reads, settings)
        assertEquals(texts.keys, readers.map { it.app }.toSet())
        assertEquals(texts, texts.mapValues { (app, _) -> PositionFigures.nothingFound(app) })
        assertEquals("No position found in what Lumio reads", PositionFigures.nothingFound("An app added later"))
    }
}
