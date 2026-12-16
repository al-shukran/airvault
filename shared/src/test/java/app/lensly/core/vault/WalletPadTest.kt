package app.lensly.core.vault

import java.io.File
import java.security.ProviderException
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.SecretKey
import kotlin.concurrent.thread
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The wallet folders keep a fixed count. An unused slot holds files with the same names and sizes as a wallet's, filled
 * with random bytes, so the folder count never says how many wallets exist or which vault they belong to.
 */
class WalletPadTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"))
        vault = Vault(layout, keys, clock, KDF)
    }

    @Test
    fun aFreshVaultHoldsSixteenWalletFolders() {
        create()

        assertEquals(WALLET_SLOT_STEP, folderCount())
    }

    @Test
    fun theFolderCountStaysUntilEverySlotIsUsedThenGrows() {
        create()
        val real = unlock()
        repeat(WALLET_SLOT_STEP - 1) { real.createWallet() }
        assertEquals(WALLET_SLOT_STEP, folderCount())

        real.createWallet()
        assertEquals(WALLET_SLOT_STEP, folderCount())

        real.createWallet()
        assertEquals(WALLET_SLOT_STEP * 2, folderCount())
        real.close()
    }

    @Test
    fun aDecoyWalletUsesTheSameSlotsAsARealOne() {
        create()
        val real = unlock()
        repeat(WALLET_SLOT_STEP / 2) { real.createWallet() }

        val result = runBlocking {
            vault.setDuress(real, DURESS.toCharArray()) { decoy ->
                repeat(WALLET_SLOT_STEP / 2) { decoy.createWallet() }
            }
        }
        assertEquals(DuressResult.Enabled, result)
        assertEquals(WALLET_SLOT_STEP, folderCount())

        real.createWallet()
        assertEquals(WALLET_SLOT_STEP * 2, folderCount())
        real.close()
    }

    @Test
    fun anUnusedSlotLooksLikeAWalletFolder() {
        create()
        val real = unlock()
        val wallet = real.createWallet()

        assertEquals(fileSet(layout.walletDir(wallet)), fileSet(anUnusedFolder(real)))
        real.close()
    }

    @Test
    fun aMissingOrDamagedRecordOfAWalletIsFilledOnUnlockAndTheWalletStillOpens() {
        create()
        val real = unlock()
        val wallet = real.createWallet()
        real.putRecord(wallet, "secret", byteArrayOf(1, 2, 3))
        real.close()

        // A record the wallet lacks, and one of the wrong size, must not show in the folder shape.
        val dir = layout.walletDir(wallet)
        val shape = fileSet(dir)
        File(dir, WalletFolder.fileNameOf(WalletFolder.BITCOIN)).delete()
        File(dir, WalletFolder.fileNameOf(WalletFolder.SOLANA)).writeBytes(ByteArray(10))
        assertNotEquals(shape, fileSet(dir))

        val reopened = unlock()
        assertEquals(shape, fileSet(dir))
        assertContentEquals(byteArrayOf(1, 2, 3), reopened.getRecord(wallet, "secret"))
        reopened.close()
    }

    @Test
    fun deletingAWalletTurnsItsFolderIntoAnUnusedSlot() {
        create()
        val real = unlock()
        val wallet = real.createWallet()
        val shapeBefore = fileSet(layout.walletDir(wallet))

        real.deleteWallet(wallet)

        assertEquals(WALLET_SLOT_STEP, folderCount())
        assertFalse(real.listWallets().contains(wallet))
        // The slot keeps the wallet's file names and sizes, filled with random bytes.
        assertEquals(shapeBefore, fileSet(layout.walletDir(wallet)))
        real.close()
    }

    // #3668: a live wallet that a lost pad write left on the free list.

    /** Lists [wallet] alone as free in the pad of [session], as a take that a lost write dropped leaves it. */
    private fun listAsFree(session: VaultSession, wallet: String) {
        val pad = WalletPad(layout, keys, session.copyOfVaultKey(), session.side)
        pad.write(setOf(wallet))
        assertEquals(setOf(wallet), pad.freeSlots())
        pad.close()
    }

    @Test
    fun aLiveWalletLeftOnTheFreeListIsNotTakenByTheNextWallet() {
        create()
        val real = unlock()
        val wallet = real.createWallet()
        real.putRecord(wallet, "secret", byteArrayOf(1, 2, 3))
        listAsFree(real, wallet)

        val next = real.createWallet()

        assertNotEquals(wallet, next)
        assertContentEquals(byteArrayOf(1, 2, 3), real.getRecord(wallet, "secret"))
        val pad = WalletPad(layout, keys, real.copyOfVaultKey(), real.side)
        assertFalse(wallet in pad.freeSlots(), "the live wallet leaves the free list")
        pad.close()
        real.close()
    }

    @Test
    fun ensureKeepsALiveWalletLeftOnTheFreeListAndTakesItOffTheList() {
        create()
        val real = unlock()
        val wallet = real.createWallet()
        real.putRecord(wallet, "secret", byteArrayOf(1, 2, 3))
        listAsFree(real, wallet)
        // A folder out of the unused shape is the one ensure() would make unused.
        File(layout.walletDir(wallet), WalletFolder.fileNameOf(WalletFolder.BITCOIN)).delete()

        val pad = WalletPad(layout, keys, real.copyOfVaultKey(), real.side)
        pad.ensure(emptySet())

        assertContentEquals(byteArrayOf(1, 2, 3), real.getRecord(wallet, "secret"))
        assertFalse(wallet in pad.freeSlots(), "the live wallet leaves the free list")
        pad.close()
        real.close()
    }

    @Test
    fun aLiveWalletLeftOnTheFreeListIsNotLentToTheOtherVault() {
        create()
        val real = unlock()
        val wallet = real.createWallet()
        real.putRecord(wallet, "secret", byteArrayOf(1, 2, 3))
        listAsFree(real, wallet)
        val key = real.copyOfVaultKey()
        val mine = WalletPad(layout, keys, key, real.side)
        val theirs = WalletPad(layout, keys, ByteArray(key.size) { 9 }, 1 - real.side)

        mine.lend(theirs, Int.MAX_VALUE)

        assertFalse(wallet in theirs.freeSlots(), "the other vault does not get the live wallet")
        assertFalse(wallet in mine.freeSlots(), "the live wallet leaves the free list")
        // The other vault's next wallet takes a lent slot and clears it.
        theirs.take()?.let { theirs.clearForWallet(it) }
        assertContentEquals(byteArrayOf(1, 2, 3), real.getRecord(wallet, "secret"))
        mine.close()
        theirs.close()
        real.close()
    }

    @Test
    fun theUnlockPassTakesALiveWalletInTheFolderShapeOffTheFreeList() {
        create()
        val real = unlock()
        val wallet = real.createWallet()
        real.putRecord(wallet, "secret", byteArrayOf(1, 2, 3))
        listAsFree(real, wallet)
        assertTrue(WalletFolder.isUnused(layout.walletDir(wallet)), "a settled wallet has the folder shape")

        real.ensurePadded()

        val pad = WalletPad(layout, keys, real.copyOfVaultKey(), real.side)
        assertFalse(wallet in pad.freeSlots(), "the live wallet leaves the free list")
        assertContentEquals(byteArrayOf(1, 2, 3), real.getRecord(wallet, "secret"))
        pad.close()
        real.close()
    }

    @Test
    fun aSlotTheKeystoreCannotCheckIsSkippedAndStaysListed() {
        create()
        val real = unlock()
        val key = real.copyOfVaultKey()
        val side = real.side
        real.close()
        var failing: String? = null
        val faulty = object : KeystoreBackend by keys {
            override fun folderKey(keyId: String): SecretKey? {
                if (failing == null) failing = keyId
                if (keyId == failing) throw ProviderException("test fault")
                return keys.folderKey(keyId)
            }
        }
        val pad = WalletPad(layout, faulty, key, side)
        val first = pad.freeSlots().sorted().first()

        val taken = pad.take()

        assertNotNull(taken)
        assertNotEquals(first, taken)
        assertTrue(first in pad.freeSlots(), "a slot that could not be checked stays listed")
        pad.close()
    }

    @Test
    fun trimDeletesTheKeyOfEveryFolderItRemoves() {
        create()
        val real = unlock()
        val pad = WalletPad(layout, keys, real.copyOfVaultKey(), real.side)
        pad.padTo(WALLET_SLOT_STEP * 2)

        pad.trim()

        assertEquals(WALLET_SLOT_STEP, folderCount())
        assertEquals(WALLET_SLOT_STEP, keys.folderKeyIds().size)
        pad.close()
        real.close()
    }

    @Test
    fun trimKeepsAFullStepWhenALiveWalletIsLeftOnTheFreeList() {
        create()
        val real = unlock()
        val wallet = real.createWallet()
        // Wallets until the store takes its second step, so one folder more than a step holds is in use.
        while (folderCount() == WALLET_SLOT_STEP) real.createWallet()
        real.putRecord(wallet, "secret", byteArrayOf(1, 2, 3))
        val pad = WalletPad(layout, keys, real.copyOfVaultKey(), real.side)
        pad.write(pad.freeSlots() + wallet)

        pad.trim()

        assertEquals(WALLET_SLOT_STEP * 2, folderCount())
        assertContentEquals(byteArrayOf(1, 2, 3), real.getRecord(wallet, "secret"))
        pad.close()
        real.close()
    }

    @Test
    fun anUnlockPassFillsAStoreThatACutTrimLeftToAFullStep() {
        create()
        val real = unlock()
        val pad = WalletPad(layout, keys, real.copyOfVaultKey(), real.side)
        pad.padTo(WALLET_SLOT_STEP + 1)

        pad.ensure(emptySet())

        assertEquals(WALLET_SLOT_STEP * 2, folderCount())
        pad.close()
        real.close()
    }

    @Test
    fun padWritesOfTheTwoSidesShareOneLockSoNeitherDropsTheOther() {
        create()
        val real = unlock()
        val key = real.copyOfVaultKey()
        real.close()
        val ids = layout.wallets.listFiles().orEmpty().filter { it.isDirectory }.map { it.name }.sorted()
        val mine = WalletPad(layout, keys, key, 0)
        val theirs = WalletPad(layout, keys, ByteArray(key.size) { 9 }, 1)
        val main = Thread.currentThread()
        val started = AtomicBoolean(false)
        var other: Thread? = null
        // The other side writes while this side is between reading the other section and writing the file.
        WalletPad.writeHookForTesting = {
            if (Thread.currentThread() === main && started.compareAndSet(false, true)) {
                other = thread { theirs.write(setOf(ids[1])) }.also { it.join(500) }
            }
        }
        try {
            mine.write(setOf(ids[0]))
        } finally {
            WalletPad.writeHookForTesting = null
        }
        other!!.join(10_000)

        assertEquals(setOf(ids[0]), mine.freeSlots())
        assertEquals(setOf(ids[1]), theirs.freeSlots(), "the other side's write is kept")
        mine.close()
        theirs.close()
    }

    // #3682: the times of the wallet folders.

    @Test
    fun everyFileOfEveryWalletFolderHasModificationTimeZeroAfterWritesAndReleases() {
        create()
        assertWalletFolderTimesAreZero()
        val real = unlock()
        val wallet = real.createWallet()
        real.putRecord(wallet, "secret", byteArrayOf(1, 2, 3))
        assertWalletFolderTimesAreZero()

        real.putRecords(wallet, mapOf("secret" to byteArrayOf(4)), emptyList())
        real.deleteRecord(wallet, "secret")
        real.deleteWallet(real.createWallet())
        assertWalletFolderTimesAreZero()
        real.close()
    }

    @Test
    fun settlingAWalletOnUnlockLeavesItsFolderTimesAtZero() {
        create()
        val real = unlock()
        val wallet = real.createWallet()
        real.putRecord(wallet, "secret", byteArrayOf(1, 2, 3))
        real.close()
        // A record of the wrong size is rewritten when the unlock settles the wallet.
        File(layout.walletDir(wallet), WalletFolder.fileNameOf(WalletFolder.SOLANA)).writeBytes(ByteArray(10))

        val reopened = unlock()

        assertWalletFolderTimesAreZero()
        reopened.close()
    }

    /** Every file of every wallet folder, and the folder itself, has modification time zero, so no time tells a used slot apart. */
    private fun assertWalletFolderTimesAreZero() {
        layout.wallets.listFiles().orEmpty().filter { it.isDirectory }.forEach { dir ->
            (dir.listFiles().orEmpty().toList() + dir).forEach { assertEquals(0L, it.lastModified(), "${dir.name}/${it.name}") }
        }
    }

    private fun create() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    private fun unlock(password: String = APP): VaultSession {
        val result = runBlocking { vault.unlock(password.toCharArray()) }
        assertTrue(result is UnlockResult.Unlocked, "Expected Unlocked but was $result")
        return result.session
    }

    private fun folderCount(): Int = layout.wallets.listFiles()?.count { it.isDirectory } ?: 0

    private fun anUnusedFolder(session: VaultSession): File {
        val used = session.listWallets().toSet()
        val folders = layout.wallets.listFiles().orEmpty().filter { it.isDirectory }
        return folders.first { it.name !in used }
    }

    /** The file names and sizes of [dir], without reading the contents. */
    private fun fileSet(dir: File): Set<Pair<String, Long>> =
        dir.listFiles().orEmpty().filter { it.isFile }.map { it.name to it.length() }.toSet()

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
