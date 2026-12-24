package app.lensly.ui.navigation

import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.LockedDeviceRefusal
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultKeys
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.flow.checkAppPassword
import java.io.File
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The unlock page on a phone that locks. A lock cancels the device check of a try, and the page then reads the tries left and the wait
 * again, on the locked phone. The Keystore refuses the Delay State keys there with the platform's own exception ([LockedDeviceRefusal]).
 * Those reads change nothing: the cancelled try is the only one counted, and the right password opens the vault once the phone is unlocked.
 */
@RunWith(RobolectricTestRunner::class)
class UnlockAfterLockedDeviceCheckTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun theReadsAfterADeviceCheckThatALockCancelledChangeNothing() = runBlocking {
        for ((form, refusal) in LockedDeviceRefusal.all()) {
            val memory = MemoryKeystore()
            var locked = false
            // As the Keystore does: a Delay State key is there on a locked phone, and its MAC is refused when the vault makes it.
            fun delayKey(key: SecretKey): SecretKey = object : SecretKey by key {
                override fun getEncoded(): ByteArray = if (locked) throw refusal() else key.encoded
            }
            val keys = object : VaultKeys by memory {
                override fun createFailureMacKey(seq: Long): SecretKey = delayKey(memory.createFailureMacKey(seq))

                override fun failureMacKey(seq: Long): SecretKey? = memory.failureMacKey(seq)?.let(::delayKey)
            }
            val clock = FakeClock()
            var erased = 0
            // authorize keeps its default, which answers false: the lock cancels the device prompt.
            val vault = Vault(VaultLayout(File(tmp.newFolder(), "vault")), keys, clock, KDF, onErased = { erased++ })
            val gate: VaultGate = testVaultGate(vault)
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))

            memory.hardwareAuthRequired = true
            assertEquals(GateOutcome.Declined, unlockWith(gate, APP.toCharArray()), form)
            locked = true
            // What UnlockRoute reads for GateOutcome.Declined and GateOutcome.Cancelled.
            assertNull(gate.triesBeforeErase(), form)
            assertEquals(0L, gate.vault.waitRemainingMs(), form)
            // A password check on the locked phone has no locked outcome: it is unavailable, and it changes nothing either.
            assertEquals(PasswordCheck.Unavailable, checkAppPassword(gate, APP.toCharArray()), form)

            locked = false
            memory.hardwareAuthRequired = false
            assertTrue(vault.exists(), form)
            assertEquals(1, vault.failureCountForTesting(), "$form: the cancelled try is the only one counted")
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertEquals(GateOutcome.Opened, unlockWith(gate, APP.toCharArray()), form)
            assertEquals(0, erased, form)
            gate.lock()
        }
    }

    private companion object {
        const val APP = "TEST_ONLY_q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
