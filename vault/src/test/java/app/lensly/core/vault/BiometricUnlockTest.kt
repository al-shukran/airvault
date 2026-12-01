package app.lensly.core.vault

import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.ui.flow.BiometricEnableAppPorts
import app.lensly.ui.flow.BiometricEnableFlow
import app.lensly.ui.flow.BiometricEnableOutcome
import app.lensly.ui.flow.BiometricEnableStep
import java.io.File
import java.security.GeneralSecurityException
import kotlin.test.assertContentEquals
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
 * The state changes of biometric unlock: on, unlock, invalidation turns it off, and off. The vault is real, on an in-memory Keystore. The
 * biometric key and its prompt are [FakeBiometric].
 */
class BiometricUnlockTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private lateinit var layout: VaultLayout
    private lateinit var keystore: MemoryKeystore
    private lateinit var vault: Vault
    private lateinit var biometric: FakeBiometric
    private lateinit var unlock: BiometricUnlock

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos"))
        keystore = MemoryKeystore()
        vault = Vault(layout, keystore, clock, KDF)
        biometric = FakeBiometric()
        unlock = BiometricUnlock(File(layout.root, BiometricUnlock.BLOB_FILE_NAME), biometric)
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    @Test
    fun enablingThenUnlockingOpensTheSameRealVaultAndThePasswordStillWorks() {
        val session = openApp()
        val wallet = session.createWallet()
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()

        val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session

        assertEquals(0, opened.side)
        assertEquals(listOf(wallet), opened.listWallets())
        opened.close()
        assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) }).session.close()
    }

    @Test
    fun theSealedFileDoesNotHoldTheVaultKeyInTheClear() {
        val session = openApp()
        val vaultKey = session.copyOfVaultKey()
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()

        val sealed = File(layout.root, BiometricUnlock.BLOB_FILE_NAME).readBytes()

        assertFalse(sealed.holds(vaultKey))
    }

    @Test
    fun enablingSealsTheVaultKeyAndSideAndZeroesWhatItBuiltToSealThem() {
        val session = openApp()
        val vaultKey = session.copyOfVaultKey()

        assertTrue(runBlocking { unlock.enable(session) })
        session.close()

        assertContentEquals(vaultKey + 0.toByte(), biometric.wrappedPlain)
        assertTrue(biometric.plainArray.all { it == 0.toByte() }, "The array that held the Vault Key was left unzeroed.")
    }

    @Test
    fun enablingWritesTheSealedKeyOnlyAfterThePromptOpensIt() {
        val session = openApp()
        val file = File(layout.root, BiometricUnlock.BLOB_FILE_NAME)
        var sealedWhenPrompted: Boolean? = null
        biometric.onPrompt = { sealedWhenPrompted = file.exists() }

        assertTrue(runBlocking { unlock.enable(session) })
        session.close()

        assertEquals(false, sealedWhenPrompted, "no sealed key is written before the owner's prompt has opened it")
        assertTrue(file.exists())
        assertTrue(unlock.isOn())
    }

    @Test
    fun aDeclinedPromptWhenEnablingWritesNothing() {
        biometric.passes = false
        val session = openApp()

        assertFalse(runBlocking { unlock.enable(session) })
        session.close()

        assertFalse(File(layout.root, BiometricUnlock.BLOB_FILE_NAME).exists())
        assertFalse(unlock.isOn())
        assertFalse(biometric.keyMade)
    }

    @Test
    fun aFailedSealLeavesItOffWithNoKey() {
        biometric.sealFails = true
        val session = openApp()

        assertFalse(runBlocking { unlock.enable(session) })
        session.close()

        assertFalse(unlock.isOn())
        assertFalse(biometric.keyMade)
    }

    @Test
    fun enableNeedsAStrongBiometricEnrolled() {
        biometric.canUse = false
        val session = openApp()

        assertFalse(unlock.canEnable())
        assertFalse(runBlocking { unlock.enable(session) })
        session.close()

        assertFalse(unlock.isOn())
        assertFalse(biometric.keyMade)
    }

    @Test
    fun aDeclinedUnlockKeepsItOn() {
        val session = openApp()
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()
        biometric.passes = false

        assertEquals(BiometricOutcome.Declined, runBlocking { unlock.unlock(vault) })

        assertTrue(unlock.isOn())
    }

    @Test
    fun anInvalidatedKeyTurnsItOffAndDeletesTheSealedKey() {
        val session = openApp()
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()
        biometric.failure = GeneralSecurityException("The key was invalidated by a new enrollment.")

        assertEquals(BiometricOutcome.TurnedOff, runBlocking { unlock.unlock(vault) })

        assertFalse(unlock.isOn())
        assertFalse(biometric.keyMade)
        assertEquals(BiometricOutcome.Declined, runBlocking { unlock.unlock(vault) })
    }

    @Test
    fun aSealedKeyThatDoesNotNameThisVaultTurnsItOff() {
        val session = openApp()
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()
        biometric.substitute = ByteArray(32) { 7 }

        assertEquals(BiometricOutcome.TurnedOff, runBlocking { unlock.unlock(vault) })

        assertFalse(unlock.isOn())
    }

    @Test
    fun disablingDeletesTheSealedKeyAndTheBiometricKey() {
        val session = openApp()
        assertTrue(runBlocking { unlock.enable(session) })

        runBlocking { unlock.disable() }
        session.close()

        assertFalse(unlock.isOn())
        assertFalse(biometric.keyMade)
    }

    @Test
    fun aDuressUnlockSealsTheSealedKeyAgainForThePromotedVaultAndBiometricUnlockOpensIt() {
        val real = openApp()
        assertTrue(runBlocking { unlock.enable(real) })
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { decoy -> decoy.createWallet() } })
        real.close()

        val promoted = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(DURESS.toCharArray()) }).session
        val promotedKey = promoted.copyOfVaultKey()
        promoted.close()
        runBlocking { vault.awaitCleanup() }

        assertTrue(unlock.isOn(), "biometric unlock stays on for the promoted vault")
        assertContentEquals(promotedKey + 1.toByte(), FakeBiometricSeal.open(File(layout.root, BiometricUnlock.BLOB_FILE_NAME).readBytes()))
        val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session
        assertEquals(1, opened.side)
        assertContentEquals(promotedKey, opened.copyOfVaultKey())
        opened.close()
    }

    @Test
    fun aPromotionWithBiometricUnlockOffLeavesNoSealedKey() {
        val real = openApp()
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { decoy -> decoy.createWallet() } })
        real.close()

        assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(DURESS.toCharArray()) }).session.close()
        runBlocking { vault.awaitCleanup() }

        assertFalse(File(layout.root, BiometricUnlock.BLOB_FILE_NAME).exists())
        assertFalse(unlock.isOn())
    }

    @Test
    fun aFailedResealAtThePromotionDropsTheOldSealedKey() {
        val real = openApp()
        assertTrue(runBlocking { unlock.enable(real) })
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { decoy -> decoy.createWallet() } })
        real.close()
        keystore.biometricKeyPresent = false

        assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(DURESS.toCharArray()) }).session.close()
        runBlocking { vault.awaitCleanup() }

        assertFalse(File(layout.root, BiometricUnlock.BLOB_FILE_NAME).exists(), "no sealed key of the old vault is left")
        assertFalse(unlock.isOn())
    }

    @Test
    fun theSealedKeyOfAPromotionWithoutTheCleanupIsTheOneSealedForThePromotedVault() {
        val real = openApp()
        assertTrue(runBlocking { unlock.enable(real) })
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { decoy -> decoy.createWallet() } })
        real.close()
        val file = File(layout.root, BiometricUnlock.BLOB_FILE_NAME)
        val copy = file.readBytes()

        vault.skipCleanupForTesting = true
        val promoted = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(DURESS.toCharArray()) }).session
        promoted.close()

        assertTrue(unlock.isOn(), "the sealed key is sealed again at the commit, whether or not the cleanup runs")
        assertFalse(file.readBytes().contentEquals(copy), "the old vault's sealed key is replaced")
        // A copy of the old sealed key, put back, holds the old vault's key: it opens nothing and turns itself off.
        file.writeBytes(copy)
        assertEquals(BiometricOutcome.TurnedOff, runBlocking { unlock.unlock(vault) })
        assertFalse(unlock.isOn())
    }

    @Test
    fun aPromotedVaultKeepsItsSideThroughBiometricUnlock() {
        val real = openApp()
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { decoy -> decoy.createWallet() } })
        real.close()
        val promoted = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(DURESS.toCharArray()) }).session
        runBlocking { vault.awaitCleanup() }
        assertTrue(runBlocking { unlock.enable(promoted) })
        promoted.close()

        val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session

        assertEquals(1, opened.side)
        opened.close()
    }

    @Test
    fun aWipeRemovesTheSealedKey() {
        val session = openApp()
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()

        vault.wipe()

        assertFalse(unlock.isOn())
    }

    @Test
    fun aBiometricUnlockKeepsTheWrongPasswordCount() {
        val session = openApp()
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(WRONG.toCharArray()) })
        assertEquals(1, vault.failureCountForTesting())

        assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session.close()

        assertEquals(1, vault.failureCountForTesting())
    }

    @Test
    fun aTamperLockSurvivesABiometricUnlockAndAPasswordUnlockClearsIt() {
        val session = openApp()
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(WRONG.toCharArray()) })
        // Damage the primary copy of the wrong-try record. Its backup still verifies, so the vault locks as tampered.
        val primary = File(layout.root, FailureStore.PRIMARY_FILE_NAME)
        primary.writeBytes(primary.readBytes().also { it[it.lastIndex] = (it.last().toInt() xor 0x01).toByte() })

        assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session.close()

        // The lock still holds after the biometric unlock: a password try is refused during the wait.
        assertEquals(1, vault.failureCountForTesting())
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(APP.toCharArray()) })
        // The wait ends, and a right App Password clears the lock and the count.
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) }).session.close()
        assertEquals(0, vault.failureCountForTesting())
    }

    @Test
    fun aWrongAppPasswordSealsNothing() {
        val gate = testVaultGate(vault)
        assertTrue(gate.adopt(openApp(), gate.unlockEpoch()))
        val flow = BiometricEnableFlow(BiometricEnableAppPorts(gate, unlock))

        runBlocking { flow.submitPassword(WRONG.toCharArray()) }

        assertEquals(BiometricEnableStep.Password(busy = false), flow.state.value)
        assertFalse(unlock.isOn())
        assertFalse(biometric.keyMade)
    }

    @Test
    fun theRightAppPasswordThenRunsThePromptAndTurnsItOn() {
        val gate = testVaultGate(vault)
        assertTrue(gate.adopt(openApp(), gate.unlockEpoch()))
        val flow = BiometricEnableFlow(BiometricEnableAppPorts(gate, unlock))

        runBlocking { flow.submitPassword(APP.toCharArray()) }

        assertEquals(BiometricEnableStep.Ended(BiometricEnableOutcome.ON), flow.state.value)
        assertTrue(unlock.isOn())
    }

    /**
     * Change Password re-wraps the password's slot around the same Vault Key, so the sealed key still opens this vault after the change, and the
     * old password stops working. The biometric blob is not rewritten by the change.
     */
    @Test
    fun aPasswordChangeKeepsBiometricUnlockWorking() {
        val session = openApp()
        val vaultKey = session.copyOfVaultKey()
        assertTrue(runBlocking { unlock.enable(session) })
        val sealedBefore = File(layout.root, BiometricUnlock.BLOB_FILE_NAME).readBytes()

        assertEquals(CreateResult.Created, runBlocking { vault.rekey(session, CHANGED.toCharArray()) })
        session.close()

        assertTrue(File(layout.root, BiometricUnlock.BLOB_FILE_NAME).readBytes().contentEquals(sealedBefore))
        val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session
        assertTrue(opened.copyOfVaultKey().contentEquals(vaultKey))
        opened.close()
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(APP.toCharArray()) })
        // The wrong try starts a failure delay, which the next try has to wait out.
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(CHANGED.toCharArray()) }).session.close()
    }

    private fun openApp(): VaultSession = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) }).session

    private fun ByteArray.holds(part: ByteArray): Boolean = (0..size - part.size).any { start ->
        part.indices.all { this[start + it] == part[it] }
    }

    /** Stands in for the biometric key: [FakeBiometricSeal] in place of the RSA seal, and a prompt that passes or fails as the test says. */
    private class FakeBiometric : BiometricCrypto {
        var canUse = true
        var passes = true
        var keyMade = false
        var sealFails = false
        var onPrompt: (() -> Unit)? = null
        var failure: Exception? = null
        var substitute: ByteArray? = null
        var wrappedPlain: ByteArray? = null
        var plainArray = ByteArray(0)

        override fun available(): Boolean = canUse

        override fun createKey(): Boolean {
            keyMade = true
            return true
        }

        override fun wrap(plain: ByteArray): WrappedKey {
            check(keyMade) { "No biometric key." }
            if (sealFails) throw GeneralSecurityException("The seal failed.")
            plainArray = plain
            wrappedPlain = plain.copyOf()
            return WrappedKey(ByteArray(0), FakeBiometricSeal.seal(plain))
        }

        override suspend fun unwrap(wrapped: WrappedKey): ByteArray? {
            onPrompt?.invoke()
            failure?.let { throw it }
            return if (passes) substitute ?: FakeBiometricSeal.open(wrapped.ciphertext) else null
        }

        override fun deleteKey() {
            keyMade = false
        }
    }

    private companion object {
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "not-the-app-password-2"
        const val CHANGED = "Vk8#Rw2!Lq6Zn4Tp9Xb"
        const val DURESS ="Hj3\$kP9wQz!Lm6Tn2Ysd"
    }
}
