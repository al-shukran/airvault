package app.lumio

import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.BLOB_VERSION
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.DuressResult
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
import app.lensly.core.vault.VaultRecordNames
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.photoMarkHookForTesting
import app.lumio.data.config.DisplaySettings
import app.lumio.data.config.DisplaySettingsStore
import app.lumio.data.config.FinishItem
import app.lumio.data.config.FinishSetupStore
import app.lumio.data.config.PreferRpcStore
import app.lumio.data.config.TransactionSettings
import app.lumio.data.config.TransactionSettingsStore
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallets
import app.lumio.ui.firstrun.NewPasswordProblem
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.SecretKey
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The Duress Password set: the new password is checked first, then the current one when the step asks for it, and then the set. The App Password
 * opens the real wallets and the Duress Password opens an empty Lumio, and the two passwords are never the same.
 */
class DuressPasswordTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    // Lazy, because the rule creates the temporary folder only after the test instance is built.
    private val layout: VaultLayout by lazy { VaultLayout(File(tmp.root, "lumio-vault")) }
    private var erasedCalls = 0
    private val vault: Vault by lazy { Vault(layout, keys, clock, KDF, onErased = { erasedCalls++ }) }

    /** The Keystore of the vault. While [lockOnHeaderCheck] is set, the first check of the vault header closes the session, as a lock mid-set does. */
    private var lockOnHeaderCheck = false
    /** The vault key file before a set. While it is set, the first folder key read after the set has written a new key file closes the session. */
    private var keyFileBeforeSet: ByteArray? = null
    /** Once set, every save of the failure state after [savesAllowed] more fails, so the drop of a committed decoy cannot write its key file. */
    private var failSaves = false
    private var savesAllowed = 0
    private var refusal: () -> VaultException = { VaultException("The Keystore refused the key.") }
    private val memory = MemoryKeystore()
    /** Once set, the device authentication runs out after the next use of the hardware key, so the check passes and the write asks again. */
    private var authEndsAfterNextUse = false
    private val keys: VaultKeys = object : VaultKeys by memory {
        override fun hardwareKey(): SecretKey = memory.hardwareKey().also { if (authEndsAfterNextUse) memory.hardwareAuthRequired = true }

        override fun headerMac(message: ByteArray): ByteArray {
            if (lockOnHeaderCheck) {
                lockOnHeaderCheck = false
                gate.lock()
            }
            return memory.headerMac(message)
        }

        override fun folderKey(keyId: String): SecretKey? {
            // The set commits the new key file before it purges the old decoy, and that purge reads a folder key: a lock there is after the commit.
            keyFileBeforeSet?.let { before ->
                if (!layout.vaultKey.readBytes().contentEquals(before)) {
                    keyFileBeforeSet = null
                    gate.lock()
                }
            }
            return memory.folderKey(keyId)
        }

        override fun createFailureMacKey(seq: Long): SecretKey {
            if (failSaves && savesAllowed-- <= 0) throw refusal()
            return memory.createFailureMacKey(seq)
        }
    }
    private val gate: VaultGate by lazy { testVaultGate(vault) }

    @Test
    fun theDuressPasswordOpensAnEmptyLumioAndTheAppPasswordOpensTheWallets() = runBlocking {
        create()

        assertEquals(PasswordChange.Changed, setLumioDuressPassword(gate, REAL, DURESS, DURESS))
        gate.lock()

        val real = unlocked(unlockAfterDelay(REAL))
        assertEquals(0, real.side)
        assertEquals(listOf("Demo"), PairedWallets.list(real).map { it.name })
        real.close()

        val decoy = unlocked(unlockAfterDelay(DURESS))
        assertEquals(1, decoy.side)
        assertEquals(emptyList(), PairedWallets.list(decoy), "The decoy holds no paired wallet.")
        assertEquals(emptySet(), FinishSetupStore.read(decoy).done, "The decoy starts with nothing ticked.")
        decoy.close()
    }

    /** The owner cancels the phone's own check of the right current password: no Duress Password is set, and the vault stays open (#4324). */
    @Test
    fun aCancelledDeviceCheckSetsNoDuressPassword() = runBlocking {
        create()
        val before = layout.vaultKey.readBytes()
        memory.hardwareAuthRequired = true

        assertEquals(PasswordChange.Cancelled, setLumioDuressPassword(gate, REAL, DURESS, DURESS))

        assertContentEquals(before, layout.vaultKey.readBytes(), "No Duress Password was written.")
        assertNotNull(gate.openSession(), "The vault stays open.")
        assertEquals(1, vault.failureCountForTesting(), "The try is counted.")
    }

    /** The right current password passes, and the owner cancels the prompt of the write: the earlier Duress Password and its decoy stay (#4341). */
    @Test
    fun aDeclinedWriteKeepsTheEarlierDuressPassword() = runBlocking {
        create()
        assertEquals(PasswordChange.Changed, setLumioDuressPassword(gate, REAL, DURESS, DURESS))
        val before = layout.vaultKey.readBytes()
        authEndsAfterNextUse = true

        assertEquals(PasswordChange.WriteDeclined, setLumioDuressPassword(gate, REAL, OTHER, OTHER))

        assertContentEquals(before, layout.vaultKey.readBytes(), "No Duress Password was written.")
        assertNotNull(gate.openSession(), "The vault stays open.")
        assertEquals(0, vault.failureCountForTesting(), "No try is counted.")
        assertEquals(setOf(FinishItem.DURESS), FinishSetupStore.read(gate.openSession()!!).done, "The tick of the earlier one stays.")
        authEndsAfterNextUse = false
        memory.hardwareAuthRequired = false
        gate.lock()
        assertEquals(UnlockResult.Rejected, unlockAfterDelay(OTHER))
        assertEquals(0, unlocked(unlockAfterDelay(REAL)).also { it.close() }.side)
        assertEquals(1, unlocked(unlockAfterDelay(DURESS)).also { it.close() }.side)
    }

    // The setup writes the decoy's transaction settings, which a promotion keeps when they cannot be read (#3572): a finished setup reads the defaults.
    @Test
    fun theDecoyOfAFinishedSetupReadsTheDefaultTransactionSettings() = runBlocking {
        create()
        TransactionSettingsStore.write(gate.openSession()!!, TransactionSettings(hideSpam = false, lastChanceSeconds = 300))

        assertEquals(PasswordChange.Changed, setLumioDuressPassword(gate, REAL, DURESS, DURESS))
        gate.lock()

        val promoted = unlocked(unlockAfterDelay(DURESS))
        try {
            assertEquals(TransactionSettings(), TransactionSettingsStore.read(promoted))
        } finally {
            vault.awaitCleanup()
            promoted.close()
        }
    }

    // #3572: the claim of a promotion gives a deleted transaction-settings record a file, which read as never saved, so the pause fell to 60 s.
    @Test
    fun aTransactionSettingsRecordDeletedBeforeAPromotionReadsAsDamaged() = runBlocking {
        create()
        val file = setDuressKeepingTheDecoyRecordFile()
        assertTrue(file.delete())

        assertEquals(TransactionSettings.UNREADABLE, promotedTransactionSettings())
        assertTrue(file.isFile, "the claim gives the record a file")
    }

    // #3572: a kill before the setup wrote the decoy's records leaves the spare's random bytes, which the claim reset to never saved.
    @Test
    fun aTransactionSettingsRecordThatAKillLeftUnwrittenReadsAsDamagedAfterAPromotion() = runBlocking {
        create()
        val file = setDuressKeepingTheDecoyRecordFile()
        file.writeBytes(ByteArray(file.length().toInt()).also { java.security.SecureRandom().nextBytes(it); it[0] = BLOB_VERSION })

        assertEquals(TransactionSettings.UNREADABLE, promotedTransactionSettings())
    }

    // #3586: the setup writes the decoy's display and prefer-RPC settings, which a promotion keeps when they cannot be read: a finished setup reads
    // the defaults, whatever the real vault holds.
    @Test
    fun theDecoyOfAFinishedSetupReadsTheDefaultDisplayAndPreferRpcSettings() = runBlocking {
        create()
        gate.openSession()!!.let {
            PreferRpcStore.write(it, true)
            DisplaySettingsStore.write(it, DisplaySettings(smallBalanceUsd = 5.0))
        }

        assertEquals(PasswordChange.Changed, setLumioDuressPassword(gate, REAL, DURESS, DURESS))
        gate.lock()

        assertEquals(false to DisplaySettings(), promoted { PreferRpcStore.read(it) to DisplaySettingsStore.read(it) })
    }

    // #3586: a promotion reset a display or prefer-RPC record that fails authentication to no value, which reads as the defaults: explorers were
    // asked again and balances under $1 hidden again. Kept, it reads as its safest value (#3578).
    @Test
    fun displayAndPreferRpcRecordsThatFailAuthenticationKeepTheirSafestValuesThroughAPromotion() = runBlocking {
        create()
        setDuressKeepingTheDecoyRecordFiles(PreferRpcStore.RECORD, DisplaySettingsStore.RECORD).forEach { file ->
            file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
        }

        assertEquals(true to DisplaySettings.UNREADABLE, promoted { PreferRpcStore.read(it) to DisplaySettingsStore.read(it) })
    }

    // #3586: a kill before the setup wrote the decoy's records leaves the spare's random bytes, which the claim reset to never saved.
    @Test
    fun displayAndPreferRpcRecordsThatAKillLeftUnwrittenReadAsDamagedAfterAPromotion() = runBlocking {
        create()
        setDuressKeepingTheDecoyRecordFiles(PreferRpcStore.RECORD, DisplaySettingsStore.RECORD).forEach { file ->
            file.writeBytes(ByteArray(file.length().toInt()).also { java.security.SecureRandom().nextBytes(it); it[0] = BLOB_VERSION })
        }

        assertEquals(true to DisplaySettings.UNREADABLE, promoted { PreferRpcStore.read(it) to DisplaySettingsStore.read(it) })
    }

    /** Sets [DURESS] with Lumio's decoy steps, and gives the file of the decoy's transaction-settings record. */
    private suspend fun setDuressKeepingTheDecoyRecordFile(): File = setDuressKeepingTheDecoyRecordFiles(TransactionSettingsStore.RECORD).single()

    /** Sets [DURESS] with Lumio's decoy steps, and gives the files of the decoy's records [names], in order. */
    private suspend fun setDuressKeepingTheDecoyRecordFiles(vararg names: String): List<File> {
        lateinit var files: List<File>
        val result = gate.setDuress(gate.openSession()!!, DURESS.toCharArray(), ::populateDecoy) { decoy ->
            fillDecoyRecords(decoy)
            files = names.map { decoy.vaultRecordFileForTesting(it) }
        }
        assertEquals(DuressResult.Enabled, result)
        // The set leaves a run on another thread that rewrites every record file, which would put back a file deleted meanwhile.
        vault.awaitPhotoCopies()
        gate.lock()
        return files
    }

    // #4433: the last write of a set runs in the background and rewrites every record file, so it can put back one that a test deletes meanwhile.
    @Test
    fun theDecoyRecordFilesAreGivenAfterTheLastWriteOfTheSet() = runBlocking {
        create()
        val lastWrite = AtomicBoolean()
        photoMarkHookForTesting = {
            if (it == null) {
                Thread.sleep(200)
                lastWrite.set(true)
            }
        }
        try {
            setDuressKeepingTheDecoyRecordFile()
        } finally {
            photoMarkHookForTesting = null
        }

        assertTrue(lastWrite.get())
    }

    /** Unlocks with [DURESS], which promotes the decoy, and reads its transaction settings. */
    private suspend fun promotedTransactionSettings(): TransactionSettings = promoted { TransactionSettingsStore.read(it) }

    /** Unlocks with [DURESS], which promotes the decoy, waits for the promotion's cleanup, and gives what [read] reads from the promoted vault. */
    private suspend fun <T> promoted(read: (VaultSession) -> T): T {
        val promoted = unlocked(unlockAfterDelay(DURESS))
        try {
            vault.awaitCleanup()
            return read(promoted)
        } finally {
            promoted.close()
        }
    }

    @Test
    fun theFirstRunSetsItWithNoCurrentPasswordAndTicksTheChecklist() = runBlocking {
        create()

        assertEquals(PasswordChange.Changed, setLumioDuressPassword(gate, current = null, password = DURESS, repeat = DURESS))

        assertEquals(setOf(FinishItem.DURESS), FinishSetupStore.read(gate.openSession()!!).done)
        gate.lock()
        assertEquals(1, unlocked(unlockAfterDelay(DURESS)).also { it.close() }.side)
    }

    @Test
    fun aDuressPasswordThatIsTheAppPasswordIsRefusedAndSetsNothing() = runBlocking {
        create()

        assertEquals(
            PasswordChange.NewPassword(NewPasswordProblem.SameAsLumio),
            setLumioDuressPassword(gate, REAL, REAL, REAL),
        )

        assertEquals(emptySet(), FinishSetupStore.read(gate.openSession()!!).done, "Nothing is ticked.")
        gate.lock()
        // The App Password still opens the real vault, and no other password opens a decoy.
        assertEquals(0, unlocked(unlockAfterDelay(REAL)).also { it.close() }.side)
        assertEquals(UnlockResult.Rejected, unlockAfterDelay(DURESS))
    }

    @Test
    fun aWrongCurrentPasswordSetsNothing() = runBlocking {
        create()

        assertEquals(PasswordChange.WrongCurrent, setLumioDuressPassword(gate, WRONG, DURESS, DURESS))

        gate.lock()
        assertEquals(UnlockResult.Rejected, unlockAfterDelay(DURESS))
        assertEquals(0, unlocked(unlockAfterDelay(REAL)).also { it.close() }.side)
    }

    @Test
    fun theNewPasswordIsCheckedBeforeTheCurrentOneIsTried() = runBlocking {
        create()

        // The current password is wrong, so a WrongCurrent here would mean the new password was never checked first.
        assertEquals(PasswordChange.NewPassword(NewPasswordProblem.TooShort), setLumioDuressPassword(gate, WRONG, "short", "short"))
        assertEquals(PasswordChange.NewPassword(NewPasswordProblem.Mismatch), setLumioDuressPassword(gate, WRONG, DURESS, REAL))
    }

    @Test
    fun theAppPasswordCannotBeChangedToTheDuressPassword() = runBlocking {
        create()
        assertEquals(PasswordChange.Changed, setLumioDuressPassword(gate, REAL, DURESS, DURESS))

        // One password must never open both vaults, so the change is refused and the App Password stays.
        assertIs<PasswordChange.NewPassword>(changeLumioPassword(gate, REAL, DURESS, DURESS))

        gate.lock()
        assertEquals(0, unlocked(unlockAfterDelay(REAL)).also { it.close() }.side)
    }

    @Test
    fun aSetWithTheVaultLockedSetsNothing() = runBlocking {
        assertEquals(CreateResult.Created, vault.create(REAL.toCharArray()))

        assertEquals(PasswordChange.Locked, setLumioDuressPassword(gate, current = null, password = DURESS, repeat = DURESS))

        assertEquals(UnlockResult.Rejected, unlockAfterDelay(DURESS))
    }

    @Test
    fun aChecklistRecordThatDoesNotParseDoesNotBlockTheSetAndIsReplaced() = runBlocking {
        create()
        FinishSetupStore.tick(gate.openSession()!!, FinishItem.PAIR)
        gate.openSession()!!.putVaultRecord(FinishSetupStore.RECORD, "not json".encodeToByteArray())

        assertEquals(PasswordChange.Changed, setLumioDuressPassword(gate, REAL, DURESS, DURESS))

        assertEquals(setOf(FinishItem.DURESS), FinishSetupStore.read(gate.openSession()!!).done, "The unreadable record is reset, then ticked.")
        gate.lock()
        assertEquals(1, unlocked(unlockAfterDelay(DURESS)).also { it.close() }.side)
    }

    @Test
    fun aChecklistRecordThatFailsAuthenticationDoesNotBlockTheSetAndIsReplaced() = runBlocking {
        create()
        val session = gate.openSession()!!
        FinishSetupStore.tick(session, FinishItem.PAIR)
        val file = session.vaultRecordFileForTesting(FinishSetupStore.RECORD)
        val bytes = file.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        file.writeBytes(bytes)

        assertEquals(PasswordChange.Changed, setLumioDuressPassword(gate, REAL, DURESS, DURESS))

        assertEquals(setOf(FinishItem.DURESS), FinishSetupStore.read(gate.openSession()!!).done, "The record that fails authentication is reset, then ticked.")
    }

    @Test
    fun aTickThatCannotBeWrittenAfterEnabledAnswersUnavailableAndTheRowReadsNotSet() = runBlocking {
        create()
        // A non-empty folder where the record file goes: the tick reads it as no record, and the write cannot replace it.
        val file = gate.openSession()!!.vaultRecordFileForTesting(FinishSetupStore.RECORD)
        // The vault starts with a file for every record, so it goes first.
        file.delete()
        file.mkdirs()
        File(file, "blocker").writeText("x")

        assertEquals(PasswordChange.Unavailable, setLumioDuressPassword(gate, REAL, DURESS, DURESS))

        assertEquals(emptySet(), FinishSetupStore.read(gate.openSession()!!).done, "No tick was written, so the row reads Not Set.")
    }

    @Test
    fun aLockMidSetLeavesTheRowNotSet() = runBlocking {
        create()
        lockOnHeaderCheck = true

        assertEquals(PasswordChange.Locked, setLumioDuressPassword(gate, current = null, password = DURESS, repeat = DURESS))

        assertFalse(lockOnHeaderCheck, "The lock ran inside the set.")
        val session = unlocked(unlockAfterDelay(REAL))
        assertEquals(emptySet(), FinishSetupStore.read(session).done, "No set returned Enabled, so the row reads Not Set.")
        session.close()
    }

    @Test
    fun aLockAfterTheSetCommitsLeavesTheRowNotSet() = runBlocking {
        create()
        keyFileBeforeSet = layout.vaultKey.readBytes()

        assertEquals(PasswordChange.Locked, setLumioDuressPassword(gate, current = null, password = DURESS, repeat = DURESS))

        assertNull(keyFileBeforeSet, "The lock ran after the new key file was committed.")
        val session = unlocked(unlockAfterDelay(REAL))
        assertEquals(emptySet(), FinishSetupStore.read(session).done, "The tick never ran, so the row reads Not Set.")
        session.close()
    }

    @Test
    fun aRefusedSetWithNoTickBeforeLeavesTheRowNotSet() = runBlocking {
        create()

        assertEquals(PasswordChange.NewPassword(NewPasswordProblem.SameAsLumio), setLumioDuressPassword(gate, REAL, REAL, REAL))

        assertEquals(emptySet(), FinishSetupStore.read(gate.openSession()!!).done)
    }

    @Test
    fun aRefusedSetKeepsTheTickOfTheDuressPasswordThatIsSet() = runBlocking {
        create()
        assertEquals(PasswordChange.Changed, setLumioDuressPassword(gate, REAL, DURESS, DURESS))

        assertEquals(PasswordChange.NewPassword(NewPasswordProblem.SameAsLumio), setLumioDuressPassword(gate, REAL, REAL, REAL))

        assertEquals(setOf(FinishItem.DURESS), FinishSetupStore.read(gate.openSession()!!).done)
    }

    @Test
    fun aClaimThatFailsAndADropThatFailsAnswersErased() = runBlocking {
        create()
        // No spare record file is left, so the decoy's claim after the commit fails (#3019). The commit saves the failure state once; the
        // drop's save fails, so the vault is erased.
        val session = gate.openSession()!!
        val own = VaultRecordNames.KNOWN.map { session.vaultRecordFileForTesting(it).name }.toSet()
        layout.vaultRecords.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".bin") && it.name !in own }.forEach { it.delete() }
        failSaves = true
        savesAllowed = 1

        assertEquals(PasswordChange.Erased, setLumioDuressPassword(gate, current = null, password = DURESS, repeat = DURESS))

        assertFalse(vault.exists(), "The vault was erased.")
        assertEquals(1, erasedCalls)
    }

    /** #3820: a drop that a lock refuses answers as a lock, erases nothing, and leaves the notice for the next unlock. */
    @Test
    fun aClaimThatFailsAndADropThatALockRefusesAnswersLocked() = runBlocking {
        create()
        val session = gate.openSession()!!
        val own = VaultRecordNames.KNOWN.map { session.vaultRecordFileForTesting(it).name }.toSet()
        layout.vaultRecords.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".bin") && it.name !in own }.forEach { it.delete() }
        refusal = { VaultDeviceLockedException() }
        failSaves = true
        savesAllowed = 1

        assertEquals(PasswordChange.Locked, setLumioDuressPassword(gate, current = null, password = DURESS, repeat = DURESS))

        assertTrue(vault.exists())
        assertEquals(0, erasedCalls)
        assertTrue(gate.duressUnfinished)
    }

    @Test
    fun anExceptionAfterTheRecordsAndADropThatFailsLeavesTheDropToTheNextUnlock() = runBlocking {
        create()
        // The real vault holds a photo key, so the set writes the photo copies mark after the commit, and that write throws (#3019).
        gate.openSession()!!.ensurePhotoKeyRecord().fill(0)
        photoMarkHookForTesting = {
            if (it != null) {
                failSaves = true
                throw IllegalStateException("forced")
            }
        }

        val outcome = try {
            setLumioDuressPassword(gate, current = null, password = DURESS, repeat = DURESS)
        } finally {
            photoMarkHookForTesting = null
        }

        assertEquals(PasswordChange.Locked, outcome)
        assertTrue(vault.exists())
        assertEquals(0, erasedCalls)
        assertTrue(gate.duressUnfinished)
    }

    @Test
    fun aCurrentPasswordThatIsTheLastAllowedWrongTryAnswersErased() = runBlocking {
        create()
        assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(REAL.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(ONE_DAY_MS)
            assertEquals(PasswordChange.WrongCurrent, setLumioDuressPassword(gate, WRONG, DURESS, DURESS))
        }
        clock.advance(ONE_DAY_MS)

        // The check erased the vault, so the page leaves as every erase does, not with the wrong-current-password error (#3107).
        assertEquals(PasswordChange.Erased, setLumioDuressPassword(gate, WRONG, DURESS, DURESS))

        assertFalse(vault.exists(), "The vault was erased.")
        assertNull(gate.openSession(), "The open session went with the vault.")
        assertEquals(1, erasedCalls)
    }

    /** Creates the vault with [REAL], opens it into the gate as the gate does, and pairs one wallet in it. */
    private suspend fun create() {
        assertEquals(CreateResult.Created, vault.create(REAL.toCharArray()))
        val session = unlocked(unlockAfterDelay(REAL))
        PairedWallets.save(session, PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Main"))), nowMs = 100L)
        gate.adopt(session, gate.unlockEpoch())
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
        const val REAL = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "Hj3\$kP9wQz!Lm6Tn2Ysd"
        const val OTHER = "Rk5!Wm8#Xc2\$Lp7Vb4Q"
        const val WRONG = "Zx8#Vb2!Nm5\$Qw7%Ld4"
        const val ONE_DAY_MS = 24 * 60 * 60 * 1000L
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}

/** [setLumioDuressPassword] with the test's passwords as text. */
private suspend fun setLumioDuressPassword(gate: VaultGate, current: String?, password: String, repeat: String): PasswordChange =
    setLumioDuressPassword(gate, current?.toCharArray(), password.toCharArray(), repeat.toCharArray())

/** [changeLumioPassword] with the test's passwords as text. */
private suspend fun changeLumioPassword(gate: VaultGate, current: String, password: String, repeat: String): PasswordChange =
    changeLumioPassword(gate, current.toCharArray(), password.toCharArray(), repeat.toCharArray())
