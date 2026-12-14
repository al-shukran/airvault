package app.lumio.market.positions

import app.lumio.data.asset.AssetId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.price.Price
import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.evm.RpcFailure
import app.lumio.market.positions.lending.AaveReader
import app.lumio.market.positions.lending.CompoundReader
import app.lumio.market.positions.lending.LendingReader
import app.lumio.market.positions.lending.SkyReader
import app.lumio.market.positions.lending.SparkReader
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Test

private typealias Prices = suspend (Set<AssetId>) -> Map<AssetId, Price>

/** The lending readers on answers recorded on Ethereum mainnet at block 26628850, from public accounts that held positions then. */
class EvmLendingReadTest {
    private class App(val name: String, val accounts: List<PositionAccount>, val reader: (ContractReads, Prices) -> LendingReader) {
        val answers = RecordedChain.load(name)

        fun read(answers: Map<Inner, Answer> = this.answers, prices: Prices = { emptyMap() }): PositionRead =
            runBlocking { reader(RecordedChain(answers), prices).read(accounts) }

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
    fun sparkAnswersDecodeToTheFigures() = assertEquals(
        listOf("0 supplied 100 weETH", "0 borrowed 95003.335186 PYUSD", "0 health 1.355665131274036702"),
        spark.positions().map(::line),
    )

    @Test
    fun compoundAnswersDecodeToTheFiguresAndLeftoverDustIsLeftOut() = assertEquals(
        // The second account holds under 0.000000001 of several tokens, left over in V2 markets: Lumio would show each as 0.
        listOf("0 borrowed 3452.507288 USDC", "0 supplied 4.5 WETH"),
        compound.positions().map(::line),
    )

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
            val read = runBlocking { app.reader(reads) { emptyMap() }.read(app.accounts) }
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
    fun aLoanWhoseDebtIsAllLeftOutGivesNoHealthFactor() {
        // With 18 decimals the recorded USDT debts are under 0.000000001, which Lumio would show as 0.
        val usdt = Inner("0xdac17f958d2ee523a2206206994597c13d831ec7", DECIMALS)
        val dust = aave.answers + (usdt to Answer(true, "12".padStart(64, '0')))
        assertEquals(listOf("0 supplied 2.108858453767679133 WETH", "1 supplied 1.075077890978077511 WETH"), aave.positions(dust).map(::line))
    }

    @Test
    fun aDustDebtBesideAShownOneKeepsTheHealthFactor() {
        val usdt = "dac17f958d2ee523a2206206994597c13d831ec7"
        val usdc = "a0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"
        val user = aave.accounts.first().address.removePrefix("0x")
        // Account 0 also owes one base unit of USDC, given 18 decimals here, in every market that lists it.
        val dust = aave.answers.mapValues { (call, answer) ->
            if (call.data.startsWith(USER_RESERVE_DATA) && usdc in call.data && call.data.endsWith(user)) {
                Answer(true, answer.data.replaceRange(128, 192, "1".padStart(64, '0')))
            } else {
                answer
            }
        } + mapOf(
            Inner("0x$usdc", DECIMALS) to Answer(true, "12".padStart(64, '0')),
            Inner("0x$usdc", SYMBOL) to aave.answers.getValue(Inner("0x$usdt", SYMBOL)),
        )
        assertEquals(aave.positions().map(::line), aave.positions(dust).map(::line))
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
        const val SYMBOL = "0x95d89b41"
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
