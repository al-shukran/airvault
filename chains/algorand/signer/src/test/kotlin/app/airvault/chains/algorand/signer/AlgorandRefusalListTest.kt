package app.airvault.chains.algorand.signer

import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.AlgorandNetwork
import app.airvault.core.signer.ParseOutcome
import app.lensly.core.parse.DECODE_TIME_UP
import app.lensly.core.parse.DecodeClock
import app.lensly.core.parse.ParserLimits
import app.lensly.core.ur.Cbor
import app.lensly.core.ur.PathStep
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The sentence a reader refusal shows when its own text is not a fixed sentence of the closed list (#2021). */
private const val FALLBACK = "This request holds data that is not valid, or that is in a form Lensly does not read."

/** The key of account 0, which [payment] sends from. */
internal val ALGO_SENDER = ByteArray(32) { 7 }

private val ALGO_PATH = listOf(PathStep(44, true), PathStep(283, true), PathStep(0, true), PathStep(0, false), PathStep(0, false))

/** A msgpack value as canonical msgpack writes it. */
internal sealed interface Pack {
    class UInt(val value: Long) : Pack
    class Bin(val bytes: ByteArray) : Pack
    class Str(val text: String) : Pack
}

/** The canonical msgpack of a transaction with [fields]: keys in byte order, each value in its shortest form. */
internal fun canonicalTxn(fields: Map<String, Pack>): ByteArray {
    val out = ByteArrayOutputStream()
    val sorted = fields.toSortedMap()
    out.write(0x80 or sorted.size)
    for ((key, value) in sorted) {
        out.write(0xa0 or key.length)
        out.write(key.encodeToByteArray())
        when (value) {
            is Pack.UInt -> when {
                value.value < 0x80 -> out.write(value.value.toInt())
                value.value <= 0xff -> { out.write(0xcc); out.write(value.value.toInt()) }
                value.value <= 0xffff -> { out.write(0xcd); out.write((value.value shr 8).toInt()); out.write(value.value.toInt() and 0xff) }
                else -> { out.write(0xce); for (shift in listOf(24, 16, 8, 0)) out.write(((value.value shr shift) and 0xff).toInt()) }
            }
            is Pack.Bin -> { out.write(0xc4); out.write(value.bytes.size); out.write(value.bytes) }
            is Pack.Str -> { val bytes = value.text.encodeToByteArray(); out.write(0xa0 or bytes.size); out.write(bytes) }
        }
    }
    return out.toByteArray()
}

/** The fields of a testnet payment of 1.5 ALGO from [ALGO_SENDER], valid from round 100 to round 200. */
internal fun paymentFields(): Map<String, Pack> = mapOf(
    "amt" to Pack.UInt(1_500_000),
    "fee" to Pack.UInt(1_000),
    "fv" to Pack.UInt(100),
    "gen" to Pack.Str(AlgorandNetwork.TESTNET.genesisId),
    "gh" to Pack.Bin(AlgorandNetwork.TESTNET.genesisHash),
    "lv" to Pack.UInt(200),
    "rcv" to Pack.Bin(ByteArray(32) { 9 }),
    "snd" to Pack.Bin(ALGO_SENDER),
    "type" to Pack.Str("pay"),
)

/** An algo-sign-request on account 0 of m/44'/283'/0'/0/0 for the transaction [signData]. */
internal fun algoRequestCbor(signData: ByteArray): ByteArray {
    val components = ALGO_PATH.flatMap { listOf(Cbor.Uint(it.index.toLong()), Cbor.Bool(it.hardened)) }
    val keypath = Cbor.Tagged(304, Cbor.Dict(listOf(Cbor.Uint(1L) to Cbor.Arr(components), Cbor.Uint(2L) to Cbor.Uint(0x12121212L))))
    return Cbor.encode(
        Cbor.Dict(
            listOf(
                Cbor.Uint(1L) to Cbor.Tagged(37, Cbor.Bytes(ByteArray(16) { 0x11 })),
                Cbor.Uint(2L) to Cbor.Bytes(signData),
                Cbor.Uint(3L) to keypath,
                Cbor.Uint(4L) to Cbor.Text(""),
                Cbor.Uint(5L) to Cbor.Text("lumio"),
                Cbor.Uint(6L) to Cbor.Uint(1L),
            ),
        ),
    )
}

/**
 * The reason Lensly shows for [payload] read through the real path: the parser, then the check the review is built from, against the wallet
 * key [ALGO_SENDER]. Null when the check accepts it.
 */
internal fun algorandRefusalOf(payload: ByteArray): String? {
    when (val outcome = AlgorandRequestParser.parse(AlgoSignRequest.UR_TYPE, payload, ParserLimits())) {
        is ParseOutcome.Refused -> return outcome.reason
        is ParseOutcome.Parsed -> Unit
    }
    val request = (AlgoSignRequest.decode(payload) as AlgoSignRequest.Result.Ok).request
    return (AlgorandRequestCheck.check(request, listOf(ALGO_SENDER)) as? AlgorandRequestCheck.Result.Refused)?.reason
}

/**
 * [base] changed by seed [seed]: a byte flipped, a byte set, the bytes cut short, or random bytes added. The changes stand for a damaged or
 * crafted scan, so each refusal they lead to must be a member of the closed list.
 */
internal fun mutated(base: ByteArray, seed: Int): ByteArray {
    val random = java.util.Random(seed.toLong())
    if (base.isEmpty()) return ByteArray(1 + random.nextInt(8)).also(random::nextBytes)
    return when (seed % 4) {
        0 -> base.copyOf().also { val at = random.nextInt(it.size); it[at] = (it[at].toInt() xor (1 shl random.nextInt(8))).toByte() }
        1 -> base.copyOf().also { it[random.nextInt(it.size)] = random.nextInt(256).toByte() }
        2 -> base.copyOf(random.nextInt(base.size))
        else -> base + ByteArray(1 + random.nextInt(16)).also(random::nextBytes)
    }
}

/** Runs [block] with the decode clock moving 2 s at each read, so every decode runs past its time budget, then gives the clock back. */
private fun <T> withMovingClock(block: () -> T): T {
    val saved = DecodeClock.nanoTime
    var t = 0L
    DecodeClock.nanoTime = { t += 2_000_000_000L; t }
    try {
        return block()
    } finally {
        DecodeClock.nanoTime = saved
    }
}

/** Runs [block] with the decode clock still, so no decode runs past its time budget on a loaded runner, then gives the clock back. */
private fun <T> withStillClock(block: () -> T): T {
    val saved = DecodeClock.nanoTime
    DecodeClock.nanoTime = { 0L }
    try {
        return block()
    } finally {
        DecodeClock.nanoTime = saved
    }
}

class AlgorandRefusalListTest {
    private fun refusalOf(fields: Map<String, Pack>): String = assertNotNull(algorandRefusalOf(algoRequestCbor(canonicalTxn(fields))))

    /** The decoder read the transaction and refused it on a rule, so its released sentence stays: no false "could not be read". */
    @Test
    fun aTransactionTypeLenslyDoesNotSupportKeepsItsSentence() {
        assertEquals("This transaction type is not supported.", refusalOf(paymentFields() + ("type" to Pack.Str("keyreg"))))
    }

    @Test
    fun aFieldItsTypeDoesNotUseKeepsItsSentence() {
        assertEquals("This transaction has a field its type does not use.", refusalOf(paymentFields() + ("xaid" to Pack.UInt(31_566_704))))
    }

    /** The decoder's own text names both rounds the sender wrote, so the refusal is the sentence of the rule (#2021). */
    @Test
    fun aFirstValidRoundAfterTheLastIsRefusedWithNeitherRound() {
        val reason = refusalOf(paymentFields() + ("fv" to Pack.UInt(987_654_321)) + ("lv" to Pack.UInt(5)))

        assertEquals("The first valid round is after the last valid round.", reason)
        assertFalse(reason.contains("987654321") || reason.contains("5"), reason)
    }

    @Test
    fun aTransactionCutShortIsRefusedWithTheFallbackSentence() {
        val whole = canonicalTxn(paymentFields())

        assertEquals(FALLBACK, assertNotNull(algorandRefusalOf(algoRequestCbor(whole.copyOf(whole.size - 1)))))
    }

    /** The control: the well-formed payment is accepted. */
    @Test
    fun aWellFormedPaymentIsNotRefused() {
        assertEquals(null, algorandRefusalOf(algoRequestCbor(canonicalTxn(paymentFields()))))
    }

    /**
     * A valid request whose reading runs past the time budget is refused with the time sentence, not the fallback, which would call valid data
     * invalid (#2021). With the clock still, the same request is read.
     */
    @Test
    fun aRequestWhoseReadingRunsOutOfTimeIsRefusedWithTheTimeSentence() {
        val payload = algoRequestCbor(canonicalTxn(paymentFields()))

        assertEquals(DECODE_TIME_UP, withMovingClock { algorandRefusalOf(payload) })
        assertEquals(null, withStillClock { algorandRefusalOf(payload) })
    }

    /** The time sentence is a member of the list, so a path that maps a reason twice (the signer's decode, then its sign) shows it unchanged. */
    @Test
    fun theTimeSentenceIsShownUnchanged() {
        assertEquals(DECODE_TIME_UP, AlgorandRefusals.shown(DECODE_TIME_UP))
    }

    /** Seeded changes to a well-formed request, through the parser and the check: every refusal is a member of the list. */
    @Test
    fun everyRefusalOfAChangedRequestIsAMemberOfTheList() {
        val signData = canonicalTxn(paymentFields())
        var refused = 0
        var cases = 0
        // The clock is still for the whole run, so no reason is a time-up of a loaded runner.
        withStillClock {
            for (seed in 0 until 400) {
                // Half the cases change the transaction, the other half the whole request.
                val payload = if (seed % 8 < 4) algoRequestCbor(mutated(signData, seed)) else mutated(algoRequestCbor(signData), seed)
                val reason = try {
                    algorandRefusalOf(payload)
                } catch (e: RuntimeException) {
                    // The app answers a throw with its own fixed sentence; no reader text reaches it.
                    continue
                }
                cases++
                if (reason != null) {
                    refused++
                    assertTrue(reason in AlgorandRefusals.LIST, "seed $seed: $reason")
                    assertNotEquals(DECODE_TIME_UP, reason, "seed $seed")
                }
            }
        }
        println("Algorand seeded changes: $cases cases, $refused refused")
        assertTrue(cases >= 200 && refused >= 100, "$cases cases, $refused refused")
    }
}
