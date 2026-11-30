package app.lumio.evm

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallet
import app.lumio.tokens.Reply
import app.lumio.tokens.Token
import app.lumio.tokens.TokenBalanceCache
import app.lumio.tokens.TokenPortfolio
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A refresh stores the reads of each shown address, and an offline refresh keeps them with the time they were read. */
class PortfolioCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()
    private val session by lazy {
        VaultSession(VaultLayout(tmp.root), keys, ByteArray(32) { (it * 7 + 3).toByte() })
    }
    private val server = MockWebServer()
    private val optimismServer = MockWebServer()

    @After
    fun stop() {
        server.close()
        optimismServer.close()
    }

    /** Answers the reads from a fake endpoint: one ETH on each address in one Multicall3 call. */
    private fun answerWithOneEther() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body?.utf8().orEmpty()
                val result = when {
                    body.contains("eth_chainId") -> "0x1"
                    body.contains("eth_call") -> Reply.aggregate(listOf(true to Reply.uint(1_000_000_000_000_000_000L), true to Reply.uint(1_000_000_000_000_000_000L)))
                    else -> return MockResponse.Builder().code(400).build()
                }
                return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":"$result"}""").build()
            }
        }
        server.start()
    }

    /** Answers eth_chainId with [chainId], and every other call with one token balance of 5 units. */
    private fun answerTokenReads(endpoint: MockWebServer, chainId: Long) {
        endpoint.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body?.utf8().orEmpty()
                val result = if (body.contains("eth_chainId")) "0x" + chainId.toString(16) else Reply.aggregate(listOf(true to Reply.uint(5L)))
                return MockResponse.Builder().body("""{"jsonrpc":"2.0","id":1,"result":"$result"}""").build()
            }
        }
        endpoint.start()
    }

    private val mainnet = EvmChain(1L, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)
    private val wallet = PairedWallet(
        id = "w1",
        name = "Demo",
        fingerprint = 1L,
        createdAtMs = 0L,
        evmAccounts = PairFixtures.evmAccounts(2),
        bitcoin = emptyList(),
    )

    @Test
    fun aRefreshStoresEachShownAddressAndAnOfflineRefreshKeepsItsReadTime() {
        answerWithOneEther()
        val settings = EvmSettings(addressCount = 2, enabled = setOf(1L), rpc = mapOf(1L to rpcInUse(server.url("/").toString())))
        val reads = testReads(settings)

        val online = runBlocking {
            Portfolio.refresh(session, listOf(wallet), settings, listOf(mainnet), reads, nowMs = { 1_000L })
        }

        assertEquals(emptyList<ChainFailure>(), online["w1"])
        val stored = BalanceCache.read(session)
        assertEquals(2, stored.size)
        assertTrue(stored.all { it.wei == "1000000000000000000" && it.atMs == 1_000L })

        server.close()
        val offline = runBlocking {
            Portfolio.refresh(session, listOf(wallet), settings, listOf(mainnet), reads, nowMs = { 2_000L })
        }

        assertEquals(1L, offline["w1"]!!.single().chainId)
        val kept = BalanceCache.read(session)
        assertEquals(2, kept.size)
        assertTrue(kept.all { it.atMs == 1_000L && it.wei == "1000000000000000000" })
    }

    @Test
    fun aTokenRefreshOfTwoWalletsOnTwoChainsStoresEveryReadInTheCache() {
        // Each chain has its own endpoint, and each endpoint answers eth_chainId with its own chain.
        answerTokenReads(server, chainId = 1L)
        answerTokenReads(optimismServer, chainId = 10L)
        val settings = EvmSettings(
            addressCount = 1,
            enabled = setOf(1L, 10L),
            rpc = mapOf(1L to rpcInUse(server.url("/").toString()), 10L to rpcInUse(optimismServer.url("/").toString())),
        )
        val optimism = EvmChain(10L, "Optimism", "ETH", 18, testnet = false, explorerUrl = null)
        val usdc = "0x" + "aa".repeat(20)
        val wallets = listOf(wallet, wallet.copy(id = "w2"))

        runBlocking {
            TokenPortfolio.refresh(
                session, wallets, settings, listOf(mainnet, optimism), { chain -> listOf(Token(chain.chainId, usdc, "USDC", "USD Coin", 6)) },
                testReads(settings), nowMs = { 1_000L },
            )
        }

        val stored = TokenBalanceCache.read(session)
        assertEquals(setOf("w1" to 1L, "w1" to 10L, "w2" to 1L, "w2" to 10L), stored.map { it.walletId to it.chainId }.toSet())
        assertTrue(stored.all { it.amount == "5" && it.atMs == 1_000L })
    }

    @Test
    fun aVersion1RecordWithNoncesReadsWithItsBalances() {
        // What Lumio 1.0.0 stored: each read carried the nonce of the address, which is no longer kept.
        session.putVaultRecord(
            BalanceCache.RECORD,
            """{"entries":[{"walletId":"w1","chainId":1,"address":"0xabc","wei":"5","nonce":7,"atMs":1234}]}""".encodeToByteArray(),
        )

        assertEquals(listOf(CachedBalance("w1", 1L, "0xabc", "5", 1234L)), BalanceCache.read(session))
    }

    @Test
    fun aRecordEncodedByTheVersion1ClassKeepsEveryRead() {
        val reads = listOf(
            Version1Read("w1", 1L, "0xabc", "5", 7L, 1234L),
            Version1Read("w2", 10L, "0xdef", "900000000000000000", 0L, 99L),
        )
        session.putVaultRecord(BalanceCache.RECORD, Json.encodeToString(Version1Cache.serializer(), Version1Cache(reads)).encodeToByteArray())

        assertEquals(
            listOf(CachedBalance("w1", 1L, "0xabc", "5", 1234L), CachedBalance("w2", 10L, "0xdef", "900000000000000000", 99L)),
            BalanceCache.read(session),
        )
    }

    /** The record classes of Lumio 1.0.0, with the same fields, so their encoder produces the bytes a 1.0.0 vault holds. */
    @Serializable
    private data class Version1Read(val walletId: String, val chainId: Long, val address: String, val wei: String, val nonce: Long, val atMs: Long)

    @Serializable
    private class Version1Cache(val entries: List<Version1Read> = emptyList())
}
