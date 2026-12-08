package app.lumio.btc

import app.lensly.core.btc.BtcNetwork
import app.lumio.data.provider.Http
import app.lumio.withOverrides
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * The Ordinals indexer, with a local MockWebServer: an output is marked when the answer names an inscription or a rune, plain only when a
 * well-formed answer names neither, and unchecked in every other case.
 */
class OrdIndexerTest {
    private val ord = MockWebServer()
    private val txid = "ab".repeat(32)

    @Before
    fun start() {
        ord.start()
    }

    @After
    fun stop() {
        ord.close()
    }

    private fun indexer(budgetMs: Long = INDEXER_BUDGET_MS): OrdIndexer = OrdIndexer(Http(OkHttpClient()), ord.url("/ord"), budgetMs)

    private fun answer(body: String): MockResponse = MockResponse.Builder().body(body).setHeader("Content-Type", "application/json").build()

    @Test
    fun anInscriptionOrARuneOnTheOutputMarksIt() = runBlocking<Unit> {
        ord.enqueue(answer("""{"inscriptions":["${txid}i0"],"runes":{}}"""))
        ord.enqueue(answer("""{"inscriptions":[],"runes":{"DOG":{"amount":"1"}}}"""))
        ord.enqueue(answer("""{"inscriptions":[],"runes":[{"name":"DOG"}]}"""))

        assertEquals(mapOf((txid to 0) to OrdState.MARKED), indexer().states(listOf(txid to 0)))
        assertEquals(mapOf((txid to 1) to OrdState.MARKED), indexer().states(listOf(txid to 1)))
        assertEquals(mapOf((txid to 2) to OrdState.MARKED), indexer().states(listOf(txid to 2)))
    }

    @Test
    fun eachOutputIsAskedForAtItsOwnPathWithJsonAccepted() = runBlocking<Unit> {
        ord.enqueue(answer("""{"indexed":true,"inscriptions":[],"runes":{}}"""))

        indexer().states(listOf(txid to 3))

        val asked = ord.takeRequest()
        assertEquals("/ord/output/$txid:3", asked.target)
        assertEquals("application/json", asked.headers["Accept"])
    }

    @Test
    fun anOutputWithNoInscriptionAndNoRuneIsPlain() = runBlocking<Unit> {
        ord.enqueue(answer("""{"indexed":true,"inscriptions":[],"runes":{}}"""))
        ord.enqueue(answer("""{"indexed":true,"inscriptions":[],"runes":[]}"""))

        assertEquals(mapOf((txid to 0) to OrdState.PLAIN), indexer().states(listOf(txid to 0)))
        assertEquals(mapOf((txid to 1) to OrdState.PLAIN), indexer().states(listOf(txid to 1)))
    }

    @Test
    fun anAnswerThatDoesNotSayTheOutputIsIndexedLeavesItUncheckedNeverPlain() = runBlocking<Unit> {
        // ord answers "indexed":false with empty fields for an output it has not read yet; empty there does not mean plain. An answer that does
        // not say "indexed":true (false, a string, null or no field) is unchecked.
        ord.enqueue(answer("""{"indexed":false,"inscriptions":[],"runes":{}}"""))
        ord.enqueue(answer("""{"indexed":"true","inscriptions":[],"runes":{}}"""))
        ord.enqueue(answer("""{"indexed":null,"inscriptions":[],"runes":{}}"""))
        ord.enqueue(answer("""{"inscriptions":[],"runes":{}}"""))

        assertEquals(mapOf((txid to 0) to OrdState.UNCHECKED), indexer().states(listOf(txid to 0)))
        assertEquals(mapOf((txid to 1) to OrdState.UNCHECKED), indexer().states(listOf(txid to 1)))
        assertEquals(mapOf((txid to 2) to OrdState.UNCHECKED), indexer().states(listOf(txid to 2)))
        assertEquals(mapOf((txid to 3) to OrdState.UNCHECKED), indexer().states(listOf(txid to 3)))
        assertEquals(OrdState.PLAIN, answerState("""{"indexed":true,"inscriptions":[],"runes":{}}"""))
        assertEquals(OrdState.MARKED, answerState("""{"indexed":false,"inscriptions":["${txid}i0"],"runes":{}}"""))
    }

    @Test
    fun aLookupThatRunsPastTheBudgetLeavesItsOutputUnchecked() = runBlocking<Unit> {
        // The headers arrive at once and the body only after 2 seconds, so the lookup is still waiting when the 300 ms budget ends. The delay stays
        // short, so the mock server can shut down in its teardown.
        ord.enqueue(answer("""{"inscriptions":["${txid}i0"],"runes":{}}""").newBuilder().bodyDelay(2, TimeUnit.SECONDS).build())
        val started = System.nanoTime()

        assertEquals(mapOf((txid to 0) to OrdState.UNCHECKED), indexer(budgetMs = 300L).states(listOf(txid to 0)))
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 5_000L)
    }

    @Test
    fun aMalformedOrUnexpectedAnswerLeavesItsOutputUnchecked() = runBlocking<Unit> {
        val answers = listOf(
            "not json",
            "",
            "[]",
            "{}",
            """{"inscriptions":"$txid","runes":{}}""",
            """{"inscriptions":[],"runes":"DOG"}""",
            """{"inscriptions":null,"runes":null}""",
            """{"inscriptions":[]}""",
            """{"runes":{}}""",
            """{"inscriptions":[],"runes":null}""",
            """{"inscriptions":null,"runes":{}}""",
        )
        for (body in answers) {
            ord.enqueue(answer(body))
            assertEquals(mapOf((txid to 0) to OrdState.UNCHECKED), indexer().states(listOf(txid to 0)), body)
        }
    }

    @Test
    fun aMalformedInscriptionsFieldDoesNotHideARune() = runBlocking<Unit> {
        ord.enqueue(answer("""{"inscriptions":null,"runes":{"DOG":{}}}"""))
        ord.enqueue(answer("""{"inscriptions":"$txid","runes":{"DOG":{}}}"""))

        assertEquals(mapOf((txid to 0) to OrdState.MARKED), indexer().states(listOf(txid to 0)))
        assertEquals(mapOf((txid to 1) to OrdState.MARKED), indexer().states(listOf(txid to 1)))
    }

    @Test
    fun aMalformedRunesFieldDoesNotHideAnInscription() = runBlocking<Unit> {
        ord.enqueue(answer("""{"inscriptions":["${txid}i0"],"runes":"DOG"}"""))
        ord.enqueue(answer("""{"inscriptions":["${txid}i0"],"runes":null}"""))

        assertEquals(mapOf((txid to 0) to OrdState.MARKED), indexer().states(listOf(txid to 0)))
        assertEquals(mapOf((txid to 1) to OrdState.MARKED), indexer().states(listOf(txid to 1)))
    }

    @Test
    fun anAnswerNestedTooDeepLeavesItsOutputUncheckedAndUnparsed() = runBlocking<Unit> {
        // An inscription behind 100,000 levels of arrays. Parsing it would overflow the stack, so it is refused before the parse.
        val depth = 100_000
        ord.enqueue(answer("""{"inscriptions":[${"[".repeat(depth)}${"]".repeat(depth)}]}"""))

        assertEquals(mapOf((txid to 0) to OrdState.UNCHECKED), indexer().states(listOf(txid to 0)))
    }

    @Test
    fun aBracketInsideAStringDoesNotCountTowardTheDepth() {
        assertEquals(OrdState.MARKED, answerState("""{"inscriptions":[{"note":"${"[".repeat(100)}\"]"}]}"""))
    }

    @Test
    fun aServerErrorLeavesItsOutputUnchecked() = runBlocking<Unit> {
        ord.enqueue(MockResponse.Builder().code(500).build())
        ord.enqueue(MockResponse.Builder().code(404).build())

        assertEquals(mapOf((txid to 0) to OrdState.UNCHECKED), indexer().states(listOf(txid to 0)))
        assertEquals(mapOf((txid to 1) to OrdState.UNCHECKED), indexer().states(listOf(txid to 1)))
    }

    @Test
    fun aConnectionFailureLeavesItsOutputUnchecked() = runBlocking<Unit> {
        val gone = indexer()
        ord.close()

        assertEquals(mapOf((txid to 0) to OrdState.UNCHECKED), gone.states(listOf(txid to 0)))
    }

    @Test
    fun anOutputWhoseIdIsNotATransactionIdIsUnchecked() = runBlocking<Unit> {
        assertEquals(mapOf(("../admin" to 0) to OrdState.UNCHECKED), indexer().states(listOf("../admin" to 0)))
        assertEquals(0, ord.requestCount)
    }

    @Test
    fun theIndexerIsOffUnlessTheOwnerSetsAServer() {
        assertNull(indexerOf(emptyMap(), Http(OkHttpClient())))

        val set = withIndexerUrl(emptyMap(), "https://ord.example.org")
        assertEquals("https://ord.example.org", indexerUrlOf(set))
        assertTrue(indexerOf(set, Http(OkHttpClient())) != null)
        assertNull(indexerUrlOf(withIndexerUrl(set, null)))
    }

    @Test
    fun anIndexerThatIsNotHttpsIsNeverUsed() {
        assertNull(indexerOf(withIndexerUrl(emptyMap(), "http://ord.example.org"), Http(OkHttpClient())))
    }

    @Test
    fun savingTheEsploraServersKeepsTheIndexer() {
        val set = withIndexerUrl(emptyMap(), "https://ord.example.org")

        val saved = withOverrides(set, mapOf(BtcNetwork.MAINNET to "https://node.example.org/api"))

        assertEquals("https://ord.example.org", indexerUrlOf(saved))
        assertEquals(2, saved.size)
    }
}
