package app.lensly.core.vault

import app.airvault.core.islands.Islands
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The wipe rules at the values where they change. The island is proved for every input (islands/src/vault.rs), so these tests pin only
 * what the Kotlin side adds: the constants the island shares with [FailureStore] and [FailureDelay], the mapping of its answers, and the
 * count that a recorded failure reaches.
 */
class FailureWipeIslandTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()

    private fun state(failures: Int, wipeAfter: Int = FailureDelay.DEFAULT_WIPE_AFTER) =
        FailureState(seq = 1, failures = failures, lastFailureWallMs = 0L, lastFailureElapsedMs = 0L, wipeAfter = wipeAfter)

    @Test
    fun theConstantsTheIslandSharesWithTheVaultAreTheSame() {
        assertEquals(64, FailureStore.TAMPER_FAILURES)
        assertEquals(3, FailureDelay.MIN_WIPE_AFTER)
        assertEquals(20, FailureDelay.MAX_WIPE_AFTER)
    }

    @Test
    fun theTamperCountIsTheUnverifiedBoundary() {
        assertFalse(FailureDelay.unverified(state(63)))
        assertTrue(FailureDelay.unverified(state(64)))
        assertTrue(FailureDelay.unverified(state(1_000_000)))
    }

    @Test
    fun theLowestAndHighestEraseCountsEraseOnTheirLastTry() {
        assertFalse(FailureDelay.erases(state(2, wipeAfter = 3)))
        assertTrue(FailureDelay.erases(state(3, wipeAfter = 3)))
        assertFalse(FailureDelay.erases(state(19, wipeAfter = 20)))
        assertTrue(FailureDelay.erases(state(20, wipeAfter = 20)))
    }

    @Test
    fun anEraseCountOutsideTheOwnersRangeErases() {
        assertTrue(FailureDelay.erases(state(1, wipeAfter = 2)))
        assertTrue(FailureDelay.erases(state(1, wipeAfter = 21)))
    }

    @Test
    fun theErasePredicateAgreesWithTheRuleForEveryCountAndLimit() {
        val counts = listOf(0, 1, 2, 3, 9, 10, 19, 20, 21, 63, 64, 999_999, 1_000_000)
        for (wipeAfter in 2..21) {
            for (failures in counts) {
                val outsideRange = wipeAfter !in FailureDelay.MIN_WIPE_AFTER..FailureDelay.MAX_WIPE_AFTER
                val expected = outsideRange || failures >= wipeAfter
                assertEquals(expected, FailureDelay.erases(state(failures, wipeAfter)), "failures $failures, wipeAfter $wipeAfter")
            }
        }
    }

    @Test
    fun theAnswersBeforeThePasswordFollowTheFactsAndTheTamperCount() {
        assertEquals(Islands.PROCEED, Islands.beforePassword(headerVerified = true, keyFileVerified = true, failures = 63))
        assertEquals(Islands.ERASE, Islands.beforePassword(headerVerified = true, keyFileVerified = true, failures = 64))
        assertEquals(Islands.ERASE, Islands.beforePassword(headerVerified = false, keyFileVerified = true, failures = 0))
        assertEquals(Islands.ERASE, Islands.beforePassword(headerVerified = true, keyFileVerified = false, failures = 0))
    }

    @Test
    fun aRecordedFailureCountsOneMoreAndStopsAtTheCap() {
        val store = FailureStore(tmp.newFolder("failures"), keys)
        store.initialize(clock)
        val near = store.recordFailure(store.load(clock).copy(failures = 999_999), clock)
        assertEquals(1_000_000, near.failures)
        assertEquals(1_000_000, store.recordFailure(near, clock).failures)
    }
}
