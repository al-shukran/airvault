package app.lensly.core.vault

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import java.security.MessageDigest
import javax.crypto.SecretKey
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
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
    private lateinit var sharedKeys: SharedBiometricKeys
    private lateinit var unlock: BiometricUnlock

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos"))
        keystore = MemoryKeystore()
        biometric = FakeBiometric()
        sharedKeys = SharedBiometricKeys()
        vault = Vault(layout, sharedKeys, clock, KDF)
        unlock = BiometricUnlock(File(layout.root, BiometricUnlock.BLOB_FILE_NAME), biometric)
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    /** #3669: the sealed Vault Key is overwritten in place before the delete, so it does not stay in freed storage. */
    @Test
    fun disablingOverwritesTheSealedKeyInPlaceBeforeItIsDeleted() {
        val session = openApp()
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()
        val file = File(layout.root, BiometricUnlock.BLOB_FILE_NAME)
        val sealed = file.readBytes()
        val oldBlocks = File(tmp.newFolder("links"), "sealed").toPath().also { Files.createLink(it, file.toPath()) }

        runBlocking { unlock.disable() }

        assertFalse(file.exists())
        assertFalse(Files.readAllBytes(oldBlocks).contentEquals(sealed), "the old sealed key stays in its blocks")
    }

    /** #3669: the 1.1.0 file still opens under a 1.1.0 key the Keystore keeps, so the move overwrites it in place before the rename. */
    @Test
    fun theMoveToTheCurrentFormOverwritesTheReleasedFileInPlace() {
        val session = openApp()
        val blob = installReleasedForm(session)
        session.close()
        biometric.refuseReleasedDelete = true
        val file = File(layout.root, BiometricUnlock.BLOB_FILE_NAME)
        val oldBlocks = File(tmp.newFolder("links"), "released").toPath().also { Files.createLink(it, file.toPath()) }

        assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session.close()

        assertFalse(file.readBytes().contentEquals(blob), "the file is in the current form")
        assertFalse(Files.readAllBytes(oldBlocks).contentEquals(blob), "the 1.1.0 file stays in its blocks")
    }

    /** #3812: a locked device refuses the header key, which says nothing about the sealed key, so biometric unlock stays on. */
    @Test
    fun aLockedDeviceLeavesBiometricUnlockOn() {
        val session = openApp()
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()
        val lockedKeys = object : VaultKeys by sharedKeys {
            override fun headerMac(message: ByteArray): ByteArray = throw VaultDeviceLockedException()
        }
        val locked = Vault(layout, lockedKeys, clock, KDF)

        assertEquals(BiometricOutcome.DeviceLocked, runBlocking { unlock.unlock(locked) })

        assertTrue(layout.exists())
        assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session.close()
    }

    /** #3812: the same for the slot key, which the promotion marker check uses before the sealed key is opened. */
    @Test
    fun aLockedDeviceAtTheMarkerCheckLeavesBiometricUnlockOn() {
        val session = openApp()
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()
        val sealed = File(layout.root, BiometricUnlock.BLOB_FILE_NAME).readBytes()
        val lockedKeys = object : VaultKeys by sharedKeys {
            override fun slotMac(message: ByteArray): ByteArray = throw VaultDeviceLockedException()
        }

        assertEquals(BiometricOutcome.DeviceLocked, runBlocking { unlock.unlock(Vault(layout, lockedKeys, clock, KDF)) })

        assertContentEquals(sealed, File(layout.root, BiometricUnlock.BLOB_FILE_NAME).readBytes())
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
        // The cleanup needs the session, so it stays open until the cleanup ends and the promotion is complete (see Vault.awaitCleanup).
        runBlocking { vault.awaitCleanup() }
        promoted.close()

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

        runBlocking { vault.wipe() }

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

        // The lock still holds after the biometric unlock: the full wait runs, and a password try is refused during it.
        assertEquals(1, vault.failureCountForTesting())
        assertEquals(FailureDelay.DEFAULT_CAP_MS, runBlocking { vault.waitRemainingMs() })
        clock.advance(10_000)
        assertEquals(UnlockResult.Rejected, runBlocking { vault.unlock(APP.toCharArray()) })
        // The wait ends, and a right App Password clears the lock and the count.
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) }).session.close()
        assertEquals(0, vault.failureCountForTesting())
        assertEquals(0L, runBlocking { vault.waitRemainingMs() })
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

    @Test
    fun aBlobOfTheReleasedFormOpensAndIsStoredAgainInTheCurrentForm() {
        val session = openApp()
        val vaultKey = session.copyOfVaultKey()
        val wallet = session.createWallet()
        installReleasedForm(session)
        session.close()
        val file = File(layout.root, BiometricUnlock.BLOB_FILE_NAME)
        var fileWhenReleasedKeyDeleted: ByteArray? = null
        biometric.onReleasedKeyDeleted = { fileWhenReleasedKeyDeleted = file.readBytes() }

        val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session

        assertEquals(0, opened.side)
        assertEquals(listOf(wallet), opened.listWallets())
        opened.close()
        assertContentEquals(vaultKey + 0.toByte(), FakeBiometricSeal.open(file.readBytes()), "aux.bin is now in the current form")
        assertFalse(biometric.releasedKeyPresent(), "the Lumio 1.1.0 key is deleted")
        assertTrue(biometric.keyMade)
        assertContentEquals(file.readBytes(), fileWhenReleasedKeyDeleted, "the 1.1.0 key is deleted only after the new file is written")
        val again = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session
        assertContentEquals(vaultKey, again.copyOfVaultKey())
        again.close()
    }

    @Test
    fun aDeclinedPromptLeavesTheReleasedBlobAsItIs() {
        val session = openApp()
        val blob = installReleasedForm(session)
        session.close()
        biometric.passes = false

        assertEquals(BiometricOutcome.Declined, runBlocking { unlock.unlock(vault) })

        assertContentEquals(blob, File(layout.root, BiometricUnlock.BLOB_FILE_NAME).readBytes())
        assertTrue(biometric.releasedKeyPresent())
        assertFalse(biometric.keyMade)
        assertTrue(unlock.isOn())
        biometric.passes = true
        assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session.close()
    }

    @Test
    fun aFailedMoveToTheCurrentFormKeepsTheReleasedBlobWorking() {
        val session = openApp()
        val vaultKey = session.copyOfVaultKey()
        val blob = installReleasedForm(session)
        session.close()
        val file = File(layout.root, BiometricUnlock.BLOB_FILE_NAME)
        biometric.sealFails = true

        val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session
        assertContentEquals(vaultKey, opened.copyOfVaultKey(), "the vault opens this time")
        opened.close()

        assertContentEquals(blob, file.readBytes(), "the 1.1.0 file stays")
        assertTrue(biometric.releasedKeyPresent(), "the 1.1.0 key stays")
        biometric.sealFails = false
        assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session.close()
        assertContentEquals(vaultKey + 0.toByte(), FakeBiometricSeal.open(file.readBytes()), "the next unlock moves it")
        assertFalse(biometric.releasedKeyPresent())
    }

    /**
     * The Keystore keeps the 1.1.0 key after the move wrote the current form (a stop between the write and the delete leaves the same
     * state). The file's length says it is the current form, so the next unlock opens with the current key.
     */
    @Test
    fun aRefusedReleasedKeyDeleteAfterTheMoveStillOpensAtTheNextUnlock() {
        val session = openApp()
        val vaultKey = session.copyOfVaultKey()
        installReleasedForm(session)
        session.close()
        biometric.refuseReleasedDelete = true

        assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session.close()
        assertTrue(biometric.releasedKeyPresent(), "the Keystore kept the 1.1.0 key")
        biometric.tried.clear()
        val again = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session
        assertContentEquals(vaultKey, again.copyOfVaultKey())
        again.close()
        assertEquals(listOf("current"), biometric.tried)
        assertTrue(unlock.isOn())
    }

    /** A 1.1.0 key with no file, as a 1.1.0 enable stopped during its prompt leaves it, is deleted by enable, so the next unlock opens. */
    @Test
    fun anEnableDeletesAStaleReleasedKeySoTheNextUnlockOpens() {
        biometric.releasedKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val session = openApp()
        val vaultKey = session.copyOfVaultKey()
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()

        assertFalse(biometric.releasedKeyPresent(), "the stale 1.1.0 key is deleted")
        val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session
        assertContentEquals(vaultKey, opened.copyOfVaultKey())
        opened.close()
    }

    /** A disable whose 1.1.0 key delete the Keystore refused leaves that key. The next enable deletes it, so the unlock after opens. */
    @Test
    fun anEnableAfterADisableThatLeftTheReleasedKeyOpensAtTheNextUnlock() {
        val session = openApp()
        installReleasedForm(session)
        biometric.refuseReleasedDelete = true
        runBlocking { unlock.disable() }
        assertTrue(!unlock.isOn() && biometric.releasedKeyPresent(), "no file, and the 1.1.0 key is left")

        assertTrue(runBlocking { unlock.enable(session) })
        session.close()

        assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session.close()
    }

    /** A stale 1.1.0 key that the Keystore keeps, or whose delete throws, does not stop enable: the file is read by its length. */
    @Test
    fun anEnableWhoseStaleReleasedKeyCannotBeDeletedStillTurnsItOn() {
        listOf<Exception?>(null, IllegalStateException("The Keystore failed.")).forEach { failure ->
            biometric.releasedKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            biometric.refuseReleasedDelete = true
            biometric.releasedDeleteFailure = failure
            val session = openApp()
            val vaultKey = session.copyOfVaultKey()

            assertTrue(runBlocking { unlock.enable(session) }, "enable, with the 1.1.0 key delete ${failure ?: "refused"}")
            session.close()

            assertTrue(biometric.releasedKeyPresent(), "the Keystore kept the 1.1.0 key")
            val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session
            assertContentEquals(vaultKey, opened.copyOfVaultKey())
            opened.close()
            runBlocking { unlock.disable() }
        }
    }

    @Test
    fun anInvalidatedReleasedKeyTurnsItOff() {
        val session = openApp()
        installReleasedForm(session)
        session.close()
        biometric.failure = GeneralSecurityException("The Lumio 1.1.0 key was invalidated by a new enrollment.")

        assertEquals(BiometricOutcome.TurnedOff, runBlocking { unlock.unlock(vault) })

        assertFalse(unlock.isOn())
        assertFalse(File(layout.root, BiometricUnlock.BLOB_FILE_NAME).exists())
        assertFalse(biometric.releasedKeyPresent())
        assertFalse(biometric.keyMade)
        assertEquals(BiometricOutcome.Declined, runBlocking { unlock.unlock(vault) })
    }

    @Test
    fun aDuressUnlockReplacesAReleasedBlobWithACurrentOneForThePromotedVault() {
        val real = openApp()
        installReleasedForm(real)
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { decoy -> decoy.createWallet() } })
        real.close()

        val promoted = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(DURESS.toCharArray()) }).session
        val promotedKey = promoted.copyOfVaultKey()
        // The cleanup needs the session, so it stays open until the cleanup ends and the promotion is complete (see Vault.awaitCleanup).
        runBlocking { vault.awaitCleanup() }
        promoted.close()

        assertTrue(unlock.isOn(), "biometric unlock stays on for the promoted vault")
        assertContentEquals(promotedKey + 1.toByte(), FakeBiometricSeal.open(File(layout.root, BiometricUnlock.BLOB_FILE_NAME).readBytes()))
        assertFalse(biometric.releasedKeyPresent(), "the Lumio 1.1.0 key is deleted")
        val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session
        assertEquals(1, opened.side)
        assertContentEquals(promotedKey, opened.copyOfVaultKey())
        opened.close()
    }

    @Test
    fun theReleasedBlobLayoutIsReadAsItWasWritten() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val plain = ByteArray(VaultKeyFile.KEY_BYTES + 1) { (it * 7 + 1).toByte() }

        val blob = releasedSeal(key, plain)
        val wrapped = BiometricUnlock.releasedWrapped(blob)

        // lumio-v1.1.0: a 12-byte GCM IV from the cipher, then the ciphertext with its 128-bit tag.
        assertEquals(12 + plain.size + 16, blob.size)
        assertContentEquals(blob.copyOf(12), wrapped.iv)
        assertContentEquals(blob.copyOfRange(12, blob.size), wrapped.ciphertext)
        assertContentEquals(plain, VaultKeystore.releasedBiometricDecryptCipher(key, wrapped.iv).doFinal(wrapped.ciphertext))
    }

    /** The form of the file is read from its length: a seal as lumio-v1.1.0 made it is 61 bytes, a seal by the current RSA cipher is 256. */
    @Test
    fun theFormOfTheFileIsReadFromItsLength() {
        val plain = ByteArray(VaultKeyFile.KEY_BYTES + 1) { (it * 7 + 1).toByte() }
        val released = releasedSeal(KeyGenerator.getInstance("AES").apply { init(256) }.generateKey(), plain)
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val current = VaultKeystore.biometricCipher(Cipher.ENCRYPT_MODE, pair.public).doFinal(plain)

        assertEquals(61, released.size)
        assertTrue(BiometricUnlock.isReleasedForm(released.size.toLong()))
        assertEquals(256, current.size)
        assertFalse(BiometricUnlock.isReleasedForm(current.size.toLong()))
        assertContentEquals(plain, VaultKeystore.biometricCipher(Cipher.DECRYPT_MODE, pair.private).doFinal(current))
        assertFalse(BiometricUnlock.isReleasedForm(FakeBiometricSeal.seal(plain).size.toLong()), "the test seal is read as the current form")
    }

    /** A file of the 1.1.0 form whose 1.1.0 key is gone turns it off, even with a current key there: that key is never tried on it. */
    @Test
    fun aReleasedBlobWithoutItsKeyTurnsItOffEvenWithACurrentKey() {
        val session = openApp()
        installReleasedForm(session)
        session.close()
        biometric.releasedKey = null
        biometric.keyMade = true

        assertEquals(BiometricOutcome.TurnedOff, runBlocking { unlock.unlock(vault) })

        assertEquals(listOf("1.1.0"), biometric.tried)
        assertFalse(unlock.isOn())
        assertFalse(biometric.keyMade)
    }

    /** A current-form file whose current key is invalidated turns it off, even with a 1.1.0 key left: only the current key is tried. */
    @Test
    fun anInvalidatedCurrentKeyTurnsItOffEvenWithAReleasedKeyLeft() {
        val session = openApp()
        assertTrue(runBlocking { unlock.enable(session) })
        session.close()
        biometric.releasedKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        biometric.refuseReleasedDelete = true
        biometric.tried.clear()
        biometric.failure = GeneralSecurityException("The current key was invalidated by a new enrollment.")

        assertEquals(BiometricOutcome.TurnedOff, runBlocking { unlock.unlock(vault) })

        assertEquals(listOf("current"), biometric.tried)
        assertFalse(unlock.isOn())
    }

    /** A file of the 1.1.0 form that opens but names another vault turns it off, and nothing is sealed in the current form. */
    @Test
    fun aReleasedBlobOfAnotherVaultTurnsItOffAndIsNotMoved() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        biometric.releasedKey = key
        keystore.biometricKeyPresent = false
        File(layout.root, BiometricUnlock.BLOB_FILE_NAME).writeBytes(releasedSeal(key, ByteArray(VaultKeyFile.KEY_BYTES) { 9 } + 0.toByte()))

        assertEquals(BiometricOutcome.TurnedOff, runBlocking { unlock.unlock(vault) })

        assertFalse(biometric.keyMade, "nothing was sealed in the current form")
        assertFalse(unlock.isOn())
        assertFalse(biometric.releasedKeyPresent())
    }

    /** A promotion marker deletes a file of the 1.1.0 form unopened, as it does the current form. */
    @Test
    fun aPromotionMarkerDeletesAReleasedBlobUnopened() {
        val run = stopPromotionAt(STOPS_AFTER_COMMIT.single { it.name == "new-file-in-place" })
        assertTrue(run.promotionMarked())
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        run.biometric.releasedKey = key
        run.file.writeBytes(releasedSeal(key, run.oldSealed))
        run.biometric.tried.clear()

        assertEquals(BiometricOutcome.TurnedOff, runBlocking { run.unlock.unlock(run.vault) })

        assertTrue(run.biometric.tried.isEmpty(), "the seal of the old vault is deleted unopened")
        assertFalse(run.file.exists())
    }

    /** A 1.1.0 file next to a current key left by a move that stopped before its write opens with the 1.1.0 key, and is moved. */
    @Test
    fun aReleasedBlobNextToAStaleCurrentKeyOpensWithTheReleasedKey() {
        val session = openApp()
        val vaultKey = session.copyOfVaultKey()
        installReleasedForm(session)
        session.close()
        biometric.keyMade = true

        val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session
        assertContentEquals(vaultKey, opened.copyOfVaultKey())
        opened.close()

        assertEquals(listOf("1.1.0"), biometric.tried)
        assertContentEquals(vaultKey + 0.toByte(), FakeBiometricSeal.open(File(layout.root, BiometricUnlock.BLOB_FILE_NAME).readBytes()))
    }

    /** The Duress reseal of a 1.1.0 file whose 1.1.0 key delete throws keeps the new seal, and biometric unlock opens the promoted vault. */
    @Test
    fun aDuressResealWhoseReleasedKeyDeleteFailsStillOpensThePromotedVault() {
        val real = openApp()
        installReleasedForm(real)
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { decoy -> decoy.createWallet() } })
        real.close()
        biometric.releasedDeleteFailure = GeneralSecurityException("The Keystore refused the delete.")

        val promotedKey = promoteByDuress()

        assertTrue(unlock.isOn(), "biometric unlock stays on for the promoted vault")
        assertTrue(biometric.releasedKeyPresent(), "the Keystore kept the 1.1.0 key")
        val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session
        assertEquals(1, opened.side)
        assertContentEquals(promotedKey, opened.copyOfVaultKey())
        opened.close()
    }

    /** The Duress reseal of a current-form file next to a 1.1.0 key the Keystore kept seals the promoted vault, and it opens. */
    @Test
    fun aDuressResealOfTheCurrentFormNextToAStaleReleasedKeyOpensThePromotedVault() {
        val real = openApp()
        assertTrue(runBlocking { unlock.enable(real) })
        biometric.releasedKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        biometric.refuseReleasedDelete = true
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { decoy -> decoy.createWallet() } })
        real.close()

        val promotedKey = promoteByDuress()

        assertTrue(unlock.isOn())
        val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session
        assertEquals(1, opened.side)
        assertContentEquals(promotedKey, opened.copyOfVaultKey())
        opened.close()
    }

    /** The Duress reseal of a current-form file deletes a 1.1.0 key the Keystore lets go, as every writer of the current form does (#3333). */
    @Test
    fun aDuressResealOfTheCurrentFormDeletesAStaleReleasedKey() {
        val real = openApp()
        assertTrue(runBlocking { unlock.enable(real) })
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { decoy -> decoy.createWallet() } })
        real.close()
        // Set only now, so neither enable nor the Duress setup deletes it: only the promotion's reseal can.
        biometric.releasedKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        val promotedKey = promoteByDuress()

        assertFalse(biometric.releasedKeyPresent(), "the reseal deleted the 1.1.0 key")
        assertTrue(unlock.isOn())
        val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { unlock.unlock(vault) }).session
        assertEquals(1, opened.side)
        assertContentEquals(promotedKey, opened.copyOfVaultKey())
        opened.close()
    }

    /** The Duress reseal of a 1.1.0 file that cannot create the current key drops the old file and both keys: no seal of the old vault stays. */
    @Test
    fun aDuressResealThatCannotCreateTheCurrentKeyDropsTheReleasedBlob() {
        val real = openApp()
        installReleasedForm(real)
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { decoy -> decoy.createWallet() } })
        real.close()
        sharedKeys.createFails = true

        promoteByDuress()

        assertFalse(unlock.isOn())
        assertFalse(biometric.releasedKeyPresent())
        assertEquals(BiometricOutcome.Declined, runBlocking { unlock.unlock(vault) })
    }

    /** Unlocks with the Duress Password, waits for the promotion's cleanup, and returns the promoted Vault Key. */
    private fun promoteByDuress(): ByteArray {
        val promoted = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(DURESS.toCharArray()) }).session
        val promotedKey = promoted.copyOfVaultKey()
        runBlocking { vault.awaitCleanup() }
        promoted.close()
        return promotedKey
    }

    /**
     * Puts biometric unlock of the vault that [session] has open in the Lumio 1.1.0 form: the 1.1.0 AES key, no current key, and the file
     * as lumio-v1.1.0 sealed the Vault Key and side. Returns the file's bytes.
     */
    private fun installReleasedForm(session: VaultSession): ByteArray {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        biometric.releasedKey = key
        keystore.biometricKeyPresent = false
        val blob = releasedSeal(key, session.copyOfVaultKey() + session.side.toByte())
        File(layout.root, BiometricUnlock.BLOB_FILE_NAME).writeBytes(blob)
        return blob
    }

    /**
     * The seal of lumio-v1.1.0 (`AndroidBiometricCrypto.wrap`, then `BiometricUnlock.enable`): AES/GCM/NoPadding under [key] with the IV
     * that the cipher picks and the default 128-bit tag, written as the IV, then the ciphertext.
     */
    private fun releasedSeal(key: SecretKey, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        return cipher.iv + cipher.doFinal(plain)
    }

    /** The vault's in-memory Keystore, sharing the biometric keys that [FakeBiometric] holds, as the app's one Keystore does. */
    private inner class SharedBiometricKeys : VaultKeys by keystore {
        /** True while the Keystore refuses to create the current key. */
        var createFails = false

        override fun createBiometricKey() {
            if (createFails) throw GeneralSecurityException("The Keystore refused the key.")
            keystore.createBiometricKey()
            biometric.createKey()
        }

        override fun deleteReleasedBiometricKey() = biometric.deleteReleasedKey()

        override fun deleteBiometricKey() {
            keystore.deleteBiometricKey()
            biometric.deleteKey()
        }
    }

    /**
     * A promotion that stops at any step after its commit, with biometric unlock on: the next biometric unlock opens the promoted vault, or
     * turns biometric unlock off with the sealed key deleted. It never opens the key sealed before the promotion, and counts no wrong try.
     */
    @Test
    fun aKillAtAnyStepAfterThePromotionCommitLeavesNoSealedKeyOfTheOldVault() {
        STOPS_AFTER_COMMIT.forEach { point ->
            val run = stopPromotionAt(point)
            val failures = run.vault.failureCountForTesting()

            when (val outcome = runBlocking { run.unlock.unlock(run.vault) }) {
                is BiometricOutcome.Unlocked -> {
                    assertEquals(1, outcome.session.side, "[${point.name}] the promoted vault opens")
                    assertContentEquals(run.promotedKey, outcome.session.copyOfVaultKey(), "[${point.name}] the promoted vault opens")
                    outcome.session.close()
                }
                BiometricOutcome.TurnedOff -> {
                    assertFalse(run.file.exists(), "[${point.name}] the sealed key is deleted")
                    assertFalse(run.unlock.isOn(), "[${point.name}] biometric unlock is off")
                }
                BiometricOutcome.Declined -> fail("[${point.name}] the prompt passes, so the outcome is not Declined")
                BiometricOutcome.DeviceLocked -> fail("[${point.name}] no key is refused")
                BiometricOutcome.KeystoreUnavailable -> fail("[${point.name}] the Keystore does not throw")
            }
            assertTrue(run.biometric.opened.none { it.contentEquals(run.oldSealed) }, "[${point.name}] the key sealed before the promotion is never opened")
            assertEquals(failures, run.vault.failureCountForTesting(), "[${point.name}] no wrong try is counted")
        }
    }

    /**
     * After the same stops, a password unlock opens the promoted vault, and its sealed key then opens the promoted vault or is deleted. The
     * marker is cleared only after that: at every write that clears it, no sealed key of the old vault is on disk.
     */
    @Test
    fun aPasswordUnlockAfterAnInterruptedPromotionRepairsOrDropsTheSealedKey() {
        STOPS_AFTER_COMMIT.forEach { point ->
            val run = stopPromotionAt(point)
            val staleWhenCleared = mutableListOf<Boolean>()
            run.vault.syncMarkerFolder = { dir ->
                syncDirectory(dir)
                if (!run.promotionMarked()) staleWhenCleared += run.sealedKeyIsOld()
            }

            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            val promoted = assertIs<UnlockResult.Unlocked>(runBlocking { run.vault.unlock(DURESS.toCharArray()) }, point.name).session
            runBlocking { run.vault.awaitCleanup() }
            assertEquals(1, promoted.side, "[${point.name}] the promoted vault opens")
            assertContentEquals(run.promotedKey, promoted.copyOfVaultKey(), "[${point.name}] the promoted vault opens")
            promoted.close()

            assertFalse(run.promotionMarked(), "[${point.name}] the cleanup cleared the marker")
            assertTrue(staleWhenCleared.isNotEmpty() && staleWhenCleared.none { it }, "[${point.name}] the marker is cleared only once no old sealed key is left")
            if (run.file.exists()) {
                assertContentEquals(run.promotedKey + 1.toByte(), FakeBiometricSeal.open(run.file.readBytes()), "[${point.name}] sealed for the promoted vault")
                val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { run.unlock.unlock(run.vault) }, point.name).session
                assertContentEquals(run.promotedKey, opened.copyOfVaultKey(), "[${point.name}] biometric unlock opens the promoted vault")
                opened.close()
            }
            assertTrue(run.biometric.opened.none { it.contentEquals(run.oldSealed) }, "[${point.name}] the key sealed before the promotion is never opened")
        }
    }

    /** A promotion that stops before its commit did not happen: biometric unlock stays on and opens the vault from before, as without one. */
    @Test
    fun aPromotionThatNeverCommittedKeepsBiometricUnlock() {
        STOPS_BEFORE_COMMIT.forEach { point ->
            val run = stopPromotionAt(point)

            val opened = assertIs<BiometricOutcome.Unlocked>(runBlocking { run.unlock.unlock(run.vault) }, point.name).session

            assertEquals(0, opened.side, "[${point.name}] the vault from before opens")
            assertContentEquals(run.oldSealed.copyOf(run.oldSealed.size - 1), opened.copyOfVaultKey(), "[${point.name}] the vault from before opens")
            opened.close()
            assertTrue(run.unlock.isOn(), "[${point.name}] biometric unlock stays on")
            assertFalse(run.promotionMarked(), "[${point.name}] the recovery dropped the marker")
        }
    }

    private fun openApp(): VaultSession = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(APP.toCharArray()) }).session

    private fun ByteArray.holds(part: ByteArray): Boolean = (0..size - part.size).any { start ->
        part.indices.all { this[start + it] == part[it] }
    }

    /** A point at which a promotion stops: its [name], which names its folder too, and how it is armed before the Duress Password unlock. */
    private class StopPoint(val name: String, val arm: (Vault, DyingKeys) -> Unit)

    /** A process that dies, thrown from a test hook. */
    private class Killed : Error()

    /** The test Keystore, with a kill at the commit's save of the failure state once [armed]. */
    private class DyingKeys(private val keys: MemoryKeystore) : VaultKeys by keys {
        var armed = false
        private var saves = 0

        override fun createFailureMacKey(seq: Long): SecretKey {
            // The first save is the counted try. The second is the commit's, which the process does not survive.
            if (armed && ++saves >= 2) throw Killed()
            return keys.createFailureMacKey(seq)
        }
    }

    /**
     * What a stopped promotion left, in its own folder: the vault as a new process opens it, its biometric unlock and sealed key file, the
     * value sealed before the promotion (the old Vault Key and side 0), and the promoted Vault Key.
     */
    private class Stopped(
        val vault: Vault,
        val keys: MemoryKeystore,
        val layout: VaultLayout,
        val biometric: FakeBiometric,
        val unlock: BiometricUnlock,
        val file: File,
        val oldSealed: ByteArray,
        val promotedKey: ByteArray,
    ) {
        /** True while the marker is pending or claimed for the `unlock.bin` in place or a temp file beside it. */
        fun promotionMarked(): Boolean {
            val temps = layout.root.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("unlock.bin.") && it.name.endsWith(".tmp") }
            val digests = (listOf(layout.vaultKey) + temps).filter { it.isFile }.map { VaultKeyFile.digestOf(it.readBytes()) }
            val marker = layout.promotionMarker.takeIf { it.isFile }?.readBytes() ?: return false
            return digests.any { digest ->
                listOf("pending", "claimed").any { label ->
                    MessageDigest.isEqual(marker, keys.slotMac("lensly-promote-v1|$label|$digest".toByteArray(Charsets.US_ASCII)))
                }
            }
        }

        /** True when the sealed key file holds the value sealed before the promotion. */
        fun sealedKeyIsOld(): Boolean = file.exists() && FakeBiometricSeal.open(file.readBytes()).contentEquals(oldSealed)
    }

    /**
     * A vault in its own folder with biometric unlock on and a Duress Password, whose Duress Password unlock stops at [point]. The vault is
     * then opened again, as a new process would after a kill.
     */
    private fun stopPromotionAt(point: StopPoint): Stopped {
        val runLayout = VaultLayout(File(tmp.root, "vault-${point.name}"), File(tmp.root, "photos-${point.name}"))
        val runKeys = MemoryKeystore()
        val dying = DyingKeys(runKeys)
        val first = Vault(runLayout, dying, clock, KDF)
        val runBiometric = FakeBiometric()
        val file = File(runLayout.root, BiometricUnlock.BLOB_FILE_NAME)
        assertEquals(CreateResult.Created, runBlocking { first.create(APP.toCharArray()) })
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val real = assertIs<UnlockResult.Unlocked>(runBlocking { first.unlock(APP.toCharArray()) }).session
        val oldSealed = real.copyOfVaultKey() + 0.toByte()
        assertTrue(runBlocking { BiometricUnlock(file, runBiometric).enable(real) })
        var promotedKey = ByteArray(0)
        val duress = runBlocking {
            first.setDuress(real, DURESS.toCharArray()) { decoy ->
                decoy.createWallet()
                promotedKey = decoy.copyOfVaultKey()
            }
        }
        assertEquals(DuressResult.Enabled, duress)
        real.close()
        runBlocking { first.awaitPhotoCopies() }

        point.arm(first, dying)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        try {
            (runBlocking { first.unlock(DURESS.toCharArray()) } as? UnlockResult.Unlocked)?.session?.close()
        } catch (e: Killed) {
            // The process died at the point.
        }

        FailureStore.forget(runLayout.root)
        val reopened = Vault(runLayout, runKeys, clock, KDF)
        runBiometric.opened.clear()
        return Stopped(reopened, runKeys, runLayout, runBiometric, BiometricUnlock(file, runBiometric), file, oldSealed, promotedKey)
    }

    /**
     * Stands in for the biometric key: [FakeBiometricSeal] in place of the RSA seal, and a prompt that passes or fails as the test says. The
     * Lumio 1.1.0 key is a real AES key, opened with the app's own 1.1.0 cipher.
     */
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
        var releasedKey: SecretKey? = null
        var onReleasedKeyDeleted: (() -> Unit)? = null

        /** True while the Keystore refuses to delete the 1.1.0 key, as `AndroidBiometricCrypto` swallows such a refusal. */
        var refuseReleasedDelete = false

        /** Thrown by a 1.1.0 key delete, as the Keystore backend of the promotion reseal throws a refusal. */
        var releasedDeleteFailure: Exception? = null

        /** The form each unwrap tried, in order: "current" or "1.1.0". */
        val tried = mutableListOf<String>()

        /** A copy of every value a prompt opened. */
        val opened = mutableListOf<ByteArray>()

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
            tried += "current"
            onPrompt?.invoke()
            failure?.let { throw it }
            if (!keyMade) throw GeneralSecurityException("No biometric key.")
            return if (passes) (substitute ?: FakeBiometricSeal.open(wrapped.ciphertext)).also { opened += it.copyOf() } else null
        }

        override fun deleteKey() {
            keyMade = false
            if (!refuseReleasedDelete) releasedKey = null
        }

        fun releasedKeyPresent(): Boolean = releasedKey != null

        override suspend fun unwrapReleased(wrapped: WrappedKey): ByteArray? {
            tried += "1.1.0"
            onPrompt?.invoke()
            failure?.let { throw it }
            val key = releasedKey ?: throw GeneralSecurityException("No Lumio 1.1.0 biometric key.")
            return if (passes) VaultKeystore.releasedBiometricDecryptCipher(key, wrapped.iv).doFinal(wrapped.ciphertext) else null
        }

        override fun deleteReleasedKey() {
            releasedDeleteFailure?.let { throw it }
            if (refuseReleasedDelete) return
            releasedKey = null
            onReleasedKeyDeleted?.invoke()
        }
    }

    private companion object {
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "not-the-app-password-2"
        const val CHANGED = "Vk8#Rw2!Lq6Zn4Tp9Xb"
        const val DURESS ="Hj3\$kP9wQz!Lm6Tn2Ysd"

        /** The steps after the commit at which a promotion can stop: four kills, a folder sync that fails, and a cleanup that never runs. */
        val STOPS_AFTER_COMMIT = listOf(
            StopPoint("state-names-new-file") { vault, _ -> vault.syncPromotionFolder = { throw Killed() } },
            StopPoint("folder-sync-fails") { vault, _ -> vault.syncPromotionFolder = { throw IOException("the folder cannot be synced") } },
            StopPoint("old-file-overwritten") { vault, _ ->
                vault.overwriteKeyFile = { file ->
                    overwriteInPlace(file)
                    throw Killed()
                }
            },
            StopPoint("new-file-in-place") { vault, _ -> vault.promotionCommitted = { throw Killed() } },
            StopPoint("cleanup-never-ran") { vault, _ -> vault.skipCleanupForTesting = true },
        )

        /** The steps before the commit: the marker is written, and the failure state is about to name the new file. */
        val STOPS_BEFORE_COMMIT = listOf(
            StopPoint("marker-written") { vault, _ -> vault.syncMarkerFolder = { throw Killed() } },
            StopPoint("state-save") { _, keys -> keys.armed = true },
        )
    }
}
