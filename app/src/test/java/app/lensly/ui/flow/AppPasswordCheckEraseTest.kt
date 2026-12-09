package app.lensly.ui.flow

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
import app.lensly.core.vault.VaultLayout
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A wrong App Password that is the last try the Failure Limits allow erases the vault. The shared check reports that erase as its own result,
 * never as a wrong password, and closes the open session; the shred check gives no [PasswordAccepted] for it and reports the erase (#3107, #3113).
 */
class AppPasswordCheckEraseTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private lateinit var vault: Vault
    private lateinit var gate: VaultGate

    @Before
    fun setUp() {
        vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), clock, KDF)
        gate = testVaultGate(vault)
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
            assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
        }
    }

    @Test
    fun theLastAllowedWrongCheckAnswersErasedAndClosesTheSession() = runBlocking {
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertEquals(PasswordCheck.Rejected, checkAppPassword(gate, WRONG.toCharArray()))
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)

        assertEquals(PasswordCheck.Erased, checkAppPassword(gate, WRONG.toCharArray()))

        assertFalse(vault.exists(), "The vault was erased.")
        assertNull(gate.openSession(), "The open session went with the vault.")
    }

    @Test
    fun anErasingShredCheckGivesNoAcceptance() = runBlocking {
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertEquals(ShredCheck.Rejected, PasswordAccepted.check(gate, WRONG.toCharArray()))
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)

        assertEquals(ShredCheck.Erased, PasswordAccepted.check(gate, WRONG.toCharArray()))

        assertFalse(vault.exists(), "The vault was erased.")
        assertNull(gate.openSession(), "The open session went with the vault.")
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "wrongpassword"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
