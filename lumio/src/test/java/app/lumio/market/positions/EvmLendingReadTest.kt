package app.lumio.market.positions

import app.lumio.data.asset.AssetId
import app.lumio.data.config.Fiat
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.price.Price
import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSettings
import app.lumio.evm.RpcFailure
import app.lumio.market.positions.lending.AaveReader
import app.lumio.market.positions.lending.CompoundReader
import app.lumio.market.positions.lending.LendingReader
import app.lumio.market.positions.lending.SkyReader
import app.lumio.market.positions.lending.SparkReader
import app.lumio.ui.kit.compactAddressText
import java.math.BigDecimal
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

private typealias Prices = suspend (Set<AssetId>) -> Map<AssetId, Price>

/** The lending readers on answers recorded on Ethereum mainnet at block 26628850, from public accounts that held positions then. */
class EvmLendingReadTest {
    private class App(val name: String, val accounts: List<PositionAccount>, val reader: (ContractReads, () -> EvmSettings, Prices) -> LendingReader) {
        val answers = RecordedChain.load(name)

        fun read(answers: Map<Inner, Answer> = this.answers, prices: Prices = { emptyMap() }): PositionRead =
            runBlocking { reader(RecordedChain(answers), { ON }, prices).read(accounts) }

        fun positions(answers: Map<Inner, Answer> = this.answers, prices: Prices = { emptyMap() }) =
            assertIs<PositionRead.Read>(read(answers, prices)).positions
    }

    /** One recorded call of each kind, by selector: each kind has one layout, and one check reads them all. */
    private fun App.kinds() = answers.entries.distinctBy { it.key.data.take(10) }.map { it.toPair() }

    private fun accounts(vararg addresses: String) = addresses.mapIndexed { i, address -> PositionAccount("Demo $i", address) }

    private val aave = App(
        "aave",
        accounts("0x272c7a10c70a40dafa8b0a7c399ea3215d4157e1", "0x0add0cad5371e5af00f7b58e31ed2ede548f3966"),
        ::AaveReader,
    )
    private val spark = App("spark", accounts("0x74a3dadfd3978bf9ef9f50685be808deaade8417"), ::SparkReader)
    private val compound = App(
        "compound",
        accounts("0x4ee74d9027db9f46944cccdcea74211e4fd0d785", "0x8f10b468b06c6fd214b65f87778827f7d113f996"),
        ::CompoundReader,
    )
    private val sky = App("sky", accounts("0x65bc393d16381b292221a664a783812a89f11de6"), ::SkyReader)
    private val apps = listOf(aave, spark, compound, sky)

    /** A position as one line: the account's number, what it is, the symbol and the amount. */
    private fun line(p: Position): String {
        val who = p.account.name.removePrefix("Demo ")
        fun text(amount: BigDecimal) = amount.stripTrailingZeros().toPlainString()
        return when (p) {
            is Position.Supplied -> "$who supplied ${text(p.amount)} ${p.symbol}"
            is Position.Borrowed -> "$who borrowed ${text(p.amount)} ${p.symbol}"
            is Position.Held -> "$who held ${text(p.amount)} ${p.symbol}"
            is Position.Staked, is Position.Perp, is Position.LoanToValue -> error("A lending reader gave $p")
            is Position.HealthFactor -> "$who health ${text(p.value)}"
        }
    }

    @Test
    fun aaveV3AndV4AnswersDecodeToTheFigures() = assertEquals(
        listOf(
            "0 supplied 2.108858453767679133 WETH",
            "0 borrowed 1760.763837 USDT",
            "0 health 1.459246285500188891",
            "1 supplied 1.075077890978077511 WETH",
            "1 borrowed 600.001739 USDT",
            "1 health 2.183080233270768115",
        ),
        aave.positions().map(::line),
    )

    @Test
    fun eachHealthFactorLineNamesItsMarketAndAccount() {
        val labels = (aave.positions() + spark.positions()).let { PositionFigures.lines(it, hidden = false, Fiat.USD) }
            .map { it.label }.filter { it.startsWith("Health factor") }
        assertEquals(
            listOf(
                "Health factor · V3 Core · Demo 0 · ${compactAddressText(aave.accounts[0].address)}",
                "Health factor · V4 Main · Demo 1 · ${compactAddressText(aave.accounts[1].address)}",
                "Health factor · SparkLend · Demo 0 · ${compactAddressText(spark.accounts[0].address)}",
            ),
            labels,
        )
    }

    @Test
    fun withEthereumSwitchedOffNoRequestIsSentAndTheAppIsNotRead() = apps.forEach { app ->
        var requests = 0
        val chain = RecordedChain(app.answers)
        val reads = object : ContractReads {
            override suspend fun call(chain0: EvmChain, to: String, data: String): String {
                requests++
                return chain.call(chain0, to, data)
            }
        }
        var settings = EvmSettings(enabled = emptySet())
        val reader = app.reader(reads, { settings }) { emptyMap() }
        assertEquals(PositionRead.NetworkOff(listOf("Ethereum")), runBlocking { reader.read(app.accounts) }, app.name)
        assertEquals(0, requests, app.name)
        // The switch is asked on each read.
        settings = ON
        assertIs<PositionRead.Read>(runBlocking { reader.read(app.accounts) }, app.name)
    }

    @Test
    fun sparkAnswersDecodeToTheFigures() = assertEquals(
        listOf("0 supplied 100 weETH", "0 borrowed 95003.335186 PYUSD", "0 health 1.355665131274036702"),
        spark.positions().map(::line),
    )

    @Test
    fun compoundAnswersDecodeToTheFiguresWithLeftoverDust() {
        val (first, second) = compound.positions().map(::line).partition { it.startsWith("0 ") }
        assertEquals(listOf("0 borrowed 3452.507288 USDC", "0 supplied 4.5 WETH"), first)
        // The second account holds under 0.000000001 of several tokens, left over in V2 markets. None of them is left out.
        val amounts = compound.positions().filterIsInstance<Position.Tokens>().filter { it.account.name == "Demo 1" }.map { it.amount }
        assertTrue(second.isNotEmpty() && amounts.size == second.size)
        assertTrue(amounts.all { it.signum() > 0 && it < BigDecimal("0.000000001") })
    }

    @Test
    fun skyAnswersDecodeToTheFigure() = assertEquals(listOf("0 held 0.001247690803829918 sUSDS"), sky.positions().map(::line))

    @Test
    fun aRevertedOrEmptyAnswerOfAnyKindOfCallFailsTheRead() = apps.forEach { app ->
        for ((call, answer) in app.kinds()) {
            assertEquals(PositionRead.Failed, app.read(app.answers + (call to answer.copy(success = false))), "${app.name} reverted $call")
            assertEquals(PositionRead.Failed, app.read(app.answers + (call to Answer(true, ""))), "${app.name} empty $call")
        }
    }

    @Test
    fun aShortOrLongAnswerOfAnyKindOfCallFailsTheRead() = apps.forEach { app ->
        // A symbol is text of any length, so it has no fixed number of words.
        for ((call, answer) in app.kinds().filter { it.first.data != SYMBOL }) {
            assertEquals(PositionRead.Failed, app.read(app.answers + (call to Answer(true, answer.data.dropLast(2)))), "${app.name} short $call")
            assertEquals(PositionRead.Failed, app.read(app.answers + (call to Answer(true, answer.data + "00".repeat(32)))), "${app.name} long $call")
        }
    }

    @Test
    fun anEndpointFailureAtAnyRequestFailsTheWholeRead() = apps.forEach { app ->
        var failAt = 0
        do {
            var requests = 0
            val chain = RecordedChain(app.answers)
            val reads = object : ContractReads {
                override suspend fun call(chain0: EvmChain, to: String, data: String): String {
                    if (requests++ == failAt) throw RpcFailure(RpcFailure.Reason.UNREACHABLE, "The endpoint did not answer.")
                    return chain.call(chain0, to, data)
                }
            }
            val read = runBlocking { app.reader(reads, { ON }) { emptyMap() }.read(app.accounts) }
            val failed = requests > failAt
            if (failed) assertEquals(PositionRead.Failed, read, "${app.name} request $failAt")
            failAt++
        } while (failed)
    }

    @Test
    fun accountsThatHoldNothingReadAsNoPosition() = apps.forEach { app ->
        val empty = app.answers.mapValues { (call, answer) ->
            if (call.data.take(10) in BALANCES) Answer(true, "0".repeat(answer.data.length)) else answer
        }
        assertEquals(emptyList(), assertIs<PositionRead.Read>(app.read(empty)).positions, app.name)
    }

    @Test
    fun aMarketWhoseTotalsDoNotMatchItsBalancesFails() {
        // Every reserve balance reads zero while the market still reports the loan: a reserve was missed.
        for (app in listOf(aave, spark)) {
            val missed = app.answers.mapValues { (call, answer) ->
                if (call.data.take(10) in RESERVE_BALANCES) Answer(true, "0".repeat(answer.data.length)) else answer
            }
            assertEquals(PositionRead.Failed, app.read(missed), app.name)
        }
    }

    @Test
    fun aDustDebtIsListedWithItsHealthFactor() {
        // With 18 decimals the recorded USDT debts are under 0.000000001. A debt is never left out, so each loan keeps both.
        val usdt = Inner("0xdac17f958d2ee523a2206206994597c13d831ec7", DECIMALS)
        val dust = aave.answers + (usdt to Answer(true, "12".padStart(64, '0')))
        val moved = aave.positions().map(::line).map { it.replace("1760.763837 USDT", "0.000000001760763837 USDT").replace("600.001739 USDT", "0.000000000600001739 USDT") }
        assertEquals(moved, aave.positions(dust).map(::line))
    }

    @Test
    fun aSpokeThatCountsMoreThanItsBalancesShowFails() {
        // getUserAccountData of a V4 spoke: word 5 counts the collaterals, word 6 the debts.
        for (word in listOf(5, 6)) {
            val missed = aave.answers.mapValues { (call, answer) ->
                if (call.data.startsWith(USER_ACCOUNT_DATA) && answer.data.length == 7 * 64) {
                    Answer(true, answer.data.replaceRange(word * 64, (word + 1) * 64, "9".padStart(64, '0')))
                } else {
                    answer
                }
            }
            assertEquals(PositionRead.Failed, aave.read(missed), "word $word")
        }
        // A debt the spoke does not count is as wrong as one it counts and the balances miss.
        val uncounted = aave.answers.mapValues { (call, answer) ->
            if (call.data.startsWith(USER_ACCOUNT_DATA) && answer.data.length == 7 * 64) {
                Answer(true, answer.data.replaceRange(6 * 64, 7 * 64, "0".repeat(64)))
            } else {
                answer
            }
        }
        assertEquals(PositionRead.Failed, aave.read(uncounted))
    }

    @Test
    fun aSpokeCollateralCountIsHeldToTheSuppliesWithABalance() {
        // The one recorded spoke answer with a supply counts it as collateral: word 5 is 1.
        fun counted(count: Int) = aave.answers.mapValues { (call, answer) ->
            if (call.data.startsWith(USER_ACCOUNT_DATA) && answer.data.length == 7 * 64 && answer.data.substring(5 * 64, 6 * 64) == "1".padStart(64, '0')) {
                Answer(true, answer.data.replaceRange(5 * 64, 6 * 64, "$count".padStart(64, '0')))
            } else {
                answer
            }
        }
        // One more than the supplies fails, though the spoke lists more reserves than that.
        assertEquals(PositionRead.Failed, aave.read(counted(2)))
        // A supply not used as collateral is not counted, and the read stands.
        assertEquals(aave.positions().map(::line), aave.positions(counted(0)).map(::line))
    }

    @Test
    fun everyListedMarketVaultAndTokenIsAsked() = apps.forEach { app ->
        // The reader sends its chunks in parallel.
        val asked: MutableSet<Inner> = ConcurrentHashMap.newKeySet()
        val chain = RecordedChain(app.answers)
        val reads = object : ContractReads {
            override suspend fun call(chain0: EvmChain, to: String, data: String): String {
                asked += innerCalls(data)
                return chain.call(chain0, to, data)
            }
        }
        runBlocking { app.reader(reads, { ON }) { emptyMap() }.read(app.accounts) }
        assertEquals(app.answers.keys, asked, app.name)
    }

    @Test
    fun eachSparkVaultAndSkyTokenDecodesANonzeroBalance() {
        val vaults = listOf(
            "0xfe6eb3b609a7c8352a241f7f3a21cea4e9209b8f",
            "0x80128dbb9f07b93dde62a6daeadb69ed14a7d354",
            "0x28b3a8fb53b741a8fd78c0fb9a6b2393d896a43d",
            "0xe2e7a17dff93280dec073c995595155283e3c372",
        )
        val sDai = "0x83f20f44975d03b1b09e64809b757c47f942beea"
        for ((app, tokens) in listOf(spark to vaults, sky to listOf(sDai))) {
            val balance = BALANCE_OF + app.accounts.single().address.removePrefix("0x").padStart(64, '0')
            val symbol = aave.answers.getValue(Inner("0xdac17f958d2ee523a2206206994597c13d831ec7", SYMBOL))
            val held = app.answers + tokens.flatMap {
                listOf(
                    Inner(it, balance) to Answer(true, ONE),
                    Inner(it, SYMBOL) to symbol,
                    Inner(it, DECIMALS) to Answer(true, "12".padStart(64, '0')),
                )
            }
            assertEquals(app.positions().map(::line) + tokens.map { "0 held 1 USDT" }, app.positions(held).map(::line), app.name)
        }
    }

    @Test
    fun eachAaveV2MarketDecodesANonzeroBalance() {
        val weth = "000000000000000000000000c02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"
        val user = aave.accounts.first().address.removePrefix("0x")
        // The data providers of the main, AMM and Arc markets.
        for (provider in listOf("057835ad21a177dbdd3090bb1cae03eacf78fc6d", "c443ad9dde3cecfb9dfc5736578f447afe3590ba", "71b53fc437ccd988b1b89b1d4605c3c3d0c810ea")) {
            val call = Inner("0x$provider", USER_RESERVE_DATA + weth + user.padStart(64, '0'))
            val supplied = aave.answers + (call to Answer(true, ONE + aave.answers.getValue(call).data.drop(64)))
            val added = aave.positions(supplied).map(::line).toMutableList()
            aave.positions().map(::line).forEach { added.remove(it) }
            assertEquals(listOf("0 supplied 1 WETH"), added, provider)
        }
    }

    @Test
    fun aMarketThatCountsNoDebtGivesNoHealthFactor() {
        // A debt too small for Aave's totals: the pool answers a total of 0 and the largest number as the health factor.
        val user = aave.accounts.first().address.removePrefix("0x")
        val uncounted = aave.answers.mapValues { (call, answer) ->
            if (call.data.startsWith(USER_ACCOUNT_DATA) && call.data.endsWith(user) && answer.data.length == 6 * 64) {
                Answer(true, answer.data.replaceRange(64, 128, "0".repeat(64)).replaceRange(320, 384, "f".repeat(64)))
            } else {
                answer
            }
        }
        assertEquals(aave.positions().map(::line).filterNot { it.startsWith("0 health") }, aave.positions(uncounted).map(::line))
    }

    @Test
    fun aFreshPriceGivesTheValue() {
        val weth = AssetId.Erc20(NetworkId(Networks.evm(1), false), "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2")
        val positions = compound.positions(prices = { mapOf(weth to Price(2000.0, null, System.currentTimeMillis(), stale = false)) })
        assertEquals(9000.0, positions.filterIsInstance<Position.Supplied>().single { it.symbol == "WETH" }.usd)
        assertNull(positions.filterIsInstance<Position.Borrowed>().single().usd)
    }

    @Test
    fun anOldOrUnreadPriceLeavesTheAmountAlone() {
        val old: Prices = { assets -> assets.associateWith { Price(2000.0, null, 0, stale = true) } }
        val broken: Prices = { error("No price source.") }
        for (prices in listOf(old, broken)) {
            val supplied = compound.positions(prices = prices).filterIsInstance<Position.Supplied>()
            assertEquals(listOf<Double?>(null), supplied.map { it.usd }.distinct())
        }
    }

    private companion object {
        val ON = EvmSettings(enabled = setOf(1L))
        const val SYMBOL = "0x95d89b41"
        const val BALANCE_OF = "0x70a08231"

        /** 10^18, one token of 18 decimals. */
        val ONE = "de0b6b3a7640000".padStart(64, '0')
        const val DECIMALS = "0x313ce567"
        const val USER_RESERVE_DATA = "0x28dd2d01"
        const val USER_ACCOUNT_DATA = "0xbf92857c"

        /** balanceOf, getUserReserveData, getUserAccountData, V4 supplied and debt, Comet borrow and collateral, cToken supply and borrow. */
        val BALANCES = setOf(
            "0x70a08231", "0x28dd2d01", "0xbf92857c", "0xf1568a89", "0x9b7172a6", "0x374c49b4", "0x2b92a07d", "0x3af9e669", "0x17bfdfbc",
        )
        val RESERVE_BALANCES = setOf("0x28dd2d01", "0xf1568a89", "0x9b7172a6")
    }
}
