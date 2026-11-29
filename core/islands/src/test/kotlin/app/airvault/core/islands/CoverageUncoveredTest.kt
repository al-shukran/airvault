package app.airvault.core.islands

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The island's count against the set difference that Review.unaccounted() computed in Kotlin: the decoded numbers that neither shown nor
 * excluded holds. The proof in islands/src/coverage.rs covers the rule; this test covers the JNI mapping of the three arrays.
 */
class CoverageUncoveredTest {
    /** The count of the Kotlin set difference, written here as the reference. */
    private fun setDifference(decoded: Set<Int>, shown: List<Int>, excluded: Set<Int>): Int = (decoded - shown.toSet() - excluded).size

    @Test
    fun theIslandCountEqualsTheSetDifferenceOnGeneratedNumbers() {
        val random = Random(656)
        repeat(2_000) {
            val decoded = List(random.nextInt(0, 12)) { random.nextInt(0, 16) }.toSet()
            // A row may repeat a field, so the shown numbers may repeat.
            val shown = List(random.nextInt(0, 16)) { random.nextInt(0, 16) }
            val excluded = List(random.nextInt(0, 6)) { random.nextInt(0, 16) }.toSet()
            assertEquals(
                setDifference(decoded, shown, excluded),
                Islands.coverageUncovered(decoded.toIntArray(), shown.toIntArray(), excluded.toIntArray()),
                "decoded=$decoded shown=$shown excluded=$excluded",
            )
        }
    }

    @Test
    fun anEmptyReviewIsCoveredAndAFieldNothingShowsOrExcludesIsNot() {
        assertEquals(0, Islands.coverageUncovered(IntArray(0), IntArray(0), IntArray(0)))
        assertEquals(1, Islands.coverageUncovered(intArrayOf(7), IntArray(0), IntArray(0)))
        assertEquals(0, Islands.coverageUncovered(intArrayOf(7), intArrayOf(7, 7), IntArray(0)))
        assertEquals(0, Islands.coverageUncovered(intArrayOf(7), IntArray(0), intArrayOf(7)))
    }
}
