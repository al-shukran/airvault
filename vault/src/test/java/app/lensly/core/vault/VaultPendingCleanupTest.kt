package app.lensly.core.vault

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.KeyStoreException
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
 * A cleanup that a Duress Password change leaves unfinished is finished by a later unlock, whatever changes come between: every wallet folder
 * is then a wallet of the real vault, an unused slot, or part of the live Decoy Vault. No change fails for want of it, and a live Decoy
 * Vault is never touched by it.
 */
class VaultPendingCleanupTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = FaultyKeys(MemoryKeystore())
    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault
    private lateinit var real: VaultSession
    private lateinit var wallets: Set<String>

    private class Kill : Error("process killed")

    private class FaultyKeys(private val inner: MemoryKeystore) : VaultKeys by inner {
        /** The folder keys that cannot be read, so their folders cannot be checked. */
        @Volatile
        var unreadable = emptySet<String>()

        /** What the next save of the failure state throws, which every commit of a new `unlock.bin` makes first. */
        @Volatile
        var nextSave: Throwable? = null

        /** While true, the device is locked and no save of the failure state is made. */
        @Volatile
        var locked = false

        override fun folderKey(keyId: String): SecretKey? {
            if (keyId in unreadable) throw KeyStoreException("the Keystore service restarted")
            return inner.folderKey(keyId)
        }

        override fun createFailureMacKey(seq: Long): SecretKey {
            if (locked) throw VaultDeviceLockedException()
            nextSave?.let {
                nextSave = null
                throw it
            }
            return inner.createFailureMacKey(seq)
        }
    }

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos"))
        vault = newVault()
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        real = unlocked(APP)
        wallets = List(3) { real.createWallet() }.toSet()
        real.ensurePhotoKeyRecord().fill(0)
    }

    @After
    fun tearDown() {
        photoPrivateKeyHookForTesting = null
        WalletPad.writeHookForTesting = null
    }

    @Test
    fun aWalletOfTheRealVaultAndOneOfTheDecoyMadeDuringASetupBothOpen() {
        for (realFirst in listOf(true, false)) {
            var mine = ""
            var decoyWallet = ""
            assertEquals(DuressResult.Enabled, setDuress(DURESS) { decoy ->
                if (realFirst) mine = real.createWallet()
                decoyWallet = decoy.createWallet()
                if (!realFirst) mine = real.createWallet()
                mark(real, mine)
                mark(decoy, decoyWallet)
            })
            wallets = wallets + mine
            assertTrue(mine != decoyWallet, "each wallet has a slot of its own, real first: $realFirst")
            assertTrue(marked(real, mine), "the real wallet reads, real first: $realFirst")
            real.close()
            real = newProcessUnlocked()
            assertClean(decoyFolders = setOf(decoyWallet))
        }
        val decoyWallet = foldersOfNeither().single()
        assertOpensDecoy(DURESS, decoyWallet)
    }

    @Test
    fun aFullRealVaultAndADecoyEachGetASlotOfTheirOwnDuringASetup() {
        repeat(WALLET_SLOT_STEP - wallets.size) { wallets = wallets + real.createWallet() }
        var mine = ""
        var decoyWallet = ""
        assertEquals(DuressResult.Enabled, setDuress(DURESS) { decoy ->
            decoyWallet = decoy.createWallet()
            mine = real.createWallet()
        })
        wallets = wallets + mine
        assertTrue(mine != decoyWallet)
        real.close()
        real = newProcessUnlocked()
        assertClean(decoyFolders = setOf(decoyWallet), folders = 2 * WALLET_SLOT_STEP)
        assertOpensDecoy(DURESS, decoyWallet)
    }

    @Test
    fun aRealWalletMadeDuringASetupThatFailsIsKept() {
        var mine = ""
        assertEquals(DuressResult.Failed, setDuress(DURESS) { decoy ->
            decoy.createWallet()
            mine = real.createWallet()
            throw IllegalStateException("the decoy could not be filled")
        })
        wallets = wallets + mine
        assertClean()
    }

    @Test
    fun aReplacementWhosePurgeFailsStillMakesThePhotoKeyAndALaterUnlockFinishesThePurge() {
        val old = decoyInPlace()
        var decoyKey = ByteArray(0)
        var decoyWallet = ""
        failFolder(old)
        assertEquals(DuressResult.Enabled, setDuress(DURESS_TWO) {
            decoyKey = it.copyOfVaultKey()
            decoyWallet = it.createWallet()
        })
        runBlocking { vault.awaitPhotoCopies() }
        val decoy = VaultSession(layout, keys, decoyKey, side = 1 - real.side)
        assertTrue(
            decoy.ensurePhotoKeyRecord().contentEquals(PhotoKeyFile.read(layout, 1 - real.side, keys)),
            "the cover seals its photos to the new decoy's key",
        )
        decoy.close()
        real.close()

        // The purge fails again: the vault opens, and the live decoy is kept.
        newProcessUnlocked().close()
        keys.unreadable = emptySet()
        real = newProcessUnlocked()
        assertClean(decoyFolders = setOf(decoyWallet))
        assertRejected(DURESS)
        assertOpensDecoy(DURESS_TWO, decoyWallet)
    }

    @Test
    fun aStopRightAfterAReplacementCommitsLeavesNoFolderOrPoolFileOfTheOldDecoy() {
        var old = ""
        assertEquals(DuressResult.Enabled, setDuress(DURESS) {
            old = it.createWallet()
            it.putReview(old, "review", byteArrayOf(7))
        })
        runBlocking { vault.awaitPhotoCopies() }
        val oldPool = poolFilesOfNoRealWallet()
        assertTrue(oldPool.isNotEmpty(), "the old decoy has pool files")
        var decoyWallet = ""
        vault.duressSetupCommittedForTesting = { throw Kill() }
        assertFailsWith<Kill> { setDuress(DURESS_TWO) { decoyWallet = it.createWallet() } }
        vault.duressSetupCommittedForTesting = null
        real.close()

        real = newProcessUnlocked()
        assertTrue(old in freeSlots(), "the old decoy's folder is an unused slot")
        val now = poolFilesOfNoRealWallet()
        for ((name, bytes) in oldPool) assertFalse(bytes.contentEquals(now.getValue(name)), "the old decoy's pool file $name is overwritten")
        assertOpensDecoy(DURESS_TWO, decoyWallet)
    }

    @Test
    fun anAppPasswordChangeKeepsTheUnfinishedPurgeOfAReplacement() {
        val old = decoyInPlace()
        failFolder(old)
        var decoyWallet = ""
        assertEquals(DuressResult.Enabled, setDuress(DURESS_TWO) { decoyWallet = it.createWallet() })
        changePassword()
        keys.unreadable = emptySet()

        real = newProcessUnlocked(OTHER)
        assertClean(decoyFolders = setOf(decoyWallet))
        assertOpensDecoy(DURESS_TWO, decoyWallet)
    }

    @Test
    fun anAppPasswordChangeKeepsTheUnfinishedCleanupOfADroppedDecoy() {
        dropWithoutCleanup()
        changePassword()
        keys.unreadable = emptySet()

        real = newProcessUnlocked(OTHER)
        assertClean()
    }

    @Test
    fun twoAppPasswordChangesKeepTheUnfinishedCleanupOfADroppedDecoy() {
        dropWithoutCleanup()
        assertEquals(CreateResult.Created, runBlocking { vault.rekey(real, DURESS_THREE.toCharArray()) })
        changePassword()
        keys.unreadable = emptySet()

        real = newProcessUnlocked(OTHER)
        assertClean()
    }

    @Test
    fun anAppPasswordChangeThatDoesNotCommitKeepsTheUnfinishedCleanupOfADroppedDecoy() {
        dropWithoutCleanup()
        keys.nextSave = VaultException("The Keystore refused the key.")
        assertFailsWith<VaultException> { runBlocking { vault.rekey(real, OTHER.toCharArray()) } }
        real.close()
        keys.unreadable = emptySet()

        real = newProcessUnlocked()
        assertClean()
    }

    @Test
    fun anAppPasswordChangeAfterADropThatItFinishesKeepsTheCleanupOfThatDrop() {
        val old = decoyInPlace()
        photoPrivateKeyHookForTesting = { side ->
            if (side == real.side) {
                keys.nextSave = VaultException("The Keystore refused the key.")
                throw IOException("forced")
            }
            true
        }
        assertEquals(DuressResult.Failed, setDuress(DURESS_TWO) { it.createWallet() })
        photoPrivateKeyHookForTesting = null
        assertTrue(vault.duressUnfinished, "the drop is owed")
        assertTrue(old in freeSlots(), "the setup purged the older decoy")

        // The password change finishes the drop, and the cleanup of that drop fails.
        failFolder(foldersOfNeither().first())
        changePassword()
        keys.unreadable = emptySet()

        real = newProcessUnlocked(OTHER)
        assertClean()
        assertRejected(DURESS_TWO)
    }

    @Test
    fun anAppPasswordChangeKeepsTheUnfinishedCleanupOfARemoval() {
        decoyInPlace()
        removeAndStop()
        real.close()
        // A check opens a session and finishes no cleanup.
        vault = newVault()
        real = checked()
        changePassword()

        real = newProcessUnlocked(OTHER)
        runBlocking { vault.awaitPhotoCopies() }
        assertClean()
        assertRejected(DURESS)
    }

    @Test
    fun aSecondRemovalThatStopsBeforeItsCommitKeepsTheUnfinishedCleanupOfTheFirst() {
        decoyInPlace()
        removeAndStop()
        real.close()
        vault = newVault()
        real = checked()
        keys.nextSave = Kill()
        assertFailsWith<Kill> { runBlocking { vault.removeDuress(real) } }
        real.close()

        real = newProcessUnlocked()
        runBlocking { vault.awaitPhotoCopies() }
        assertClean()
    }

    @Test
    fun aLaterSetupThatFailsOrStopsKeepsTheUnfinishedCleanupOfADroppedDecoy() {
        dropWithoutCleanup()
        // The empty decoy cannot be told from the folder that cannot be checked, so the setup says Failed and not DecoyEmpty.
        assertEquals(DuressResult.Failed, setDuress(DURESS_THREE) {})
        assertFailsWith<Kill> {
            setDuress(DURESS_THREE) {
                it.createWallet()
                throw Kill()
            }
        }
        real.close()
        keys.unreadable = emptySet()

        real = newProcessUnlocked()
        assertClean()
    }

    @Test
    fun aNewDuressPasswordIsSetWhileAnOldCleanupFailsAndTheOldCleanupIsFinishedLater() {
        dropWithoutCleanup()
        var decoyWallet = ""
        assertEquals(DuressResult.Enabled, setDuress(DURESS_THREE) { decoyWallet = it.createWallet() })
        real.close()
        newProcessUnlocked().close()
        keys.unreadable = emptySet()

        real = newProcessUnlocked()
        assertClean(decoyFolders = setOf(decoyWallet))
        assertOpensDecoy(DURESS_THREE, decoyWallet)
    }

    @Test
    fun aDropThatALockRefusesLeavesNoSlotOfADecoyBehindAfterAnAppPasswordChange() {
        decoyInPlace()
        var decoyWallet = ""
        assertFailsWith<VaultDeviceLockedException> {
            runBlocking {
                vault.setDuress(real, DURESS_TWO.toCharArray(), { decoyWallet = it.createWallet() }) {
                    keys.locked = true
                    throw IllegalStateException("the decoy records failed")
                }
            }
        }
        keys.locked = false
        assertFalse(decoyWallet in freeSlots(), "the decoy that is still in place shares no slot")
        changePassword()

        // The password change finished the drop first, so no decoy is live any more.
        real = newProcessUnlocked(OTHER)
        assertClean()
        assertRejected(DURESS_TWO)
        assertRejected(DURESS)
    }

    @Test
    fun anAppPasswordChangeAfterASetupThatStoppedKeepsTheOlderDecoy() {
        val old = decoyInPlace()
        assertFailsWith<Kill> {
            setDuress(DURESS_TWO) {
                it.createWallet()
                throw Kill()
            }
        }
        changePassword()

        real = newProcessUnlocked(OTHER)
        assertClean(decoyFolders = setOf(old))
        assertRejected(DURESS_TWO)
        assertOpensDecoy(DURESS, old)
    }

    @Test
    fun aDuressUnlockLeavesNoRecordOfAnUnfinishedPurge() {
        val old = decoyInPlace()
        failFolder(old)
        var decoyWallet = ""
        assertEquals(DuressResult.Enabled, setDuress(DURESS_TWO) { decoyWallet = it.createWallet() })
        real.close()
        assertTrue(journal().isFile, "the purge is recorded")
        keys.unreadable = emptySet()

        assertOpensDecoy(DURESS_TWO, decoyWallet)
        assertFalse(journal().exists(), "the promoted vault shows no record of it")
    }

    @Test
    fun aCommittedSetupInAJournalOfTheLastReleaseKeepsTheDecoysSlotsOutOfTheUnusedList() {
        val decoyWallet = stopWithAJournalOfVersion2(committed = true)
        real = newProcessUnlocked()
        assertFalse(decoyWallet in freeSlots(), "the live decoy's folder is no unused slot")
        assertFalse(journal().exists(), "the journal is done")
        assertOpensDecoy(DURESS, decoyWallet)
    }

    @Test
    fun aStoppedSetupInAJournalOfTheLastReleaseGivesItsSlotsBack() {
        val decoyWallet = stopWithAJournalOfVersion2(committed = false)
        real = newProcessUnlocked()
        assertClean()
        assertTrue(WalletFolder.isUnused(layout.walletDir(decoyWallet)), "the folder is an unused slot")
        assertRejected(DURESS)
    }

    @Test
    fun aJournalOfTheLastReleaseStaysUntilItsSlotsLeaveTheList() = assertJournalStaysUntilItsSlotsLeaveTheList(passwordChanged = false)

    @Test
    fun aJournalOfTheLastReleaseStaysUntilItsSlotsLeaveTheListAfterAnAppPasswordChange() =
        assertJournalStaysUntilItsSlotsLeaveTheList(passwordChanged = true)

    private fun assertJournalStaysUntilItsSlotsLeaveTheList(passwordChanged: Boolean) {
        val password = if (passwordChanged) OTHER else APP
        val decoyWallet = stopWithAJournalOfVersion2(committed = true, passwordChanged = passwordChanged)
        WalletPad.writeHookForTesting = { throw IOException("forced") }
        assertFailsWith<VaultException> { newProcessUnlocked(password) }
        assertTrue(journal().isFile, "the journal is kept")
        WalletPad.writeHookForTesting = null

        real = newProcessUnlocked(password)
        assertFalse(decoyWallet in freeSlots(), "the live decoy's folder is no unused slot")
        assertFalse(journal().exists(), "the journal is done")
        assertOpensDecoy(DURESS, decoyWallet)
    }

    @Test
    fun aSetupAfterAJournalOfTheLastReleaseAndAnAppPasswordChangeListsTheUnusedSlotsAgain() {
        stopWithAJournalOfVersion2(committed = true, passwordChanged = true)
        real = newProcessUnlocked(OTHER)
        var decoyWallet = ""
        assertEquals(DuressResult.Enabled, setDuress(DURESS_TWO) { decoyWallet = it.createWallet() })
        assertClean(decoyFolders = setOf(decoyWallet))
    }

    @Test
    fun anOwedDropInAJournalOfTheLastReleaseOpensTheVaultWhileTheListCannotBeWritten() {
        stopWithAJournalOfVersion2(committed = true, dropOwed = true)
        WalletPad.writeHookForTesting = { throw IOException("forced") }
        newProcessUnlocked().close()
        WalletPad.writeHookForTesting = null

        real = newProcessUnlocked()
        assertClean()
        assertRejected(DURESS)
    }

    @Test
    fun aStopAtAnyListWriteAfterASetupCommitsLeavesEveryUnusedSlotInOneList() {
        for (stopAt in 1..3) {
            var decoyKey = ByteArray(0)
            var decoyWallet = ""
            var writes = 0
            val atStop = File(tmp.root, "stop$stopAt")
            vault.duressSetupCommittedForTesting = {
                WalletPad.writeHookForTesting = {
                    if (++writes == stopAt) {
                        layout.root.copyRecursively(atStop)
                        keys.nextSave = Kill()
                        throw Kill()
                    }
                }
            }
            try {
                setDuress(DURESS) {
                    decoyKey = it.copyOfVaultKey()
                    decoyWallet = it.createWallet()
                }
            } catch (e: Kill) {
                // The process died at this write.
            }
            WalletPad.writeHookForTesting = null
            keys.nextSave = null
            real.close()
            // A process that dies runs none of the steps that follow the throw here, so the files go back to what they were at the stop.
            assertTrue(layout.root.deleteRecursively() && atStop.copyRecursively(layout.root), "the setup stopped at write $stopAt")

            real = newProcessUnlocked()
            val decoyPad = WalletPad(layout, keys, decoyKey, 1 - real.side)
            val listed = freeSlots().toList() + decoyPad.freeSlots()
            decoyPad.close()
            assertEquals((folders() - wallets - decoyWallet).sorted(), listed.sorted(), "each unused slot is listed once, stop at write $stopAt")
        }
    }

    /**
     * Stops a setup and leaves what Lensly 2.0.2 and Lumio 2.1.1 do: a journal of version 2, and the new decoy's slots in both unused lists.
     * With [passwordChanged], the App Password then became [OTHER], which left the journal as it was. With [dropOwed], the journal owes the drop.
     */
    private fun stopWithAJournalOfVersion2(committed: Boolean, passwordChanged: Boolean = false, dropOwed: Boolean = false): String {
        val pad = File(layout.root, "spare.bin")
        val half = pad.length().toInt() / 2
        val realList = pad.readBytes().copyOfRange(real.side * half, (real.side + 1) * half)
        val slots = freeSlots()
        val oldDigest = VaultKeyFile.digestOf(layout.vaultKey.readBytes())
        var decoyWallet = ""
        if (committed) vault.duressSetupCommittedForTesting = { throw Kill() }
        assertFailsWith<Kill> {
            setDuress(DURESS) {
                decoyWallet = it.createWallet()
                if (!committed) throw Kill()
            }
        }
        vault.duressSetupCommittedForTesting = null
        val newDigest = VaultKeyFile.digestOf(layout.vaultKey.readBytes())
        if (passwordChanged) {
            // Without a journal, this version's password change has nothing to recover or carry over.
            assertTrue(journal().delete())
            assertEquals(CreateResult.Created, runBlocking { vault.rekey(real, OTHER.toCharArray()) })
        }

        pad.writeBytes(pad.readBytes().also { realList.copyInto(it, real.side * half) })
        assertTrue(decoyWallet in freeSlots(), "the real vault lists the decoy's slot")
        val plain = ByteArrayOutputStream()
        DataOutputStream(plain).use { out ->
            out.write("LNSJ".toByteArray())
            out.writeByte(2)
            out.writeUTF(oldDigest)
            out.writeBoolean(committed)
            if (committed) out.writeUTF(newDigest)
            out.writeBoolean(dropOwed)
            if (dropOwed) out.writeUTF(newDigest)
            out.writeInt(slots.size)
            slots.sorted().forEach { out.writeUTF(it) }
        }
        val key = real.copyOfVaultKey()
        journal().writeBytes(Aead.seal(key, "lensly.vault.duress-setup.v1".toByteArray(), plain.toByteArray()))
        key.fill(0)
        real.close()
        return decoyWallet
    }

    /** Sets [DURESS] and returns its decoy's wallet. */
    private fun decoyInPlace(): String {
        var wallet = ""
        assertEquals(DuressResult.Enabled, setDuress(DURESS) { wallet = it.createWallet() })
        runBlocking { vault.awaitPhotoCopies() }
        return wallet
    }

    /** Replaces [DURESS] with [DURESS_TWO], whose records fail, so its decoy is dropped, and the old decoy's folder cannot be checked. */
    private fun dropWithoutCleanup() {
        failFolder(decoyInPlace())
        val result = runBlocking {
            vault.setDuress(real, DURESS_TWO.toCharArray(), { it.createWallet() }) { throw IllegalStateException("the decoy records failed") }
        }
        assertEquals(DuressResult.Failed, result)
        assertTrue(journal().isFile, "the cleanup is recorded")
    }

    private fun removeAndStop() {
        vault.duressRemovalCommittedForTesting = { throw Kill() }
        assertFailsWith<Kill> { runBlocking { vault.removeDuress(real) } }
        vault.duressRemovalCommittedForTesting = null
    }

    private fun changePassword() {
        assertEquals(CreateResult.Created, runBlocking { vault.rekey(real, OTHER.toCharArray()) })
        real.close()
    }

    private fun setDuress(password: String, populate: (VaultSession) -> Unit): DuressResult =
        runBlocking { vault.setDuress(real, password.toCharArray(), populate) }

    /** Makes the Keystore key of wallet folder [id] unreadable. The key file names it in clear after its version byte. */
    private fun failFolder(id: String) {
        keys.unreadable = setOf(String(layout.walletKeyFile(id).readBytes(), 1, 36, Charsets.US_ASCII))
    }

    /** Every folder is a wallet of the real vault, an unused slot, or one of [decoyFolders], and no cleanup is recorded any more. */
    private fun assertClean(decoyFolders: Set<String> = emptySet(), folders: Int = WALLET_SLOT_STEP) {
        assertEquals(wallets, real.listWallets().toSet())
        assertEquals(decoyFolders, foldersOfNeither(), "the folders that are neither a real wallet nor an unused slot")
        assertEquals(folders, folders().size)
        assertFalse(journal().exists(), "no cleanup is recorded")
    }

    private fun assertOpensDecoy(password: String, wallet: String) {
        real.close()
        val promoted = unlocked(password)
        runBlocking { vault.awaitCleanup() }
        assertEquals(listOf(wallet), promoted.listWallets())
        promoted.close()
    }

    private fun assertRejected(password: String) {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        assertIs<UnlockResult.Rejected>(runBlocking { vault.unlock(password.toCharArray()) })
    }

    private fun mark(session: VaultSession, wallet: String) = session.putRecord(wallet, WalletFolder.META, byteArrayOf(7))

    private fun marked(session: VaultSession, wallet: String): Boolean =
        session.getRecord(wallet, WalletFolder.META)?.contentEquals(byteArrayOf(7)) == true

    private fun folders(): Set<String> = layout.wallets.listFiles().orEmpty().filter { it.isDirectory }.map { it.name }.toSet()

    private fun foldersOfNeither(): Set<String> = folders() - real.listWallets().toSet() - freeSlots()

    private fun freeSlots(): Set<String> {
        val key = real.copyOfVaultKey()
        val pad = WalletPad(layout, keys, key, real.side)
        return pad.freeSlots().also {
            pad.close()
            key.fill(0)
        }
    }

    private fun poolFilesOfNoRealWallet(): Map<String, ByteArray> {
        val key = real.copyOfVaultKey()
        val owned = ReviewPool(layout.reviewPool, key).use { it.ownedNames() }
        key.fill(0)
        return layout.reviewPool.listFiles().orEmpty().filter { it.name !in owned }.associate { it.name to it.readBytes() }
    }

    private fun journal() = File(layout.root, "setup.bin")

    private fun newVault() = Vault(layout, keys, clock, KDF)

    private fun newProcessUnlocked(password: String = APP): VaultSession {
        FailureStore.forget(layout.root)
        vault = newVault()
        return unlocked(password)
    }

    private fun unlocked(password: String): VaultSession {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        return assertIs<UnlockResult.Unlocked>(runBlocking { vault.unlock(password.toCharArray()) }).session
    }

    private fun checked(): VaultSession {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        return assertIs<UnlockResult.Unlocked>(runBlocking { vault.verify(APP.toCharArray()) }).session
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val OTHER = "Zt4&Mv8!Cn1%Bx6^Lk2Ra"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        const val DURESS_TWO = "Vb3!Kd7&Hs1%Jf5^Tn9Qe"
        const val DURESS_THREE = "Wx6#Pl2@Ry8!Dg4%Mc1Zu"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
