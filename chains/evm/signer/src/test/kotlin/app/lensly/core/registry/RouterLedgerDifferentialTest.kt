package app.lensly.core.registry

import app.airvault.core.islands.BatchSum
import app.airvault.core.islands.Islands
import app.airvault.core.islands.RouterReport
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import kotlin.random.Random
import kotlin.random.asJavaRandom
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The router ledger the steps read (FS-660 P3-2). The island answers the questions the steps ask of their router log. This file checks
 * those answers against the held map the steps kept before the island ([ReferenceLedger]), on seeded random router ops appended to a
 * standalone [OpLog], one op per action, the op each router effect appends. A change that moves an amount on either side shows here.
 */
class RouterLedgerDifferentialTest {
    /** The tokens the random calls move: the native coin and four registered tokens. */
    private val tokens = listOf(NATIVE_COIN, USDC, WETH, USDT, LINK)

    /** The amounts the reports are asked about: none, one, 2^255 and the largest uint256. */
    private val probes = listOf(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE.shiftLeft(255), MAX_UINT256)

    @Test
    fun theRouterLogAnswersLikeTheHeldMapForTwentyThousandSeededCalls() {
        val random = Random(660)
        repeat(20_000) { round ->
            val sent = if (random.nextBoolean()) randomAmount(random) else BigInteger.ZERO
            val log = OpLog()
            // The native coin sent with a call is one KEEP, as StepCall.keepSent appends it.
            if (sent.signum() > 0) log.append(RouterOp.KEEP, NATIVE_COIN, amount = sent)
            val reference = ReferenceLedger(sent)
            assertSameLedger(log, reference, "round $round before any step")
            repeat(random.nextInt(0, 9)) { step ->
                val action = random.nextInt(ACTIONS)
                act(random, log, reference, action)
                assertSameLedger(log, reference, "round $round step $step action $action")
            }
        }
    }

    @Test
    fun aNinthDistinctTokenInTheRouterOverflowsTheLogAndAnEighthDoesNot() {
        val eight = OpLog()
        repeat(8) { eight.append(RouterOp.KEEP_UNKNOWN, distinctToken(it)) }
        assertTrue(eight.report(distinctToken(0)) is RouterReport.Read)

        val nine = OpLog()
        repeat(9) { nine.append(RouterOp.KEEP_UNKNOWN, distinctToken(it)) }
        assertEquals(RouterReport.OVERFLOW, (nine.report(distinctToken(0)) as RouterReport.Refused).bits and RouterReport.OVERFLOW)
    }

    @Test
    fun theNativeCoinSentWithACallIsKeptInTheRouterOnceHoweverOftenKeepSentRuns() {
        val sent = BigInteger.valueOf(5)
        val call = StepCall(STEP_REGISTRY, assertNotNull(STEP_REGISTRY.network(1)), WETH, SIGNER, sent, emptyList())
        assertFalse(read(call.routerReport(NATIVE_COIN), "before keepSent").present, "nothing is kept before keepSent")

        call.keepSent()
        call.keepSent()

        // Kept twice, the router would hold 10 and know it holds at least 6.
        assertTrue(read(call.routerReport(NATIVE_COIN, sent), "kept once").knownAtLeast)
        assertFalse(read(call.routerReport(NATIVE_COIN, sent + BigInteger.ONE), "kept once").knownAtLeast)
    }

    @Test
    fun theIslandSumsExactlyAndRefusesASumThatWraps() {
        assertEquals(BatchSum.Equal, Islands.routerBatchSum(listOf(BigInteger.ONE, BigInteger.TWO).toUint256Words(), BigInteger.valueOf(3).toUint256()))
        assertEquals(BatchSum.NotEqual, Islands.routerBatchSum(listOf(MAX_UINT256, BigInteger.TWO).toUint256Words(), BigInteger.ONE.toUint256()))
        assertEquals(BatchSum.Equal, Islands.routerBatchSum(emptyList<BigInteger>().toUint256Words(), BigInteger.ZERO.toUint256()))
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

    /**
     * Appends one router op to [log] and makes the same change on [reference], with the same random arguments. Actions 0 and 1 keep in the
     * router, which the flag 0x…02 means; actions 2 and 3 pay the signer, which takes the amount out of the router.
     */
    private fun act(random: Random, log: OpLog, reference: ReferenceLedger, action: Int) {
        val token = tokens.random(random)
        val amount = randomAmount(random)
        when (action) {
            0 -> {
                log.append(RouterOp.KEEP_UNKNOWN, token)
                reference.keepInRouter(token, ADDRESS_THIS)
            }
            1 -> {
                // A keep of no amount appends nothing, as StepCall did.
                if (amount.signum() != 0) log.append(RouterOp.KEEP, token, amount = amount)
                reference.keepInRouter(token, amount, ADDRESS_THIS)
            }
            2 -> {
                log.append(RouterOp.TAKE_ALL, token)
                reference.takeFromRouter(token, SIGNER)
            }
            3 -> {
                log.append(RouterOp.SPEND, token, amount = amount)
                reference.takeFromRouter(token, SIGNER, amount)
            }
            4 -> {
                log.append(RouterOp.SPEND, token, amount = amount)
                reference.spendFromRouter(token, amount)
            }
            5 -> {
                log.append(RouterOp.SPEND_UNKNOWN, token)
                reference.spendUnknownFromRouter(token)
            }
            6 -> {
                log.append(RouterOp.TAKE_ALL, token)
                reference.emptyRouterOf(token)
            }
            7 -> {
                val overWarns = random.nextBoolean()
                log.append(RouterOp.SPEND_UP_TO, token, flag = overWarns, amount = amount)
                reference.spendUpTo(token, amount, overWarns)
            }
            8 -> {
                log.append(RouterOp.TAKE_UP_TO_ALL, token)
                reference.takeUpToAll(token)
            }
            9 -> {
                log.append(RouterOp.MAY_KEEP, token)
                reference.mayKeep(token)
            }
            10 -> {
                // StepCall appends a portion below the whole as PAY_PORTION, and the whole as TAKE_ALL (#2459).
                val portion = randomPortion(random)
                log.append(RouterOp.PAY_PORTION, token, amount = portion)
                reference.payPortion(token, portion)
            }
            else -> {
                // The wrap names a token other than the native coin it wraps. It reads whether the router holds ETH before it appends.
                val wrapped = tokens.drop(1).random(random)
                val strands = random.nextBoolean()
                val present = read(log.report(NATIVE_COIN), "before the wrap").present
                log.append(RouterOp.WRAP_ETH, wrapped, flag = strands)
                assertEquals(reference.wrapEthInstead(wrapped, strands), present)
            }
        }
    }

    /** The router log answers every question of [reference] the same way: presence and known amounts of each token, leftovers, and parts that may stay. */
    private fun assertSameLedger(log: OpLog, reference: ReferenceLedger, where: String) {
        tokens.forEach { token ->
            probes.forEach { probe ->
                val report = read(log.report(token, probe), where)
                assertEquals(reference.present(token), report.present, "$where: presence of $token")
                assertEquals(reference.knownAtLeast(token, probe), report.knownAtLeast, "$where: $probe of $token")
            }
        }
        assertEquals(reference.leavesInRouter, read(log.report(NATIVE_COIN), where).leftover, "$where: leftover")
        assertEquals(reference.mayStayInRouter, read(log.report(NATIVE_COIN), where).mayStay, "$where: may stay")
    }

    /** [report], which the island must read, not refuse. */
    private fun read(report: RouterReport, where: String): RouterReport.Read {
        assertTrue(report is RouterReport.Read, "$where: refused log $report")
        return report
    }

    /** A portion below the whole, in parts of [PORTION_WHOLE]: none, one, half, all but one part, or any. */
    private fun randomPortion(random: Random): BigInteger = when (random.nextInt(5)) {
        0 -> BigInteger.ZERO
        1 -> BigInteger.ONE
        2 -> PORTION_WHOLE.shiftRight(1)
        3 -> PORTION_WHOLE - BigInteger.ONE
        else -> BigInteger(64, random.asJavaRandom()).mod(PORTION_WHOLE)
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
     * not known, and a token with no entry is absent (StepCall.kt before FS-660 P3-2). A token in [mayStay] may hold more than its known
     * amount: the part of a swap the pool may fill in part (#2368).
     */
    private class ReferenceLedger(sent: BigInteger) {
        private val held: MutableMap<String, BigInteger?> = LinkedHashMap()
        private val mayStay: MutableSet<String> = HashSet()

        init {
            if (sent.signum() > 0) held[NATIVE_COIN] = sent
        }

        /** Whether [token] only may hold something: a part that may stay, and no known amount. */
        private fun onlyMay(token: String): Boolean = token in mayStay && held[token] == BigInteger.ZERO

        val leavesInRouter: Boolean get() = held.keys.any { !onlyMay(it) }

        val mayStayInRouter: Boolean get() = held.isNotEmpty() && !leavesInRouter

        fun present(token: String): Boolean = held.containsKey(token)

        fun knownAtLeast(token: String, amount: BigInteger): Boolean {
            val known = held[token] ?: return false
            return known >= amount
        }

        fun keepInRouter(token: String, recipient: String) {
            if (recipient == ADDRESS_THIS) unknown(token)
        }

        private fun unknown(token: String) {
            held[token] = null
            mayStay -= token
        }

        /** A step that may take all of [token]: a part of it may stay, and nothing of it surely does (#2571). */
        private fun mayEmpty(token: String) {
            held[token] = BigInteger.ZERO
            mayStay += token
        }

        /** Whether [token] is held as an amount that is not known, which a spend of [amount] may empty: any but 0 (#2571). */
        private fun mayEmptyUnknown(token: String, amount: BigInteger): Boolean =
            held.containsKey(token) && held[token] == null && amount.signum() != 0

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
            mayStay -= token
        }

        fun spendFromRouter(token: String, amount: BigInteger) {
            if (mayEmptyUnknown(token, amount)) return mayEmpty(token)
            val known = held[token] ?: return
            if (amount < known) held[token] = known - amount else if (token in mayStay) held[token] = BigInteger.ZERO else held -= token
        }

        fun spendUpTo(token: String, amount: BigInteger, overWarns: Boolean) {
            if (mayEmptyUnknown(token, amount)) return mayEmpty(token)
            val known = held[token] ?: return
            // Flagged, less than the amount stays as it is: all of it stays when the pool takes the whole amount (#2434).
            if (overWarns && known < amount) return
            held[token] = (known - amount).max(BigInteger.ZERO)
            mayStay += token
        }

        fun takeUpToAll(token: String) {
            if (!held.containsKey(token)) return
            held[token] = BigInteger.ZERO
            mayStay += token
        }

        fun mayKeep(token: String) {
            if (token !in held) held[token] = BigInteger.ZERO
            if (held[token] != null) mayStay += token
        }

        /** The router pays [portion] parts in [PORTION_WHOLE] of the known amount, rounded down, and keeps the rest (#2459). */
        fun payPortion(token: String, portion: BigInteger) {
            val known = held[token] ?: return
            spendFromRouter(token, known * portion / PORTION_WHOLE)
        }

        fun spendUnknownFromRouter(token: String) {
            if (held.containsKey(token)) mayEmpty(token)
        }

        fun wrapEthInstead(token: String, strands: Boolean): Boolean {
            if (!held.containsKey(NATIVE_COIN)) return false
            mayEmpty(NATIVE_COIN)
            if (strands || (held.containsKey(token) && !onlyMay(token))) unknown(token)
            return true
        }
    }

    /**
     * A router log in the form the island takes, as StepCall's own log writes it. That log is private to StepCall (FS-660 property 3), so
     * this test builds its own to put the island's answers next to [ReferenceLedger]'s.
     */
    private class OpLog {
        private val ids = hashMapOf(NATIVE_COIN to 0)
        private val kinds = ArrayList<Int>()
        private val tokens = ArrayList<Int>()
        private val flags = ArrayList<Int>()
        private val amounts = ByteArrayOutputStream()

        fun append(op: RouterOp, token: String, flag: Boolean = false, amount: BigInteger = BigInteger.ZERO) {
            kinds += op.code
            tokens += idOf(token)
            flags += if (flag) 1 else 0
            amounts.write(amount.toUint256())
        }

        fun report(queryToken: String, queryAmount: BigInteger = BigInteger.ZERO): RouterReport = Islands.routerLogReport(
            0,
            kinds.toIntArray(),
            tokens.toIntArray(),
            flags.toIntArray(),
            amounts.toByteArray(),
            idOf(queryToken),
            queryAmount.toUint256(),
        )

        private fun idOf(token: String): Int = ids.getOrPut(token) { ids.size }
    }

    private companion object {
        /** The number of router methods [act] chooses between. */
        const val ACTIONS = 12

        val MAX_UINT256: BigInteger = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)
    }
}
