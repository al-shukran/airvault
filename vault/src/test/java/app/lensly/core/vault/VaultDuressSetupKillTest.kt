package app.lensly.core.vault

import java.io.File
import java.security.KeyStoreException
import java.security.MessageDigest
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
    fun aKillAfterAFailedSetupDropsTheDecoyLeavesAJournalTheNextUnlockCanClear() = runBlocking<Unit> {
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
                }) {
                    throw AssertionError("the decoy records failed")
                }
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
        val key = session.copyOfVaultKey()
        val pad = WalletPad(layout, keys, key, session.side)
        val free = pad.freeSlots()
        pad.close()
        key.fill(0)
        return State(dirs.size, own.size, free.size, (dirs - own - free).size)
    }

    private fun VaultSession.use(block: (VaultSession) -> Unit) = try {
        block(this)
    } finally {
        close()
    }

    private fun folderCount(): Int = layout.wallets.listFiles().orEmpty().count { it.isDirectory }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        const val DURESS_TWO = "Zt4&Mv8!Cn1%Bx6^Lk2Ra"
        const val SETUP_JOURNAL = "setup.bin"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
