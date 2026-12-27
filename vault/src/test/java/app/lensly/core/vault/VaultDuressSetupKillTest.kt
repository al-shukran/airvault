package app.lensly.core.vault

import java.io.File
import java.security.KeyStoreException
import java.security.MessageDigest
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A kill inside [Vault.setDuress] before its commit leaves the new decoy's folders recorded in the real vault's sealed setup journal and
 * unused list, so the next unlock turns them back into unused slots and trims the store, without touching an older live Decoy Vault
 * (#66-C). The Duress Password that was being set opens nothing.
 */
class VaultDuressSetupKillTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val inner = MemoryKeystore()
    private val keys = KillKeys(inner)
    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault

    private class Kill : Error("process killed")

    private class KillKeys(private val inner: MemoryKeystore) : VaultKeys by inner {
        var killHardwareKey = false

        /** When true, no wallet folder's key can be read, so no folder can be checked. */
        @Volatile
        var folderKeyFaults = false

        /** Number of promotion marker MAC calls that fail with a transient Keystore error. */
        @Volatile
        var markerFaults = 0

        override fun hardwareKey(): SecretKey {
            if (killHardwareKey) {
                killHardwareKey = false
                throw Kill()
            }
            return inner.hardwareKey()
        }

        override fun folderKey(keyId: String): SecretKey? {
            if (folderKeyFaults) throw KeyStoreException("the Keystore service restarted")
            return inner.folderKey(keyId)
        }

        override fun slotMac(message: ByteArray): ByteArray {
            if (markerFaults > 0 && String(message, Charsets.US_ASCII).startsWith("lensly-promote-v1|")) {
                markerFaults--
                throw KeyStoreException("the Keystore service restarted")
            }
            return inner.slotMac(message)
        }
    }

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos"))
        vault = Vault(layout, keys, clock, KDF)
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    @Test
    fun aKillInPopulateWith16RealWalletsReturnsTheStoreTo16FoldersAtTheNextUnlock() = runBlocking<Unit> {
        val real = unlocked(APP)
        repeat(WALLET_SLOT_STEP) { real.createWallet() }
        val killed = killInPopulate(real)
        assertTrue(killed)
        assertTrue(File(layout.root, SETUP_JOURNAL).isFile, "the setup journal records the new decoy's slots")
        assertEquals(WALLET_SLOT_STEP * 2, folderCount(), "the store grew for the unfinished decoy")
        real.close()

        restartAndUnlock(APP).use { reopened ->
            val state = stateOf(reopened)
            assertEquals(WALLET_SLOT_STEP, state.folders, "folders")
            assertEquals(WALLET_SLOT_STEP, state.own, "own")
            assertEquals(0, state.free, "free")
            assertEquals(0, state.neither, "neither owned nor free")
            assertEquals(WALLET_SLOT_STEP, keys.folderKeyIds().size, "folder keys")
            assertFalse(File(layout.root, SETUP_JOURNAL).exists(), "the setup journal is gone")
        }
        assertIs<UnlockResult.Rejected>(runBlocking { vault.unlock(DURESS.toCharArray()) })
    }

    @Test
    fun aKillInPopulateWith3RealWalletsReturnsTheStoreTo16FoldersAtTheNextUnlock() = runBlocking<Unit> {
        val real = unlocked(APP)
        repeat(3) { real.createWallet() }
        assertTrue(killInPopulate(real))
        real.close()

        restartAndUnlock(APP).use { reopened ->
            val state = stateOf(reopened)
            assertEquals(WALLET_SLOT_STEP, state.folders)
            assertEquals(3, state.own)
            assertEquals(WALLET_SLOT_STEP - 3, state.free)
            assertEquals(0, state.neither)
            assertFalse(File(layout.root, SETUP_JOURNAL).exists())
        }
        assertIs<UnlockResult.Rejected>(runBlocking { vault.unlock(DURESS.toCharArray()) })
    }

    @Test
    fun aKillAtTheSealBeforeTheCommitReturnsTheStoreTo16FoldersAtTheNextUnlock() = runBlocking<Unit> {
        val real = unlocked(APP)
        repeat(WALLET_SLOT_STEP) { real.createWallet() }
        keys.killHardwareKey = true
        val died = try {
            vault.setDuress(real, DURESS.toCharArray()) { it.createWallet() }
            false
        } catch (e: Kill) {
            true
        }
        assertTrue(died)
        real.close()

        restartAndUnlock(APP).use { reopened ->
            val state = stateOf(reopened)
            assertEquals(WALLET_SLOT_STEP, state.folders)
            assertEquals(WALLET_SLOT_STEP, state.own)
            assertEquals(0, state.free)
            assertEquals(0, state.neither)
            assertFalse(File(layout.root, SETUP_JOURNAL).exists())
        }
        assertIs<UnlockResult.Rejected>(runBlocking { vault.unlock(DURESS.toCharArray()) })
    }

    @Test
    fun aKillInAFailedReplacementLeavesTheOlderDuressPasswordAndItsDecoyWorking() = runBlocking<Unit> {
        val real = unlocked(APP)
        repeat(3) { real.createWallet() }
        var oldDecoyWallet = ""
        assertEquals(DuressResult.Enabled, vault.setDuress(real, DURESS.toCharArray()) { oldDecoyWallet = it.createWallet() })
        vault.awaitPhotoCopies()

        assertTrue(killInPopulate(real, password = DURESS_TWO))
        real.close()

        val reopened = restartAndUnlock(APP)
        val state = stateOf(reopened)
        assertEquals(WALLET_SLOT_STEP, state.folders)
        assertEquals(3, state.own)
        assertEquals(WALLET_SLOT_STEP - 3 - 1, state.free)
        // One folder is the older live decoy's wallet, which must not be owned by the real vault nor listed as a real spare.
        assertEquals(1, state.neither)
        assertFalse(File(layout.root, SETUP_JOURNAL).exists())
        reopened.close()

        // The older Duress Password still promotes its own decoy and lists its wallet.
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val promoted = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(DURESS.toCharArray()) }).session
        runBlocking { vault.awaitCleanup() }
        assertEquals(listOf(oldDecoyWallet), promoted.listWallets())
        promoted.close()
        // The failed new Duress Password opens nothing.
        assertIs<UnlockResult.Rejected>(runBlocking { vault.unlock(DURESS_TWO.toCharArray()) })
    }

    @Test
    fun aMarkerFaultAtTheNextUnlockKeepsACommittedDuressSetupClosedUntilItCanBeCleaned() = runBlocking<Unit> {
        val real = unlocked(APP)
        val decoyWallet = killAfterCommit(real)
        real.close()
        val decoyKeyFile = layout.walletKeyFile(decoyWallet)
        assertTrue(decoyKeyFile.isFile, "the committed decoy wallet is on disk")
        val decoyBytes = decoyKeyFile.readBytes()
        assertTrue(File(layout.root, SETUP_JOURNAL).isFile, "the setup journal records the committed setup")

        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        keys.markerFaults = Int.MAX_VALUE
        try {
            assertFailsWith<VaultKeystoreUnavailableException> { runBlocking { vault.unlock(APP.toCharArray()) } }
        } finally {
            keys.markerFaults = 0
        }
        assertTrue(layout.exists(), "a Keystore fault is no verdict on the vault")
        assertTrue(File(layout.root, SETUP_JOURNAL).isFile, "the setup journal stays until the cleanup can run")
        assertTrue(decoyKeyFile.readBytes().contentEquals(decoyBytes), "the decoy wallet is untouched")

        val reopened = unlocked(APP)
        assertFalse(File(layout.root, SETUP_JOURNAL).exists(), "the committed setup is cleaned at the unlock")
        val state = stateOf(reopened)
        assertEquals(WALLET_SLOT_STEP, state.folders)
        assertEquals(0, state.own)
        assertEquals(0, state.free, "no committed decoy slot is left in the real unused list")
        val wallet = reopened.createWallet()
        assertTrue(wallet != decoyWallet, "the real wallet does not take the committed decoy slot")
        assertTrue(decoyKeyFile.readBytes().contentEquals(decoyBytes), "the decoy wallet key file is unchanged")
        reopened.close()

        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val promoted = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(DURESS.toCharArray()) }).session
        runBlocking { vault.awaitCleanup() }
        assertEquals(listOf(decoyWallet), promoted.listWallets(), "the committed decoy still opens under the Duress Password")
        promoted.close()
    }

    @Test
    fun twoMarkerFaultsAtTheNextUnlockStillCleanACommittedDuressSetup() = runBlocking<Unit> {
        val real = unlocked(APP)
        val decoyWallet = killAfterCommit(real)
        real.close()
        val decoyKeyFile = layout.walletKeyFile(decoyWallet)
        val decoyBytes = decoyKeyFile.readBytes()

        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        keys.markerFaults = 2
        val reopened = unlocked(APP)
        assertEquals(0, keys.markerFaults, "both marker attempts failed before the recovery")
        assertFalse(File(layout.root, SETUP_JOURNAL).exists(), "the committed setup is cleaned on the unlock")
        assertEquals(0, stateOf(reopened).free, "no committed decoy slot is left in the real unused list")
        val wallet = reopened.createWallet()
        assertTrue(wallet != decoyWallet, "the real wallet does not take the committed decoy slot")
        assertTrue(decoyKeyFile.readBytes().contentEquals(decoyBytes), "the decoy wallet key file is unchanged")
        reopened.close()
    }

    @Test
    fun aFailedDuressUnlockAfterAKillDoesNotDiscardTheCommittedSetupJournalAndKeepsTheDecoyWallet() = runBlocking<Unit> {
        val real = unlocked(APP)
        val oldDigest = VaultKeyFile.digestOf(layout.vaultKey.readBytes())
        val decoyWallet = killAfterCommit(real)
        real.close()
        val decoyDir = layout.walletDir(decoyWallet)
        fun walletFiles(): Map<String, ByteArray> =
            decoyDir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(decoyDir).path to it.readBytes() }
        val decoyFiles = walletFiles()
        assertTrue(decoyFiles.isNotEmpty())
        assertTrue(File(layout.root, SETUP_JOURNAL).isFile)

        // The next Duress Password unlock fails before its promotion commit at the marker MAC and drops the promotion marker.
        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        keys.markerFaults = Int.MAX_VALUE
        val failed = try {
            vault.unlock(DURESS.toCharArray())
        } finally {
            keys.markerFaults = 0
        }
        assertIs<UnlockResult.Rejected>(failed)
        val expectedSetup = keys.slotMac("lensly-promote-v1|duress-setup|$oldDigest".toByteArray(Charsets.US_ASCII))
        assertTrue(MessageDigest.isEqual(layout.setupMarker.readBytes(), expectedSetup), "dropPromotionMarker left the setup marker alone")
        assertTrue(File(layout.root, SETUP_JOURNAL).isFile)
        // A changed setup marker does not discard the valid journal either: its own digests decide.
        layout.setupMarker.writeBytes(ByteArray(32))

        // The App Password unlock removes the committed candidate slots before ensurePadded, so the decoy wallet is untouched.
        val reopened = unlocked(APP)
        assertFalse(File(layout.root, SETUP_JOURNAL).exists(), "the committed setup journal is cleared")
        assertEquals(0, stateOf(reopened).free, "no committed decoy slot is left in the real unused list")
        val after = walletFiles()
        assertEquals(decoyFiles.keys, after.keys, "the decoy wallet files are still there")
        decoyFiles.forEach { (name, bytes) -> assertTrue(bytes.contentEquals(after.getValue(name)), "$name changed") }
        reopened.close()

        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val promoted = assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(DURESS.toCharArray()) }).session
        runBlocking { vault.awaitCleanup() }
        assertEquals(listOf(decoyWallet), promoted.listWallets(), "the decoy wallet still opens under the Duress Password")
        promoted.close()
    }

    @Test
    fun aKillAfterAFailedSetupDropsTheDecoyLeavesAJournalTheNextUnlockCanClear() =
        assertTheNextUnlockClearsTheJournalOfADrop { throw AssertionError("the decoy records failed") }

    @Test
    fun aKillAfterASetupWhoseRecordsThrowLeavesAJournalTheNextUnlockCanClear() =
        assertTheNextUnlockClearsTheJournalOfADrop { throw IllegalStateException("the decoy records failed") }

    @Test
    fun aKillRightAfterTheDropCommitLeavesNoFolderOfEitherDecoyAtTheNextUnlock() = runBlocking<Unit> {
        val real = unlocked(APP)
        val realWallets = List(3) { real.createWallet() }.toSet()
        var oldDecoyWallet = ""
        assertEquals(DuressResult.Enabled, vault.setDuress(real, DURESS.toCharArray()) { oldDecoyWallet = it.createWallet() })
        vault.awaitPhotoCopies()
        val newDecoyWallet = killRightAfterTheDropCommit(real)
        real.close()
        assertTrue(File(layout.root, SETUP_JOURNAL).isFile, "the journal records the drop")

        restartAndUnlock(APP).use { reopened ->
            assertEquals(realWallets, reopened.listWallets().toSet())
            val free = freeSlotsOf(reopened)
            assertTrue(oldDecoyWallet in free, "the old decoy's folder is an unused slot")
            assertTrue(newDecoyWallet in free, "the new decoy's folder is an unused slot")
            assertEquals(State(folders = WALLET_SLOT_STEP, own = 3, free = WALLET_SLOT_STEP - 3, neither = 0), stateOf(reopened))
            assertFalse(File(layout.root, SETUP_JOURNAL).exists(), "the setup journal is gone")
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        assertIs<UnlockResult.Rejected>(vault.unlock(DURESS.toCharArray()))
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        assertIs<UnlockResult.Rejected>(vault.unlock(DURESS_TWO.toCharArray()))
    }

    @Test
    fun aKillRightAfterTheDropCommitLeavesNoPhotoCopiesMarkAtTheNextUnlock() = runBlocking<Unit> {
        // The copies never run, so only the cleanup of the drop can clear the mark.
        photoCopiesKilledForTesting = true
        try {
            val real = unlocked(APP)
            real.createWallet()
            assertEquals(DuressResult.Enabled, vault.setDuress(real, DURESS.toCharArray()) { it.createWallet() })
            vault.awaitPhotoCopies()
            assertNotNull(real.photoCopiesPending(), "the real vault holds the old decoy's mark")
            killRightAfterTheDropCommit(real)
            assertNotNull(real.photoCopiesPending(), "the kill came before the mark was cleared")
            real.close()

            restartAndUnlock(APP).use { reopened ->
                assertNull(reopened.photoCopiesPending(), "no copy is pending for a decoy that is gone")
            }
        } finally {
            photoCopiesKilledForTesting = false
        }
    }

    @Test
    fun aDropWhoseCleanupFailsIsCleanedUpByALaterUnlock() = runBlocking<Unit> {
        val real = unlocked(APP)
        repeat(3) { real.createWallet() }
        assertEquals(DuressResult.Enabled, vault.setDuress(real, DURESS.toCharArray()) { it.createWallet() })
        vault.awaitPhotoCopies()
        vault.duressDropCommittedForTesting = { keys.folderKeyFaults = true }
        val result = vault.setDuress(real, DURESS_TWO.toCharArray(), { it.createWallet() }) { throw IllegalStateException("the decoy records failed") }
        vault.duressDropCommittedForTesting = null
        assertEquals(DuressResult.Failed, result)
        real.close()
        assertTrue(File(layout.root, SETUP_JOURNAL).isFile, "the journal stays for the cleanup")

        // The cleanup fails again: the vault opens and the journal still stays.
        restartAndUnlock(APP).close()
        assertTrue(File(layout.root, SETUP_JOURNAL).isFile, "the journal stays while the cleanup fails")

        keys.folderKeyFaults = false
        restartAndUnlock(APP).use { reopened ->
            assertEquals(State(folders = WALLET_SLOT_STEP, own = 3, free = WALLET_SLOT_STEP - 3, neither = 0), stateOf(reopened))
            assertFalse(File(layout.root, SETUP_JOURNAL).exists(), "the setup journal is gone")
        }
    }

    @Test
    fun aStoppedSetupWhoseCleanupCannotWriteThePadFileStillOpensAndIsCleanedUpLater() = runBlocking<Unit> {
        stopASetupThatGrewTheStore()
        assertUnlocksOpenUntilTheCleanupFinishes(own = WALLET_SLOT_STEP, blockPad = true)
    }

    @Test
    fun aStoppedSetupWhoseFoldersCannotBeCheckedStillOpensAndIsCleanedUpLater() = runBlocking<Unit> {
        stopASetupThatGrewTheStore()
        assertUnlocksOpenUntilTheCleanupFinishes(own = WALLET_SLOT_STEP, blockPad = false)
    }

    @Test
    fun aDroppedSetupWhoseCleanupCannotWriteThePadFileStillOpensAndIsCleanedUpLater() = runBlocking<Unit> {
        val real = realVaultWithADecoy()
        killRightAfterTheDropCommit(real)
        real.close()
        assertUnlocksOpenUntilTheCleanupFinishes(own = 3, blockPad = true)
    }

    @Test
    fun anErrorInTheCleanupOfADropKeepsTheJournalForTheNextUnlock() = runBlocking<Unit> {
        val real = realVaultWithADecoy()
        vault.duressDropCommittedForTesting = { throw Kill() }
        assertFailsWith<AssertionError> {
            vault.setDuress(real, DURESS_TWO.toCharArray(), { it.createWallet() }) { throw AssertionError("the decoy records failed") }
        }
        vault.duressDropCommittedForTesting = null
        real.close()
        assertTheJournalStays()
        assertTheNextUnlockFinishesTheCleanup(own = 3)
    }

    @Test
    fun aPasswordChangeKeepsThePendingCleanupOfADroppedSetup() = runBlocking<Unit> {
        val real = realVaultWithADecoy()
        failTheCleanupOfADrop(real)
        assertEquals(CreateResult.Created, vault.rekey(real, APP_TWO.toCharArray()))
        assertEquals(CreateResult.Created, vault.rekey(real, APP_THREE.toCharArray()))
        real.close()
        assertTheJournalStays()
        keys.folderKeyFaults = false
        assertTheNextUnlockFinishesTheCleanup(own = 3, password = APP_THREE)
    }

    @Test
    fun aPasswordChangeKeepsThePendingCleanupOfAStoppedSetupAndTheOlderDecoy() = runBlocking<Unit> {
        val first = unlocked(APP)
        repeat(3) { first.createWallet() }
        var olderDecoyWallet = ""
        assertEquals(DuressResult.Enabled, vault.setDuress(first, DURESS.toCharArray()) { olderDecoyWallet = it.createWallet() })
        vault.awaitPhotoCopies()
        assertTrue(killInPopulate(first, password = DURESS_TWO))
        first.close()

        keys.folderKeyFaults = true
        val real = restartAndUnlock(APP)
        assertEquals(CreateResult.Created, vault.rekey(real, APP_TWO.toCharArray()))
        real.close()
        assertTheJournalStays()
        keys.folderKeyFaults = false
        // The one folder that is neither owned nor free is the older decoy's wallet, which is still live.
        assertTheNextUnlockFinishesTheCleanup(own = 3, neither = 1, password = APP_TWO)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val promoted = assertIs<UnlockResult.Unlocked>(vault.unlock(DURESS.toCharArray())).session
        vault.awaitCleanup()
        assertEquals(listOf(olderDecoyWallet), promoted.listWallets())
        promoted.close()
    }

    @Test
    fun aRemovalKeepsThePendingCleanupOfAStoppedSetup() = runBlocking<Unit> {
        val first = realVaultWithADecoy()
        assertTrue(killInPopulate(first, password = DURESS_TWO))
        first.close()

        keys.folderKeyFaults = true
        val real = restartAndUnlock(APP)
        vault.removeDuress(real)
        real.close()
        assertTheJournalStays()
        keys.folderKeyFaults = false
        assertTheNextUnlockFinishesTheCleanup(own = 3)
    }

    @Test
    fun aNewSetupDoesNotReplaceThePendingCleanupOfADroppedSetup() = runBlocking<Unit> {
        val real = realVaultWithADecoy()
        failTheCleanupOfADrop(real)
        var populated = false
        assertEquals(DuressResult.Failed, vault.setDuress(real, DURESS.toCharArray()) { populated = true })
        assertFalse(populated, "no setup starts while a cleanup is pending")
        assertTheJournalStays()

        // Once the cleanup can run, the next setup runs it first, so an abandoned setup leaves nothing of the dropped ones.
        keys.folderKeyFaults = false
        assertEquals(DuressResult.DecoyEmpty, vault.setDuress(real, DURESS.toCharArray()) { populated = true })
        assertTrue(populated)
        assertEquals(State(folders = WALLET_SLOT_STEP, own = 3, free = WALLET_SLOT_STEP - 3, neither = 0), stateOf(real))
        real.close()
    }

    @Test
    fun aSetupWhosePurgeFailsIsDroppedAndCleanedUpByALaterUnlock() = runBlocking<Unit> {
        val real = realVaultWithADecoy()
        val result = vault.setDuress(real, DURESS_TWO.toCharArray(), { it.createWallet() }) { keys.folderKeyFaults = true }
        assertEquals(DuressResult.Failed, result)
        real.close()
        assertTheJournalStays()
        keys.folderKeyFaults = false
        assertTheNextUnlockFinishesTheCleanup(own = 3)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        assertIs<UnlockResult.Rejected>(vault.unlock(DURESS_TWO.toCharArray()))
    }

    private suspend fun realVaultWithADecoy(): VaultSession {
        val real = unlocked(APP)
        repeat(3) { real.createWallet() }
        assertEquals(DuressResult.Enabled, vault.setDuress(real, DURESS.toCharArray()) { it.createWallet() })
        vault.awaitPhotoCopies()
        return real
    }

    /** Drops a second setup and leaves [KillKeys.folderKeyFaults] on, so its cleanup fails and stays pending. */
    private suspend fun failTheCleanupOfADrop(real: VaultSession) {
        vault.duressDropCommittedForTesting = { keys.folderKeyFaults = true }
        val result = vault.setDuress(real, DURESS_TWO.toCharArray(), { it.createWallet() }) { throw IllegalStateException("the decoy records failed") }
        vault.duressDropCommittedForTesting = null
        assertEquals(DuressResult.Failed, result)
        assertTheJournalStays()
    }

    /** Kills a setup before its commit, once every slot is in use, so its decoy has folders of its own. */
    private suspend fun stopASetupThatGrewTheStore() {
        val real = unlocked(APP)
        repeat(WALLET_SLOT_STEP) { real.createWallet() }
        assertTrue(killInPopulate(real))
        real.close()
    }

    /**
     * Two unlocks open the vault and keep the setup journal while the cleanup fails, because the pad file cannot be written ([blockPad]) or
     * because no folder's key can be read. The unlock after that finishes the cleanup and leaves [own] wallets.
     */
    private fun assertUnlocksOpenUntilTheCleanupFinishes(own: Int, blockPad: Boolean) {
        val pad = File(layout.root, WALLET_PAD)
        val aside = File(tmp.root, "pad-aside")
        if (blockPad) {
            assertTrue(pad.renameTo(aside))
            assertTrue(File(pad, "in-the-way").mkdirs())
        } else {
            keys.folderKeyFaults = true
        }
        repeat(2) {
            restartAndUnlock(APP).close()
            assertTheJournalStays()
        }
        if (blockPad) {
            assertTrue(pad.deleteRecursively())
            assertTrue(aside.renameTo(pad))
        } else {
            keys.folderKeyFaults = false
        }
        assertTheNextUnlockFinishesTheCleanup(own)
    }

    private fun assertTheJournalStays() = assertTrue(File(layout.root, SETUP_JOURNAL).isFile, "the journal stays for the cleanup")

    private fun assertTheNextUnlockFinishesTheCleanup(own: Int, neither: Int = 0, password: String = APP) =
        restartAndUnlock(password).use { reopened ->
            assertEquals(State(WALLET_SLOT_STEP, own, free = WALLET_SLOT_STEP - own - neither, neither), stateOf(reopened))
            assertFalse(File(layout.root, SETUP_JOURNAL).exists(), "the setup journal is gone")
        }

    /** A setup whose [fillRecords] throws drops its decoy and is killed before its journal is cleared. The next unlocks open the real vault. */
    private fun assertTheNextUnlockClearsTheJournalOfADrop(fillRecords: (VaultSession) -> Unit) = runBlocking<Unit> {
        val real = unlocked(APP)
        val realWallet = real.createWallet()
        var decoyWallet = ""
        var decoyKey = ByteArray(0)
        var killed = false
        vault.duressSetupDroppedForTesting = { throw Kill() }
        try {
            val failure = runCatching {
                vault.setDuress(real, DURESS.toCharArray(), { decoy ->
                    decoyKey = decoy.copyOfVaultKey()
                    decoyWallet = decoy.createWallet()
                }, fillRecords)
            }.exceptionOrNull()
            killed = failure is Kill
        } finally {
            vault.duressSetupDroppedForTesting = null
        }
        assertTrue(killed, "the setup dropped its decoy and the process died before clearing the journal")
        real.close()
        val droppedDigest = VaultKeyFile.digestOf(layout.vaultKey.readBytes())
        assertTrue(File(layout.root, SETUP_JOURNAL).isFile, "the journal records the dropped setup")

        // The drop commit wrote a third unlock.bin digest; later unlocks must clear the journal instead of rejecting the verified file.
        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val reopened = unlocked(APP)
        assertEquals(droppedDigest, VaultKeyFile.digestOf(layout.vaultKey.readBytes()))
        assertFalse(File(layout.root, SETUP_JOURNAL).exists(), "the next unlock clears the dropped setup journal")
        assertEquals(listOf(realWallet), reopened.listWallets(), "the real wallet is kept")
        reopened.close()

        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val again = unlocked(APP)
        assertEquals(listOf(realWallet), again.listWallets(), "a later unlock opens the same vault")
        again.close()
        assertIs<UnlockResult.Rejected>(runBlocking { vault.unlock(DURESS.toCharArray()) })
        assertNull(WalletFolder.walletKeyOf(keys, layout.walletDir(decoyWallet), decoyKey, decoyWallet))
        decoyKey.fill(0)
    }

    /** Runs [Vault.setDuress] with the decoy populated, and kills it right after the commit before the real unused list is cleaned. */
    private suspend fun killAfterCommit(session: VaultSession): String {
        var decoyWallet = ""
        var killed = false
        vault.duressSetupCommittedForTesting = { throw Kill() }
        try {
            vault.setDuress(session, DURESS.toCharArray()) { decoy -> decoyWallet = decoy.createWallet() }
        } catch (e: Kill) {
            killed = true
        } finally {
            vault.duressSetupCommittedForTesting = null
        }
        assertTrue(killed, "the setup committed and the process died before the cleanup")
        return decoyWallet
    }

    /**
     * Runs [Vault.setDuress] with [DURESS_TWO] while the pad file cannot be written, so the setup drops its committed decoy, and kills it right
     * after the drop is committed. Returns the new decoy's wallet.
     */
    private suspend fun killRightAfterTheDropCommit(session: VaultSession): String {
        val pad = File(layout.root, WALLET_PAD)
        val aside = File(tmp.root, "pad-aside")
        var decoyWallet = ""
        var killed = false
        vault.duressSetupCommittedForTesting = {
            assertTrue(pad.renameTo(aside))
            assertTrue(File(pad, "in-the-way").mkdirs())
        }
        vault.duressDropCommittedForTesting = { throw Kill() }
        try {
            vault.setDuress(session, DURESS_TWO.toCharArray()) { decoy -> decoyWallet = decoy.createWallet() }
        } catch (e: Kill) {
            killed = true
        } finally {
            vault.duressSetupCommittedForTesting = null
            vault.duressDropCommittedForTesting = null
        }
        assertTrue(killed, "the drop was committed and the process died before its cleanup")
        assertTrue(pad.deleteRecursively())
        assertTrue(aside.renameTo(pad))
        return decoyWallet
    }

    /** Runs [Vault.setDuress] and kills it inside populate after the decoy holds a wallet. */
    private suspend fun killInPopulate(session: VaultSession, password: String = DURESS): Boolean =
        try {
            vault.setDuress(session, password.toCharArray()) { decoy ->
                decoy.createWallet()
                throw Kill()
            }
            false
        } catch (e: Kill) {
            true
        }

    private fun restartAndUnlock(password: String): VaultSession {
        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val result = runBlocking { vault.unlock(password.toCharArray()) }
        assertTrue(result is UnlockResult.Unlocked, "Expected Unlocked but was $result")
        return (result as UnlockResult.Unlocked).session
    }

    private fun unlocked(password: String): VaultSession {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val result = runBlocking { vault.unlock(password.toCharArray()) }
        assertTrue(result is UnlockResult.Unlocked, "Expected Unlocked but was $result")
        return (result as UnlockResult.Unlocked).session
    }

    private data class State(val folders: Int, val own: Int, val free: Int, val neither: Int)

    private fun stateOf(session: VaultSession): State {
        val dirs = layout.wallets.listFiles().orEmpty().filter { it.isDirectory }.map { it.name }.toSet()
        val own = session.listWallets().toSet()
        val free = freeSlotsOf(session)
        return State(dirs.size, own.size, free.size, (dirs - own - free).size)
    }

    private fun freeSlotsOf(session: VaultSession): Set<String> {
        val key = session.copyOfVaultKey()
        val pad = WalletPad(layout, keys, key, session.side)
        val free = pad.freeSlots()
        pad.close()
        key.fill(0)
        return free
    }

    private fun VaultSession.use(block: (VaultSession) -> Unit) = try {
        block(this)
    } finally {
        close()
    }

    private fun folderCount(): Int = layout.wallets.listFiles().orEmpty().count { it.isDirectory }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val APP_TWO = "m3Kd!9Wq#Zs5Yx8Hb2Lr"
        const val APP_THREE = "c6Tn@4Jf%Qv7Pz1Gk9Ex"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        const val DURESS_TWO = "Zt4&Mv8!Cn1%Bx6^Lk2Ra"
        const val SETUP_JOURNAL = "setup.bin"
        const val WALLET_PAD = "spare.bin"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
