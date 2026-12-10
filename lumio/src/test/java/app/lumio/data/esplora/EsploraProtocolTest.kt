package app.lumio.data.esplora

import app.lumio.btc.EsploraInput
import app.lumio.btc.EsploraPrevout
import app.lumio.btc.addressJson
import app.lumio.btc.side
import app.lumio.data.config.ProviderConfig
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.AddressStats
import app.lumio.data.provider.AddressTxs
import app.lumio.data.provider.AddressUtxos
import app.lumio.data.provider.Block
import app.lumio.data.provider.BlockHashAt
import app.lumio.data.provider.Broadcast
import app.lumio.data.provider.FeeEstimates
import app.lumio.data.provider.Http
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.Ops
import app.lumio.data.provider.retryAfterMs
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.SHAPE_MESSAGE
import app.lumio.data.provider.TipHeight
import app.lumio.data.provider.Tx
import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.ScriptWitness
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxHash
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.TxOut
import java.security.MessageDigest
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

/** The Esplora protocol over a local MockWebServer: each endpoint, each status, and the Retry-After wait. Nothing reaches the network. */
class EsploraProtocolTest {
    private val server = MockWebServer()
    private val http = Http(OkHttpClient())
    private val testnet4 = NetworkId(Networks.BTC_TESTNET4, testnet = true)
    private val address = "tb1qexampleaddressforatestonly0123456789"
    private val txid = "c".repeat(64)
    private val blockHash = "d".repeat(64)
    private val SUPPLY = 2_100_000_000_000_000L

    @Before
    fun start() {
        server.start()
    }

    @After
    fun stop() {
        server.close()
    }

    private fun base(): String = server.url("/api").toString()

    private fun reply(code: Int, body: String = "", vararg headers: Pair<String, String>) {
        val response = MockResponse.Builder().code(code).body(body)
        headers.forEach { (name, value) -> response.addHeader(name, value) }
        server.enqueue(response.build())
    }

    @Test
    fun anAddressAnswerIsParsedFromItsPath(): Unit = runBlocking {
        reply(200, addressJson(chain = side(fundedSum = 150_000, fundedCount = 2, txCount = 2), mempool = side(txCount = 0)))

        val stats = EsploraProtocol.execute(AddressStats(testnet4, address), base(), http)

        assertEquals(150_000L, stats.balance)
        assertTrue(stats.used)
        assertEquals("/api/address/$address", server.takeRequest().target)
    }

    @Test
    fun aTooManyRequestsAnswerCarriesItsRetryAfterInMilliseconds(): Unit = runBlocking {
        reply(429, "", "Retry-After" to "60")

        val error = assertFailsWith<ProviderError.RateLimited> {
            EsploraProtocol.execute(TipHeight(testnet4), base(), http)
        }

        assertEquals(60_000L, error.retryAfterMs)
    }

    @Test
    fun aTooManyRequestsWithoutRetryAfterLeavesTheWaitToTheScheduler(): Unit = runBlocking {
        reply(429)

        val error = assertFailsWith<ProviderError.RateLimited> { EsploraProtocol.execute(TipHeight(testnet4), base(), http) }

        assertNull(error.retryAfterMs)
    }

    @Test
    fun aRetryAfterDateIsTheTimeUntilThatDate(): Unit = runBlocking {
        val date = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(120))
        reply(429, "", "Retry-After" to date)

        val error = assertFailsWith<ProviderError.RateLimited> { EsploraProtocol.execute(TipHeight(testnet4), base(), http) }

        val waited = error.retryAfterMs ?: error("a date should give a wait")
        assertTrue(waited in 100_000L..120_000L, "waited $waited ms")
    }

    @Test
    fun aRetryAfterHeaderIsReadAsSecondsOrNothing() {
        assertEquals(12_000L, retryAfterMs("12", nowMs = 0L))
        assertNull(retryAfterMs("", nowMs = 0L))
        assertNull(retryAfterMs("soon", nowMs = 0L))
        assertNull(retryAfterMs("-1", nowMs = 0L))
        assertNull(retryAfterMs(null, nowMs = 0L))
    }

    @Test
    fun aRetryAfterLongerThanTheOneCapIsCutToIt() {
        assertEquals(3_600_000L, retryAfterMs("7200", nowMs = 0L))
        assertEquals(3_600_000L, retryAfterMs("999999999", nowMs = 0L))
    }

    @Test
    fun aServerErrorIsTransient(): Unit = runBlocking {
        reply(503)

        assertFailsWith<ProviderError.Transient> { EsploraProtocol.execute(TipHeight(testnet4), base(), http) }
    }

    @Test
    fun aMissingTransactionIsNotFoundButAMissingEndpointIsFatal(): Unit = runBlocking {
        reply(404)
        assertFailsWith<ProviderError.NotFound> { EsploraProtocol.execute(Tx(testnet4, txid), base(), http) }

        reply(404)
        assertFailsWith<ProviderError.Fatal> { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }
    }

    @Test
    fun aRefusedRequestIsFatalForThisProviderOnly(): Unit = runBlocking {
        reply(403)

        assertFailsWith<ProviderError.Fatal> { EsploraProtocol.execute(TipHeight(testnet4), base(), http) }
    }

    @Test
    fun aRedirectIsNotFollowedSoARequestNeverMovesToAnotherPath(): Unit = runBlocking {
        reply(302, "", "Location" to server.url("/elsewhere").toString())
        reply(200, "850001\n")

        assertFailsWith<ProviderError.Fatal> { EsploraProtocol.execute(TipHeight(testnet4), base(), http) }

        assertEquals(1, server.requestCount)
        assertEquals("/api/blocks/tip/height", server.takeRequest().target)
    }

    @Test
    fun aMalformedAnswerIsFatalNotTransient(): Unit = runBlocking {
        reply(200, "<html>not json</html>")

        assertFailsWith<ProviderError.Fatal> { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }
    }

    @Test
    fun aBroadcastAnswerThatIsNotATransactionIdIsUnreadable(): Unit = runBlocking {
        reply(200, "<html>not a txid</html>")

        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(Broadcast(testnet4, byteArrayOf(1)), base(), http) }
    }

    /** A transaction with a witness, so its id is the hash of the serialization without it. */
    private fun witnessTx(): Transaction {
        val tx = Transaction(
            version = 2,
            txIn = listOf(TxIn(OutPoint(TxHash(ByteVector32(ByteArray(32) { 1 })), 0L), ByteVector.empty, 0xFFFFFFFDL)),
            txOut = listOf(TxOut(Satoshi(10_000L), ByteVector(ByteArray(22) { 3 }))),
            lockTime = 0L,
        )
        return tx.updateWitness(0, ScriptWitness(listOf(ByteVector(ByteArray(64) { 2 }), ByteVector(ByteArray(33) { 4 }))))
    }

    /** The txid as Bitcoin defines it: the double SHA-256 of the serialization without witness, written in reverse. */
    private fun txidOf(tx: Transaction): String {
        val stripped = tx.copy(txIn = tx.txIn.map { it.updateWitness(ScriptWitness.empty) })
        val sha = MessageDigest.getInstance("SHA-256")
        return sha.digest(sha.digest(Transaction.write(stripped))).reversedArray().joinToString("") { "%02x".format(it) }
    }

    @Test
    fun aBroadcastThatTheServerAlreadyHoldsAnswersWithTheTransactionIdOfTheBytesSent(): Unit = runBlocking {
        val tx = witnessTx()
        val raw = Transaction.write(tx)
        val wordings = listOf(
            "sendrawtransaction RPC error -27: Transaction already in block chain",
            "sendrawtransaction RPC error: {\"code\":-27,\"message\":\"Transaction outputs already in utxo set\"}",
            "sendrawtransaction RPC error -26: txn-already-known",
            "sendrawtransaction RPC error -26: txn-already-in-mempool",
        )
        for (wording in wordings) {
            reply(400, wording)
            assertEquals(txidOf(tx), EsploraProtocol.execute(Broadcast(testnet4, raw), base(), http), wording)
        }
        assertEquals(wordings.size, server.requestCount)
    }

    @Test
    fun aBroadcastThatConflictsWithAnotherTransactionIsStillARefusal(): Unit = runBlocking {
        val raw = Transaction.write(witnessTx())
        for (wording in listOf(
            "sendrawtransaction RPC error -26: txn-mempool-conflict",
            "sendrawtransaction RPC error -25: bad-txns-inputs-missingorspent",
            "sendrawtransaction RPC error -26: insufficient fee, rejecting replacement",
        )) {
            reply(400, wording)
            val failure = assertFailsWith<ProviderError.Fatal> { EsploraProtocol.execute(Broadcast(testnet4, raw), base(), http) }
            assertFalse(failure is ProviderError.AlreadyKnown, wording)
        }
    }

    /**
     * PR #3265 review (lane B, finding 2): only a 400 whose body is the node's own error (sendrawtransaction's RPC error with its code) is the node's refusal of
     * the bytes, which drops a stored cancel. A 400 with any other body (a proxy page, an empty body, a request the server could not read) says nothing about
     * the transaction, so it is the provider's refusal, as before #2806, and the stored cancel is kept for Try Again.
     */
    @Test
    fun onlyTheNodesOwnErrorIsItsRefusalOfABroadcast(): Unit = runBlocking {
        val raw = Transaction.write(witnessTx())
        for (wording in listOf(
            "sendrawtransaction RPC error -26: min relay fee not met, 100 < 141",
            "sendrawtransaction RPC error: {\"code\":-26,\"message\":\"insufficient fee, rejecting replacement\"}",
            "sendrawtransaction RPC error: {\"code\":-22,\"message\":\"TX decode failed\"}",
        )) {
            reply(400, wording)
            assertFailsWith<ProviderError.BroadcastRefused>(wording) { EsploraProtocol.execute(Broadcast(testnet4, raw), base(), http) }
        }
        for (wording in listOf("", "Bad Request", "<html><body><h1>400 Bad Request</h1></body></html>", "Request body too large", "RPC error")) {
            reply(400, wording)
            val failure = assertFailsWith<ProviderError.Fatal>(wording) { EsploraProtocol.execute(Broadcast(testnet4, raw), base(), http) }
            assertFalse(failure is ProviderError.BroadcastRefused, wording)
            assertEquals("The provider answered HTTP 400.", failure.message, wording)
        }
    }

    @Test
    fun theWordsOfADuplicateAreReadForABroadcastOnly(): Unit = runBlocking {
        reply(400, "Transaction already in block chain")

        val failure = assertFailsWith<ProviderError.Fatal> { EsploraProtocol.execute(Tx(testnet4, txid), base(), http) }
        assertFalse(failure is ProviderError.AlreadyKnown)
    }

    @Test
    fun anAnswerOverTheSizeCapIsTransientSoItIsNeverCutShort(): Unit = runBlocking {
        reply(200, "x".repeat((4 shl 20) + 1))

        assertFailsWith<ProviderError.Transient> { EsploraProtocol.execute(AddressTxs(testnet4, address), base(), http) }
    }

    @Test
    fun blocksAndTransactionStatusesAreParsedAndCountConfirmations(): Unit = runBlocking {
        reply(200, """{"id":"$blockHash","height":850000,"timestamp":1700000000}""")
        val block = EsploraProtocol.execute(Block(testnet4, blockHash), base(), http)
        assertEquals(850_000L, block.height)
        assertEquals("/api/block/$blockHash", server.takeRequest().target)

        reply(200, """{"txid":"$txid","status":{"confirmed":true,"block_height":850000,"block_hash":"$blockHash","block_time":1700000000}}""")
        val status = EsploraProtocol.execute(Tx(testnet4, txid), base(), http)
        assertEquals(6L, status.confirmationsAt(tipHeight = 850_005L))
        assertEquals("/api/tx/$txid", server.takeRequest().target)

        reply(200, """{"txid":"$txid","status":{"confirmed":false}}""")
        val pending = EsploraProtocol.execute(Tx(testnet4, txid), base(), http)
        assertEquals(0L, pending.confirmationsAt(tipHeight = 850_005L))
    }

    @Test
    fun aStatusOfAnotherTransactionIsRefused(): Unit = runBlocking {
        reply(200, """{"txid":"${"e".repeat(64)}","status":{"confirmed":false}}""")

        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(Tx(testnet4, txid), base(), http) }
    }

    @Test
    fun aConfirmedStatusWithoutItsBlockIsRefused(): Unit = runBlocking {
        // #2932: a status that claims a block but does not name it is unreadable, so the Scheduler asks another server.
        for (status in listOf(""""block_height":850000,"block_time":1""", """"block_hash":"$blockHash","block_time":1""")) {
            reply(200, """{"txid":"$txid","status":{"confirmed":true,$status}}""")
            val failure = assertFailsWith<ProviderError.Unreadable>(status) { EsploraProtocol.execute(Tx(testnet4, txid), base(), http) }
            assertEquals(SHAPE_MESSAGE, failure.message)
        }
    }

    @Test
    fun aConfirmedHistoryEntryOrUnspentOutputWithoutItsBlockHeightIsRefused(): Unit = runBlocking {
        reply(200, """[{"txid":"$txid","status":{"confirmed":true,"block_time":1},"vin":[],"vout":[{"scriptpubkey_address":"$address","value":1}]}]""")
        assertEquals(SHAPE_MESSAGE, assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressTxs(testnet4, address), base(), http) }.message)

        reply(200, """[{"txid":"$txid","vout":0,"value":1,"status":{"confirmed":true}}]""")
        assertEquals(SHAPE_MESSAGE, assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressUtxos(testnet4, address), base(), http) }.message)
    }

    @Test
    fun aConfirmedStatusThatNamesNoUsableBlockIsRefused(): Unit = runBlocking {
        // A negative height is no block height, and a block hash is 64 hex digits; either one is refused, so the Scheduler asks another server.
        val statuses = listOf(""""block_height":-1,"block_hash":"$blockHash"""", """"block_height":850000,"block_hash":""""", """"block_height":850000,"block_hash":"zz"""")
        for (status in statuses) {
            reply(200, """{"txid":"$txid","status":{"confirmed":true,$status}}""")
            val failure = assertFailsWith<ProviderError.Unreadable>(status) { EsploraProtocol.execute(Tx(testnet4, txid), base(), http) }
            assertEquals(SHAPE_MESSAGE, failure.message)
        }

        reply(200, """[{"txid":"$txid","status":{"confirmed":true,"block_height":-1},"vin":[],"vout":[{"scriptpubkey_address":"$address","value":1}]}]""")
        assertEquals(SHAPE_MESSAGE, assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressTxs(testnet4, address), base(), http) }.message)

        reply(200, """[{"txid":"$txid","vout":0,"value":1,"status":{"confirmed":true,"block_height":-1}}]""")
        assertEquals(SHAPE_MESSAGE, assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressUtxos(testnet4, address), base(), http) }.message)

        // #3063: a confirmed unspent output names its block, which a send checks at its height; one that names none is refused.
        for (hash in listOf("", ""","block_hash":""""", ""","block_hash":"zz"""")) {
            reply(200, """[{"txid":"$txid","vout":0,"value":1,"status":{"confirmed":true,"block_height":850000$hash}}]""")
            val failure = assertFailsWith<ProviderError.Unreadable>(hash) { EsploraProtocol.execute(AddressUtxos(testnet4, address), base(), http) }
            assertEquals(SHAPE_MESSAGE, failure.message)
        }
    }

    @Test
    fun anUnspentOutputKeepsTheBlockItIsListedIn(): Unit = runBlocking {
        reply(200, utxosJson(1L))
        assertEquals("b".repeat(64), EsploraProtocol.execute(AddressUtxos(testnet4, address), base(), http).single().blockHash)
    }

    @Test
    fun aStatusThatIsNotAPlainTrueOrFalseIsRefused(): Unit = runBlocking {
        // A missing or unclear flag is refused, not read as unconfirmed: the Scheduler asks another server rather than keep the send pending.
        for (flag in listOf("", """"confirmed":1,""", """"confirmed":"true",""", """"confirmed":null,""")) {
            val status = """{$flag"block_height":850000,"block_hash":"$blockHash"}"""
            reply(200, """{"txid":"$txid","status":$status}""")
            assertFailsWith<ProviderError.Unreadable>(flag) { EsploraProtocol.execute(Tx(testnet4, txid), base(), http) }

            reply(200, """[{"txid":"$txid","status":$status,"vin":[],"vout":[{"scriptpubkey_address":"$address","value":1}]}]""")
            assertFailsWith<ProviderError.Unreadable>(flag) { EsploraProtocol.execute(AddressTxs(testnet4, address), base(), http) }

            reply(200, """[{"txid":"$txid","vout":0,"value":1,"status":$status}]""")
            assertFailsWith<ProviderError.Unreadable>(flag) { EsploraProtocol.execute(AddressUtxos(testnet4, address), base(), http) }
        }
    }

    @Test
    fun anInputNamesTheOutpointItSpendsUnlessItIsACoinbase(): Unit = runBlocking {
        // The outpoints of an unconfirmed send tell which coins it holds; an input that drops its outpoint would offer a held coin for a new send.
        val prevout = """"prevout":{"scriptpubkey_address":"$address","value":1}"""
        fun history(input: String) = """[{"txid":"$txid","status":{"confirmed":false},"vin":[$input],"vout":[]}]"""
        val spent = "c".repeat(64)

        reply(200, history("""{"txid":"$spent","vout":3,$prevout}"""))
        assertEquals(EsploraInput(EsploraPrevout(address, 1), spent, 3), EsploraProtocol.execute(AddressTxs(testnet4, address), base(), http).single().inputs.single())

        reply(200, history("""{"txid":"0000000000000000000000000000000000000000000000000000000000000000","vout":4294967295,"prevout":null,"is_coinbase":true}"""))
        assertEquals(EsploraInput(null, null, null), EsploraProtocol.execute(AddressTxs(testnet4, address), base(), http).single().inputs.single())

        val broken = listOf(
            """{$prevout}""",
            """{"vout":3,$prevout}""",
            """{"txid":"$spent",$prevout}""",
            """{"txid":"$spent","vout":4294967295,$prevout}""",
            """{"txid":"$spent","vout":-1,$prevout}""",
            """{"txid":"$spent","vout":3}""",
        )
        for (input in broken) {
            reply(200, history(input))
            assertFailsWith<ProviderError.Unreadable>(input) { EsploraProtocol.execute(AddressTxs(testnet4, address), base(), http) }
        }
    }

    @Test
    fun aBlockHashAtAHeightIsReadAndAnAnswerThatIsNotAHashIsRefused(): Unit = runBlocking {
        reply(200, "$blockHash\n")
        assertEquals(blockHash, EsploraProtocol.execute(BlockHashAt(testnet4, 850_000L), base(), http))
        assertEquals("/api/block-height/850000", server.takeRequest().target)

        reply(200, "<html>")
        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(BlockHashAt(testnet4, 850_000L), base(), http) }
    }

    @Test
    fun addressTxsRefusesAnAmountOutsideTheCoinSupply(): Unit = runBlocking {
        reply(200, transactionsJson(inputSats = SUPPLY, outputSats = SUPPLY))
        assertEquals(SUPPLY, EsploraProtocol.execute(AddressTxs(testnet4, address), base(), http).single().outputs.single().valueSats)

        reply(200, transactionsJson(inputSats = -1, outputSats = 1))
        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressTxs(testnet4, address), base(), http) }

        reply(200, transactionsJson(inputSats = SUPPLY + 1, outputSats = 1))
        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressTxs(testnet4, address), base(), http) }
    }

    @Test
    fun outputsThatAddUpPastTheCoinSupplyAreRefused(): Unit = runBlocking {
        // Each output is within the supply, and their sum is not.
        reply(200, """[{"txid":"$txid","status":{"confirmed":false},"vin":[],"vout":[{"scriptpubkey_address":"$address","value":$SUPPLY},""" +
            """{"scriptpubkey_address":"$address","value":1}]}]""")

        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressTxs(testnet4, address), base(), http) }
    }

    @Test
    fun aNegativeOrHugeAddressTotalIsRefused(): Unit = runBlocking {
        reply(200, addressJson(chain = side(fundedSum = -1)))
        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }

        reply(200, addressJson(chain = side(fundedSum = SUPPLY + 1)))
        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }
    }

    @Test
    fun addressStatsRefusesAnAmountOutsideTheCoinSupply(): Unit = runBlocking {
        val refused = listOf(
            addressJson(chain = side(fundedSum = SUPPLY + 1)),
            addressJson(mempool = side(spentSum = -1)),
            // Each count is inside the supply, and the balance they add up to is not.
            addressJson(chain = side(fundedSum = SUPPLY), mempool = side(fundedSum = 1)),
            addressJson(chain = side(fundedSum = 1), mempool = side(fundedSum = SUPPLY)),
        )
        for (answer in refused) {
            reply(200, answer)
            assertFailsWith<ProviderError.Unreadable>(answer) { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }
        }
        // The bounds themselves: the whole supply confirmed, and a pending spend of all of it.
        reply(200, addressJson(chain = side(fundedSum = SUPPLY)))
        assertEquals(SUPPLY, EsploraProtocol.execute(AddressStats(testnet4, address), base(), http).balance)
        reply(200, addressJson(chain = side(fundedSum = SUPPLY), mempool = side(spentSum = SUPPLY)))
        assertEquals(0L, EsploraProtocol.execute(AddressStats(testnet4, address), base(), http).balance)
    }

    @Test
    fun addressUtxosRefusesAnAmountOutsideTheCoinSupply(): Unit = runBlocking {
        for (sats in listOf(SUPPLY + 1, -1L)) {
            reply(200, utxosJson(sats))
            assertFailsWith<ProviderError.Unreadable>("value $sats") { EsploraProtocol.execute(AddressUtxos(testnet4, address), base(), http) }
        }
        reply(200, utxosJson(SUPPLY))
        assertEquals(SUPPLY, EsploraProtocol.execute(AddressUtxos(testnet4, address), base(), http).single().valueSats)
    }

    /** `GET /address/{address}/utxo` with one confirmed output of [sats]. */
    private fun utxosJson(sats: Long): String =
        """[{"txid":"$txid","vout":0,"value":$sats,"status":{"confirmed":true,"block_height":850000,"block_hash":"${"b".repeat(64)}"}}]"""

    @Test
    fun aConfirmedSpendOfMoreThanWasFundedIsRefused(): Unit = runBlocking {
        reply(200, addressJson(chain = side(fundedSum = 1_000, spentSum = 1_001)))
        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }

        // A pending receive makes the combined balance positive, so only the confirmed check refuses it (#3333).
        reply(200, addressJson(chain = side(fundedSum = 1_000, spentSum = 1_001), mempool = side(fundedSum = 5_000)))
        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }
    }

    /**
     * A transaction count is accepted only in 0..Int.MAX_VALUE (#3333): a negative count, or one past it, such as a count that would wrap the sum
     * of both sides and read a used address as unused, is refused.
     */
    @Test
    fun aTransactionCountOutsideZeroToIntMaxIsRefused(): Unit = runBlocking {
        val past = Int.MAX_VALUE.toLong() + 1
        val refused = listOf(
            addressJson(chain = side(txCount = -1)),
            addressJson(mempool = side(txCount = -1)),
            addressJson(chain = side(txCount = past)),
            addressJson(mempool = side(txCount = past)),
            addressJson(chain = side(fundedSum = 1_000, txCount = Long.MAX_VALUE), mempool = side(txCount = 1)),
        )
        for (answer in refused) {
            reply(200, answer)
            assertFailsWith<ProviderError.Unreadable>(answer) { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }
        }
        reply(200, addressJson(chain = side(txCount = Int.MAX_VALUE.toLong()), mempool = side(txCount = Int.MAX_VALUE.toLong())))
        assertTrue(EsploraProtocol.execute(AddressStats(testnet4, address), base(), http).used)
        reply(200, addressJson())
        assertFalse(EsploraProtocol.execute(AddressStats(testnet4, address), base(), http).used)
    }

    /**
     * A side that funds or spends an output, but counts no transaction, contradicts itself: read as it is, a used address with coins would read as
     * unused, so the scan would neither list its coins nor count it as used. It is refused like any other answer that cannot be read (#3364).
     */
    @Test
    fun aSideWithHistoryButNoTransactionIsRefused(): Unit = runBlocking {
        val funded = side(fundedCount = 1, fundedSum = 100_000)
        val refused = listOf(
            addressJson(chain = side(fundedCount = 1, fundedSum = 100_000, txCount = 0)),
            addressJson(mempool = side(fundedCount = 1, fundedSum = 100_000, txCount = 0)),
            addressJson(chain = side(fundedCount = 1, txCount = 0)),
            addressJson(chain = side(fundedSum = 100_000, txCount = 0)),
            addressJson(chain = funded, mempool = side(spentCount = 1, txCount = 0)),
            addressJson(chain = funded, mempool = side(spentSum = 50_000, txCount = 0)),
        )
        for (answer in refused) {
            reply(200, answer)
            assertFailsWith<ProviderError.Unreadable>(answer) { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }
        }
        reply(200, addressJson(chain = side(fundedCount = 1, fundedSum = 100_000, txCount = 1)))
        assertTrue(EsploraProtocol.execute(AddressStats(testnet4, address), base(), http).used)
    }

    /** The funded and spent output counts are accepted only in 0..Int.MAX_VALUE, like the transaction count (#3364). */
    @Test
    fun anOutputCountOutsideZeroToIntMaxIsRefused(): Unit = runBlocking {
        val past = Int.MAX_VALUE.toLong() + 1
        val refused = listOf(
            addressJson(chain = side(fundedCount = -1, txCount = 1)),
            addressJson(chain = side(fundedCount = past, txCount = 1)),
            addressJson(mempool = side(spentCount = -1, txCount = 1)),
            addressJson(mempool = side(spentCount = past, txCount = 1)),
        )
        for (answer in refused) {
            reply(200, answer)
            assertFailsWith<ProviderError.Unreadable>(answer) { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }
        }
        val max = Int.MAX_VALUE.toLong()
        reply(200, addressJson(chain = side(fundedCount = max, spentCount = max, txCount = 1)))
        assertTrue(EsploraProtocol.execute(AddressStats(testnet4, address), base(), http).used)
    }

    @Test
    fun aCombinedBalanceBelowZeroIsRefused(): Unit = runBlocking {
        reply(200, addressJson(chain = side(fundedSum = 1_000, spentSum = 1_000), mempool = side(spentSum = 1)))
        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }
    }

    @Test
    fun aPendingSpendOfConfirmedCoinsIsAcceptedAndNetted(): Unit = runBlocking {
        reply(200, addressJson(chain = side(fundedSum = 1_000), mempool = side(spentSum = 400)))
        assertEquals(600L, EsploraProtocol.execute(AddressStats(testnet4, address), base(), http).balance)
    }

    @Test
    fun aSpendOfExactlyWhatWasFundedIsAcceptedAsZero(): Unit = runBlocking {
        reply(200, addressJson(chain = side(fundedSum = 1_000, spentSum = 1_000)))
        assertEquals(0L, EsploraProtocol.execute(AddressStats(testnet4, address), base(), http).balance)
    }

    @Test
    fun aCombinedBalanceAboveTheMoneyRangeIsRefused(): Unit = runBlocking {
        // Confirmed and pending are each inside the range; together they hold more than every coin.
        reply(200, addressJson(chain = side(fundedSum = SUPPLY), mempool = side(fundedSum = 1)))
        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }
    }

    @Test
    fun aCombinedBalanceOfExactlyTheMoneyRangeIsAccepted(): Unit = runBlocking {
        reply(200, addressJson(chain = side(fundedSum = SUPPLY - 1), mempool = side(fundedSum = 1)))
        assertEquals(SUPPLY, EsploraProtocol.execute(AddressStats(testnet4, address), base(), http).balance)
    }

    @Test
    fun aConfirmedBalanceAboveTheMoneyRangeIsRefused(): Unit = runBlocking {
        reply(200, addressJson(chain = side(fundedSum = SUPPLY + 2, spentSum = 1)))
        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }
    }

    @Test
    fun anAnswerWhoseSumsDoNotFitIsRefused(): Unit = runBlocking {
        reply(200, addressJson(chain = side(fundedSum = Long.MAX_VALUE, spentSum = -1)))
        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }

        reply(200, addressJson(chain = side(fundedSum = Long.MAX_VALUE), mempool = side(fundedSum = Long.MAX_VALUE)))
        assertFailsWith<ProviderError.Unreadable> { EsploraProtocol.execute(AddressStats(testnet4, address), base(), http) }
    }

    @Test
    fun aPendingReceiveInsideTheRangeIsAccepted(): Unit = runBlocking {
        reply(200, addressJson(chain = side(fundedSum = 1_000), mempool = side(fundedSum = 500)))
        assertEquals(1_500L, EsploraProtocol.execute(AddressStats(testnet4, address), base(), http).balance)
    }

    /** `GET /address/{address}/txs` with one transaction: one input of [inputSats] and one output of [outputSats]. */
    private fun transactionsJson(inputSats: Long, outputSats: Long): String =
        """[{"txid":"$txid","status":{"confirmed":false},"vin":[{"txid":"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc","vout":0,"prevout":{"scriptpubkey_address":"$address","value":$inputSats}}],""" +
            """"vout":[{"scriptpubkey_address":"$address","value":$outputSats}]}]"""

    @Test
    fun feeEstimatesAndTheTipAreParsed(): Unit = runBlocking {
        reply(200, """{"1":87.5,"6":12.25}""")
        assertEquals(mapOf(1 to 87.5, 6 to 12.25), EsploraProtocol.execute(FeeEstimates(testnet4), base(), http))

        reply(200, "850001\n")
        assertEquals(850_001L, EsploraProtocol.execute(TipHeight(testnet4), base(), http))
    }

    @Test
    fun identifiersThatCouldReachAnotherPathAreRefusedBeforeAnyCall() {
        assertFailsWith<IllegalArgumentException> { AddressStats(testnet4, "../tip/height") }
        assertFailsWith<IllegalArgumentException> { Tx(testnet4, "not-a-txid") }
        assertFailsWith<IllegalArgumentException> { Block(testnet4, "e".repeat(63)) }
    }

    @Test
    fun anOperationTheEsploraServesNotIsUnsupported(): Unit = runBlocking {
        assertFailsWith<ProviderError.Unsupported> {
            EsploraProtocol.execute(NativeBalance(testnet4, address), base(), http)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun theMempoolProviderServesItsNetworkUnderItsOwnBaseAndNeverSendsAKey(): Unit = runBlocking {
        val mempool = MempoolProvider(bases = mapOf("testnet4" to base()))
        reply(200, "850002\n")

        val tip = mempool.execute(TipHeight(testnet4), ProviderConfig(apiKey = "secret-key"), http)

        assertEquals(850_002L, tip)
        val request = server.takeRequest()
        assertEquals("/api/blocks/tip/height", request.target)
        assertTrue(!request.headers.toString().contains("secret-key"), "the key must never be sent")
    }

    @Test
    fun aPublicProviderServesBitcoinOnlyAndAnOwnServerOnlyItsChainWithAUrl() {
        val evm = NetworkId(Networks.evm(1), testnet = false)
        val mainnet = NetworkId(Networks.BTC_MAINNET, testnet = false)

        assertTrue(MempoolProvider().supports(testnet4, Ops.BTC_ADDRESS_STATS, ProviderConfig()))
        assertTrue(BlockstreamProvider().supports(testnet4, Ops.BTC_TX, ProviderConfig()))
        assertTrue(BlockstreamProvider().supports(mainnet, Ops.BTC_BLOCK, ProviderConfig()))
        assertTrue(!MempoolProvider().supports(evm, Ops.BTC_TIP_HEIGHT, ProviderConfig()))

        val own = CustomEsploraProvider("testnet4")
        assertTrue(!own.supports(testnet4, Ops.BTC_ADDRESS_STATS, ProviderConfig()), "no URL, no server")
        assertTrue(own.supports(testnet4, Ops.BTC_ADDRESS_STATS, ProviderConfig(baseUrl = "https://node.example.org/api")))
        assertTrue(!own.supports(mainnet, Ops.BTC_ADDRESS_STATS, ProviderConfig(baseUrl = "https://node.example.org/api")))
    }
}
