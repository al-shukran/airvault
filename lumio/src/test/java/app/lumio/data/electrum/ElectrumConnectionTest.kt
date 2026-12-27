package app.lumio.data.electrum

import app.lumio.data.provider.MAX_ANSWER_BYTES
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test

class ElectrumConnectionTest {
    private val identity = TestIdentities.server

    @get:Rule
    internal val trusted = TrustedIdentity(identity)

    /** Answers each request with its first parameter. */
    private fun echo(method: String, params: JsonArray): Answer = Answer.Reply(params[0])

    private fun server(port: Int, maxBatch: Int = 100) = ElectrumServer("localhost", Trust.Pinned(identity.spkiSha256), maxBatch, port)

    private fun calls(values: List<String>) = values.map { value ->
        RpcCall("blockchain.scripthash.get_balance", buildJsonArray { add(JsonPrimitive(value)) })
    }

    @Test
    fun aBatchIsSplitAtTheServersLimitAndEachReplyMatchesItsCall(): Unit = runBlocking {
        FakeElectrum(identity, answer = ::echo).use { fake ->
            val connection = ElectrumConnection.open(server(fake.port, maxBatch = 20), 5_000, 5_000)
            val values = (0 until 45).map { "h$it" }
            val replies = connection.batch(calls(values))
            assertEquals(values, replies.map { it.getOrThrow().jsonPrimitive.content })
            // The handshake is a line of its own. The 45 calls go out as lines of 20, 20 and 5.
            assertEquals(listOf(1, 20, 20, 5), fake.lineSizes.toList())
            connection.close()
        }
    }

    @Test
    fun repliesThatArriveOutOfOrderAreMatchedByID(): Unit = runBlocking {
        FakeElectrum(identity, batchOrder = { it.reversed() }, answer = ::echo).use { fake ->
            val connection = ElectrumConnection.open(server(fake.port), 5_000, 5_000)
            val values = (0 until 10).map { "h$it" }
            assertEquals(values, connection.batch(calls(values)).map { it.getOrThrow().jsonPrimitive.content })
            connection.close()
        }
    }

    @Test
    fun aServerErrorFailsOnlyItsOwnCall(): Unit = runBlocking {
        val answer = { method: String, params: JsonArray ->
            if (params[0].jsonPrimitive.content == "bad") Answer.Fail("history too large") else echo(method, params)
        }
        FakeElectrum(identity, answer = answer).use { fake ->
            val connection = ElectrumConnection.open(server(fake.port), 5_000, 5_000)
            val replies = connection.batch(calls(listOf("a", "bad", "c")))
            assertEquals("a", replies[0].getOrThrow().jsonPrimitive.content)
            assertEquals("history too large", assertIs<ElectrumError.Rpc>(replies[1].exceptionOrNull()).message)
            assertEquals("c", replies[2].getOrThrow().jsonPrimitive.content)
            connection.close()
        }
    }

    @Test
    fun notificationsAreIgnored(): Unit = runBlocking {
        FakeElectrum(identity, notifications = true, answer = ::echo).use { fake ->
            val connection = ElectrumConnection.open(server(fake.port), 5_000, 5_000)
            assertEquals(listOf("x", "y"), connection.batch(calls(listOf("x", "y"))).map { it.getOrThrow().jsonPrimitive.content })
            connection.close()
        }
    }

    @Test
    fun aServerThatStopsAnsweringTimesOutAndTheConnectionCloses(): Unit = runBlocking {
        FakeElectrum(identity, answer = { _, _ -> Answer.Silent }).use { fake ->
            val connection = ElectrumConnection.open(server(fake.port), 5_000, 300)
            assertFailsWith<ElectrumError.Transport> { connection.batch(calls(listOf("x"))) }
            assertFalse(connection.isAlive)
        }
    }

    @Test
    fun aServerThatSpeaksAnOlderProtocolIsRefused(): Unit = runBlocking {
        FakeElectrum(identity, protocol = "1.3", answer = ::echo).use { fake ->
            assertFailsWith<ElectrumError.Transport> { ElectrumConnection.open(server(fake.port), 5_000, 5_000) }
        }
    }

    @Test
    fun aTrustedCertificateWithAnotherKeyIsRefusedBeforeAnyRequestIsSent(): Unit = runBlocking {
        FakeElectrum(identity, answer = ::echo).use { fake ->
            val pinnedToOther = ElectrumServer("localhost", Trust.Pinned(TestIdentities.other.spkiSha256), 100, fake.port)
            assertFailsWith<ElectrumError.Transport> { ElectrumConnection.open(pinnedToOther, 5_000, 5_000) }
            assertTrue(fake.lineSizes.isEmpty())
        }
    }

    @Test
    fun aReplyLineLongerThanTheAnswerCapFailsTheRequestAndClosesTheConnection(): Unit = runBlocking {
        // Valid JSON, so without the cap the reader would take it whole and the call would succeed.
        val oversized = JsonPrimitive("a".repeat(MAX_ANSWER_BYTES.toInt() + 1))
        FakeElectrum(identity, answer = { _, _ -> Answer.Reply(oversized) }).use { fake ->
            val connection = ElectrumConnection.open(server(fake.port), 5_000, 5_000)
            assertFailsWith<ElectrumError.Transport> { connection.batch(calls(listOf("x"))) }
            assertFalse(connection.isAlive)
        }
    }

    @Test
    fun aReplyNestedTooDeepFailsTheRequestAndClosesTheConnection(): Unit = runBlocking {
        // Valid JSON whose error is 65,536 levels of arrays. The handshake is request 1, so this call is request 2. The parser refuses nesting this deep,
        // so the call fails at once. If a parser ever accepted it, reading the error would print it one level per call frame, and a reader that died
        // on the stack overflow would leave the call to wait out its 30 s request timeout. The 10 s limit tells those two outcomes apart.
        val nested = "[".repeat(65_536) + "]".repeat(65_536)
        FakeElectrum(identity, answer = { _, _ -> Answer.Raw("""{"jsonrpc":"2.0","id":2,"error":$nested}""") }).use { fake ->
            val connection = ElectrumConnection.open(server(fake.port), 5_000, requestTimeoutMs = 30_000)
            assertFailsWith<ElectrumError.Transport> { withTimeout(10_000) { connection.batch(calls(listOf("x"))) } }
            assertFalse(connection.isAlive)
        }
    }

    @Test
    fun aSelfSignedCertificateIsRefusedWithAndWithoutItsPin(): Unit = runBlocking {
        val selfSigned = TestIdentities.other
        for (trust in listOf(Trust.Authority, Trust.Pinned(selfSigned.spkiSha256))) {
            FakeElectrum(selfSigned, answer = ::echo).use { fake ->
                val server = ElectrumServer("localhost", trust, 100, fake.port)
                assertFailsWith<ElectrumError.Transport> { ElectrumConnection.open(server, 5_000, 5_000) }
                assertTrue(fake.lineSizes.isEmpty())
            }
        }
    }

    @Test
    fun aTrustedCertificateForAnotherHostIsRefusedBeforeAnyRequestIsSent(): Unit = runBlocking {
        fun trusts(identity: TestIdentity) = listOf(Trust.Authority, Trust.Pinned(identity.spkiSha256))
        // The control: a trusted certificate that names the host connects, so below it is the name that is refused and not the authority or the key.
        for (trust in trusts(identity)) {
            FakeElectrum(identity, answer = ::echo).use { fake ->
                ElectrumConnection.open(ElectrumServer("localhost", trust, 100, fake.port), 5_000, 5_000).close()
            }
        }
        val otherHost = TestIdentities.otherHost
        otherHost.trustAsAuthority().use {
            for (trust in trusts(otherHost)) {
                FakeElectrum(otherHost, answer = ::echo).use { fake ->
                    val server = ElectrumServer("localhost", trust, 100, fake.port)
                    assertFailsWith<ElectrumError.Transport> { ElectrumConnection.open(server, 5_000, 5_000) }
                    assertTrue(fake.lineSizes.isEmpty())
                }
            }
        }
    }
}
