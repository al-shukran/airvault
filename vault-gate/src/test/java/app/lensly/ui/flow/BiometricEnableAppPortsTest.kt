package app.lensly.ui.flow

import app.lensly.app.GateBiometric
import app.lensly.app.testVaultGate
import app.lensly.core.vault.BiometricCrypto
import app.lensly.core.vault.BiometricUnlock
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeBiometricSeal
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.WrappedKey
import app.lensly.core.vault.testBiometricUnlock
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Turning biometric unlock on through the gate: the App Password is checked first, and only a right one runs the prompt. The vault is real,
 * on an in-memory Keystore. The biometric key and its prompt are [FakeBiometric].
 */
class BiometricEnableAppPortsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var vault: Vault
    private lateinit var biometric: FakeBiometric
    private lateinit var unlock: BiometricUnlock

    @Before
    fun setUp() {
        val layout = VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos"))
        vault = Vault(layout, MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        biometric = FakeBiometric()
        unlock = testBiometricUnlock(File(layout.root, BiometricUnlock.BLOB_FILE_NAME), biometric)
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    @Test
    fun aWrongAppPasswordSealsNothing() {
        val gate = testVaultGate(vault)
        assertTrue(gate.adopt(openApp(), gate.unlockEpoch()))
        val flow = BiometricEnableFlow(BiometricEnableAppPorts(gate, GateBiometric(unlock)))

        runBlocking { flow.submitPassword(WRONG.toCharArray()) }

        assertEquals(BiometricEnableStep.Password(busy = false, refused = true), flow.state.value)
        assertFalse(unlock.isOn())
        assertFalse(biometric.keyMade)
    }

    @Test
    fun theRightAppPasswordThenRunsThePromptAndTurnsItOn() {
        val gate = testVaultGate(vault)
        assertTrue(gate.adopt(openApp(), gate.unlockEpoch()))
        val flow = BiometricEnableFlow(BiometricEnableAppPorts(gate, GateBiometric(unlock)))

        runBlocking { flow.submitPassword(APP.toCharArray()) }

        assertEquals(BiometricEnableStep.Ended(BiometricEnableOutcome.ON), flow.state.value)
        assertTrue(unlock.isOn())
    }

    private fun openApp(): VaultSession = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) }).session

    /** Stands in for the biometric key: [FakeBiometricSeal] in place of the RSA seal, and a prompt that passes. */
    private class FakeBiometric : BiometricCrypto {
        var keyMade = false

        override fun available(): Boolean = true

        override fun createKey(): Boolean {
            keyMade = true
            return true
        }

        override fun wrap(plain: ByteArray): WrappedKey {
            check(keyMade) { "No biometric key." }
            return WrappedKey(ByteArray(0), FakeBiometricSeal.seal(plain))
        }

        override suspend fun unwrap(wrapped: WrappedKey): ByteArray? = FakeBiometricSeal.open(wrapped.ciphertext)

        override fun deleteKey() {
            keyMade = false
        }
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "not-the-app-password-2"
    }
}
