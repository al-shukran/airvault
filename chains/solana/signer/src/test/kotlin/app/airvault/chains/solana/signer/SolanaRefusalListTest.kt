package app.airvault.chains.solana.signer

import app.airvault.core.signer.ParseOutcome
import app.lensly.core.parse.DECODE_TIME_UP
import app.lensly.core.parse.DecodeClock
import app.lensly.core.parse.ParserLimits
import app.lensly.core.ur.Cbor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The sentence a reader refusal shows when its own text is not a fixed sentence of the closed list (#2021). */
private const val FALLBACK = "This request holds data that is not valid, or that is in a form Lensly does not read."

/** The key of account 0 that [legacyTransfer] names as its fee payer and signer. */
internal val SIGNER_KEY = ByteArray(32) { 7 }

/** A sol-sign-request on account 0 of 44'/501'/0' for [signData] of [signType]: 1 a transaction, 2 a message. */
internal fun solRequestCbor(signData: ByteArray, signType: Long = 1L): ByteArray {
    val components = listOf(44L, 501L, 0L).flatMap { listOf(Cbor.Uint(it), Cbor.Bool(true)) }
    val keypath = Cbor.Tagged(304, Cbor.Dict(listOf(Cbor.Uint(1L) to Cbor.Arr(components), Cbor.Uint(2L) to Cbor.Uint(0x12121212L))))
    return Cbor.encode(
        Cbor.Dict(
            listOf(
                Cbor.Uint(1L) to Cbor.Tagged(37, Cbor.Bytes(ByteArray(16) { 0x11 })),
                Cbor.Uint(2L) to Cbor.Bytes(signData),
                Cbor.Uint(3L) to keypath,
                Cbor.Uint(5L) to Cbor.Text("solflare"),
                Cbor.Uint(6L) to Cbor.Uint(signType),
            ),
        ),
    )
}

/**
 * The reason Lensly shows for [payload] read through the real path: the parser, then the check the review is built from, against the wallet
 * key [SIGNER_KEY]. Null when the check accepts it.
 */
internal fun solanaRefusalOf(payload: ByteArray): String? {
    when (val outcome = SolanaRequestParser.parse(SolSignRequest.UR_TYPE, payload, ParserLimits())) {
        is ParseOutcome.Refused -> return outcome.reason
        is ParseOutcome.Parsed -> Unit
    }
    val request = (SolSignRequest.decode(payload) as SolSignRequest.Result.Ok).request
    return (SolanaRequestCheck.check(request, listOf(SIGNER_KEY)) as? SolanaRequestCheck.Result.Refused)?.reason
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

/** A legacy transfer of 0.001 SOL from [SIGNER_KEY] to a static key, through the System Program: a message the check accepts. */
internal fun legacyTransfer(): ByteArray {
    val lamports = ByteArray(8).also { bytes -> for (i in 0 until 8) bytes[i] = ((1_000_000L shr (8 * i)) and 0xff).toByte() }
    return byteArrayOf(1, 0, 1, 3) + SIGNER_KEY + ByteArray(32) { 9 } + ByteArray(32) + ByteArray(32) { 5 } +
        byteArrayOf(1, 2, 2, 0, 1, 12, 2, 0, 0, 0) + lamports
}

/** A version 0 off-chain message "hello" in restricted ASCII, signed by [SIGNER_KEY] alone: a message the check accepts. */
internal fun offchainHello(): ByteArray {
    val text = "hello".toByteArray()
    return byteArrayOf(0xff.toByte()) + "solana offchain".toByteArray() + byteArrayOf(0) + ByteArray(32) + byteArrayOf(0, 1) + SIGNER_KEY +
        byteArrayOf(text.size.toByte(), 0) + text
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

class SolanaRefusalListTest {
    @Test
    fun aMessageVersionLenslyDoesNotReadIsRefusedWithItsOwnSentence() {
        val reason = assertNotNull(solanaRefusalOf(solRequestCbor(byteArrayOf(0xFF.toByte()))))

        assertEquals("This Solana message has a version Lensly does not read.", reason)
    }

    @Test
    fun aMessageAboveTheSizeLimitIsRefusedWithTheLimitOnly() {
        val reason = assertNotNull(solanaRefusalOf(solRequestCbor(ByteArray(1233) { 1 })))

        assertEquals("The Solana message is larger than 1232 bytes.", reason)
    }

    /** The reader's own text names the index and the account count the sender wrote, so the fallback sentence is shown (#2021). */
    @Test
    fun anAccountIndexOutOfRangeIsRefusedWithTheFallbackSentence() {
        val message = byteArrayOf(1, 0, 0, 2) + ByteArray(64) { 7 } + ByteArray(32) { 9 } + byteArrayOf(1, 1, 1, 200.toByte(), 0)

        val reason = assertNotNull(solanaRefusalOf(solRequestCbor(message)))

        assertEquals(FALLBACK, reason)
        assertFalse(reason.contains("200"), reason)
    }

    /** The controls: the well-formed transfer and message are accepted. */
    @Test
    fun aWellFormedTransferAndMessageAreNotRefused() {
        assertEquals(null, solanaRefusalOf(solRequestCbor(legacyTransfer())))
        assertEquals(null, solanaRefusalOf(solRequestCbor(offchainHello(), signType = 2L)))
    }

    /**
     * A valid request whose reading runs past the time budget is refused with the time sentence, not the fallback, which would call valid data
     * invalid (#2021). With the clock still, the same request is read.
     */
    @Test
    fun aRequestWhoseReadingRunsOutOfTimeIsRefusedWithTheTimeSentence() {
        val payload = solRequestCbor(legacyTransfer())

        assertEquals(DECODE_TIME_UP, withMovingClock { solanaRefusalOf(payload) })
        assertEquals(null, withStillClock { solanaRefusalOf(payload) })
    }

    /** The time sentence is a member of the list, so a path that maps a reason twice (the signer's decode, then its sign) shows it unchanged. */
    @Test
    fun theTimeSentenceIsShownUnchanged() {
        assertEquals(DECODE_TIME_UP, SolanaRefusals.shown(DECODE_TIME_UP))
    }

    /** Seeded changes to well-formed requests, through the parser and the check: every refusal is a member of the list. */
    @Test
    fun everyRefusalOfAChangedRequestIsAMemberOfTheList() {
        val bases = listOf(legacyTransfer() to 1L, offchainHello() to 2L)
        var refused = 0
        var cases = 0
        // The clock is still for the whole run, so no reason is a time-up of a loaded runner.
        withStillClock {
            for (seed in 0 until 400) {
                val (signData, type) = bases[seed % bases.size]
                // Half the cases change the data to sign, the other half the whole request.
                val payload = if (seed % 8 < 4) solRequestCbor(mutated(signData, seed), type) else mutated(solRequestCbor(signData, type), seed)
                val reason = try {
                    solanaRefusalOf(payload)
                } catch (e: RuntimeException) {
                    // The app answers a throw with its own fixed sentence; no reader text reaches it.
                    continue
                }
                cases++
                if (reason != null) {
                    refused++
                    assertTrue(reason in SolanaRefusals.LIST, "seed $seed: $reason")
                    assertNotEquals(DECODE_TIME_UP, reason, "seed $seed")
                }
            }
        }
        println("Solana seeded changes: $cases cases, $refused refused")
        assertTrue(cases >= 200 && refused >= 100, "$cases cases, $refused refused")
    }
}
