package app.lensly.core.vault

import java.io.File
import java.security.KeyStoreException
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A transient Keystore exception while the vault checks its saved state or a key is not a verdict on the password or the files: the vault
 * stays, the try is not counted and the owner can try again (#610). A missing key or a MAC mismatch still erases the vault.
 */
class VaultKeystoreFaultTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val inner = MemoryKeystore()
    private val keys = FaultyKeys(inner)
    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault

    private class FaultyKeys(private val inner: MemoryKeystore) : VaultKeys by inner {
        var failureKeyFaults = 0
        var slotFaults = 0

        override fun failureMacKey(seq: Long): SecretKey? {
            if (failureKeyFaults > 0) {
                failureKeyFaults--
                throw KeyStoreException("the Keystore service restarted")
            }
            return inner.failureMacKey(seq)
        }

        override fun slotMac(message: ByteArray): ByteArray {
            if (slotFaults > 0) {
                slotFaults--
                throw KeyStoreException("the Keystore service restarted")
            }
            return inner.slotMac(message)
        }
    }

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"))
        vault = Vault(layout, keys, clock, KDF)
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        clock.advance(FailureDelay.LEARNING_PERIOD_MS)
    }

    @Test
    fun twoDelayStateReadFaultsOnTheRightPasswordKeepTheVaultAndSurfaceUnavailable() {
        keys.failureKeyFaults = 2

        assertFailsWith<VaultKeystoreUnavailableException> { runBlocking { vault.unlock(APP.toCharArray()) } }
        assertTrue(layout.exists(), "a transient read fault is no verdict on the saved state")
        assertEquals(0, vault.failureCountForTesting(), "the try was not counted")
        // No delay was started, and the right password opens the vault once the Keystore answers.
        val opened = runBlocking { vault.unlock(APP.toCharArray()) }
        assertTrue(opened is UnlockResult.Unlocked, "Expected Unlocked but was $opened")
        (opened as UnlockResult.Unlocked).session.close()
    }

    @Test
    fun aSingleDelayStateReadFaultIsRetriedAndTheRightPasswordOpens() {
        keys.failureKeyFaults = 1

        val opened = runBlocking { vault.unlock(APP.toCharArray()) }
        assertTrue(opened is UnlockResult.Unlocked, "Expected Unlocked but was $opened")
        (opened as UnlockResult.Unlocked).session.close()
        assertEquals(0, vault.failureCountForTesting())
    }

    @Test
    fun aDelayStateReadFaultDuringTheTriesLeftReadChangesNothing() {
        keys.failureKeyFaults = 2

        val tries = runBlocking { vault.triesBeforeErase() }
        assertEquals(null, tries)
        assertEquals(0, vault.failureCountForTesting())
        // The next healthy unlock still opens: no tamper state was saved.
        val opened = runBlocking { vault.unlock(APP.toCharArray()) }
        assertTrue(opened is UnlockResult.Unlocked, "Expected Unlocked but was $opened")
        (opened as UnlockResult.Unlocked).session.close()
    }

    @Test
    fun aTransientSlotKeyFaultOnTheRightPasswordKeepsTheVaultAndSurfacesUnavailable() {
        keys.slotFaults = 1

        assertFailsWith<VaultKeystoreUnavailableException> { runBlocking { vault.unlock(APP.toCharArray()) } }
        assertTrue(layout.exists())
        // Once the slot key answers, the right password opens it and clears the count. The try was counted before the stretch, as any
        // cut-short check is, so the failure delay is served first.
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val opened = runBlocking { vault.unlock(APP.toCharArray()) }
        assertTrue(opened is UnlockResult.Unlocked, "Expected Unlocked but was $opened")
        (opened as UnlockResult.Unlocked).session.close()
        assertEquals(0, vault.failureCountForTesting())
    }

    @Test
    fun aMissingFailureStateKeyStillErasesTheVault() {
        val seq = FailureStore(layout.root, keys).load(clock).seq
        inner.deleteFailureMacKey(seq)

        assertEquals(UnlockResult.Erased, runBlocking { vault.unlock(APP.toCharArray()) })
        assertFalse(layout.exists())
    }

    @Test
    fun aMissingSlotKeyStillErasesTheVault() {
        inner.removeSlotKey()

        assertEquals(UnlockResult.Erased, runBlocking { vault.unlock(APP.toCharArray()) })
        assertFalse(layout.exists())
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
