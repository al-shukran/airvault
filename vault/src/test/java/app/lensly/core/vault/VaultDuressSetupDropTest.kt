package app.lensly.core.vault

import java.io.File
import java.io.IOException
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A [Vault.setDuress] that fails after its commit, and whose drop of the new decoy fails too, leaves the drop to a later unlock when no
 * record is half made. The setup fails, the App Password opens every wallet, and after that unlock the new Duress Password opens nothing.
 */
class VaultDuressSetupDropTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val memory = MemoryKeystore()

    /** The saves of the failure state that still succeed. At 0 no new `unlock.bin` can be committed. */
    private var savesLeft = Int.MAX_VALUE
    private var refusal = { VaultException("The Keystore refused the key.") }
    private val keys = object : VaultKeys by memory {
        override fun createFailureMacKey(seq: Long): SecretKey {
            if (savesLeft-- <= 0) throw refusal()
            return memory.createFailureMacKey(seq)
        }
    }
    private var erasedCalls = 0
    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault
    private lateinit var real: VaultSession
    private lateinit var wallets: Set<String>

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos"))
        vault = newVault()
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        real = unlocked()
        wallets = List(3) { real.createWallet() }.toSet()
        // The real vault holds a photo key, so the setup reads it and writes the photo copies mark.
        real.ensurePhotoKeyRecord().fill(0)
    }

    @After
    fun tearDown() {
        photoPrivateKeyHookForTesting = null
        photoMarkHookForTesting = null
        layout.root.setWritable(true)
    }

    @Test
    fun aFailedUnusedListStepAndAFailedDropAreFinishedByALaterUnlock() {
        assertEquals(DuressResult.Failed, failTheUnusedListStep())
        assertKeptThenFinishedByANewProcess()
    }

    @Test
    fun aFailedPhotoStepAndAFailedDropAreFinishedByALaterUnlock() {
        assertEquals(DuressResult.Failed, failThePhotoStep())
        assertKeptThenFinishedByANewProcess()
    }

    @Test
    fun aPhotoStepThatThrowsAndAFailedDropAreFinishedByALaterUnlock() {
        photoMarkHookForTesting = {
            if (it != null) {
                savesLeft = 0
                throw IllegalStateException("forced")
            }
        }
        assertFailsWith<IllegalStateException> { setDuress() }
        photoMarkHookForTesting = null
        savesLeft = Int.MAX_VALUE
        assertKeptThenFinishedByANewProcess()
    }

    @Test
    fun aFolderThatTakesNoWriteAfterTheCommitLeavesTheDropToALaterUnlock() {
        vault.duressSetupCommittedForTesting = { assertTrue(layout.root.setWritable(false)) }
        val result = setDuress()
        assertTrue(layout.root.setWritable(true))
        vault.duressSetupCommittedForTesting = null

        assertEquals(DuressResult.Failed, result)
        assertKept()
        real.close()
        // The journal could not be written either, so this process finishes the drop.
        assertFinishedBy(unlocked())
    }

    @Test
    fun aDropThatFailsAgainAtTheNextUnlockStillOpensTheVaultAndIsFinishedLater() {
        assertEquals(DuressResult.Failed, failThePhotoStep())
        real.close()

        vault.dismissDuressUnfinished()
        val key = layout.vaultKey.readBytes()
        // The unlock saves the counted try and the success, and then the drop's own save fails.
        savesLeft = 2
        val reopened = unlocked()
        savesLeft = Int.MAX_VALUE
        assertEquals(wallets, reopened.listWallets().toSet())
        assertTrue(layout.vaultKey.readBytes().contentEquals(key), "the drop was not committed")
        assertTrue(vault.duressUnfinished, "the Duress Password may be set")
        assertTrue(journal().isFile, "the drop stays owed")
        reopened.close()

        assertFinishedBy(newProcessUnlocked())
    }

    @Test
    fun aWalletMadeAfterTheFailedSetupIsKeptByTheDrop() {
        assertEquals(DuressResult.Failed, failTheUnusedListStep())
        wallets = wallets + real.createWallet()
        assertKeptThenFinishedByANewProcess()
    }

    @Test
    fun anAppPasswordChangeFinishesTheDropFirst() {
        assertEquals(DuressResult.Failed, failThePhotoStep())

        assertEquals(CreateResult.Created, runBlocking { vault.rekey(real, OTHER.toCharArray()) })
        real.close()

        assertRejected(DURESS)
        unlocked(OTHER).also { assertEquals(wallets, it.listWallets().toSet()) }.close()
    }

    @Test
    fun aNewDuressSetupThatFailsBeforeItsCommitFinishesTheDropFirst() {
        assertEquals(DuressResult.Failed, failThePhotoStep())

        // This setup never replaces the slot itself, so only the owed drop can.
        assertEquals(DuressResult.DecoyEmpty, runBlocking { vault.setDuress(real, OTHER.toCharArray()) {} })
        real.close()

        assertFinishedBy(unlocked())
        assertRejected(OTHER)
    }

    @Test
    fun aNewDuressSetupAfterAnOwedDropIsEnabled() {
        assertEquals(DuressResult.Failed, failTheUnusedListStep())

        var decoyWallet = ""
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, OTHER.toCharArray()) { decoyWallet = it.createWallet() } })
        assertFalse(vault.duressUnfinished)
        runBlocking { vault.awaitPhotoCopies() }
        real.close()

        assertRejected(DURESS)
        unlocked().also { assertEquals(wallets, it.listWallets().toSet()) }.close()
        val promoted = unlocked(OTHER)
        runBlocking { vault.awaitCleanup() }
        assertEquals(listOf(decoyWallet), promoted.listWallets())
        promoted.close()
    }

    @Test
    fun anAppPasswordChangeIsRefusedWhileTheDropStillFails() = assertRefusedWhileTheDropStillFails {
        vault.rekey(real, OTHER.toCharArray())
    }

    @Test
    fun aNewDuressSetupIsRefusedWhileTheDropStillFails() = assertRefusedWhileTheDropStillFails {
        vault.setDuress(real, OTHER.toCharArray()) { it.createWallet() }
    }

    @Test
    fun aRemovalFinishesTheDropFirst() {
        assertEquals(DuressResult.Failed, failTheUnusedListStep())

        runBlocking {
            vault.removeDuress(real)
            vault.awaitPhotoCopies()
        }
        assertFalse(journal().exists(), "the removal finished the drop, not the next unlock")
        real.close()

        assertFinishedBy(unlocked())
    }

    @Test
    fun aLockDuringTheDropAfterAFailedUnusedListStepIsFinishedByALaterUnlock() {
        refusal = { VaultDeviceLockedException() }
        assertFailsWith<VaultDeviceLockedException> { failTheUnusedListStep() }
        assertKeptThenFinishedByANewProcess()
    }

    @Test
    fun aLockDuringTheDropAfterAFailedPhotoStepIsFinishedByALaterUnlock() {
        refusal = { VaultDeviceLockedException() }
        assertFailsWith<VaultDeviceLockedException> { failThePhotoStep() }
        assertKeptThenFinishedByANewProcess()
    }

    private fun setDuress(): DuressResult = runBlocking { vault.setDuress(real, DURESS.toCharArray()) { it.createWallet() } }

    /** The real vault's unused list cannot be written after the commit, and neither can a new `unlock.bin`. */
    private fun failTheUnusedListStep(): DuressResult {
        val pad = File(layout.root, WALLET_PAD)
        val aside = File(tmp.root, "pad-aside")
        vault.duressSetupCommittedForTesting = {
            assertTrue(pad.renameTo(aside))
            assertTrue(File(pad, "in-the-way").mkdirs())
            savesLeft = 0
        }
        return try {
            setDuress()
        } finally {
            vault.duressSetupCommittedForTesting = null
            savesLeft = Int.MAX_VALUE
            assertTrue(pad.deleteRecursively())
            assertTrue(aside.renameTo(pad))
        }
    }

    /** The real photo key cannot be read after the records are written, and no new `unlock.bin` can be committed. */
    private fun failThePhotoStep(): DuressResult {
        photoPrivateKeyHookForTesting = { side ->
            if (side == real.side) {
                savesLeft = 0
                throw IOException("forced")
            }
            true
        }
        return try {
            setDuress()
        } finally {
            photoPrivateKeyHookForTesting = null
            savesLeft = Int.MAX_VALUE
        }
    }

    private fun assertRefusedWhileTheDropStillFails(change: suspend () -> Unit) {
        assertEquals(DuressResult.Failed, failThePhotoStep())
        val key = layout.vaultKey.readBytes()
        // Only the drop's own save fails, so a change that went on after it would be committed.
        savesLeft = 0
        refusal = {
            savesLeft = Int.MAX_VALUE
            VaultException("The Keystore refused the key.")
        }

        assertFailsWith<VaultException> { runBlocking { change() } }

        assertTrue(savesLeft > 0, "the drop was tried again")
        assertTrue(layout.vaultKey.readBytes().contentEquals(key), "the vault was not changed")
        assertTrue(journal().isFile, "the drop stays owed")
        assertKeptThenFinishedByANewProcess()
        assertRejected(OTHER)
    }

    private fun assertKept() {
        assertEquals(0, erasedCalls)
        assertTrue(vault.exists())
        assertTrue(vault.duressUnfinished, "the Duress Password may be set")
        assertEquals(wallets, real.listWallets().toSet())
    }

    private fun assertKeptThenFinishedByANewProcess() {
        assertKept()
        real.close()
        assertFinishedBy(newProcessUnlocked())
    }

    /** [reopened] holds every wallet, no trace of the decoy is left, and the new Duress Password opens nothing. */
    private fun assertFinishedBy(reopened: VaultSession) {
        assertEquals(wallets, reopened.listWallets().toSet())
        assertFalse(vault.duressUnfinished)
        assertFalse(journal().exists(), "the setup journal is gone")
        val folders = layout.wallets.listFiles().orEmpty().filter { it.isDirectory }.map { it.name }.toSet()
        val key = reopened.copyOfVaultKey()
        val pad = WalletPad(layout, keys, key, reopened.side)
        val free = pad.freeSlots()
        pad.close()
        key.fill(0)
        assertEquals(WALLET_SLOT_STEP, folders.size)
        assertEquals(folders, wallets + free, "every other folder is an unused slot")
        reopened.close()
        assertRejected(DURESS)
        unlocked().also { assertEquals(wallets, it.listWallets().toSet()) }.close()
        assertEquals(0, erasedCalls)
    }

    private fun journal() = File(layout.root, "setup.bin")

    private fun assertRejected(password: String) {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        assertIs<UnlockResult.Rejected>(runBlocking { vault.unlock(password.toCharArray()) })
    }

    private fun newProcessUnlocked(): VaultSession {
        FailureStore.forget(layout.root)
        vault = newVault()
        return unlocked()
    }

    private fun newVault() = Vault(layout, keys, clock, KDF, onErased = { erasedCalls++ })

    private fun unlocked(password: String = APP): VaultSession {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        return assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(password.toCharArray()) }).session
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val OTHER = "Zt4&Mv8!Cn1%Bx6^Lk2Ra"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        const val WALLET_PAD = "spare.bin"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
