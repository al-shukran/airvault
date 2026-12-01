package app.lensly.core.registry

import app.airvault.core.islands.Islands
import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The router ledger the steps read (FS-660 P3-2). The island answers the questions the steps ask of their router log. This file checks
 * those answers against the held map the steps kept before the island ([ReferenceLedger]), on seeded random calls of the steps' own router
 * methods, so a change that moves an amount on either side shows here.
 */
class RouterLedgerDifferentialTest {
    private val network = requireNotNull(STEP_REGISTRY.network(1))
    private val contract = "0x66a9893cc07d91d95644aedd05d03f95e1dba8af"

    /** The tokens the random calls move: the native coin and four registered tokens. */
    private val tokens = listOf(NATIVE_COIN, USDC, WETH, USDT, LINK)

    /** The amounts the reports are asked about: none, one, 2^255 and the largest uint256. */
    private val probes = listOf(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE.shiftLeft(255), MAX_UINT256)

    @Test
    fun theRouterLogAnswersLikeTheHeldMapForTwentyThousandSeededCalls() {
        val random = Random(660)
        repeat(20_000) { round ->
            val sent = if (random.nextBoolean()) randomAmount(random) else BigInteger.ZERO
            val call = StepCall(STEP_REGISTRY, network, contract, SIGNER, sent, emptyList())
            call.keepSent()
            val reference = ReferenceLedger(sent)
            assertSameLedger(call, reference, "round $round before any step")
            repeat(random.nextInt(0, 9)) { step ->
                val action = random.nextInt(ACTIONS)
                act(random, call, reference, action)
                assertSameLedger(call, reference, "round $round step $step action $action")
            }
        }
    }

    @Test
    fun aNinthDistinctTokenInTheRouterOverflowsTheLogAndAnEighthDoesNot() {
        val eight = StepCall(STEP_REGISTRY, network, contract, SIGNER, BigInteger.ZERO, emptyList())
        repeat(8) { eight.keepInRouter(distinctToken(it), ADDRESS_THIS) }
        assertEquals(0, eight.router.report(distinctToken(0)) and RouterLog.OVERFLOW)

        val nine = StepCall(STEP_REGISTRY, network, contract, SIGNER, BigInteger.ZERO, emptyList())
        repeat(9) { nine.keepInRouter(distinctToken(it), ADDRESS_THIS) }
        assertEquals(RouterLog.OVERFLOW, nine.router.report(distinctToken(0)) and RouterLog.OVERFLOW)
    }

    @Test
    fun theIslandSumsExactlyAndRefusesASumThatWraps() {
        assertTrue(Islands.routerSumsTo(listOf(BigInteger.ONE, BigInteger.TWO).toUint256Words(), BigInteger.valueOf(3).toUint256()))
        assertFalse(Islands.routerSumsTo(listOf(MAX_UINT256, BigInteger.TWO).toUint256Words(), BigInteger.ONE.toUint256()))
        assertTrue(Islands.routerSumsTo(emptyList<BigInteger>().toUint256Words(), BigInteger.ZERO.toUint256()))
    }

    @Test
    fun anAmountIsItsThirtyTwoBigEndianBytes() {
        assertContentEquals(ByteArray(32), BigInteger.ZERO.toUint256())
        assertContentEquals(ByteArray(32).also { it[31] = 1 }, BigInteger.ONE.toUint256())
        // 2^255 has 33 bytes with a sign byte first, and its word is the 32 bytes after that byte.
        assertContentEquals(ByteArray(32).also { it[0] = 0x80.toByte() }, BigInteger.ONE.shiftLeft(255).toUint256())
        assertContentEquals(ByteArray(32) { 0xFF.toByte() }, MAX_UINT256.toUint256())
    }

    @Test
    fun aNegativeAmountOrOneWiderThan256BitsHasNoWord() {
        assertFailsWith<IllegalArgumentException> { BigInteger.ONE.negate().toUint256() }
        assertFailsWith<IllegalArgumentException> { BigInteger.ONE.shiftLeft(256).toUint256() }
    }

    @Test
    fun aListOfAmountsIsTheirWordsOneAfterAnother() {
        val words = listOf(BigInteger.ONE, MAX_UINT256).toUint256Words()

        assertContentEquals(BigInteger.ONE.toUint256(), words.copyOfRange(0, 32))
        assertContentEquals(MAX_UINT256.toUint256(), words.copyOfRange(32, 64))
    }

    /** Makes the router method [action] on [call] and on [reference] alike, with the same random arguments. */
    private fun act(random: Random, call: StepCall, reference: ReferenceLedger, action: Int) {
        val token = tokens.random(random)
        val recipient = if (random.nextBoolean()) ADDRESS_THIS else SIGNER
        val amount = randomAmount(random)
        when (action) {
            0 -> {
                call.keepInRouter(token, recipient)
                reference.keepInRouter(token, recipient)
            }
            1 -> {
                call.keepInRouter(token, amount, recipient)
                reference.keepInRouter(token, amount, recipient)
            }
            2 -> {
                call.takeFromRouter(token, recipient)
                reference.takeFromRouter(token, recipient)
            }
            3 -> {
                call.takeFromRouter(token, recipient, amount)
                reference.takeFromRouter(token, recipient, amount)
            }
            4 -> {
                call.spendFromRouter(token, amount)
                reference.spendFromRouter(token, amount)
            }
            5 -> {
                call.spendFromRouterIfHeld(token, amount)
                reference.spendFromRouterIfHeld(token, amount)
            }
            6 -> {
                call.spendUnknownFromRouter(token)
                reference.spendUnknownFromRouter(token)
            }
            7 -> {
                call.emptyRouterOf(token)
                reference.emptyRouterOf(token)
            }
            else -> {
                // The wrap names a token other than the native coin it wraps.
                val wrapped = tokens.drop(1).random(random)
                val strands = random.nextBoolean()
                assertEquals(reference.wrapEthInstead(wrapped, strands), call.wrapEthInstead(wrapped, strands))
            }
        }
    }

    /** The router log of [call] answers every question of [reference] the same way: presence and known amounts of each token, and leftovers. */
    private fun assertSameLedger(call: StepCall, reference: ReferenceLedger, where: String) {
        tokens.forEach { token ->
            probes.forEach { probe ->
                val bits = call.router.report(token, probe)
                assertEquals(reference.present(token), (bits and RouterLog.PRESENT) != 0, "$where: presence of $token")
                assertEquals(reference.knownAtLeast(token, probe), (bits and RouterLog.KNOWN_AT_LEAST) != 0, "$where: $probe of $token")
            }
        }
        assertEquals(0, call.router.report(NATIVE_COIN) and (RouterLog.OVERFLOW or RouterLog.MALFORMED), "$where: refused log")
        assertEquals(reference.leavesInRouter, call.leavesInRouter, "$where: leftover")
    }

    private fun randomAmount(random: Random): BigInteger = when (random.nextInt(5)) {
        0 -> BigInteger.ZERO
        1 -> BigInteger.ONE
        2 -> BigInteger.ONE.shiftLeft(255)
        3 -> MAX_UINT256
        else -> BigInteger(1, random.nextBytes(32))
    }

    /** The [index]th of nine token addresses that are none of the native coin and the router flags. */
    private fun distinctToken(index: Int): String = "0x" + "cd".repeat(19) + "%02x".format(index)

    /**
     * The held map the steps kept before the island, with the same rules: a token maps to its known amount, or to null when the amount is
     * not known, and a token with no entry is absent (StepCall.kt before FS-660 P3-2).
     */
    private class ReferenceLedger(sent: BigInteger) {
        private val held: MutableMap<String, BigInteger?> = LinkedHashMap()

        init {
            if (sent.signum() > 0) held[NATIVE_COIN] = sent
        }

        val leavesInRouter: Boolean get() = held.isNotEmpty()

        fun present(token: String): Boolean = held.containsKey(token)

        fun knownAtLeast(token: String, amount: BigInteger): Boolean {
            val known = held[token] ?: return false
            return known >= amount
        }

        fun keepInRouter(token: String, recipient: String) {
            if (recipient == ADDRESS_THIS) held[token] = null
        }

        fun keepInRouter(token: String, amount: BigInteger, recipient: String) {
            if (recipient != ADDRESS_THIS || amount.signum() == 0) return
            val known = held[token]
            if (!held.containsKey(token)) held[token] = amount else if (known != null) held[token] = known + amount
        }

        fun takeFromRouter(token: String, recipient: String, amount: BigInteger? = null) {
            if (recipient == ADDRESS_THIS) return
            if (amount == null) emptyRouterOf(token) else spendFromRouter(token, amount)
        }

        fun emptyRouterOf(token: String) {
            held -= token
        }

        fun spendFromRouter(token: String, amount: BigInteger) {
            val known = held[token] ?: return
            if (amount >= known) held -= token else held[token] = known - amount
        }

        fun spendFromRouterIfHeld(token: String, amount: BigInteger) {
            val known = held[token] ?: return
            if (known >= amount) spendFromRouter(token, amount)
        }

        fun spendUnknownFromRouter(token: String) {
            if (held.containsKey(token)) held[token] = null
        }

        fun wrapEthInstead(token: String, strands: Boolean): Boolean {
            if (!held.containsKey(NATIVE_COIN)) return false
            held[NATIVE_COIN] = null
            if (strands || held.containsKey(token)) held[token] = null
            return true
        }
    }

    private companion object {
        /** The number of router methods [act] chooses between. */
        const val ACTIONS = 9

        val MAX_UINT256: BigInteger = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)
    }
}
