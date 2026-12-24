package app.lumio

import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultDeviceLockedException
import app.lensly.core.vault.VaultKeys
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.ui.firstrun.NewPasswordProblem
import java.io.File
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Change Password on Lumio's page: the new password and its repeat are checked first, then the current password through the unlock path, and only
 * then the change. Every refusal leaves the App Password in place.
 */
class PasswordChangeTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    // Lazy, because the rule creates the temporary folder only after the test instance is built.
    private val memory = MemoryKeystore()

    /** Once set, the device authentication runs out after the next use of the hardware key, so the check passes and the write asks again. */
    private var authEndsAfterNextUse = false

    /** The phone locks at this use of the hardware key. The check of the current password makes one use, and the write the next. */
    private var locksAtHardwareKeyUse: Int? = null
    private var deviceLocked = false
    private val keys: VaultKeys = object : VaultKeys by memory {
        override fun hardwareKey(): SecretKey = memory.hardwareKey().also {
            if (authEndsAfterNextUse) memory.hardwareAuthRequired = true
            if (memory.hardwareKeyUses == locksAtHardwareKeyUse) deviceLocked = true
        }

        override fun createFailureMacKey(seq: Long): SecretKey =
            if (deviceLocked) throw VaultDeviceLockedException() else memory.createFailureMacKey(seq)
    }
    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "lumio-vault")), keys, clock, KDF) }
    private val gate by lazy { testVaultGate(vault) }

    @Test
    fun aWrongCurrentPasswordChangesNothing() = runBlocking {
        create()

        assertEquals(PasswordChange.WrongCurrent, changeLumioPassword(gate, WRONG, NEW, NEW))

        gate.lock()
        unlocked(unlockAfterDelay(OLD)).close()
    }

    /** The owner cancels the phone's own check of the right current password: nothing changes, the vault stays open and the try counts (#4324). */
    @Test
    fun aCancelledDeviceCheckChangesNothing() = runBlocking {
        create()
        memory.hardwareAuthRequired = true

        assertEquals(PasswordChange.Cancelled, changeLumioPassword(gate, OLD, NEW, NEW))

        assertNotNull(gate.openSession(), "The vault stays open.")
        assertEquals(1, vault.failureCountForTesting(), "The try is counted.")
        memory.hardwareAuthRequired = false
        gate.lock()
        unlocked(unlockAfterDelay(OLD)).close()
    }

    /** The right current password passes, and the owner cancels the prompt of the write: nothing changes and no try counts (#4341). */
    @Test
    fun aDeclinedWriteChangesNothing() = runBlocking {
        create()
        authEndsAfterNextUse = true

        assertEquals(PasswordChange.WriteDeclined, changeLumioPassword(gate, OLD, NEW, NEW))

        assertNotNull(gate.openSession(), "The vault stays open.")
        assertEquals(0, vault.failureCountForTesting(), "No try is counted.")
        authEndsAfterNextUse = false
        memory.hardwareAuthRequired = false
        gate.lock()
        assertEquals(UnlockResult.Rejected, unlockAfterDelay(NEW))
        unlocked(unlockAfterDelay(OLD)).close()
    }

    /** The right current password passes, and the phone locks while the new one is written: a lock, and nothing changes (#4350). */
    @Test
    fun aDeviceLockAtTheWriteAnswersLocked() = runBlocking {
        create()
        locksAtHardwareKeyUse = memory.hardwareKeyUses + 2

        assertEquals(PasswordChange.Locked, changeLumioPassword(gate, OLD, NEW, NEW))

        assertTrue(deviceLocked, "The phone locked at the write.")
        assertEquals(0, vault.failureCountForTesting(), "No try is counted.")
        deviceLocked = false
        gate.lock()
        unlocked(unlockAfterDelay(OLD)).close()
    }

    @Test
    fun aNewPasswordIsCheckedBeforeTheCurrentOneIsTried() = runBlocking {
        create()

        // The current password here is wrong, so a result of WrongCurrent would mean the new password was never checked first.
        assertEquals(PasswordChange.NewPassword(NewPasswordProblem.TooShort), changeLumioPassword(gate, WRONG, "short", "short"))
        assertEquals(PasswordChange.NewPassword(NewPasswordProblem.Mismatch), changeLumioPassword(gate, WRONG, NEW, OTHER))

        gate.lock()
        unlocked(unlockAfterDelay(OLD)).close()
    }

    @Test
    fun theRightCurrentPasswordChangesTheAppPassword() = runBlocking {
        create()

        assertEquals(PasswordChange.Changed, changeLumioPassword(gate, OLD, NEW, NEW))

        gate.lock()
        assertEquals(UnlockResult.Rejected, unlockAfterDelay(OLD))
        unlocked(unlockAfterDelay(NEW)).close()
    }

    @Test
    fun aChangeWithTheVaultLockedChangesNothing() = runBlocking {
        assertEquals(CreateResult.Created, vault.create(OLD.toCharArray()))

        assertEquals(PasswordChange.Locked, changeLumioPassword(gate, OLD, NEW, NEW))

        unlocked(unlockAfterDelay(OLD)).close()
    }

    @Test
    fun aCurrentPasswordThatIsTheLastAllowedWrongTryAnswersErased() = runBlocking {
        create()
        assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(OLD.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertEquals(PasswordChange.WrongCurrent, changeLumioPassword(gate, WRONG, NEW, NEW))
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)

        // The check erased the vault, so the page leaves as every erase does, not with the wrong-current-password error (#3107).
        assertEquals(PasswordChange.Erased, changeLumioPassword(gate, WRONG, NEW, NEW))

        assertFalse(vault.exists(), "The vault was erased.")
        assertNull(gate.openSession(), "The open session went with the vault.")
    }

    /** Creates the vault with [OLD] and opens it into the gate, as the gate does. */
    private suspend fun create() {
        assertEquals(CreateResult.Created, vault.create(OLD.toCharArray()))
        gate.adopt(unlocked(unlockAfterDelay(OLD)), gate.unlockEpoch())
    }

    /** Moves the clock past any failure delay, then tries [password]. */
    private suspend fun unlockAfterDelay(password: String): UnlockResult {
        clock.advance(ONE_DAY_MS)
        return vault.unlock(password.toCharArray())
    }

    private fun unlocked(result: UnlockResult): VaultSession {
        assertIs<UnlockResult.Unlocked>(result)
        return result.session
    }

    private companion object {
        const val OLD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val NEW = "Hj3\$kP9wQz!Lm6Tn2Ysd"
        const val OTHER = "Rk5!Wm8#Xc2\$Lp7Vb4Q"
        const val WRONG = "Zx8#Vb2!Nm5\$Qw7%Ld4"
        const val ONE_DAY_MS = 24 * 60 * 60 * 1000L
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}

/** [changeLumioPassword] with the test's passwords as text. */
private suspend fun changeLumioPassword(gate: VaultGate, current: String, password: String, repeat: String): PasswordChange =
    changeLumioPassword(gate, current.toCharArray(), password.toCharArray(), repeat.toCharArray())
