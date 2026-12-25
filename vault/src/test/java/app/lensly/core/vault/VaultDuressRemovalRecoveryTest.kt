package app.lensly.core.vault

import java.io.File
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A kill after [Vault.removeDuress] commits its new `unlock.bin` leaves the removed decoy's files until the next unlock resumes the cleanup
 * (#oc2-F2). The cleanup marker names the new key file, and the unlock purges the old decoy and drops its photo folder.
 */
class VaultDuressRemovalRecoveryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault

    private class Kill : Error("process killed")

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos"))
        vault = Vault(layout, keys, clock, KDF)
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    @Test
    fun aKillAfterRemoveDuressCommitsIsFinishedAtTheNextUnlock() = runBlocking<Unit> {
        val real = unlocked(APP)
        repeat(WALLET_SLOT_STEP) { real.createWallet() }
        var decoyKey = ByteArray(0)
        val result = runBlocking {
            vault.setDuress(real, DURESS.toCharArray(), { decoy ->
                decoy.createWallet()
                decoyKey = decoy.copyOfVaultKey()
            }) { decoy ->
                decoy.putVaultRecord("settings", byteArrayOf(1, 2, 3))
            }
        }
        assertEquals(DuressResult.Enabled, result)
        runBlocking { vault.awaitPhotoCopies() }
        val decoyRecords = VaultRecordNames.KNOWN.map { File(layout.vaultRecords, VaultRecordNames.fileName(decoyKey, it)) }
        assertTrue(decoyRecords.all { it.isFile }, "the decoy holds its record files")
        val recordCount = layout.vaultRecords.listFiles().orEmpty().size

        // The process dies right after the commit, before the cleanup runs.
        vault.duressRemovalCommittedForTesting = { throw Kill() }
        try {
            assertIs<Kill>(runCatching { vault.removeDuress(real) }.exceptionOrNull())
        } finally {
            vault.duressRemovalCommittedForTesting = null
        }
        real.close()
        // The commit stands: the decoy slot is random bytes, the decoy's files are still on disk, and the marker names the new key file.
        val committed = VaultKeyFile.digestOf(layout.vaultKey.readBytes())
        assertTrue(removalMarkerMatches(committed), "the removal cleanup marker names the new unlock.bin")
        assertEquals(WALLET_SLOT_STEP * 2, folderCount(), "the killed cleanup left the decoy's folder behind")
        assertTrue(decoyRecords.all { it.isFile })

        // A new process unlocks with the App Password: the cleanup resumes before the session is returned.
        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        val reopened = unlocked(APP)
        runBlocking { vault.awaitPhotoCopies() }

        assertEquals(WALLET_SLOT_STEP, folderCount(), "the store is back to one step of folders")
        val dirs = layout.wallets.listFiles().orEmpty().filter { it.isDirectory }.map { it.name }.toSet()
        val own = reopened.listWallets().toSet()
        val key = reopened.copyOfVaultKey()
        val pad = WalletPad(layout, keys, key, reopened.side)
        val free = pad.freeSlots()
        pad.close()
        key.fill(0)
        assertEquals(WALLET_SLOT_STEP, own.size, "all real wallets are kept")
        assertEquals(emptySet(), free, "no spare slot is left over")
        assertEquals(emptySet(), dirs - own - free, "no decoy folder is left")
        assertTrue(decoyRecords.none { it.isFile }, "no removed decoy record file is left")
        assertEquals(recordCount, layout.vaultRecords.listFiles().orEmpty().size, "the record folder keeps its file count")
        assertTrue(dirs.none { id -> WalletFolder.walletKeyOf(keys, layout.walletDir(id), decoyKey, id) != null }, "no folder opens under the removed decoy's key")
        assertFalse(removalMarkerMatches(committed), "the cleanup marker is cleared after the drop")
        // The removed Duress Password opens nothing, and the real vault's wallets are whole.
        assertIs<UnlockResult.Rejected>(runBlocking { vault.unlock(DURESS.toCharArray()) })
        assertEquals(WALLET_SLOT_STEP, reopened.listWallets().size)
        reopened.close()
        decoyKey.fill(0)
    }

    @Test
    fun aCompletedRemoveDuressClearsItsCleanupMarkerAndLeavesOneStep() = runBlocking<Unit> {
        val real = unlocked(APP)
        repeat(WALLET_SLOT_STEP) { real.createWallet() }
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { it.createWallet() } })
        runBlocking { vault.awaitPhotoCopies() }

        runBlocking { vault.removeDuress(real) }
        runBlocking { vault.awaitPhotoCopies() }

        assertFalse(removalMarkerMatches(VaultKeyFile.digestOf(layout.vaultKey.readBytes())))
        assertEquals(WALLET_SLOT_STEP, folderCount())
        real.close()
        val reopened = unlocked(APP)
        assertEquals(WALLET_SLOT_STEP, reopened.listWallets().size)
        reopened.close()
        assertIs<UnlockResult.Rejected>(runBlocking { vault.unlock(DURESS.toCharArray()) })
    }

    private fun unlocked(password: String): VaultSession {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val result = runBlocking { vault.unlock(password.toCharArray()) }
        assertTrue(result is UnlockResult.Unlocked, "Expected Unlocked but was $result")
        return (result as UnlockResult.Unlocked).session
    }

    private fun folderCount(): Int = layout.wallets.listFiles().orEmpty().count { it.isDirectory }

    /** True when the marker holds the removed-Duress cleanup mark for [digest]. */
    private fun removalMarkerMatches(digest: String): Boolean {
        val marker = layout.removalMarker
        if (!marker.isFile) return false
        val expected = keys.slotMac("lensly-promote-v1|duress-removed|$digest".toByteArray(Charsets.US_ASCII))
        return MessageDigest.isEqual(marker.readBytes(), expected)
    }

    @Test
    fun aRemovalPendingWhenANewDuressSetupDiesBeforeItsCommitIsFinishedAtTheNextUnlock() = runBlocking<Unit> {
        val real = unlocked(APP)
        repeat(WALLET_SLOT_STEP) { real.createWallet() }
        var removedDecoyKey = ByteArray(0)
        assertEquals(DuressResult.Enabled, runBlocking {
            vault.setDuress(real, DURESS.toCharArray()) { decoy ->
                decoy.createWallet()
                removedDecoyKey = decoy.copyOfVaultKey()
            }
        })
        runBlocking { vault.awaitPhotoCopies() }
        val removedDecoyRecords = VaultRecordNames.KNOWN.map { File(layout.vaultRecords, VaultRecordNames.fileName(removedDecoyKey, it)) }
        assertTrue(removedDecoyRecords.all { it.isFile })

        vault.duressRemovalCommittedForTesting = { throw Kill() }
        try {
            assertIs<Kill>(runCatching { vault.removeDuress(real) }.exceptionOrNull())
        } finally {
            vault.duressRemovalCommittedForTesting = null
        }
        real.close()
        val committed = VaultKeyFile.digestOf(layout.vaultKey.readBytes())
        assertTrue(removalMarkerMatches(committed), "the removal cleanup is pending")

        // A new process opens a session with verify, which finishes no cleanup, so the removal obligation stays pending.
        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val session = assertIs<UnlockResult.Unlocked>(runBlocking { vault.verify(APP.toCharArray()) }).session
        assertTrue(removalMarkerMatches(committed), "verify leaves the removal cleanup pending")

        // A new Duress Password setup starts while that cleanup is pending and dies inside populate, before its commit.
        val killed = runCatching {
            vault.setDuress(session, DURESS_TWO.toCharArray()) { decoy ->
                decoy.createWallet()
                throw Kill()
            }
        }.exceptionOrNull()
        assertIs<Kill>(killed)
        assertTrue(File(layout.root, SETUP_JOURNAL).isFile, "the setup journal records the unfinished setup")
        assertTrue(removalMarkerMatches(committed), "the setup leaves the removal cleanup marker in place")
        session.close()

        // The next App unlock finishes both the setup cleanup and the pending removal cleanup.
        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        val reopened = unlocked(APP)
        runBlocking { vault.awaitPhotoCopies() }

        assertFalse(File(layout.root, SETUP_JOURNAL).exists(), "the setup journal is cleared")
        assertFalse(removalMarkerMatches(committed), "the removal cleanup marker is cleared")
        assertTrue(removedDecoyRecords.none { it.isFile }, "the removed decoy's record files are gone")
        assertEquals(WALLET_SLOT_STEP, folderCount(), "the store is back to one step of folders")
        assertEquals(WALLET_SLOT_STEP, reopened.listWallets().size)
        val dirs = layout.wallets.listFiles().orEmpty().filter { it.isDirectory }.map { it.name }.toSet()
        val own = reopened.listWallets().toSet()
        val key = reopened.copyOfVaultKey()
        val pad = WalletPad(layout, keys, key, reopened.side)
        val free = pad.freeSlots()
        pad.close()
        key.fill(0)
        assertEquals(emptySet(), free, "no spare slot is left over")
        assertEquals(emptySet(), dirs - own - free, "no removed or abandoned folder is left")
        reopened.close()
        assertIs<UnlockResult.Rejected>(runBlocking { vault.unlock(DURESS.toCharArray()) })
        assertIs<UnlockResult.Rejected>(runBlocking { vault.unlock(DURESS_TWO.toCharArray()) })
        removedDecoyKey.fill(0)
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        const val DURESS_TWO = "Zt4&Mv8!Cn1%Bx6^Lk2Ra"
        const val SETUP_JOURNAL = "setup.bin"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
