package app.lumio

import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * The copies a password page hands to its submit are zeroed on every path (#3720): when the submit returns, and when it is cancelled, as when
 * the page is left while the submit runs, before the vault has taken and zeroed them.
 */
class ZeroingAfterTest {
    @Test
    fun theCopiesAreZeroedWhenTheSubmitReturns() {
        val copies = copies()
        zeroingAfter(*copies) { }
        copies.forEach(::assertZeroed)
    }

    @Test
    fun theCopiesAreZeroedWhenTheSubmitIsCancelled() = runBlocking {
        val copies = copies()
        val submit = launch(start = CoroutineStart.UNDISPATCHED) { zeroingAfter(*copies) { awaitCancellation() } }
        submit.cancelAndJoin()
        copies.forEach(::assertZeroed)
    }

    private fun copies() = arrayOf("current".toCharArray(), "new one".toCharArray(), "new one".toCharArray())

    private fun assertZeroed(chars: CharArray) = assertTrue(chars.all { it == Char(0) }, "a copy still holds the password")
}
