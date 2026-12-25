package app.lumio.market.positions

import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSettings
import app.lumio.market.positions.perps.GmxReader
import app.lumio.market.positions.perps.HyperliquidReader
import app.lumio.market.positions.perps.LighterReader
import app.lumio.market.positions.perps.perpsReaders
import app.lumio.portfolio.ChainFamily
import java.io.IOException
import java.math.BigDecimal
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
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The perpetuals readers against answers recorded on 2026-12-14 from api.hyperliquid.xyz, mainnet.zklighter.elliot.ai, GMX's Reader contracts
 * (with `cast call`) and GMX's token lists, for public addresses. Failures are those answers changed or refused.
 */
class PerpsReadTest {
    private class Reply(val body: String, val status: Int = 200)

    private val asked = mutableListOf<String>()

    /** A client that answers from [reply] and never touches the network. */
    private fun client(reply: (Request, String) -> Reply): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val sent = request.body?.let { body -> Buffer().also(body::writeTo).readUtf8() }.orEmpty()
        synchronized(asked) { asked += request.url.toString() + " " + sent }
        val answer = reply(request, sent)
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(answer.status).message("").body(answer.body.toResponseBody()).build()
    }.build()

    private fun resource(name: String): JsonObject =
        Json.parseToJsonElement(checkNotNull(javaClass.getResource("/perps/$name")) { name }.readText()).jsonObject

    private fun JsonElement.text() = jsonPrimitive.content

    private fun JsonObject.with(key: String, value: JsonElement?) = JsonObject(if (value == null) this - key else this + (key to value))

    private fun read(reader: PositionReader, vararg accounts: PositionAccount): PositionRead = runBlocking { reader.read(accounts.toList()) }

    private fun perps(read: PositionRead) = (read as PositionRead.Read).positions.map { it as Position.Perp }

    // Hyperliquid

    private val recorded = resource("hyperliquid.json")
    private val trader = PositionAccount("Demo 0", "0x16657c74744b514feb23b0e650557e2f89694faa")

    private fun hyperliquid(
        subAccounts: JsonElement = recorded.getValue("subAccounts"),
        perpDexs: JsonElement = recorded.getValue("perpDexs"),
        settings: EvmSettings = ON,
        state: (user: String, dex: String) -> Reply = { _, dex -> Reply(recorded.getValue("states").jsonObject.getValue(dex).toString()) },
    ) = HyperliquidReader(
        client { _, sent ->
            val body = Json.parseToJsonElement(sent).jsonObject
            when (body.getValue("type").text()) {
                "perpDexs" -> Reply(perpDexs.toString())
                "subAccounts" -> Reply(subAccounts.toString())
                else -> state(body.getValue("user").text(), body.getValue("dex").text())
            }
        },
        { settings },
        { AT },
    )

    @Test
    fun hyperliquidTradesOfEveryPerpetualsWithTheirSideAndProfit() {
        val read = read(hyperliquid(), trader)
        assertEquals(AT, (read as PositionRead.Read).atMs)
        val trades = perps(read).associateBy { it.asset }
        assertEquals(setOf("HYPE", "ZEC", "xyz:SP500"), trades.keys)
        assertEquals(
            Position.Perp(trader, "HYPE", true, BigDecimal("3265.05"), 937.994, 201025.86345, 45.693193653),
            trades["HYPE"],
        )
        assertEquals(Position.Perp(trader, "ZEC", false, BigDecimal("282.95"), 837.8857, 199126.0625, 869.4987405246), trades["ZEC"])
        assertEquals(false, trades.getValue("xyz:SP500").long)
        assertEquals(28.6929, trades.getValue("xyz:SP500").pnlUsd)
        val dexes = recorded.getValue("perpDexs").jsonArray.size
        assertEquals(2 + dexes, asked.size)
    }

    @Test
    fun hyperliquidSubAccountsAreReadOnEveryPerpetuals() {
        val subs = resource("hyperliquid-subaccounts.json")
        val master = PositionAccount("Demo 0", subs.getValue("master").text())
        val sub = subs.getValue("subAccounts").jsonArray.single().jsonObject.getValue("subAccountUser").text()
        val empty = subs.getValue("states").jsonObject
        // The recorded sub-account holds nothing: the trades of the other recording are put under it, and the main account holds none.
        val read = read(
            hyperliquid(subs.getValue("subAccounts")) { user, dex ->
                Reply((if (user == sub) recorded.getValue("states").jsonObject else empty).getValue(dex).toString())
            },
            master,
        )
        assertEquals(listOf(master, master, master), perps(read).map { it.account })
    }

    @Test
    fun hyperliquidWithNothingOpenReadsAsNone() {
        val empty = resource("hyperliquid-subaccounts.json").getValue("states").jsonObject
        assertEquals(PositionRead.Read(emptyList(), AT), read(hyperliquid { _, dex -> Reply(empty.getValue(dex).toString()) }, trader))
    }

    @Test
    fun hyperliquidFailureOnAnyPartFailsTheWholeRead() {
        val states = recorded.getValue("states").jsonObject
        fun changed(dexName: String, change: (JsonObject) -> Reply) =
            hyperliquid { _, dex -> if (dex == dexName) change(states.getValue(dex).jsonObject) else Reply(states.getValue(dex).toString()) }
        fun position(change: (JsonObject) -> JsonObject, entry: (JsonObject) -> JsonObject = { it }) = changed("") { state ->
            val entries = state.getValue("assetPositions").jsonArray.map { it.jsonObject }
            val first = entries.first()
            val edited = entry(first.with("position", change(first.getValue("position").jsonObject)))
            Reply(state.with("assetPositions", JsonArray(listOf(edited) + entries.drop(1))).toString())
        }
        val failing = listOf(
            changed("xyz") { Reply("", 500) },
            changed("xyz") { Reply("", 429) },
            changed("io") { Reply("null") },
            changed("") { Reply("<html>") },
            changed("") { Reply(it.with("assetPositions", null).toString()) },
            changed("") { Reply(it.with("hedged", JsonPrimitive(true)).toString()) },
            position({ it.with("hedged", JsonPrimitive(true)) }),
            position({ it.with("szi", JsonPrimitive("NaN")) }),
            position({ it }, { it.with("type", JsonPrimitive("twoWay")) }),
            position({ it }, { it.with("type", null) }),
            position({ it }, { it.with("hedged", JsonPrimitive(true)) }),
            position({ it.with("szi", JsonPrimitive("1e3")) }),
            hyperliquid(JsonPrimitive("error")),
            hyperliquid(Json.parseToJsonElement("""[{"subAccountUser":"0x1"}]""")),
            // Without the first perpetuals, only the builder-deployed ones would be read.
            hyperliquid(perpDexs = JsonArray(recorded.getValue("perpDexs").jsonArray.drop(1))),
            changed("") { Reply(it.toString(), 500) },
            // Longer than the longest answer read, and otherwise good.
            changed("") { Reply(" ".repeat(4 * 1024 * 1024) + it) },
        ) + listOf("coin", "szi", "positionValue", "unrealizedPnl", "liquidationPx").map { field -> position({ it.with(field, null) }) }
        failing.forEachIndexed { i, reader -> assertEquals("case $i", PositionRead.Failed, read(reader, trader)) }
    }

    @Test
    fun hyperliquidLossIsBelowZeroAndAMissingLiquidationPriceIsNone() {
        val states = recorded.getValue("states").jsonObject
        val reader = hyperliquid { _, dex ->
            val state = states.getValue(dex).jsonObject
            val changed = state.getValue("assetPositions").jsonArray.map { it.jsonObject }.map { entry ->
                val position = entry.getValue("position").jsonObject.with("unrealizedPnl", JsonPrimitive("-12.5")).with("liquidationPx", JsonNull)
                entry.with("position", position)
            }
            Reply(state.with("assetPositions", JsonArray(changed)).toString())
        }
        val trades = perps(read(reader, trader))
        assertEquals(3, trades.size)
        assertTrue(trades.all { it.pnlUsd == -12.5 && it.liquidationUsd == null })
    }

    // Lighter

    private val lighterTrader = PositionAccount("Demo 0", "0x74669a46360bd606b6f8dc3214Fb2f15A185881e")
    private val other = PositionAccount("Demo 1", "0x000000000000000000000000000000000000dEaD")
    private val accounts = resource("lighter.json")
    private val notFound = Reply(resource("lighter-not-found.json").toString(), 400)

    private fun lighter(answer: Reply = Reply(accounts.toString()), second: Reply = notFound, settings: EvmSettings = ON) = LighterReader(
        client { request, _ -> if (request.url.queryParameter("value") == lighterTrader.address) answer else second },
        { settings },
        { AT },
    )

    @Test
    fun lighterTradesWithTheirSideAndProfit() {
        assertEquals(
            listOf(
                Position.Perp(lighterTrader, "ETH", false, BigDecimal("0.0010"), 2.793920, 1.447680, 130929.56729249012),
                Position.Perp(lighterTrader, "HYPE", true, BigDecimal("2.35"), 63.838401, 145.229530, 4.315408712436927),
            ),
            perps(read(lighter(), lighterTrader, other)),
        )
        assertTrue(asked.first().contains("by=l1_address&value=${lighterTrader.address}&active_only=true"))
    }

    @Test
    fun lighterAddressWithNoAccountHoldsNothing() {
        assertEquals(PositionRead.Read(emptyList(), AT), read(lighter(), other))
    }

    /** `accounts` with its first account changed. */
    private fun firstAccount(change: (JsonObject) -> JsonObject): Reply {
        val all = accounts.getValue("accounts").jsonArray.map { it.jsonObject }
        return Reply(accounts.with("accounts", JsonArray(listOf(change(all.first())) + all.drop(1))).toString())
    }

    private fun firstPosition(change: (JsonObject) -> JsonObject) = firstAccount { account ->
        val positions = account.getValue("positions").jsonArray.map { it.jsonObject }
        account.with("positions", JsonArray(listOf(change(positions.first())) + positions.drop(1)))
    }

    @Test
    fun lighterPublicPoolIsNotTheAccountsTrade() {
        val pool = firstAccount { it.with("pool_info", JsonObject(emptyMap())) }
        assertEquals(PositionRead.Read(emptyList(), AT), read(lighter(pool), lighterTrader))
    }

    @Test
    fun lighterZeroLiquidationPriceIsNone() {
        val none = firstPosition { it.with("liquidation_price", JsonPrimitive("0")) }
        assertNull(perps(read(lighter(none), lighterTrader)).first().liquidationUsd)
    }

    @Test
    fun lighterLossIsBelowZero() {
        val loss = firstPosition { it.with("unrealized_pnl", JsonPrimitive("-12.5")) }
        assertEquals(-12.5, perps(read(lighter(loss), lighterTrader)).first().pnlUsd)
    }

    @Test
    fun lighterFailureOnAnyPartFailsTheWholeRead() {
        val failing = listOf(
            lighter(Reply("", 500)),
            lighter(Reply("", 429)),
            lighter(Reply("""{"code":20001,"message":"invalid param"}""", 400)),
            // One account reads and the next does not.
            lighter(second = Reply("", 503)),
            lighter(Reply(accounts.with("total", JsonPrimitive(7)).toString())),
            lighter(Reply(accounts.with("next_cursor", JsonPrimitive("more")).toString())),
            lighter(firstAccount { it.with("positions", null) }),
            lighter(firstAccount { it.with("l1_address", JsonPrimitive(other.address)) }),
            lighter(firstPosition { it.with("sign", JsonPrimitive(0)) }),
            lighter(firstPosition { it.with("position", JsonPrimitive("-1")) }),
            lighter(firstPosition { it.with("hedged", JsonPrimitive(true)) }),
            lighter(Reply(accounts.toString(), 500)),
            lighter(Reply(accounts.with("code", JsonPrimitive(20001)).toString())),
        ) + listOf("symbol", "position", "sign", "position_value", "unrealized_pnl", "liquidation_price").map { field ->
            lighter(firstPosition { it.with(field, null) })
        }
        failing.forEachIndexed { i, reader -> assertEquals("case $i", PositionRead.Failed, read(reader, lighterTrader, other)) }
    }

    // GMX

    private val chains = resource("gmx.json").values.map { it.jsonObject }

    private fun chain(id: Long) = chains.single { it.getValue("chainId").text().toLong() == id }

    private fun holder(id: Long) = PositionAccount("Demo 0", chain(id).getValue("account").text())

    /** The recorded answer of the call, or an empty list of positions for an account that was not recorded on that chain. */
    private fun contracts(change: (chainId: Long, data: String, result: String) -> String = { _, _, result -> result }) = object : ContractReads {
        override suspend fun call(chain: EvmChain, to: String, data: String): String {
            val recording = chain(chain.chainId)
            val calls = listOf(recording.getValue("positions")) + recording.getValue("markets").jsonObject.values
            val result = calls.map { it.jsonObject }.firstOrNull { it.getValue("data").text() == data }?.getValue("result")?.text()
                ?: NO_POSITIONS.also { check(data.startsWith("0x77cfb162")) { "Not a recorded call: $data" } }
            return change(chain.chainId, data, result)
        }
    }

    private fun gmx(
        contracts: ContractReads = contracts(),
        settings: () -> EvmSettings = { ON },
        tokens: (JsonObject) -> Reply = { Reply(JsonObject(mapOf("tokens" to it.getValue("tokens"))).toString()) },
    ) = GmxReader(
            client { request, _ ->
                val id = when (request.url.host) {
                    "arbitrum-api.gmxinfra.io" -> 42_161L
                    "avalanche-api.gmxinfra.io" -> 43_114L
                    else -> 4_326L
                }
                tokens(chain(id))
            },
            contracts,
            settings,
            { AT },
        )

    @Test
    fun gmxPositionsOfEveryNetworkWithTheirSideAndSize() {
        val accounts = arrayOf(holder(42_161), holder(43_114), holder(4_326))
        val found = perps(read(gmx(), *accounts))
        assertEquals(
            listOf(
                "BCH short 2.06085454 466.815796077747",
                "DOT short 266.4471399447 296.7821468273211",
            ),
            found.filter { it.account.address == holder(42_161).address }.map(::line),
        )
        assertEquals(
            listOf("short", "long", "short", "long"),
            found.filter { it.account.address == holder(43_114).address }.map { if (it.long) "long" else "short" },
        )
        assertEquals(listOf("BTC"), found.filter { it.account.address == holder(4_326).address }.map { it.asset })
        assertEquals(7, found.size)
        // The contract states neither.
        assertTrue(found.all { it.pnlUsd == null && it.liquidationUsd == null })
    }

    private fun line(it: Position.Perp) = "${it.asset} ${if (it.long) "long" else "short"} ${it.size.stripTrailingZeros().toPlainString()} ${it.notionalUsd}"

    @Test
    fun gmxWithNoPositionAsksNoTokenList() {
        assertEquals(PositionRead.Read(emptyList(), AT), read(gmx(), PositionAccount("Demo 0", other.address)))
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun gmxFailureOnAnyPartFailsTheWholeRead() {
        val account = holder(42_161)
        fun positions(change: (String) -> String) = gmx(
            contracts { id, data, result -> if (id == 42_161L && data.startsWith("0x77cfb162")) change(result) else result },
        )
        val failing = listOf(
            gmx(contracts { id, _, result -> if (id == 4_326L) throw IOException("down") else result }),
            positions { "0x" },
            // The layout of an older Reader, or of a newer one: not 19 words a position.
            positions { it.dropLast(64) },
            positions { it + "0".repeat(64) },
            // Another account's position, and a side that is neither.
            positions { word(it, 2, "1") },
            positions { word(it, 2 + 18, "2") },
            gmx(tokens = { Reply("", 500) }),
            gmx(tokens = { Reply("""{"tokens":[]}""") }),
            gmx(contracts { _, data, result -> if (data.startsWith("0x714af34b")) "0x" else result }),
            // The answer for another market.
            gmx(contracts { _, data, result -> if (data.startsWith("0x714af34b")) word(result, 0, "1") else result }),
            positions { word(it, 0, "40") },
            gmx(tokens = { Reply(tokenList(it).toString(), 500) }),
        ) + listOf<Pair<String, JsonElement?>>(
            "decimals" to JsonPrimitive(-1),
            "decimals" to JsonPrimitive(31),
            "decimals" to null,
            "symbol" to null,
        ).map { (field, value) -> gmx(tokens = { Reply(tokenList(it) { token -> token.with(field, value) }.toString()) }) }
        failing.forEachIndexed { i, reader -> assertEquals("case $i", PositionRead.Failed, read(reader, account)) }
        assertEquals(PositionRead.Failed, read(gmx(), PositionAccount("Demo 0", "0x1")))
    }

    /** The word at [at] of the contract answer [hex] replaced by [value]. */
    private fun word(hex: String, at: Int, value: String) = hex.replaceRange(2 + at * 64, 2 + (at + 1) * 64, value.padStart(64, '0'))

    private fun tokenList(chain: JsonObject, change: (JsonObject) -> JsonObject = { it }) =
        JsonObject(mapOf("tokens" to JsonArray(chain.getValue("tokens").jsonArray.map { change(it.jsonObject) })))

    @Test
    fun gmxClosedPositionIsNotAnOpenTrade() {
        val account = holder(42_161)
        // The first position's size in tokens.
        val closed = contracts { id, data, result -> if (id == 42_161L && data.startsWith("0x77cfb162")) word(result, 2 + 4, "0") else result }
        assertEquals(perps(read(gmx(), account)).drop(1), perps(read(gmx(closed), account)))
    }

    @Test
    fun gmxReadsEveryPageOfAnAccountsPositions() {
        val account = holder(4_326)
        val one = chain(4_326).getValue("positions").jsonObject.getValue("result").text()
        val position = one.substring(2 + 2 * 64)
        fun list(count: Int) = "0x" + "20".padStart(64, '0') + count.toString(16).padStart(64, '0') + position.repeat(count)
        val ranges = mutableListOf<Pair<Int, Int>>()
        val contracts = contracts { id, data, result ->
            if (id != 4_326L || !data.startsWith("0x77cfb162")) return@contracts result
            // The start and the end of the range are the last two words of the call.
            val range = data.takeLast(128).chunked(64).map { it.toInt(16) }
            ranges += range[0] to range[1]
            if (range[0] == 0) list(50) else list(1)
        }
        val reader = gmx(contracts)
        assertEquals(51, perps(read(reader, account)).size)
        assertEquals(listOf(0 to 50, 50 to 100), ranges)
    }

    @Test
    fun gmxAccountWithMorePagesThanAreReadFails() {
        val account = holder(4_326)
        val one = chain(4_326).getValue("positions").jsonObject.getValue("result").text()
        val full = "0x" + "20".padStart(64, '0') + 50.toString(16).padStart(64, '0') + one.substring(2 + 2 * 64).repeat(50)
        val reader = gmx(contracts { id, data, result -> if (id == 4_326L && data.startsWith("0x77cfb162")) full else result })
        assertEquals(PositionRead.Failed, read(reader, account))
    }

    @Test
    fun gmxWithANetworkSwitchedOffAsksNothingAndIsNotRead() {
        var calls = 0
        val recorded = contracts()
        val counted = object : ContractReads {
            override suspend fun call(chain: EvmChain, to: String, data: String): String {
                calls++
                return recorded.call(chain, to, data)
            }
        }
        var settings = ON
        val reader = gmx(counted, { settings })
        val account = holder(42_161)
        // Networks off one, two and three at a time: no figure and no "nothing found" from the networks left on, and each one off is named.
        for ((enabled, off) in listOf(
            setOf(43_114L, 4_326L) to listOf("Arbitrum One"),
            setOf(42_161L, 4_326L) to listOf("Avalanche"),
            setOf(42_161L, 43_114L) to listOf("MegaETH"),
            setOf(42_161L) to listOf("Avalanche", "MegaETH"),
            emptySet<Long>() to listOf("Arbitrum One", "Avalanche", "MegaETH"),
        )) {
            settings = EvmSettings(enabled = enabled)
            assertEquals("$enabled", PositionRead.NetworkOff(off), read(reader, account))
            assertEquals("$enabled", PositionRead.NetworkOff(off), read(reader, PositionAccount("Demo 0", other.address)))
        }
        assertEquals(0, calls)
        assertEquals(emptyList<String>(), asked)
        // The switches are asked on each read, also after one that was allowed.
        settings = ON
        assertEquals(2, perps(read(reader, account)).size)
        val callsBefore = calls
        val askedBefore = asked.size
        settings = EvmSettings(enabled = ON.enabled - 4_326L)
        assertEquals(PositionRead.NetworkOff(listOf("MegaETH")), read(reader, account))
        assertEquals(callsBefore, calls)
        assertEquals(askedBefore, asked.size)
    }

    @Test
    fun perpsReadersGiveGmxTheSwitches() {
        var calls = 0
        val refusing = object : ContractReads {
            override suspend fun call(chain: EvmChain, to: String, data: String): String {
                calls++
                error("Refused.")
            }
        }
        var settings = EvmSettings(enabled = ON.enabled - 42_161L)
        val none = client { _, _ -> error("Asked.") }
        val wired = perpsReaders(true, none, refusing, { settings }).single { it.app == "GMX" }
        assertEquals(PositionRead.NetworkOff(listOf("Arbitrum One")), read(wired, holder(42_161)))
        assertEquals(0, calls)
        settings = ON
        assertEquals(PositionRead.Failed, read(wired, holder(42_161)))
        assertTrue(calls > 0)
    }

    // The marketplace

    @Test
    fun hyperliquidAndLighterAreNotAskedWithEthereumOff() {
        val before = asked.size
        val refusing = client { _, _ -> Reply("", 500) }
        var settings = ON
        val readers = perpsReaders(true, refusing, contracts(), { settings }).filter { it.app == "Hyperliquid" || it.app == "Lighter" }
        assertEquals(listOf("Hyperliquid", "Lighter"), readers.map { it.app })
        settings = EvmSettings(enabled = ON.enabled - 1L)
        for (reader in readers) {
            assertEquals(reader.app, PositionRead.NetworkOff(listOf("Ethereum")), read(reader, trader))
            assertEquals(reader.app, listOf("Ethereum"), reader.switchedOff())
        }
        assertEquals(0, asked.size - before)
        // On again, each asks: the switch is read on every read, not kept by the reader.
        settings = ON
        for (reader in readers) {
            assertTrue(reader.app, read(reader, trader) !is PositionRead.NetworkOff)
        }
        assertTrue(asked.size > before)
        // Off once more: no further request is sent.
        val askedOn = asked.size
        settings = EvmSettings(enabled = ON.enabled - 1L)
        for (reader in readers) assertEquals(reader.app, PositionRead.NetworkOff(listOf("Ethereum")), read(reader, trader))
        assertEquals(askedOn, asked.size)
    }

    @Test
    fun withTheMarketplaceOffNothingIsAsked() {
        val none = client { _, _ -> error("Asked.") }
        val contracts = object : ContractReads {
            override suspend fun call(chain: EvmChain, to: String, data: String): String = error("Asked.")
        }
        val board = PositionBoard(perpsReaders(false, none, contracts, { ON }))
        runBlocking { board.read(mapOf(ChainFamily.EVM to listOf(trader))) }
        assertEquals(emptyList<String>(), asked)
        assertEquals(PositionState.NotRead, board.positions.value.of("Hyperliquid"))
        assertEquals(listOf("Hyperliquid", "Lighter", "GMX"), perpsReaders(true, none, contracts, { ON }).map { it.app })
    }

    private companion object {
        const val AT = 1_797_254_000_000L
        val ON = EvmSettings(enabled = setOf(1L, 42_161L, 43_114L, 4_326L))
        val NO_POSITIONS = "0x" + "20".padStart(64, '0') + "0".repeat(64)
    }
}
