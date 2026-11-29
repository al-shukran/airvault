package app.lensly.core.vault

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Two cases where the failure delay used to shorten a wait: a wall clock set far into the past, and a boot count below the one saved with
 * the state. The island in islands/src/delay.rs is proved for every input; these tests pin the same cases where the values are read and
 * passed, and they use only the API that existed before the island took the decision, so they fail on the old code.
 */
class FailureDelayDecisionTest {

    /** One wrong try saved at wall 100 ms and monotonic 0 ms, with a 60 s cap and no boot counts. */
    private fun oneWrongTry() = FailureState(seq = 1, failures = 1, lastFailureWallMs = 100L, lastFailureElapsedMs = 0L)

    @Test
    fun aWallClockSetFarIntoThePastDoesNotShortenTheWait() {
        val state = oneWrongTry()
        val delay = FailureDelay(vaultCreatedWallMs = 0L, configuredCapMs = 60_000L)
        val atTwoHundredMs = FakeClock(wall = 200L, elapsed = 10_050L)
        val farBack = FakeClock(wall = Long.MIN_VALUE + 50L, elapsed = 10_050L)

        assertTrue(delay.isBlocked(state, atTwoHundredMs))
        assertTrue(
            FailureDelay.elapsedSinceFailure(state, farBack) <= FailureDelay.elapsedSinceFailure(state, atTwoHundredMs),
            "a clock set far back must not credit more served time than the same clock at 200 ms",
        )
        assertTrue(delay.isBlocked(state, farBack), "the 10 s wait still runs at Long.MIN_VALUE + 50 ms")
    }

    @Test
    fun aBootCountBelowTheSavedOneRestoresTheFullCap() {
        // Two wrong tries saved at boot count 5. The vault was made at boot count 4, so the learning week would run if 4 were current.
        val state = FailureState(
            seq = 1,
            failures = 2,
            lastFailureWallMs = 2_000_000L,
            lastFailureElapsedMs = 500_000L,
            bootCount = 5,
            createdElapsedMs = 100L,
            createdBootCount = 4,
        )
        val delay = FailureDelay(vaultCreatedWallMs = 1_000_000L, configuredCapMs = 60_000L)
        val clock = FakeClock(wall = 2_005_000L, elapsed = 600_000L)

        assertEquals(60_000L, delay.waitFor(state, clock, bootCount = 4), "a count below the saved one gives the full cap")
        assertEquals(20_000L, delay.waitFor(state, clock, bootCount = 5), "the saved count keeps the normal wait")
    }

    @Test
    fun theDelayConstantsAreTheIslandsConstants() {
        assertEquals(10_000L, FailureDelay.BASE_DELAY_MS)
        assertEquals(7L * 24 * 60 * 60 * 1000, FailureDelay.LEARNING_PERIOD_MS)
        assertEquals(10_000L, FailureDelay.LEARNING_CAP_MS)
        assertEquals(10_000L, FailureDelay.MIN_CAP_MS)
        assertEquals(3_600_000L, FailureDelay.MAX_CAP_MS)
    }

    /**
     * The review's case of issue #1853: created at boot 4, one second after the boot. Four wrong tries saved at boot 4 after 3 s of uptime,
     * then a restart in which the count reads 4 again and the uptime is 2 s. The saved failure shows the restart, so the owner's 60 s cap applies.
     */
    @Test
    fun aRestartWithTheBootCountSetBackKeepsTheOwnersCap() {
        val state = FailureState(
            seq = 1,
            failures = 4,
            lastFailureWallMs = 1_000_000L,
            lastFailureElapsedMs = 3_000L,
            bootCount = 4,
            createdElapsedMs = 1_000L,
            createdBootCount = 4,
        )
        val delay = FailureDelay(vaultCreatedWallMs = 0L, configuredCapMs = 60_000L)
        val restarted = FakeClock(wall = 1_001_000L, elapsed = 2_000L)
        assertEquals(60_000L, delay.waitFor(state, restarted, bootCount = 4), "a restart the saved failure shows keeps the owner's cap")
    }
}
