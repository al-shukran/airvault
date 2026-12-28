package app.lensly.ui.navigation

import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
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
import app.lensly.ui.flow.PasswordAccepted
import app.lensly.ui.flow.RemoveDuressPorts
import app.lensly.ui.flow.ShredOutcome
import app.lensly.ui.settings.ChangeOutcome
import java.io.File
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A Duress Password set whose decoy has half-made records and cannot be dropped again erases the vault (#3019). The Settings set reports that
 * erase as [ChangeOutcome.Erased], never as a lock or as an unavailable vault. Once the records are written, such a set keeps the vault.
 */
class DuressSetEraseTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val memory = MemoryKeystore()
    private val layout: VaultLayout by lazy { VaultLayout(File(tmp.root, "vault")) }

    /** Once set, every save of the failure state after [savesAllowed] more fails, so the drop of a committed decoy cannot write its key file. */
    private var armed = false
    private var savesAllowed = 0
    private var refusal: () -> VaultException = { VaultException("The Keystore refused the key.") }
    private val keys: VaultKeys = object : VaultKeys by memory {
        override fun createFailureMacKey(seq: Long): SecretKey {
            if (armed && savesAllowed-- <= 0) throw refusal()
            return memory.createFailureMacKey(seq)
        }
    }
    private var erasedCalls = 0
    private val vault: Vault by lazy { Vault(layout, keys, clock, KDF, onErased = { erasedCalls++ }) }
    private val gate: VaultGate by lazy { testVaultGate(vault) }

    @Test
    fun aClaimThatFailsAndADropThatFailsReportTheErase() {
        val real = open()
        // No spare record file is left, so the decoy's claim after the commit fails. The commit saves the failure state once; the drop's save fails.
        val own = VaultRecordNames.KNOWN.map { real.vaultRecordFileForTesting(it).name }.toSet()
        layout.vaultRecords.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".bin") && it.name !in own }.forEach { it.delete() }
        armed = true
        savesAllowed = 1

        assertEquals(ChangeOutcome.Erased, runBlocking { setDuressWith(gate, DURESS.toCharArray()) })

        assertErased()
    }

    /** #3820: a drop that a lock refuses reads as a lock, erases nothing, and leaves the notice for the next unlock. */
    @Test
    fun aClaimThatFailsAndADropThatALockRefusesReadAsALock() {
        val real = open()
        val own = VaultRecordNames.KNOWN.map { real.vaultRecordFileForTesting(it).name }.toSet()
        layout.vaultRecords.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".bin") && it.name !in own }.forEach { it.delete() }
        refusal = { VaultDeviceLockedException() }
        armed = true
        savesAllowed = 1

        assertEquals(ChangeOutcome.Locked, runBlocking { setDuressWith(gate, DURESS.toCharArray()) })

        assertTrue(vault.exists())
        assertEquals(0, erasedCalls)
        assertTrue(gate.duressUnfinished)
    }

    /** #3820: a lock at the decoy's own commit reads as a lock, for the set and for the removal. */
    @Test
    fun aLockAtTheKeyFileCommitReadsAsALock() {
        open()
        refusal = { VaultDeviceLockedException() }
        armed = true

        assertEquals(ChangeOutcome.Locked, runBlocking { setDuressWith(gate, DURESS.toCharArray()) })
        assertFalse(gate.duressUnfinished)

        armed = false
        val ports = RemoveDuressPorts(gate)
        val accepted = assertIs<PasswordAccepted>(runBlocking { ports.checkPassword(APP.toCharArray()) })
        armed = true
        assertEquals(ShredOutcome.LOCKED, runBlocking { ports.erase(accepted) })
        assertEquals(0, erasedCalls)
    }

    @Test
    fun anExceptionAfterTheRecordsAndADropThatFailsLeaveTheDropToTheNextUnlock() {
        val real = open()
        // The real vault holds a photo key, so the setup writes the photo copies mark after the commit, and that write throws.
        real.ensurePhotoKeyRecord().fill(0)
        photoMarkHookForTesting = {
            if (it != null) {
                armed = true
                throw IllegalStateException("forced")
            }
        }

        val outcome = try {
            runBlocking { setDuressWith(gate, DURESS.toCharArray()) }
        } finally {
            photoMarkHookForTesting = null
        }

        assertEquals(ChangeOutcome.Locked, outcome)
        assertTrue(vault.exists())
        assertEquals(0, erasedCalls)
        assertTrue(gate.duressUnfinished)
    }

    /** Creates the vault with one wallet, and opens it into the gate. */
    private fun open(): VaultSession = runBlocking {
        assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
        val session = assertIs<UnlockResult.Unlocked>(vault.unlock(APP.toCharArray())).session
        session.createWallet()
        gate.adopt(session, gate.unlockEpoch())
        session
    }

    private fun assertErased() {
        assertFalse(vault.exists(), "The vault was erased.")
        assertEquals(1, erasedCalls)
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
