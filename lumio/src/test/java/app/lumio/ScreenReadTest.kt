package app.lumio

import app.lensly.core.vault.VaultSessionClosed
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenReadTest {

    /** A lock that lands while the read is in flight ends the read with null, not with the closed-session failure. */
    @Test
    fun aLockDuringTheReadEndsItWithNull() = runBlocking {
        val started = CountDownLatch(1)
        val locked = CountDownLatch(1)
        val read = async(Dispatchers.Default) {
            screenRead {
                started.countDown()
                check(locked.await(5, TimeUnit.SECONDS))
                throw VaultSessionClosed()
            }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        locked.countDown()
        assertNull(read.await())
    }

    /** A failure that is not a lock still reaches the caller. */
    @Test
    fun aFailureThatIsNotALockStillThrows() {
        assertThrows(IOException::class.java) {
            runBlocking { screenRead<Unit> { throw IOException("disk") } }
        }
    }
}
