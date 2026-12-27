package app.lensly.core.vault

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * [Vault.wipe] runs under the vault's lock like every other operation, so a background job or a check that holds the lock finishes its
 * step before the erase and cannot write a file or make a key after it (#66-B).
 */
class VaultWipeLockTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun aWipeWaitsForAnOperationThatHoldsTheVaultLock() = runBlocking<Unit> {
        val layout = VaultLayout(File(tmp.root, "vault"))
        val keys = MemoryKeystore()
        val clock = FakeClock()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val vault = Vault(layout, keys, clock, KDF, authorize = {
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            false
        })
        assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
        keys.hardwareAuthRequired = true

        val unlock = async(Dispatchers.Default) { runCatching { vault.unlock(APP.toCharArray()) } }
        assertTrue(started.await(5, TimeUnit.SECONDS), "the unlock reached the device-authentication prompt")
        // UNDISPATCHED: the wipe runs up to its wait for the vault lock before async returns, so no fixed delay is needed.
        val wipe = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) { vault.wipe() }
        assertFalse(wipe.isCompleted, "the wipe ran while the unlock still held the vault lock")
        assertTrue(vault.exists(), "the vault was erased while the unlock still held the lock")

        release.countDown()
        unlock.await()
        wipe.await()
        assertFalse(vault.exists(), "the wipe ran after the unlock released the lock")
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
