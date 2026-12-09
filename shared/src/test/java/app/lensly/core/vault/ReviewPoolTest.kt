package app.lensly.core.vault

import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The Review Record pool: the shape it shows, the batches it grows by, the keys that guard it, and the overwrite on delete.
 */
class ReviewPoolTest {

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
    fun shredExceptTriesEveryFileAndRethrowsTheFirstFailureWithTheLaterOnesSuppressed() {
        // #2956: the first file whose overwrite failed ended the shred, so the later files kept their bytes.
        val dir = File(tmp.root, "pool").apply { mkdirs() }
        listOf("a.bin", "b.bin").forEach { name ->
            File(dir, name).apply {
                writeBytes(ByteArray(16))
                assertTrue(setWritable(false))
            }
        }

        val thrown = assertFailsWith<IOException> { ReviewPool.shredExcept(dir, emptySet()) }

        assertEquals(1, thrown.suppressed.size, "the second file was tried")
    }

    @Test
    fun thePoolHasTheSameFilesAndSizesWithZeroOneOrSixtyThreeRecords() {
        val expected = List(ReviewPoolFormat.BATCH) { ReviewPoolFormat.FILE_BYTES.toLong() }
        listOf(0, 1, 63).forEach { count ->
            assertEquals(expected, poolSizesOf(populatedVault("count-$count", count)), "with $count records")
        }
    }

    @Test
    fun thePoolGrowsOnlyInSixtyFourFileBatches() {
        val afterSixtyFour = poolSizesOf(populatedVault("grow-64", 64))

        assertEquals(2 * ReviewPoolFormat.BATCH, afterSixtyFour.size)
        assertTrue(afterSixtyFour.all { it == ReviewPoolFormat.FILE_BYTES.toLong() })
    }

    @Test
    fun aDecoyVaultCannotReadTheRealIndexOrSeeItsRecords() {
        create()
        val real = unlock()
        val realWallet = real.createWallet()
        real.putReview(realWallet, "review-real", byteArrayOf(1, 2, 3))
        val realPage = ReviewPool(layout.reviewPool, real.copyOfVaultKey()).pageFile(0)
        var decoyKey = ByteArray(0)
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { decoyKey = it.also { d -> d.createWallet() }.copyOfVaultKey() } })
        real.close()

        val decoy = VaultSession(layout, keys, decoyKey.copyOf(), side = 1)
        assertEquals(emptyList(), decoy.reviewNames(realWallet))
        assertFailsWith<VaultException> { ReviewPool(layout.reviewPool, decoyKey).decodePage(realPage, 0) }
        decoy.close()
    }

    @Test
    fun aDecoyVaultCannotReadTheRealFreeSlotList() {
        create()
        val real = unlock()
        real.createWallet()
        val realKey = real.copyOfVaultKey()
        val realFree = WalletPad(layout, keys, realKey, 0).freeSlots()
        assertEquals(WALLET_SLOT_STEP - 1, realFree.size)
        var decoyKey = ByteArray(0)
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { decoyKey = it.also { d -> d.createWallet() }.copyOfVaultKey() } })
        real.close()

        // The decoy's key opens its own section of the pad, and none of the real vault's.
        assertEquals(emptySet(), WalletPad(layout, keys, decoyKey, 0).freeSlots())
        assertEquals(emptySet(), WalletPad(layout, keys, ByteArray(32) { 9 }, 0).freeSlots())
        // The real vault keeps its list, less the slots of the decoy's wallet.
        assertEquals(realFree.size - 1, WalletPad(layout, keys, realKey, 0).freeSlots().size)
        assertEquals(emptySet(), WalletPad(layout, keys, decoyKey, 1).freeSlots())
    }

    @Test
    fun deletingAWalletOverwritesItsPoolSlots() {
        create()
        val session = unlock()
        val wallet = session.createWallet()
        session.putReview(wallet, "review-gone", ByteArray(100) { 7 })
        val file = session.reviewFileForTesting(wallet, "review-gone")!!
        val before = file.readBytes()

        session.deleteWallet(wallet)

        val after = file.readBytes()
        assertEquals(before.size, after.size)
        assertFalse(before.contentEquals(after), "The deleted slot still holds its record")
        assertNull(session.getReview(wallet, "review-gone"))
        session.close()
    }

    @Test
    fun wipingThePoolOverwritesEveryFileBeforeItsDeletion() {
        create()
        val session = unlock()
        val wallet = session.createWallet()
        session.putReview(wallet, "review-kept-until-wipe", ByteArray(64) { 9 })
        val file = session.reviewFileForTesting(wallet, "review-kept-until-wipe")!!
        val before = file.readBytes()
        session.close()

        ReviewPool.shredAll(layout.reviewPool)

        val after = file.readBytes()
        assertEquals(before.size, after.size)
        assertFalse(before.contentEquals(after))
    }

    @Test
    fun aRecordLargerThanOneSlotIsRefused() {
        create()
        val session = unlock()
        val wallet = session.createWallet()

        assertFailsWith<IllegalArgumentException> {
            session.putReview(wallet, "review-big", ByteArray(ReviewPoolFormat.RECORD_BYTES + 1))
        }
        session.close()
    }

    /** Creates a vault in its own folder with [count] Review Records on one wallet, and returns the folder. */
    private fun populatedVault(name: String, count: Int): File {
        val root = File(tmp.root, name)
        val other = Vault(VaultLayout(root), MemoryKeystore(), clock, KDF)
        assertEquals(CreateResult.Created, runBlocking { other.create(APP.toCharArray()) })
        val session = (runBlocking { other.unlock(APP.toCharArray()) } as UnlockResult.Unlocked).session
        val wallet = session.createWallet()
        repeat(count) { session.putReview(wallet, "review-$it", byteArrayOf(it.toByte(), 1, 2, 3)) }
        session.close()
        return root
    }

    private fun poolSizesOf(root: File): List<Long> =
        File(root, "review-pool").listFiles().orEmpty().filter { it.isFile }.map { it.length() }.sorted()

    @Test
    fun aMissingReviewPoolIsCreatedOnTheFirstUnlock() {
        create()
        layout.reviewPool.deleteRecursively()

        unlock().close()

        assertTrue(layout.reviewPool.isDirectory, "The first unlock did not create the Review Record pool")
        assertEquals(ReviewPoolFormat.BATCH, layout.reviewPool.listFiles().orEmpty().count { it.isFile })
    }

    private fun create() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    private fun unlock(password: String = APP): VaultSession {
        val result = runBlocking { vault.unlock(password.toCharArray()) }
        assertTrue(result is UnlockResult.Unlocked, "Expected Unlocked but was $result")
        return result.session
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
