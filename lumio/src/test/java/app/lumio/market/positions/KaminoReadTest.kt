package app.lumio.market.positions

import app.lumio.data.asset.AssetId
import app.lumio.data.config.ProviderConfig
import app.lumio.data.price.Price
import app.lumio.data.provider.Http
import app.lumio.data.provider.Request
import app.lumio.data.provider.solana.CustomSolanaRpc
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.data.rpc.JsonRpc
import app.lumio.market.positions.lending.KaminoLayout
import app.lumio.market.positions.lending.KaminoReader
import fr.acinq.bitcoin.Base58
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * The Kamino reader against accounts of the deployed program, recorded from Solana mainnet on 2026-12-14 (resources/positions/kamino-*.json):
 * one obligation with SPYx supplied and PYUSD borrowed, its two reserves and its market. The replies go through the Solana provider, from a local
 * server. Kamino's own API gave this obligation a borrow of 407.38 dollars and a loan to value of 71.3% at the time of the recording.
 */
class KaminoReadTest {
    private var server = MockWebServer()

    @Before
    fun start() {
        server.start()
    }

    @After
    fun stop() {
        server.close()
    }

    private fun json(name: String): JsonObject =
        Json.parseToJsonElement(checkNotNull(javaClass.classLoader?.getResource("positions/$name")) { name }.readText()).jsonObject

    private val obligations = json("kamino-obligations.json")
    private val accounts = json("kamino-accounts.json")

    private suspend fun <T> send(request: Request<T>): T {
        val http = Http(JsonRpc.newHttp(timeoutMs = 2_000L).client) {}
        val provider = CustomSolanaRpc(SOLANA_MAINNET.name, allowLocalHttp = true, pause = {})
        return provider.execute(request, ProviderConfig(baseUrl = server.url("/").toString()), http)
    }

    private fun serve(vararg replies: JsonObject) = replies.forEach { server.enqueue(MockResponse.Builder().body(it.toString()).build()) }

    private fun read(
        owners: List<String> = listOf(OWNER),
        prices: suspend (Set<AssetId>) -> Map<AssetId, Price> = { emptyMap() },
        nowMs: Long = NOW,
    ): PositionRead = runBlocking {
        KaminoReader({ send(it) }, { send(it) }, prices, nowMs = { nowMs })
            .read(owners.mapIndexed { index, address -> PositionAccount("Demo $index", address) })
    }

    private fun positions(read: PositionRead): List<Position> = (read as PositionRead.Read).positions

    private fun BigDecimal.at(scale: Int): String = setScale(scale, RoundingMode.DOWN).toPlainString()

    private fun figures(positions: List<Position>): List<String> = positions.map {
        when (it) {
            is Position.Supplied -> "Supplied ${it.amount.at(8)} ${it.symbol}"
            is Position.Borrowed -> "Borrowed ${it.amount.at(6)} ${it.symbol}"
            is Position.LoanToValue -> "LTV ${it.market} ${it.percent.at(2)}"
            else -> it.toString()
        }
    }

    // The recorded replies with bytes changed.

    private fun JsonObject.with(key: String, value: JsonElement) = JsonObject(this + (key to value))

    private fun patched(account: JsonObject, change: (ByteArray) -> ByteArray): JsonObject {
        val data = Base64.getDecoder().decode(account.getValue("data").jsonArray.first().jsonPrimitive.content)
        val encoded = Base64.getEncoder().encodeToString(change(data))
        return account.with("data", JsonArray(listOf(JsonPrimitive(encoded), JsonPrimitive("base64"))))
    }

    private fun ByteArray.put(at: Int, vararg bytes: Int) = copyOf().also { copy -> bytes.forEachIndexed { i, b -> copy[at + i] = b.toByte() } }

    /** The obligations reply with [change] made to its one account. */
    private fun obligation(change: (ByteArray) -> ByteArray): JsonObject {
        val entry = obligations.getValue("result").jsonArray.single().jsonObject
        return obligations.with("result", JsonArray(listOf(entry.with("account", patched(entry.getValue("account").jsonObject, change)))))
    }

    /** The accounts reply with [change] made to the account at [index]: the supply reserve, the borrow reserve, then the market. */
    private fun account(index: Int, change: (JsonObject) -> JsonElement): JsonObject {
        val result = accounts.getValue("result").jsonObject
        val value = result.getValue("value").jsonArray.mapIndexed { i, it -> if (i == index) change(it.jsonObject) else it }
        return accounts.with("result", result.with("value", JsonArray(value)))
    }

    private fun bytes(index: Int, change: (ByteArray) -> ByteArray) = account(index) { patched(it, change) }

    /**
     * The elevation groups of a reserve are read from the offset the layout names. The reserve is the SOL reserve of Kamino's main market
     * (d4A2prbA2whesmvHaL88BH6Ewn5N4bTSU2Ze8P6Bc4Q), recorded from Solana mainnet at slot 481939093 on 2026-12-16 (resources/positions/kamino-reserve-elevated.json).
     * It lists groups 2, 4 and 7 at bytes 5480 to 5482; the market lists groups 1 to 8.
     */
    @Test
    fun aRealReserveListsItsElevationGroupsAtTheLayoutOffset() {
        val data = Base64.getDecoder().decode(json("kamino-reserve-elevated.json").getValue("data").jsonPrimitive.content)
        assertEquals(setOf(2, 4, 7), KaminoLayout.reserve(KaminoLayout.PROGRAM, data).elevationGroups)
        assertEquals(emptySet(), KaminoLayout.reserve(KaminoLayout.PROGRAM, data.put(5480, 0, 0, 0)).elevationGroups)
    }

    @Test
    fun theRecordedObligationDecodes() {
        serve(obligations, accounts)
        val positions = positions(read())
        assertEquals(listOf("Supplied 0.79987598 SPYx", "Borrowed 407.553552 PYUSD", "LTV Sentora xStocks Market 71.31"), figures(positions))
        assertTrue(positions.all { it.account == PositionAccount("Demo 0", OWNER) })
    }

    @Test
    fun theNodeIsAskedForTheOwnersObligationsAndThenForTheirReservesAndMarket() {
        serve(obligations, accounts)
        read()
        val first = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        assertEquals("getProgramAccounts", first.getValue("method").jsonPrimitive.content)
        assertEquals(
            """["KLend2g3cP87fffoy8q1mQqGKjrxjC8boSyAYavgmjD",{"encoding":"base64","filters":[{"dataSize":3344},{"memcmp":{"offset":64,"bytes":"$OWNER"}}]}]""",
            first.getValue("params").toString(),
        )
        val second = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        assertEquals("getMultipleAccounts", second.getValue("method").jsonPrimitive.content)
        assertEquals(
            listOf(SUPPLY_RESERVE, BORROW_RESERVE, MARKET),
            second.getValue("params").jsonArray.first().jsonArray.map { it.jsonPrimitive.content },
        )
    }

    @Test
    fun theDollarsAreLumiosPricesOfTheMints() {
        serve(obligations, accounts)
        val spy = AssetId.Spl(SOLANA_MAINNET, "XsoCS1TfEyfFhfvj8EtZ528L3CaKBDBRqRapnBbDF2W")
        val pyusd = AssetId.Spl(SOLANA_MAINNET, "2b1kV6DkPAnxd5ixfnxCpjxmKwqjjaYmCZfHsFu24GXo")
        val asked = mutableSetOf<AssetId>()
        val positions = positions(
            read(prices = { assets ->
                asked += assets
                mapOf(spy to Price(700.0, null, NOW, stale = false))
            }),
        ).filterIsInstance<Position.Tokens>()
        assertEquals(setOf<AssetId>(spy, pyusd), asked)
        assertEquals(positions[0].amount.toDouble() * 700.0, positions[0].usd)
        assertEquals(null, positions[1].usd)
    }

    @Test
    fun anOldReservePriceLeavesTheLoanToValueOutAndKeepsTheAmounts() {
        serve(obligations, accounts)
        assertEquals(
            listOf("Supplied 0.79987598 SPYx", "Borrowed 407.553552 PYUSD"),
            figures(positions(read(nowMs = NOW + 2 * 24 * 3600 * 1000L))),
        )
    }

    private fun ByteArray.number(at: Int, length: Int, value: BigInteger) =
        put(at, *IntArray(length) { value.shiftRight(8 * it).toInt() and 0xff })

    // The recorded supply reserve exchanges one for one and the recorded debt has no interest yet, so both are changed here.
    @Test
    fun theReservesTotalsAndRateGiveTheAmounts() {
        // Lent out: as much as is available. Fees: a quarter, an eighth and a sixteenth of it. So one share stands for 25/16 base units.
        val supply = bytes(0) { data ->
            val available = BigInteger(1, data.copyOfRange(224, 232).reversedArray()).shiftLeft(60)
            data.number(232, 16, available)
                .number(344, 16, available.shiftRight(2))
                .number(360, 16, available.shiftRight(3))
                .number(376, 16, available.shiftRight(4))
        }
        serve(obligations, supply)
        assertEquals(
            listOf("Supplied 1.24980621 SPYx", "Borrowed 407.553552 PYUSD", "LTV Sentora xStocks Market 45.64"),
            figures(positions(read())),
        )
        // The borrow reserve's rate has doubled since the obligation's, so the debt has too.
        serve(
            obligations,
            bytes(1) { data -> data.number(296, 32, BigInteger(1, data.copyOfRange(296, 328).reversedArray()).shiftLeft(1)) },
        )
        assertEquals(
            listOf("Supplied 0.79987598 SPYx", "Borrowed 815.107104 PYUSD", "LTV Sentora xStocks Market 142.63"),
            figures(positions(read())),
        )
    }

    @Test
    fun aReserveWithNoPriceLeavesTheLoanToValueOut() {
        serve(obligations, bytes(1) { it.number(248, 16, BigInteger.ZERO) })
        assertEquals(listOf("Supplied 0.79987598 SPYx", "Borrowed 407.553552 PYUSD"), figures(positions(read())))
    }

    @Test
    fun anOldLumioPriceGivesNoDollars() {
        serve(obligations, accounts)
        val old = Price(700.0, null, NOW - 24 * 3600 * 1000L, stale = true)
        val tokens = positions(read(prices = { assets -> assets.associateWith { old } })).filterIsInstance<Position.Tokens>()
        assertEquals(listOf<Double?>(null, null), tokens.map { it.usd })
    }

    @Test
    fun aBorrowFactorWeighsTheDebtExceptInAnElevationGroup() {
        val doubled = bytes(1) { it.put(5008, 200) }
        serve(obligations, doubled)
        assertEquals("LTV Sentora xStocks Market 142.63", figures(positions(read())).last())
        // An elevated obligation weighs a debt at 100 only when the borrowed reserve lists the obligation's group (byte 2285 of the obligation).
        serve(obligation { it.put(2285, 1) }, doubled)
        assertEquals("LTV Sentora xStocks Market 142.63", figures(positions(read())).last())
        serve(obligation { it.put(2285, 1) }, bytes(1) { it.put(5008, 200).put(5480, 1) })
        assertEquals("LTV Sentora xStocks Market 142.63", figures(positions(read())).last())
        serve(obligation { it.put(2285, 1) }, groupOne(debt = BORROW_RESERVE))
        assertEquals("LTV Sentora xStocks Market 71.31", figures(positions(read())).last())
    }

    /** klend also needs the market to name the borrowed reserve as the group's debt reserve, and the reserve to list the group. */
    @Test
    fun theElevationFactorNeedsTheMarketsDebtReserveToBeTheBorrowedReserve() {
        listOf(
            groupOne(debt = SUPPLY_RESERVE),
            groupOne(debt = null),
            groupOne(debt = BORROW_RESERVE, id = 2),
            groupOne(debt = BORROW_RESERVE, ltv = 0),
            groupOne(debt = BORROW_RESERVE, threshold = 0),
            groupOne(debt = BORROW_RESERVE, listed = 0),
        ).forEach {
            serve(obligation { data -> data.put(2285, 1) }, it)
            assertEquals("LTV Sentora xStocks Market 142.63", figures(positions(read())).last())
        }
    }

    @Test
    fun theLastGroupOfAMarketIsRead() {
        serve(obligation { it.put(2285, 32) }, groupOne(group = 32, debt = BORROW_RESERVE))
        assertEquals("LTV Sentora xStocks Market 71.31", figures(positions(read())).last())
        val market = Base64.getDecoder().decode(groupOne(group = 32, debt = null).let { reply ->
            reply.getValue("result").jsonObject.getValue("value").jsonArray[2].jsonObject.getValue("data").jsonArray.first().jsonPrimitive.content
        })
        assertEquals(emptySet(), KaminoLayout.market(KaminoLayout.PROGRAM, market).debtReserves.keys)
    }

    /**
     * The borrow reserve lists [listed] as an elevation group and has a borrow factor of 200; the market's group [group] has [debt] as debt reserve,
     * or none, under the id [id] and with the given loan to value and liquidation threshold.
     */
    private fun groupOne(
        debt: String?,
        group: Int = 1,
        id: Int = group,
        listed: Int = group,
        ltv: Int = 85,
        threshold: Int = 92,
    ): JsonObject {
        val result = accounts.getValue("result").jsonObject
        val value = result.getValue("value").jsonArray.mapIndexed { i, it ->
            when (i) {
                1 -> patched(it.jsonObject) { data -> data.put(5008, 200).put(5480, listed) }
                2 -> patched(it.jsonObject) { data ->
                    val key = debt?.let { d -> Base58.decode(d).map { b -> b.toInt() and 0xff } } ?: List(32) { 0 }
                    val at = 200 + (group - 1) * 72
                    data.put(at + 2, id, ltv, threshold).put(at + 8, *key.toIntArray())
                }
                else -> it
            }
        }
        return accounts.with("result", result.with("value", JsonArray(value)))
    }

    /**
     * The market's groups are read from the offsets the layout names. The market is Kamino's main market (7u3HeHxYDLhnCoErrtycNokbQYbWGzLs6JSDqGAv5PfF),
     * recorded from Solana mainnet at slot 481959355 on 2026-12-16 (resources/positions/kamino-market-main.json); its group n is at byte 200 + 72 * (n - 1). Each debt reserve below was read at
     * slot 481959504 to 481959512 and lists its groups at bytes 5480 and on: USDC (D6q6...) 1, 3, 6, 8; SOL (d4A2..., the reserve of the test above) 2, 4,
     * 7; USDT (H3t6...) 1, 3; PYUSD (2gc9...) 4, 5, 8. Each group's debt reserve below lists that group.
     */
    @Test
    fun aRealMarketNamesItsDebtReservePerElevationGroup() {
        val data = Base64.getDecoder().decode(json("kamino-market-main.json").getValue("data").jsonPrimitive.content)
        val usdc = "D6q6wuQSrifJKZYpR1M8R4YawnLDtDsMmWM1NbBmgJ59"
        val sol = "d4A2prbA2whesmvHaL88BH6Ewn5N4bTSU2Ze8P6Bc4Q"
        val usdt = "H3t6qZ1JkguCNTi9uzVKqQ7dvt2cum4XiXWom6Gn5e5S"
        val pyusd = "2gc9Dm1eB6UgVYFBUN9bWks6Kes9PbWSaPaa9DqyvEiN"
        assertEquals(
            mapOf(1 to usdc, 2 to sol, 3 to usdt, 4 to pyusd, 5 to pyusd, 6 to usdc, 7 to sol, 8 to pyusd),
            KaminoLayout.market(KaminoLayout.PROGRAM, data).debtReserves,
        )
        // A group entry whose id is not its number names no debt reserve.
        assertEquals(setOf(1, 2, 3, 4, 5, 6, 7), KaminoLayout.market(KaminoLayout.PROGRAM, data.put(200 + 7 * 72 + 2, 0)).debtReserves.keys)
    }

    @Test
    fun twoLoansOfOneAccountInOneMarketAreNumbered() {
        val entry = obligations.getValue("result").jsonArray.single().jsonObject
        val other = entry.with("pubkey", JsonPrimitive(SUPPLY_RESERVE))
        serve(obligations.with("result", JsonArray(listOf(entry, other))), accounts)
        val markets = positions(read()).filterIsInstance<Position.LoanToValue>().map { it.market }
        assertEquals(listOf("Sentora xStocks Market", "Sentora xStocks Market 2"), markets)
    }

    @Test
    fun noObligationIsAReadWithNoPosition() {
        serve(obligations.with("result", JsonArray(emptyList())))
        assertEquals(PositionRead.Read(emptyList(), NOW), read())
        // An obligation that holds nothing: every deposit and borrow slot is zero.
        serve(obligation { data -> data.copyOf().also { it.fill(0, 96, 2208) } })
        assertEquals(PositionRead.Read(emptyList(), NOW), read())
    }

    @Test
    fun anotherLayoutOfTheObligationIsFailed() {
        val entry = obligations.getValue("result").jsonArray.single().jsonObject
        val otherProgram = entry.with("account", entry.getValue("account").jsonObject.with("owner", JsonPrimitive(MARKET)))
        val changed = listOf(
            obligation { it.copyOf(it.size + 8) },
            obligation { it.copyOf(it.size - 8) },
            obligation { it.put(0, it[0] + 1) },
            // Another account's obligation.
            obligation { it.put(64, it[64] + 1) },
            obligations.with("result", JsonArray(listOf(otherProgram))),
        )
        // The reserves and the market are served too, so only the obligation can make the read fail. Each case has its own server.
        changed.forEach {
            server.close()
            server = MockWebServer().apply { start() }
            serve(it, accounts)
            assertEquals(PositionRead.Failed, read())
        }
    }

    @Test
    fun anotherLayoutOfAReserveOrTheMarketIsFailed() {
        val changed = listOf(
            account(0) { JsonNull },
            account(2) { JsonNull },
            account(0) { it.with("owner", JsonPrimitive(MARKET)) },
            bytes(0) { it.copyOf(it.size + 8) },
            bytes(0) { it.put(0, it[0] + 1) },
            bytes(0) { it.put(8, 2) },
            // A reserve of another market.
            bytes(1) { it.put(32, it[32] + 1) },
            // A reserve whose borrow rate is behind the obligation's.
            bytes(1) { data -> data.copyOf().also { it.fill(0, 296, 328) } },
            bytes(2) { it.put(0, it[0] + 1) },
        )
        changed.forEach {
            serve(obligations, it)
            assertEquals(PositionRead.Failed, read())
        }
    }

    @Test
    fun aProviderThatDoesNotAnswerIsAFailureNeverNothing() {
        server.enqueue(MockResponse.Builder().code(500).build())
        assertEquals(PositionRead.Failed, read())
        serve(obligations)
        server.enqueue(MockResponse.Builder().code(500).build())
        assertEquals(PositionRead.Failed, read())
    }

    @Test
    fun oneAccountNotReadMakesTheWholeReadFail() {
        serve(obligations.with("result", JsonArray(emptyList())))
        server.enqueue(MockResponse.Builder().code(500).build())
        assertEquals(PositionRead.Failed, read(owners = listOf(OWNER, MARKET)))
    }

    @Test
    fun noAccountIsNotReadRatherThanNothingHeld() {
        assertEquals(PositionRead.NotSupported, read(owners = emptyList()))
    }

    private companion object {
        const val NOW = 1_797_263_400_000L
        const val OWNER = "5UnnX43YZunU1hmBSTVtoccrHNf4zi4t2qygvhxhijzi"
        const val SUPPLY_RESERVE = "7Yh74hEtP75acqhQ5f2FqoHQny5TYiYBPVxkwN35rCSi"
        const val BORROW_RESERVE = "6bR98MJTH68s7eV8ssyBgfuuH5oR2bEt58P9rZPLpBrC"
        const val MARKET = "8BNUWRSibVasaAmhYpBCFpGgMisGKfVAf9ho3Cmf6vjr"
    }
}
