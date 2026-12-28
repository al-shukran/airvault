package app.lensly.core.vault

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import javax.crypto.SecretKey
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A Duress Password setup that fails on the device, with the real Android Keystore and the real files, when the undo of its new slot fails
 * too: the setup says Failed, and the next unlock finishes the undo.
 */
@RunWith(AndroidJUnit4::class)
class DuressFailedSetupTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val clock = FakeClock()
    private val layout = VaultLayout.of(context)
    private val keys = RefusingKeys(AndroidKeystoreBackend(context, hardwareKeyUserAuth = false))

    /** The device's Keystore, which refuses the next new Delay State key while [refuseNext] is set. Every write of `unlock.bin` makes one first. */
    private class RefusingKeys(private val inner: VaultKeys) : VaultKeys by inner {
        var refuseNext = false

        override fun createFailureMacKey(seq: Long): SecretKey {
            if (refuseNext) {
                refuseNext = false
                throw VaultException("The Keystore refused the key.")
            }
            return inner.createFailureMacKey(seq)
        }
    }

    @Before
    fun startFromNoVault() {
        runBlocking { newVault().wipe() }
    }

    @After
    fun removeVault() {
        photoPrivateKeyHookForTesting = null
        runBlocking { newVault().wipe() }
    }

    @Test
    fun theNextUnlockFinishesTheUndoOfASetupThatFailed() {
        val vault = newVault()
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        val real = unlocked(vault, APP)
        val wallet = real.createWallet()
        val record = byteArrayOf(1, 2, 3)
        real.putRecord(wallet, "secret", record)
        val folders = folderCount()

        // The setup commits its slot, then its photo step fails, and the Keystore refuses the write that would undo the slot.
        photoPrivateKeyHookForTesting = { side ->
            if (side == real.side) {
                keys.refuseNext = true
                throw IOException("forced")
            }
            true
        }
        assertEquals(DuressResult.Failed, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { it.createWallet() } })
        photoPrivateKeyHookForTesting = null
        assertFalse("the undo was tried and refused", keys.refuseNext)
        assertTrue("the undo is recorded as owed", journal().isFile)
        val owedKeyFile = layout.vaultKey.readBytes()
        real.close()

        // A new vault object knows only what is on disk and in the Keystore.
        val later = newVault()
        val reopened = unlocked(later, APP)
        assertEquals(listOf(wallet), reopened.listWallets())
        assertTrue("the wallet still opens", reopened.getRecord(wallet, "secret").contentEquals(record))
        assertFalse("the slot is replaced", layout.vaultKey.readBytes().contentEquals(owedKeyFile))
        assertFalse("nothing is owed any more", journal().exists())
        assertEquals(folders, folderCount())
        reopened.close()
        assertEquals(UnlockResult.Rejected, attempt(later, DURESS))
        unlocked(later, APP).close()
    }

    private fun newVault() = Vault(layout, keys, clock, KdfParams(memoryKiB = 8 * 1024, iterations = 1))

    private fun attempt(vault: Vault, password: String): UnlockResult {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        return runBlocking { vault.unlock(password.toCharArray()) }
    }

    private fun unlocked(vault: Vault, password: String): VaultSession {
        val result = attempt(vault, password)
        assertTrue("Expected Unlocked but was $result", result is UnlockResult.Unlocked)
        return (result as UnlockResult.Unlocked).session
    }

    private fun journal() = File(layout.root, "setup.bin")

    private fun folderCount(): Int = layout.wallets.listFiles().orEmpty().count { it.isDirectory }

    private companion object {
        const val APP = "Tq7#vLm2@Rx9!Kp4"
        const val DURESS = "Wn3\$hZc8&Jd5^Fs1"
    }
}
