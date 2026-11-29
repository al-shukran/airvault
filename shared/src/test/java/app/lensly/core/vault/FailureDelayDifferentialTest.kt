package app.lensly.core.vault

import org.junit.Test
import kotlin.random.Random
import kotlin.test.assertEquals

/**
 * The island against a Kotlin reference, over seeded random inputs. The reference is written from the threat model in FailureDelay.kt
 * (threats 4 to 9, and the learning week of item 16), and it saturates its own sums and differences. It shares no code with
 * islands/src/delay.rs, so an agreement is a check of the port, not of the arithmetic written twice.
 */
class FailureDelayDifferentialTest {

    @Test
    fun theWaitServedTimeAndRemainingWaitAgreeWithTheReference() {
        val random = Random(SEED)
        repeat(CASES) { case ->
            val state = randomState(random)
            val clock = FakeClock(wall = randomLong(random), elapsed = randomLong(random))
            val bootCount = optionalInt(random)
            val vaultCreatedWallMs = randomLong(random)
            val configured = randomCap(random)
            val expected = Reference.decide(state, clock.wallMillis(), clock.elapsedMillis(), bootCount, vaultCreatedWallMs, configured)

            val delay = FailureDelay(vaultCreatedWallMs, configured)
            assertEquals(expected.wait, delay.waitFor(state, clock, bootCount), "wait, case $case")
            assertEquals(expected.elapsed, FailureDelay.elapsedSinceFailure(state, clock, bootCount), "served time, case $case")
            assertEquals(expected.remaining, delay.remainingMs(state, clock, bootCount), "remaining, case $case")
            assertEquals(expected.remaining > 0, delay.isBlocked(state, clock, bootCount), "blocked, case $case")
        }
    }

    @Test
    fun theCapAndTheDelayAfterFailuresAgreeWithTheReference() {
        val random = Random(SEED)
        repeat(CASES) { case ->
            val failures = if (random.nextInt(4) == 0) randomInt(random) else random.nextInt(-2, 70)
            val learningWeek = random.nextBoolean()
            val configured = randomCap(random)
            val delay = FailureDelay(vaultCreatedWallMs = 0L, configuredCapMs = configured)
            assertEquals(Reference.capMs(learningWeek, configured), delay.capMs(learningWeek), "cap, case $case")
            assertEquals(
                Reference.delayFor(failures, learningWeek, configured),
                delay.delayFor(failures, learningWeek),
                "delay after $failures failures, case $case",
            )
        }
    }

    /**
     * The review's case of issue #1853, as a fixed example of the reference and the island: the restart is shown by the saved failure, so the
     * owner's 60 s cap applies whatever the boot count reads.
     */
    @Test
    fun theReviewsRestartCaseGivesTheOwnersCap() {
        val state = FailureState(
            seq = 1,
            failures = 4,
            lastFailureWallMs = 1_000_000L,
            lastFailureElapsedMs = 3_000L,
            bootCount = 4,
            createdElapsedMs = 1_000L,
            createdBootCount = 4,
        )
        val clock = FakeClock(wall = 1_001_000L, elapsed = 2_000L)
        val expected = Reference.decide(state, clock.wallMillis(), clock.elapsedMillis(), 4, 0L, 60_000L)
        assertEquals(60_000L, expected.wait, "the reference")
        val delay = FailureDelay(0L, 60_000L)
        assertEquals(expected.wait, delay.waitFor(state, clock, 4), "the island's wait")
        assertEquals(expected.remaining, delay.remainingMs(state, clock, 4), "the island's remaining wait")
    }

    /** The rules of the failure delay, written from the threat model with saturating sums and differences. */
    private object Reference {
        class Decision(val wait: Long, val elapsed: Long, val remaining: Long)

        fun decide(state: FailureState, nowWall: Long, nowElapsed: Long, nowBoot: Int?, vaultWall: Long, configured: Long): Decision {
            val wait = wait(state, nowWall, nowElapsed, nowBoot, vaultWall, configured)
            val elapsed = elapsed(state, nowWall, nowElapsed, nowBoot)
            val remaining = if (wait > 0 && elapsed < wait) minOf(satSub(wait, elapsed), wait) else 0L
            return Decision(wait, elapsed, remaining)
        }

        /** A count below the one saved with the state: no reboot does that (threat 9). */
        private fun wentDown(state: FailureState, nowBoot: Int?): Boolean {
            val saved = state.bootCount ?: return false
            return nowBoot != null && nowBoot < saved
        }

        /** A reboot that the saved failure shows: the monotonic reading is below the time saved with the last failure (threat 4). */
        private fun rebooted(state: FailureState, nowElapsed: Long): Boolean =
            nowElapsed < satAdd(state.lastFailureElapsedMs, state.elapsedAtSave)

        /**
         * The learning week runs only on the creation count, inside the week, with the wall clock not before the vault, and never after a drop
         * or after a reboot that the saved failure shows (issue #1853).
         */
        private fun learningWeek(state: FailureState, nowWall: Long, nowElapsed: Long, nowBoot: Int?, vaultWall: Long): Boolean {
            val created = state.createdElapsedMs ?: return false
            val createdBoot = state.createdBootCount ?: return false
            if (rebooted(state, nowElapsed) || wentDown(state, nowBoot) || nowBoot != createdBoot) return false
            val age = satSub(nowElapsed, created)
            return age >= 0 && age < FailureDelay.LEARNING_PERIOD_MS && nowWall >= vaultWall
        }

        private fun wait(state: FailureState, nowWall: Long, nowElapsed: Long, nowBoot: Int?, vaultWall: Long, configured: Long): Long =
            when {
                state.fullCapWait || wentDown(state, nowBoot) -> configured
                state.failures <= 0 -> 0L
                else -> delayFor(state.failures, learningWeek(state, nowWall, nowElapsed, nowBoot, vaultWall), configured)
            }

        fun capMs(learningWeek: Boolean, configured: Long): Long = if (learningWeek) minOf(FailureDelay.LEARNING_CAP_MS, configured) else configured

        fun delayFor(failures: Int, learningWeek: Boolean, configured: Long): Long {
            if (failures <= 0) return 0L
            val cap = capMs(learningWeek, configured)
            val exponent = failures - 1
            if (exponent >= 40) return cap
            return minOf(cap, FailureDelay.BASE_DELAY_MS shl exponent)
        }

        /** The served time: a reboot continues it, and otherwise the monotonic time bounds it (threats 4, 5, 7 and 8). */
        private fun elapsed(state: FailureState, nowWall: Long, nowElapsed: Long, nowBoot: Int?): Long {
            val wallElapsed = satSub(nowWall, state.lastFailureWallMs)
            val savedAt = satAdd(state.lastFailureElapsedMs, state.elapsedAtSave)
            if (nowElapsed < savedAt) {
                val continued = satAdd(state.elapsedAtSave, nowElapsed)
                return if (state.bootCount != null) continued else minOf(wallElapsed, continued)
            }
            val monotonicElapsed = satSub(nowElapsed, state.lastFailureElapsedMs)
            val saved = state.bootCount
            if (saved != null && nowBoot != null && nowBoot > saved) return monotonicElapsed
            return minOf(monotonicElapsed, wallElapsed)
        }

        /** Overflow happens exactly when both operands have the sign the sum lacks; it then saturates toward the operands' sign. */
        private fun satAdd(a: Long, b: Long): Long {
            val sum = a + b
            return if (((a xor sum) and (b xor sum)) < 0) (if (a < 0) Long.MIN_VALUE else Long.MAX_VALUE) else sum
        }

        /** Overflow happens exactly when the operands differ in sign and the difference lacks the sign of [a]. */
        private fun satSub(a: Long, b: Long): Long {
            val diff = a - b
            return if (((a xor b) and (a xor diff)) < 0) (if (a < 0) Long.MIN_VALUE else Long.MAX_VALUE) else diff
        }
    }

    private fun randomState(random: Random): FailureState = FailureState(
        seq = 1,
        failures = if (random.nextInt(6) == 0) randomInt(random) else random.nextInt(-1, 70),
        lastFailureWallMs = randomLong(random),
        lastFailureElapsedMs = randomLong(random),
        bootCount = optionalInt(random),
        elapsedAtSave = randomLong(random),
        createdElapsedMs = if (random.nextBoolean()) randomLong(random) else null,
        createdBootCount = optionalInt(random),
        fullCapWait = random.nextInt(10) == 0,
    )

    /** A time or a delta: small values, values near the ends of the range, and anything in between. */
    private fun randomLong(random: Random): Long = when (random.nextInt(6)) {
        0 -> Long.MIN_VALUE + random.nextLong(0, 1_000_000)
        1 -> Long.MAX_VALUE - random.nextLong(0, 1_000_000)
        2 -> random.nextLong(-1_000_000, 1_000_000)
        3 -> random.nextLong(0, 10_000_000_000)
        4 -> random.nextLong(0, 100_000)
        else -> random.nextLong()
    }

    private fun randomInt(random: Random): Int = when (random.nextInt(4)) {
        0 -> Int.MIN_VALUE + random.nextInt(0, 3)
        1 -> Int.MAX_VALUE - random.nextInt(0, 3)
        else -> random.nextInt(-2, 12)
    }

    /** A boot count, or null when the device did not report one: small counts, so that a drop and a return to the creation count happen. */
    private fun optionalInt(random: Random): Int? = if (random.nextInt(4) == 0) null else randomInt(random)

    private fun randomCap(random: Random): Long =
        if (random.nextInt(3) == 0) listOf(FailureDelay.MIN_CAP_MS, FailureDelay.DEFAULT_CAP_MS, FailureDelay.MAX_CAP_MS).random(random)
        else random.nextLong(FailureDelay.MIN_CAP_MS, FailureDelay.MAX_CAP_MS + 1)

    private companion object {
        const val SEED = 655L
        const val CASES = 2_000
    }
}
