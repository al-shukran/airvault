package app.lumio.market.positions

import app.lumio.data.asset.AssetId
import app.lumio.data.config.ProviderConfig
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.price.Price
import app.lumio.data.provider.Http
import app.lumio.data.provider.SplBalance
import app.lumio.data.provider.SplTokenBalances
import app.lumio.data.provider.solana.CustomSolanaRpc
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.data.rpc.JsonRpc
import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSettings
import app.lumio.evm.RpcFailure
import app.lumio.market.positions.tokens.PositionTokens
import app.lumio.market.positions.tokens.TokenPositions
import app.lumio.portfolio.ChainFamily
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * The token position readers against replies recorded from Ethereum mainnet and Solana mainnet on 2026-12-14 (resources/positions). An Ethereum
 * reply is given only for the very call that got it. A Solana reply goes through the Solana provider, from a local server.
 */
class TokenPositionReadTest {
    private val server = MockWebServer()

    @Before
    fun start() {
        server.start()
    }

    @After
    fun stop() {
        server.close()
    }

    private class Recorded(val owner: String, val to: String, val data: String, val result: String)

    private fun text(name: String): String = checkNotNull(javaClass.classLoader?.getResource("positions/$name")) { name }.readText().trim()

    private fun recorded(name: String): Recorded {
        val fields = Json.parseToJsonElement(text("$name.json")).jsonObject.mapValues { it.value.jsonPrimitive.content }
        return Recorded(fields.getValue("owner"), fields.getValue("to"), fields.getValue("data"), fields.getValue("result"))
    }

    private fun reads(vararg replies: Recorded) = object : ContractReads {
        override suspend fun call(chain: EvmChain, to: String, data: String): String {
            assertEquals(1L, chain.chainId)
            return replies.firstOrNull { it.to == to && it.data == data }?.result
                ?: throw RpcFailure(RpcFailure.Reason.UNREACHABLE, "The endpoint did not answer.")
        }
    }

    /** The token accounts of an owner, read by the real provider from the local server. */
    private suspend fun splBalances(owner: String): List<SplBalance> {
        val http = Http(JsonRpc.newHttp(timeoutMs = 2_000L).client) {}
        val provider = CustomSolanaRpc(SOLANA_MAINNET.name, allowLocalHttp = true, pause = {})
        return provider.execute(SplTokenBalances(SOLANA_MAINNET, owner), ProviderConfig(baseUrl = server.url("/").toString()), http)
    }

    private fun serve(vararg names: String) = names.forEach { server.enqueue(MockResponse.Builder().body(text(it)).build()) }

    private fun read(
        app: String,
        owners: List<String>,
        reads: ContractReads = reads(),
        prices: suspend (Collection<AssetId>) -> Map<AssetId, Price> = { emptyMap() },
    ): PositionRead = runBlocking {
        val reader = TokenPositions.readers(reads, { ON }, ::splBalances, prices, nowMs = { NOW }).single { it.app == app }
        reader.read(owners.mapIndexed { index, address -> PositionAccount("Account $index", address) })
    }

    private fun figures(read: PositionRead): List<String> {
        val positions = (read as PositionRead.Read).positions
        return positions.map {
            it as Position.Tokens
            val kind = if (it is Position.Staked) "Staked" else if (it is Position.Held) "Held" else "Other"
            "$kind ${it.amount.toPlainString()} ${it.symbol}"
        }
    }

    private fun ethereum(app: String, fixture: String): List<String> {
        val reply = recorded(fixture)
        return figures(read(app, listOf(reply.owner), reads(reply)))
    }

    @Test
    fun eachEthereumTokenDecodesWithItsDecimals() {
        assertEquals(listOf("Staked 0.013953370233550271 stETH", "Staked 0.001319785652087160 wstETH"), ethereum("Lido", "lido"))
        assertEquals(listOf("Staked 0.000020205600888180 eETH", "Staked 0.000002509427132134 weETH"), ethereum("ether.fi", "etherfi"))
        assertEquals(listOf("Staked 91.203724254577963241 rETH"), ethereum("Rocket Pool", "rocket"))
        assertEquals(listOf("Held 34.417703689654938782 sUSDe"), ethereum("Ethena", "ethena"))
        assertEquals(listOf("Held 19424.548144479417488901 USDY"), ethereum("Ondo", "ondo"))
        assertEquals(listOf("Held 0.000000000000000011 OUSG"), ethereum("Ondo", "ousg"))
    }

    @Test
    fun eachSolanaTokenDecodesWithItsDecimals() {
        serve("jito-token.json", "jito-token2022.json")
        assertEquals(listOf("Staked 214.340908549 JitoSOL"), figures(read("Jito", listOf(JITO_OWNER))))
        serve("marinade-token.json", "marinade-token2022.json")
        assertEquals(listOf("Staked 40.054416757 mSOL"), figures(read("Marinade", listOf(MARINADE_OWNER))))
    }

    @Test
    fun nothingHeldIsAReadWithNoPosition() {
        val none = recorded("lidoNone")
        assertEquals(PositionRead.Read(emptyList(), NOW), read("Lido", listOf(none.owner), reads(none)))
        // Token accounts of other mints only: nothing of this app.
        serve("jito-token.json", "jito-token2022.json")
        assertEquals(PositionRead.Read(emptyList(), NOW), read("Marinade", listOf(JITO_OWNER)))
    }

    @Test
    fun twoTokenAccountsOfOneMintAreSummed() {
        server.enqueue(MockResponse.Builder().body(jitoAccountTwice()).build())
        serve("jito-token2022.json")
        assertEquals(listOf("Staked 428.681817098 JitoSOL"), figures(read("Jito", listOf(JITO_OWNER))))
    }

    /** The recorded token accounts with the JitoSOL one listed a second time. */
    private fun jitoAccountTwice(): String {
        val reply = Json.parseToJsonElement(text("jito-token.json")).jsonObject
        val result = reply.getValue("result").jsonObject
        val accounts = result.getValue("value").jsonArray
        val jito = accounts.single { PositionTokens.JITO.single().id in it.toString() }
        return JsonObject(reply + ("result" to JsonObject(result + ("value" to JsonArray(accounts + jito))))).toString()
    }

    @Test
    fun aToken2022AccountIsDecodedAndItsDecimalsAreChecked() {
        // The recorded accounts, given as the answer of the second request, which asks for the Token-2022 program.
        serve("jito-token2022.json", "jito-token.json")
        assertEquals(listOf("Staked 214.340908549 JitoSOL"), figures(read("Jito", listOf(JITO_OWNER))))
        serve("jito-token2022.json")
        server.enqueue(MockResponse.Builder().body(text("jito-token.json").replace("\"decimals\":9", "\"decimals\":6")).build())
        assertEquals(PositionRead.Failed, read("Jito", listOf(JITO_OWNER)))
    }

    @Test
    fun anEndpointThatDoesNotAnswerIsAFailureNeverNothing() {
        assertEquals(PositionRead.Failed, read("Lido", listOf(recorded("lido").owner)))
        server.enqueue(MockResponse.Builder().code(500).build())
        assertEquals(PositionRead.Failed, read("Jito", listOf(JITO_OWNER)))
    }

    @Test
    fun oneAccountNotReadMakesTheWholeReadFail() {
        val lido = recorded("lido")
        assertEquals(PositionRead.Failed, read("Lido", listOf(lido.owner, recorded("lidoNone").owner), reads(lido)))
    }

    @Test
    fun oneTokenNotAnsweringMakesTheWholeReadFail() {
        val lido = recorded("lido")
        // The recorded reply with the success word of the second call set to false.
        val words = lido.result.removePrefix("0x").chunked(64).toMutableList()
        val second = words.indices.filter { words[it] == "%064x".format(1) }.last()
        words[second] = "%064x".format(0)
        val broken = Recorded(lido.owner, lido.to, lido.data, "0x" + words.joinToString(""))
        assertEquals(PositionRead.Failed, read("Lido", listOf(lido.owner), reads(broken)))
    }

    @Test
    fun oneTokenProgramNotReadMakesTheSolanaReadFail() {
        serve("jito-token.json")
        server.enqueue(MockResponse.Builder().code(500).build())
        assertEquals(PositionRead.Failed, read("Jito", listOf(JITO_OWNER)))
    }

    @Test
    fun aMintWithOtherDecimalsIsNotTrusted() {
        server.enqueue(MockResponse.Builder().body(text("jito-token.json").replace("\"decimals\":9", "\"decimals\":6")).build())
        serve("jito-token2022.json")
        assertEquals(PositionRead.Failed, read("Jito", listOf(JITO_OWNER)))
    }

    @Test
    fun noAccountIsNotReadRatherThanNothingHeld() {
        assertEquals(PositionRead.NotSupported, read("Lido", emptyList()))
    }

    @Test
    fun withEthereumSwitchedOffItsAppsAreNotReadAndNothingIsAsked() {
        var requests = 0
        val reads = object : ContractReads {
            override suspend fun call(chain: EvmChain, to: String, data: String): String {
                requests++
                return "0x"
            }
        }
        var solana = 0
        // The same readers throughout: the switch is asked on each read, not once when they are made.
        var settings = ON
        val readers = TokenPositions.readers(reads, { settings }, { solana++; emptyList() }, { emptyMap() })
        val (ethereum, others) = readers.partition { it.family == ChainFamily.EVM }
        val account = listOf(PositionAccount("Account 0", recorded("lido").owner))
        assertEquals(listOf("Lido", "ether.fi", "Rocket Pool", "Ethena", "Ondo"), ethereum.map { it.app })
        fun switchedOff() {
            settings = EvmSettings(enabled = emptySet())
            val before = requests
            ethereum.forEach { assertEquals(PositionRead.NetworkOff(listOf("Ethereum")), runBlocking { it.read(account) }, it.app) }
            assertEquals(before, requests)
        }
        switchedOff()
        settings = ON
        ethereum.forEach {
            val before = requests
            runBlocking { it.read(account) }
            assertTrue(requests > before, it.app)
        }
        switchedOff()
        // Solana has its own network, which the Ethereum switch does not touch.
        others.forEach { runBlocking { it.read(listOf(PositionAccount("Account 0", JITO_OWNER))) } }
        assertEquals(2, solana)
    }

    @Test
    fun anAccountNamedTwiceCountsOnce() {
        val rocket = recorded("rocket")
        val owners = listOf(rocket.owner, "0x" + rocket.owner.removePrefix("0x").uppercase())
        assertEquals(listOf("Staked 91.203724254577963241 rETH"), figures(read("Rocket Pool", owners, reads(rocket))))
    }

    @Test
    fun aCurrentPriceGivesTheDollarsAndAnOldOrMissingOneGivesNone() {
        val rocket = recorded("rocket")
        fun usd(prices: suspend (Collection<AssetId>) -> Map<AssetId, Price>): Double? =
            ((read("Rocket Pool", listOf(rocket.owner), reads(rocket), prices) as PositionRead.Read).positions.single() as Position.Tokens).usd

        fun price(stale: Boolean): suspend (Collection<AssetId>) -> Map<AssetId, Price> =
            { assets -> assets.associateWith { Price(usd = 2.0, change24hPct = null, asOfMs = 0L, stale = stale) } }

        val amount = BigDecimal("91.203724254577963241").toDouble()
        assertEquals(amount * 2.0, usd(price(stale = false)))
        assertEquals(null, usd(price(stale = true)))
        assertEquals(null, usd { emptyMap() })
        assertEquals(null, usd { throw IllegalStateException("no price") })
    }

    @Test
    fun thePriceAskedForIsTheTokenOnItsMainnet() {
        val rocket = recorded("rocket")
        val reth = AssetId.Erc20.of(NetworkId(Networks.evm(1L), testnet = false), PositionTokens.ROCKET_POOL.single().id)
        val jito = AssetId.Spl(SOLANA_MAINNET, "J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn")
        val asked = mutableListOf<AssetId>()
        val prices: suspend (Collection<AssetId>) -> Map<AssetId, Price> = { assets ->
            asked += assets
            emptyMap()
        }
        read("Rocket Pool", listOf(rocket.owner), reads(rocket), prices)
        serve("jito-token.json", "jito-token2022.json")
        read("Jito", listOf(JITO_OWNER), prices = prices)
        assertEquals<List<AssetId?>>(listOf(reth, jito), asked)
    }

    @Test
    fun solanaAddressesThatDifferOnlyInCaseAreTwoAccounts() {
        val owners = listOf(JITO_OWNER, JITO_OWNER.replaceFirst('M', 'm'))
        val asked = mutableListOf<String>()
        val reader = TokenPositions.readers(
            reads(),
            { ON },
            { owner ->
                asked += owner
                emptyList()
            },
            { emptyMap() },
        ).single { it.app == "Jito" }
        runBlocking { reader.read(owners.map { PositionAccount(it, it) }) }
        assertEquals(owners, asked)
    }

    private companion object {
        val ON = EvmSettings(enabled = setOf(1L))
        const val NOW = 1_797_250_000_000L
        const val JITO_OWNER = "4MKCGZ9X9VYcFqkTTJhWBEVScw1EVPcW1SUrHx5TrPzK"
        const val MARINADE_OWNER = "GNfeVT5vSWgLYtzveexZJ2Ki9NBtTTzoHAd9oGvoJKW8"
    }
}
