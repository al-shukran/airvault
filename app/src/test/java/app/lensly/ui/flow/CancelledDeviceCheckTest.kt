package app.lensly.ui.flow

import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultDeviceLockedException
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultKeys
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.navigation.FailureCapOutcome
import app.lensly.ui.navigation.PolicyOutcome
import app.lensly.ui.navigation.readProxyPolicy
import app.lensly.ui.navigation.saveFailureLimits
import app.lensly.ui.navigation.savePolicy
import app.lensly.ui.navigation.setDuressWith
import app.lensly.ui.settings.ChangeOutcome
import java.io.File
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The phone's own check is cancelled, or fails, while the App Password is checked. That is not a damaged vault and not an accepted password:
 * the vault stays open, nothing is changed, and the try stays counted (#4324). The last allowed try still erases.
 */
class CancelledDeviceCheckTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = FailingKeys(MemoryKeystore())
    private lateinit var vault: Vault
    private lateinit var gate: VaultGate

    @Before
    fun setUp() {
        // authorize keeps its default, which answers false: the owner cancels every device prompt.
        vault = Vault(VaultLayout(File(tmp.root, "vault")), keys, clock, KDF)
        gate = testVaultGate(vault)
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
            assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
        }
    }

    @Test
    fun aCancelledDeviceCheckIsNeitherAcceptedNorADamagedVault() = runBlocking {
        setDuress()
        assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER + 1))
        for ((made, password) in listOf(APP, WRONG, DURESS).withIndex()) {
            keys.memory.hardwareAuthRequired = true

            // The same answer for the App, a wrong and the Duress Password, so it says nothing about the password.
            assertEquals(PasswordCheck.Cancelled, checkAppPassword(gate, password.toCharArray()), password)

            assertNotNull(gate.openSession(), "The vault stays open.")
            assertEquals(made + 1, vault.failureCountForTesting(), "The try is counted.")
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
        }
    }

    /** During a Failure Delay no password is judged, so every one gets the same answer, which counts, saves and accepts nothing (#4339). */
    @Test
    fun aTryDuringTheFailureDelayIsDelayedWhateverThePassword() = runBlocking {
        setDuress()
        val policy = readProxyPolicy(gate)
        assertEquals(PasswordCheck.Rejected, checkAppPassword(gate, WRONG.toCharArray()), "The first wrong password is judged.")

        for (password in listOf(WRONG, APP, DURESS)) {
            val typed = password.toCharArray()
            assertEquals(PasswordCheck.Delayed, checkAppPassword(gate, typed), password)
            assertTrue(typed.all { it == Char(0) }, "The password is zeroed.")
            assertEquals(ShredCheck.Delayed, PasswordAccepted.check(gate, password.toCharArray()), password)
            assertEquals(PolicyOutcome.Delayed, savePolicy(gate, password.toCharArray(), ProxyPolicy.REFUSE_ALL_PROXIES), password)
            assertEquals(FailureCapOutcome.Delayed, saveFailureLimits(gate, password.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER + 1), password)
        }

        assertEquals(1, vault.failureCountForTesting(), "No try inside the delay is counted.")
        assertEquals(policy, readProxyPolicy(gate), "Nothing was saved.")
        assertEquals(FailureDelay.MIN_WIPE_AFTER, gate.failureEraseAfter(), "Nothing was saved.")
        assertNotNull(gate.openSession(), "The vault stays open.")
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        assertEquals(PasswordCheck.Accepted, checkAppPassword(gate, APP.toCharArray()), "The password works once the delay ends.")
    }

    @Test
    fun aCancelledDeviceCheckGivesNoAcceptanceToAnErase() = runBlocking {
        keys.memory.hardwareAuthRequired = true

        assertEquals(ShredCheck.Cancelled, PasswordAccepted.check(gate, APP.toCharArray()))

        assertNotNull(gate.openSession(), "The vault stays open.")
        assertEquals(1, vault.failureCountForTesting(), "The try is counted.")
    }

    @Test
    fun aCancelledDeviceCheckSavesNoProxyPolicy() = runBlocking {
        val before = readProxyPolicy(gate)
        keys.memory.hardwareAuthRequired = true

        assertEquals(PolicyOutcome.Cancelled, savePolicy(gate, APP.toCharArray(), ProxyPolicy.REFUSE_ALL_PROXIES))

        assertEquals(before, readProxyPolicy(gate), "Nothing was saved.")
        assertEquals(1, vault.failureCountForTesting(), "The try is counted.")
    }

    @Test
    fun aCancelledDeviceCheckSavesNoFailureLimitsAndKeepsTheVaultOpen() = runBlocking {
        keys.memory.hardwareAuthRequired = true

        assertEquals(FailureCapOutcome.Cancelled, saveFailureLimits(gate, APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER + 1))

        assertEquals(FailureDelay.MIN_WIPE_AFTER, gate.failureEraseAfter(), "Nothing was saved.")
        assertNotNull(gate.openSession(), "The vault stays open.")
        assertEquals(1, vault.failureCountForTesting(), "The try is counted.")
    }

    @Test
    fun aCancelledDeviceCheckOnTheLastAllowedTryStillErases() = runBlocking {
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            assertEquals(PasswordCheck.Rejected, checkAppPassword(gate, WRONG.toCharArray()))
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
        }
        keys.memory.hardwareAuthRequired = true

        assertEquals(PasswordCheck.Erased, checkAppPassword(gate, APP.toCharArray()))

        assertFalse(vault.exists(), "The vault was erased.")
        assertNull(gate.openSession(), "The open session went with the vault.")
    }

    @Test
    fun aHardwareKeyThatFailsOrALockedDeviceIsStillUnavailable() = runBlocking {
        for (failure in listOf(VaultException("The Keystore failed."), VaultDeviceLockedException())) {
            keys.failure = failure

            assertEquals(PasswordCheck.Unavailable, checkAppPassword(gate, APP.toCharArray()), failure.message)
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
        }
    }

    private suspend fun setDuress() = assertEquals(ChangeOutcome.Changed, setDuressWith(gate, DURESS.toCharArray()))

    /** [memory], whose hardware key throws [failure] once it is set. */
    private class FailingKeys(val memory: MemoryKeystore) : VaultKeys by memory {
        var failure: VaultException? = null

        override fun hardwareKey(): SecretKey = failure?.let { throw it } ?: memory.hardwareKey()
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "wrongpassword"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
