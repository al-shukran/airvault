package app.lensly.ui.flow

import kotlinx.coroutines.CancellationException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.Test

/**
 * The guard every main-process decode of request bytes runs through (#1910). A failure of any kind, an Error included, gives the failed value. A
 * cancellation, a locked wallet and a review that is not saved propagate, as the flow handles them.
 */
class GuardedDecodeTest {
    @Test
    fun aDecodeThatReturnsPassesItsValueThrough() {
        assertEquals("decoded", guardedDecode("refused") { "decoded" })
    }

    @Test
    fun aRuntimeExceptionGivesTheFailedValue() {
        assertEquals("refused", guardedDecode("refused") { throw IllegalStateException("boom") })
        assertEquals("refused", guardedDecode("refused") { throw IllegalArgumentException("boom") })
    }

    @Test
    fun anErrorGivesTheFailedValue() {
        assertEquals("refused", guardedDecode("refused") { throw StackOverflowError() })
        assertEquals("refused", guardedDecode("refused") { throw AssertionError("boom") })
    }

    @Test
    fun aStackOverflowInsideTheDecodeGivesTheFailedValue() {
        fun deeper(depth: Int): Int = deeper(depth + 1) + 1

        assertEquals("refused", guardedDecode("refused") { deeper(0).toString() })
    }

    @Test
    fun aCancellationPropagatesAndIsNotARefusal() {
        assertFailsWith<CancellationException> {
            guardedDecode("refused") { throw CancellationException("cancelled") }
        }
    }

    @Test
    fun aLockedWalletPropagatesForTheFlowToShow() {
        assertFailsWith<WalletUnavailable> {
            guardedDecode("refused") { throw WalletUnavailable() }
        }
    }

    @Test
    fun aReviewThatIsNotSavedPropagatesForTheFlowToShow() {
        assertFailsWith<ReviewNotSaved> {
            guardedDecode("refused") { throw ReviewNotSaved() }
        }
    }
}
