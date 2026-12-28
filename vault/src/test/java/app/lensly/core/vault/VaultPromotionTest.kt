package app.lensly.core.vault

import app.lensly.ui.camera.PhotoStore
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.MessageDigest
import java.security.ProviderException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.SecretKey
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Unlocking with the Duress Password erases the real vault and promotes the decoy to be the vault. On the JVM with an in-memory keystore.
 * Each attempt moves the clock past any failure delay first.
 */
class VaultPromotionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault

    @Before
    fun setUp() {
        layout = layoutAt("vault")
        vault = Vault(layout, keys, clock, KDF)
    }

    @Test
    fun aDuressUnlockErasesTheRealVaultAndPromotesTheDecoy() {
        create(P1)
        val real = unlocked(P1)
        val realWallet = real.createWallet()
        real.putRecord(realWallet, "secret", byteArrayOf(1, 2, 3))
        real.putVaultRecord("settings", byteArrayOf(4))
        val realKey = real.copyOfVaultKey()
        val decoy = setDuress(real, P2)
        real.close()

        val promoted = unlocked(P2)
        awaitCleanup()

        // "2" opens the decoy's wallet as the vault, and nothing of the real vault is in it.
        assertEquals(1, promoted.side)
        assertEquals(decoy.wallets, promoted.listWallets())
        // The decoy saved no settings, so its settings record keeps the spare's random bytes and reads as one that cannot be read (#3565).
        assertTrue(runCatching { promoted.getVaultRecord("settings") }.exceptionOrNull() is VaultException)
        // The old vault key opens nothing any more: its wallet is an unused slot, its records are spares.
        assertFalse(ownsWallet(keys, layout, realKey, realWallet))
        assertTrue(WalletFolder.isUnused(layout.walletDir(realWallet)))
        VaultRecordNames.KNOWN.forEach { assertFalse(File(layout.vaultRecords, VaultRecordNames.fileName(realKey, it)).exists()) }
        // "1" opens nothing.
        assertRejected(attempt(P1))
        // No Duress Password exists: it opens nothing, and setting one makes an ordinary decoy.
        assertRejected(attempt(P3))
        promoted.close()
        val again = unlocked(P2)
        assertEquals(decoy.wallets, again.listWallets())
        val next = setDuress(again, P3)
        again.close()
        // The new vault's Duress Password is refused where it is only checked, as the first one was, and nothing changes.
        val keyFile = layout.vaultKey.readBytes()
        assertRejected(verify(P3))
        assertContentEquals(keyFile, layout.vaultKey.readBytes())
        assertFalse(promotionMarked())
        val reopened = unlocked(P2)
        assertEquals(decoy.wallets, reopened.listWallets())
        reopened.close()
        val second = unlocked(P3)
        assertEquals(next.wallets, second.listWallets())
        assertEquals(0, second.side)
        second.close()
        assertRejected(attempt(P2))
        realKey.fill(0)
        decoy.key.fill(0)
        next.key.fill(0)
    }

    @Test
    fun aChainOfPromotionsKeepsOnlyTheNewestVaultAndNothingAccumulates() {
        create(P[0])
        var session = unlocked(P[0])
        session.createWallet()
        savePhotos(layout, "before")
        val gone = mutableListOf<Pair<ByteArray, List<String>>>()

        for (generation in 0 until 4) {
            gone += session.copyOfVaultKey() to session.listWallets()
            val next = setDuress(session, P[generation + 1])
            // The cover shoots into both folders.
            savePhotos(layout, "g$generation")
            session.close()
            session = unlocked(P[generation + 1])
            awaitCleanup()

            assertEquals((generation + 1) % 2, session.side, "the vault keeps the side the decoy had")
            assertEquals(next.wallets, session.listWallets())
            next.key.fill(0)
            // Every older password opens nothing, and the newest one still does.
            for (older in 0..generation) assertRejected(attempt(P[older]))
            session.close()
            session = unlocked(P[generation + 1])
            settlePhotos()
            assertSameShape(freshShape("before", *Array(generation + 1) { "g$it" }), shape(layout, keys), "after promotion ${generation + 1} the files are those of a vault that never had a Duress Password")
        }

        gone.forEach { (key, wallets) ->
            wallets.forEach { assertFalse(ownsWallet(keys, layout, key, it)) }
            VaultRecordNames.KNOWN.forEach { assertFalse(File(layout.vaultRecords, VaultRecordNames.fileName(key, it)).exists()) }
            assertEquals(0, ReviewPool(layout.reviewPool, key).use { pool -> pool.batches() })
            key.fill(0)
        }
        session.close()
        assertRejected(attempt(P[3]))
        assertEquals(0, unlocked(P[4]).also { it.close() }.side)
    }

    @Test
    fun aCrashRightAfterTheCommitIsFinishedByTheNextUnlock() {
        val fresh = freshShape("before", "after")
        create(P1)
        val real = unlocked(P1)
        val realWallet = real.createWallet()
        savePhotos(layout, "before")
        val realKey = real.copyOfVaultKey()
        val decoy = setDuress(real, P2)
        savePhotos(layout, "after")
        real.close()

        vault.skipCleanupForTesting = true
        unlocked(P2).close()
        // The commit is in place and the cleanup never ran: the marker names the key file, and the old wallet's folder is still there.
        assertTrue(promotionMarked(), "the marker is the mark of the promotion")
        assertTrue(layout.walletKeyFile(realWallet).isFile)
        assertRejected(attempt(P1))

        // A new process: the next unlock finishes the cleanup.
        vault = Vault(layout, keys, clock, KDF)
        val promoted = unlocked(P2)
        awaitCleanup()

        assertFalse(promotionMarked())
        assertEquals(decoy.wallets, promoted.listWallets())
        assertFalse(ownsWallet(keys, layout, realKey, realWallet))
        assertTrue(WalletFolder.isUnused(layout.walletDir(realWallet)))
        assertSameShape(fresh, shape(layout, keys))
        promoted.close()
        realKey.fill(0)
        decoy.key.fill(0)
    }

    @Test
    fun aMarkerThatNamesAnotherFileIsRemovedAndNothingChanges() {
        create(P1)
        val real = unlocked(P1)
        val wallet = real.createWallet()
        setDuress(real, P2).key.fill(0)
        real.close()
        layout.promotionMarker.writeBytes(markerBytes("pending", VaultKeyFile.digestOf(ByteArray(4))))
        val keyFile = layout.vaultKey.readBytes()

        vault = Vault(layout, keys, clock, KDF)
        val session = unlocked(P1)
        awaitCleanup()

        assertFalse(promotionMarked())
        assertContentEquals(keyFile, layout.vaultKey.readBytes())
        assertEquals(listOf(wallet), session.listWallets())
        session.close()
        // The Duress Password still promotes the decoy, so the marker took nothing from it.
        assertEquals(1, unlocked(P2).also { it.close() }.side)
    }

    @Test
    fun aCrashAtTheCommitOfAMiddleGenerationIsFinishedAndTheChainGoesOn() {
        val fresh = freshShape("before", "g0", "g1", "g2", "g3")
        create(P[0])
        var session = unlocked(P[0])
        session.createWallet()
        savePhotos(layout, "before")
        val keysSeen = mutableListOf<ByteArray>()
        for (generation in 0 until 4) {
            keysSeen += session.copyOfVaultKey()
            val next = setDuress(session, P[generation + 1])
            savePhotos(layout, "g$generation")
            next.key.fill(0)
            session.close()
            // The second promotion dies right after its commit.
            vault.skipCleanupForTesting = generation == 1
            session = unlocked(P[generation + 1])
            if (generation == 1) {
                assertTrue(promotionMarked())
                session.close()
                vault = Vault(layout, keys, clock, KDF)
                session = unlocked(P[generation + 1])
            }
            awaitCleanup()
            assertFalse(promotionMarked())
        }

        for (older in 0 until 4) assertRejected(attempt(P[older]))
        assertSameShape(fresh, shape(layout, keys))
        keysSeen.forEach { key ->
            assertTrue(layout.wallets.list().orEmpty().none { ownsWallet(keys, layout, key, it) })
            key.fill(0)
        }
        session.close()
        unlocked(P[4]).close()
    }

    @Test
    fun aSetupRightAfterAPromotionFinishesThePendingCleanupFirst() {
        create(P1)
        val real = unlocked(P1)
        val realWallet = real.createWallet()
        val realKey = real.copyOfVaultKey()
        setDuress(real, P2).key.fill(0)
        real.close()
        vault.skipCleanupForTesting = true
        val promoted = unlocked(P2)

        val next = setDuress(promoted, P3)
        promoted.close()

        // The old vault is gone, and the new decoy was not taken for part of it.
        assertFalse(promotionMarked())
        assertFalse(ownsWallet(keys, layout, realKey, realWallet))
        assertEquals(next.wallets, walletsOf(P3))
        realKey.fill(0)
        next.key.fill(0)
    }

    @Test
    fun aPhotoOnlyTheDecoyHadDeletedLeavesNoUnreadableTwinBehind() {
        create(P1)
        val real = unlocked(P1)
        setDuress(real, P2).key.fill(0)
        real.close()
        val kept = File(layout.photoDir(0), "kept").apply { writeBytes(ByteArray(8)) }
        val keptTwin = File(layout.photoDir(1), "kept").apply { writeBytes(ByteArray(8)) }
        val orphan = File(layout.photoDir(0), "orphan").apply { writeBytes(ByteArray(8)) }

        val promoted = unlocked(P2)
        awaitCleanup()
        promoted.close()

        assertTrue(kept.exists() && keptTwin.exists())
        assertFalse(orphan.exists())
    }

    @Test
    fun aFailedCommitRefusesTheUnlockAndChangesNothing() {
        var armed = false
        var saves = 0
        val failing = object : VaultKeys by keys {
            override fun createFailureMacKey(seq: Long): SecretKey {
                // The first save is the counted try. The second is the commit's, which fails.
                if (armed && ++saves >= 2) throw VaultException("The Keystore refused the key.")
                return keys.createFailureMacKey(seq)
            }
        }
        vault = Vault(layout, failing, clock, KDF)
        create(P1)
        val real = unlocked(P1)
        val wallet = real.createWallet()
        val decoy = setDuress(real, P2)
        real.close()
        val keyFile = layout.vaultKey.readBytes()

        armed = true
        assertRejected(attempt(P2))
        armed = false

        assertContentEquals(keyFile, layout.vaultKey.readBytes())
        assertFalse(promotionMarked())
        val reopened = unlocked(P1)
        assertEquals(listOf(wallet), reopened.listWallets())
        reopened.close()
        // The decoy is still there to be promoted.
        assertEquals(decoy.wallets, walletsOf(P2))
        decoy.key.fill(0)
    }

    @Test
    fun aMarkerThatCannotBeWrittenRefusesTheUnlockAndChangesNothing() {
        create(P1)
        val real = unlocked(P1)
        val wallet = real.createWallet()
        setDuress(real, P2).key.fill(0)
        real.close()
        val keyFile = layout.vaultKey.readBytes()
        // A folder with a file in it stands where the marker goes, so the marker cannot be written.
        layout.promotionMarker.delete()
        File(layout.promotionMarker, "in-the-way").apply { parentFile.mkdirs() }.writeBytes(byteArrayOf(1))

        assertRejected(attempt(P2))

        assertContentEquals(keyFile, layout.vaultKey.readBytes())
        layout.promotionMarker.deleteRecursively()
        val reopened = unlocked(P1)
        assertEquals(listOf(wallet), reopened.listWallets())
        reopened.close()
    }

    @Test
    fun aPromotionWhoseMarkerCannotBeMadeLeavesNoTempKeyFile() {
        val keystore = MarkerRefusingKeystore { ProviderException("The Keystore refused the MAC.") }
        vault = Vault(layout, keystore, clock, KDF)
        val (keyFile, decoy) = setUpForPromotion()

        keystore.armed = true
        assertRejected(attempt(P2))
        keystore.armed = false

        assertTrue(keystore.refused, "the marker MAC was not asked for while the new key file was a temp file")
        assertEquals(emptyList(), keyFileTemps())
        assertContentEquals(keyFile, layout.vaultKey.readBytes())
        unlocked(P1).close()
        decoy.key.fill(0)
    }

    @Test
    fun aPromotionWhoseMarkerCannotBeWrittenLeavesNoTempKeyFile() {
        val (keyFile, decoy) = setUpForPromotion()
        // A folder with a file in it stands where the marker goes, so the marker cannot be written.
        layout.promotionMarker.delete()
        File(layout.promotionMarker, "in-the-way").apply { parentFile.mkdirs() }.writeBytes(byteArrayOf(1))

        assertRejected(attempt(P2))

        assertEquals(emptyList(), keyFileTemps())
        assertContentEquals(keyFile, layout.vaultKey.readBytes())
        layout.promotionMarker.deleteRecursively()
        unlocked(P1).close()
        decoy.key.fill(0)
    }

    @Test
    fun anyFailureOfTheMarkerStepRemovesTheTempKeyFile() {
        val boom = IllegalStateException("The marker step failed.")
        val keystore = MarkerRefusingKeystore { boom }
        vault = Vault(layout, keystore, clock, KDF)
        val (keyFile, decoy) = setUpForPromotion()

        keystore.armed = true
        val thrown = assertFailsWith<IllegalStateException> { attempt(P2) }
        keystore.armed = false

        // The failure is the one the marker step threw (coroutine stack-trace recovery may wrap a copy around it).
        assertTrue(generateSequence<Throwable>(thrown) { it.cause }.any { it === boom }, "Expected the marker step's exception but was $thrown")
        assertEquals(emptyList(), keyFileTemps())
        assertContentEquals(keyFile, layout.vaultKey.readBytes())
        decoy.key.fill(0)
    }

    /**
     * The in-memory keystore, but the MAC of a pending promotion marker throws [failure] while [armed] and a temp `unlock.bin` waits for
     * its rename, which is the moment the commit asks for it.
     */
    private inner class MarkerRefusingKeystore(private val failure: () -> Exception) : VaultKeys by keys {
        var armed = false
        var refused = false

        override fun slotMac(message: ByteArray): ByteArray {
            if (armed && String(message, Charsets.US_ASCII).startsWith("lensly-promote-v1|pending|") && keyFileTemps().isNotEmpty()) {
                refused = true
                throw failure()
            }
            return keys.slotMac(message)
        }
    }

    @Test
    fun theDuressPasswordPromotesNothingWhereItIsOnlyChecked() {
        create(P1)
        val real = unlocked(P1)
        val wallet = real.createWallet()
        setDuress(real, P2).key.fill(0)
        real.close()
        val keyFile = layout.vaultKey.readBytes()

        // Neither the check nor the failure limits take it as the vault's password, and neither erases the real vault.
        assertRejected(verify(P2))
        assertEquals(FailureCapResult.Rejected, runBlocking { vault.setFailureLimits(P2.toCharArray(), 30_000L) })
        clock.advance(FailureDelay.MAX_CAP_MS + 1)

        assertContentEquals(keyFile, layout.vaultKey.readBytes())
        assertFalse(promotionMarked())
        val reopened = unlocked(P1)
        assertEquals(listOf(wallet), reopened.listWallets())
        assertEquals(0, reopened.side)
        reopened.close()
        // The App Password is checked as before.
        val checked = verify(P1)
        assertTrue(checked is UnlockResult.Unlocked)
        (checked as UnlockResult.Unlocked).session.close()
    }

    @Test
    fun aVerifyThatIsTheLastAllowedWrongTryErasesLikeAnyWrongPassword() {
        create(P1)
        val real = unlocked(P1)
        real.createWallet()
        setDuress(real, P2).key.fill(0)
        real.close()
        assertEquals(FailureCapResult.Saved, runBlocking { vault.setFailureLimits(P1.toCharArray(), null, wipeAfter = FailureDelay.MIN_WIPE_AFTER) })

        repeat(FailureDelay.MIN_WIPE_AFTER - 1) { assertRejected(verify(P2)) }
        assertEquals(UnlockResult.Erased, verify(P2))
        assertFalse(vault.exists())
    }

    /** #3669: the old vault's sealed key still opens under the enrolled biometric key, so the promotion overwrites it in place. */
    @Test
    fun thePromotionOverwritesTheOldSealedKeyInPlace() {
        create(P1)
        val real = unlocked(P1)
        setDuress(real, P2).key.fill(0)
        real.close()
        val old = ByteArray(64) { 7 }
        val sealedKey = File(layout.root, BiometricUnlock.BLOB_FILE_NAME).apply { writeBytes(old) }
        val oldBlocks = File(tmp.newFolder("links"), "sealed").toPath().also { Files.createLink(it, sealedKey.toPath()) }

        unlocked(P2).also { awaitCleanup() }.close()

        assertFalse(Files.readAllBytes(oldBlocks).contentEquals(old), "the old sealed key stays in its blocks")
    }

    /** #3669: the record files that removing the Duress Password retires are overwritten in place before they are deleted. */
    @Test
    fun removingTheDuressPasswordOverwritesTheRetiredRecordFilesInPlace() {
        create(P1)
        val real = unlocked(P1)
        setDuress(real, P2).key.fill(0)
        val links = tmp.newFolder("links")
        val before = layout.vaultRecords.listFiles().orEmpty().filter { it.isFile }.associate { file ->
            file.name to (File(links, file.name).toPath().also { Files.createLink(it, file.toPath()) } to file.readBytes())
        }

        runBlocking { vault.removeDuress(real) }
        real.close()

        val retired = before.filterKeys { !File(layout.vaultRecords, it).exists() }
        assertTrue(retired.isNotEmpty(), "no record file was retired")
        retired.forEach { (name, old) -> assertFalse(Files.readAllBytes(old.first).contentEquals(old.second), "$name stays in its blocks") }
    }

    @Test
    fun theSealedKeyOfBiometricUnlockIsSealedForThePromotedVaultAtTheCommitEvenWhenTheCleanupNeverRuns() {
        create(P1)
        val real = unlocked(P1)
        setDuress(real, P2).key.fill(0)
        real.close()
        val sealedKey = File(layout.root, BiometricUnlock.BLOB_FILE_NAME).apply { writeBytes(ByteArray(64) { 7 }) }

        vault.skipCleanupForTesting = true
        val promoted = unlocked(P2)

        assertTrue(promotionMarked(), "the cleanup did not run")
        assertContentEquals(keys.biometricSeal(promoted.copyOfVaultKey() + promoted.side.toByte()), sealedKey.readBytes())
        promoted.close()
    }

    @Test
    fun aDuressUnlockThatIsOnlyCheckedStartsNoCleanup() {
        create(P1)
        val real = unlocked(P1)
        val realWallet = real.createWallet()
        setDuress(real, P2).key.fill(0)
        real.close()
        vault.skipCleanupForTesting = true
        unlocked(P2).close()
        // A new process, and the App Password of the promoted vault is only checked.
        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        val checked = verify(P2)
        awaitCleanup()
        (checked as UnlockResult.Unlocked).session.close()

        assertTrue(promotionMarked(), "a password check leaves the cleanup to the next unlock")
        assertTrue(layout.walletKeyFile(realWallet).isFile)

        val promoted = unlocked(P2)
        awaitCleanup()
        promoted.close()
        assertFalse(promotionMarked())
        assertTrue(WalletFolder.isUnused(layout.walletDir(realWallet)))
    }

    @Test
    fun theOldUnlockFileIsOverwrittenByTheCommitItselfNotByTheCleanupThatFollows() {
        create(P1)
        val real = unlocked(P1)
        setDuress(real, P2).key.fill(0)
        real.close()
        val oldBytes = layout.vaultKey.readBytes()
        // Another name for the old file's bytes, as a snapshot of the folder would hold: the overwrite is in place, so it reaches that name too.
        val spy = File(tmp.root, "spy")
        Files.createLink(spy.toPath(), layout.vaultKey.toPath())

        vault.skipCleanupForTesting = true
        unlocked(P2).close()

        // The cleanup never ran, so a kill or a lock right after the commit finds nothing of the old file.
        assertTrue(promotionMarked())
        assertEquals(oldBytes.size, spy.length().toInt())
        assertFalse(spy.readBytes().contentEquals(oldBytes), "the old unlock.bin was overwritten, not only unlinked")
    }

    @Test
    fun theTwinlessPhotosAreShreddedOffTheSealerThread() {
        create(P1)
        savePhotos(layout, "kept")
        File(layout.photoDir(1), "twinless").writeBytes(ByteArray(10))
        val threads = mutableListOf<String>()

        shredTwinlessPhotos(layout, side = 0) { file ->
            threads += Thread.currentThread().name
            file.delete()
        }

        assertEquals(1, threads.size)
        assertFalse(threads.single() == "lensly-seal", "the shredding must not hold up the thread that seals photos")
        assertFalse(File(layout.photoDir(1), "twinless").exists())
        assertTrue(File(layout.photoDir(1), "kept-a").exists(), "a photo with a twin stays")
    }

    @Test
    fun aPhotoShredStillDeletesTheFileWhenItsOverwriteThrowsAnError() {
        // #2925: the twinless, stray and leftover photo shreds overwrote, then deleted, with no finally, so an Error that the best-effort
        // overwrite does not catch skipped the delete.
        val photo = File(tmp.root, "photo").apply { writeBytes(ByteArray(16) { 7 }) }
        val error = InternalError("vm")

        val thrown = assertFailsWith<InternalError> { shredPhotoFile(photo) { throw error } }

        assertTrue(thrown === error, "the Error is rethrown as it was")
        assertFalse(photo.exists(), "the photo survived an overwrite that threw an Error")
    }

    @Test
    fun theTwinlessShredTriesEveryPhotoWhenEachOverwriteThrowsAnError() {
        // #2956: the first twinless photo whose overwrite threw an Error ended the loop, so the later ones stayed.
        layout.photoDir(0).mkdirs()
        val twinless = listOf("twinless-a", "twinless-b").map { File(layout.photoDir(1).apply { mkdirs() }, it).apply { writeBytes(ByteArray(10)) } }

        failingShreds { shredTwinlessPhotos(layout, side = 0) }

        assertTrue(twinless.none { it.exists() }, "a twinless photo survived")
    }

    @Test
    fun theTwinlessShredEndsWithTheCleanupItIsAStepOf() {
        layout.photoDir(0).mkdirs()
        listOf("twinless-a", "twinless-b").forEach { File(layout.photoDir(1).apply { mkdirs() }, it).writeBytes(ByteArray(10)) }
        var tried = 0

        assertFailsWith<VaultSessionClosed> {
            shredTwinlessPhotos(layout, side = 0) {
                tried++
                throw VaultSessionClosed()
            }
        }

        assertEquals(1, tried)
    }

    @Test
    fun theFolderRepairTriesEveryFileOfBothFoldersWhenEachOverwriteThrowsAnError() {
        // #2956: the first leftover whose overwrite threw an Error ended the repair, so the later ones and the other folder's stayed.
        val leftovers = listOf(0, 1).map { side -> File(layout.photoDir(side).apply { mkdirs() }, "leftover-$side.tmp").apply { writeBytes(ByteArray(10)) } }

        failingShreds { repairPhotoFolders(layout) }

        assertTrue(leftovers.none { it.exists() }, "a leftover survived")
        (0..1).forEach { assertEquals(0L, layout.photoDir(it).lastModified(), "the repair leaves folder $it a modification time") }
    }

    @Test
    fun theFolderRepairClearsAFolderTimeThatAKillLeft() {
        (0..1).forEach { layout.photoDir(it).apply { mkdirs() }.setLastModified(5_000L) }

        repairPhotoFolders(layout)

        (0..1).forEach { assertEquals(0L, layout.photoDir(it).lastModified()) }
    }

    @Test
    fun aPhotoDropShredsEveryStrayAndStillEndsOnceWhenEachOverwriteThrowsAnError() {
        // #2956: the first stray whose overwrite threw an Error ended the drop, so the later strays stayed.
        layout.photoDir(0).mkdirs()
        val strays = listOf("stray-a", "stray-b").map { File(layout.photoDir(1).apply { mkdirs() }, it).apply { writeBytes(ByteArray(10)) } }
        val ends = CopyOnWriteArrayList<Boolean>()

        failingShreds { startPhotoCopies(layout, side = 1, keys = MemoryKeystore(), keyFile = ByteArray(32), realPhotoKey = null, generation = -1L) { ends += it } }
        PhotoStore.whileNoSaveRuns {}

        assertTrue(strays.none { it.exists() }, "a stray survived")
        assertEquals(listOf(false), ends.toList(), "the run ends once")
    }

    @Test
    fun theCleanupShredsEveryStrayPoolFileWhenEachOverwriteThrowsAnError() {
        // #2956: the first pool file whose overwrite threw an Error ended the cleanup's loop, so the later strays stayed.
        setUpForPromotion().second.key.fill(0)
        val strays = listOf("stray-a.bin", "stray-b.bin").map { File(layout.reviewPool.apply { mkdirs() }, it).apply { writeBytes(ByteArray(64)) } }
        shredOverwriteForTesting = { if (it in strays) throw InternalError("vm") else overwriteInPlace(it) }
        try {
            val promoted = unlocked(P2)
            awaitCleanup()
            promoted.close()
        } finally {
            shredOverwriteForTesting = null
        }

        assertTrue(strays.none { it.exists() }, "a stray pool file survived")
    }

    /** Runs [shreds] with every overwrite of the vault's shreds throwing the same [Error], and checks that the Error reaches the caller. */
    private fun failingShreds(shreds: () -> Unit) {
        val error = InternalError("vm")
        shredOverwriteForTesting = { throw error }
        val thrown = try {
            assertFailsWith<InternalError> { shreds() }
        } finally {
            shredOverwriteForTesting = null
        }
        assertTrue(thrown === error, "the Error is rethrown as it was")
    }

    @Test
    fun aKillBetweenTheMarkerAndTheNewUnlockFileLeavesTheOldVaultAndTheNextUnlockRemovesTheMarker() {
        var armed = false
        var saves = 0
        val dying = object : VaultKeys by keys {
            override fun createFailureMacKey(seq: Long): SecretKey {
                // The first save is the counted try. The second is the commit's, which the process does not survive.
                if (armed && ++saves >= 2) throw Killed()
                return keys.createFailureMacKey(seq)
            }
        }
        vault = Vault(layout, dying, clock, KDF)
        create(P1)
        val real = unlocked(P1)
        val wallet = real.createWallet()
        val decoy = setDuress(real, P2)
        real.close()
        val keyFile = layout.vaultKey.readBytes()

        armed = true
        assertFailsWith<Killed> { attempt(P2) }

        // The marker and the new file are on disk, and the old file is still the vault's.
        assertTrue(promotionMarked())
        assertEquals(1, keyFileTemps().size)
        assertContentEquals(keyFile, layout.vaultKey.readBytes())
        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        val reopened = unlocked(P1)
        awaitCleanup()

        assertEquals(listOf(wallet), reopened.listWallets())
        assertFalse(promotionMarked())
        assertEquals(emptyList(), keyFileTemps(), "the new file of a commit that never happened is removed")
        assertContentEquals(keyFile, layout.vaultKey.readBytes(), "the live file was never overwritten")
        reopened.close()
        // The Duress Password still promotes the decoy.
        assertEquals(decoy.wallets, walletsOf(P2))
        decoy.key.fill(0)
    }

    @Test
    fun aKillAfterTheStateNamesTheNewUnlockFileAndBeforeTheOldOneIsOverwrittenIsRolledForwardByTheNextUnlock() {
        var armed = false
        var saves = 0
        val dying = object : VaultKeys by keys {
            override fun createFailureMacKey(seq: Long): SecretKey {
                if (armed) saves++
                return keys.createFailureMacKey(seq)
            }

            override fun deleteFailureMacKeysExcept(keepSeq: Long?) {
                // After the commit's save has written both copies of the state, and before anything is overwritten or replaced.
                if (armed && saves >= 2) throw Killed()
                keys.deleteFailureMacKeysExcept(keepSeq)
            }
        }
        vault = Vault(layout, dying, clock, KDF)
        val (oldBytes, decoy) = setUpForPromotion()

        armed = true
        assertFailsWith<Killed> { attempt(P2) }
        armed = false
        assertTrue(promotionMarked())
        assertContentEquals(oldBytes, layout.vaultKey.readBytes(), "nothing was overwritten yet")

        assertPromotedAfterReopen(oldBytes, decoy)
    }

    @Test
    fun aKillAfterTheOldUnlockFileIsOverwrittenAndBeforeTheReplaceIsRolledForwardAndTheOldBytesAreNowhere() {
        val (oldBytes, decoy) = setUpForPromotion()
        vault.overwriteKeyFile = { file ->
            overwriteInPlace(file)
            throw Killed()
        }

        assertFailsWith<Killed> { attempt(P2) }

        // The old file was overwritten before the new one replaced it, so a kill at this point leaves the old bytes nowhere.
        assertEquals(1, keyFileTemps().size)
        assertEquals(emptyList(), filesHolding(oldBytes))
        assertPromotedAfterReopen(oldBytes, decoy)
    }

    @Test
    fun aKillBeforeTheOldUnlockFileIsOverwrittenIsRolledForwardAndTheRollForwardOverwritesIt() {
        val (oldBytes, decoy) = setUpForPromotion()
        vault.overwriteKeyFile = { throw Killed() }

        assertFailsWith<Killed> { attempt(P2) }

        assertContentEquals(oldBytes, layout.vaultKey.readBytes())
        // A descriptor on the old file sees the bytes change only if the roll forward overwrites it in place before the replace.
        RandomAccessFile(layout.vaultKey, "r").use { held ->
            var overwrites = 0
            assertPromotedAfterReopen(oldBytes, decoy) { reopened ->
                reopened.overwriteKeyFile = { file ->
                    overwrites++
                    overwriteInPlace(file)
                }
            }
            val seen = ByteArray(oldBytes.size)
            held.seek(0)
            held.readFully(seen)
            assertEquals(1, overwrites, "the roll forward overwrites the old unlock.bin once")
            assertFalse(oldBytes.contentEquals(seen), "the old file was overwritten in place before it was replaced")
        }
    }

    @Test
    fun thePromotionFolderIsSyncedAfterTheStateNamesTheNewFileAndBeforeTheOldFileIsOverwritten() {
        val (_, decoy) = setUpForPromotion()
        val events = mutableListOf<String>()
        val recording = object : VaultKeys by keys {
            override fun deleteFailureMacKeysExcept(keepSeq: Long?) {
                events += "state saved"
                keys.deleteFailureMacKeysExcept(keepSeq)
            }
        }
        vault = Vault(layout, recording, clock, KDF)
        vault.syncPromotionFolder = { dir ->
            events += "sync ${dir.name}"
            syncDirectory(dir)
        }
        vault.overwriteKeyFile = { file ->
            events += "overwrite"
            overwriteInPlace(file)
        }

        val session = unlocked(P2)

        val order = events.dropWhile { it != "sync ${layout.root.name}" }
        assertEquals(listOf("sync ${layout.root.name}", "overwrite"), order.take(2), "the sync comes right before the overwrite")
        val idxSync = events.indexOf("sync ${layout.root.name}")
        assertEquals("state saved", events.getOrNull(idxSync - 1), "the state is saved right before the sync")
        session.close()
        decoy.key.fill(0)
    }

    @Test
    fun aFolderSyncThatFailsBeforeTheOverwriteStopsThePromotionBeforeAnythingIsOverwrittenAndTheNextUnlockFinishesIt() {
        val (oldBytes, decoy) = setUpForPromotion()
        var overwrites = 0
        vault.syncPromotionFolder = { throw IOException("the folder cannot be synced") }
        vault.overwriteKeyFile = { file ->
            overwrites++
            overwriteInPlace(file)
        }

        assertRejected(attempt(P2))

        assertEquals(0, overwrites, "nothing is overwritten while the state may not be durable")
        assertContentEquals(oldBytes, layout.vaultKey.readBytes())
        assertTrue(promotionMarked())
        assertEquals(1, keyFileTemps().size)
        assertPromotedAfterReopen(oldBytes, decoy)
    }

    /** The reset of a damaged record belongs to the first unlock after the commit: a marker that never clears gives no later unlock the reset. */
    @Test
    fun aRecordDamagedAfterTheFirstPromotedUnlockIsNotResetWhileTheMarkerStays() {
        create(P1)
        val real = unlocked(P1)
        val decoy = setDuress(real, P2)
        real.close()
        // The cleanup never runs, so the marker stays for every unlock below.
        vault.skipCleanupForTesting = true
        val first = unlocked(P2)
        first.putVaultRecord(RESET_RECORD, byteArrayOf(7))
        val file = File(layout.vaultRecords, VaultRecordNames.fileName(first.copyOfVaultKey(), RESET_RECORD))
        first.close()
        assertTrue(promotionMarked())
        val damaged = file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        file.writeBytes(damaged)

        val again = unlocked(P2)

        assertTrue(promotionMarked())
        assertContentEquals(damaged, file.readBytes(), "a later unlock leaves a damaged record alone")
        assertTrue(runCatching { again.getVaultRecord(RESET_RECORD) }.exceptionOrNull() is VaultException)
        again.close()
        decoy.key.fill(0)
    }

    /** A leftover claimed marker alone erases nothing: the next unlock opens the vault and every record reads as written. */
    @Test
    fun aLeftoverClaimedMarkerAloneErasesNothing() {
        create(P1)
        val real = unlocked(P1)
        val decoy = setDuress(real, P2)
        real.close()
        // The cleanup never runs, so the claimed marker stays for the unlock below.
        vault.skipCleanupForTesting = true
        val first = unlocked(P2)
        first.putVaultRecord("settings", byteArrayOf(7))
        val wallets = first.listWallets()
        val file = File(layout.vaultRecords, VaultRecordNames.fileName(first.copyOfVaultKey(), "settings"))
        val written = file.readBytes()
        first.close()
        assertTrue(markIs("claimed"))

        val again = unlocked(P2)

        assertTrue(vault.exists(), "nothing is erased")
        assertTrue(markIs("claimed"), "the marker is still present")
        assertContentEquals(written, file.readBytes(), "the record file is untouched")
        assertContentEquals(byteArrayOf(7), again.getVaultRecord("settings"))
        assertEquals(wallets, again.listWallets())
        again.close()
        decoy.key.fill(0)
    }

    /** A kill between the claim and the marker's rewrite leaves the marker unmarked, so the next unlock claims again and resets the damaged record. */
    @Test
    fun aKillBetweenTheClaimAndTheMarkRunsTheClaimAgainOnTheNextUnlock() {
        create(P1)
        val real = unlocked(P1)
        val decoy = setDuress(real, P2)
        real.close()
        vault.skipCleanupForTesting = true
        val first = unlocked(P2)
        first.putVaultRecord(RESET_RECORD, byteArrayOf(7))
        val file = File(layout.vaultRecords, VaultRecordNames.fileName(first.copyOfVaultKey(), RESET_RECORD))
        first.close()
        // The mark is lost, as when the kill came before its rename.
        layout.promotionMarker.writeBytes(markerBytes("pending", inPlaceDigest()))
        val damaged = file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        file.writeBytes(damaged)

        val again = unlocked(P2)

        assertFalse(damaged.contentEquals(file.readBytes()), "the claim ran again and reset the record")
        assertTrue(markIs("claimed"), "the claimed mark is in place")
        again.close()
        decoy.key.fill(0)
    }

    /**
     * The claim keeps a settings record that fails authentication as it is, instead of resetting it to no value: no value reads as the less
     * strict defaults, and a record that cannot be read as the strictest settings (#3554). Another record that fails authentication is
     * still reset, and a save replaces the kept one.
     */
    @Test
    fun theClaimKeepsADamagedSettingsRecordSoItStillReadsAsOneThatCannotBeRead() {
        create(P1)
        val real = unlocked(P1)
        val decoy = setDuress(real, P2)
        real.close()
        val damaged = listOf("settings", RESET_RECORD).associateWith { name ->
            val file = File(layout.vaultRecords, VaultRecordNames.fileName(decoy.key, name))
            file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }.also(file::writeBytes)
        }

        val promoted = unlocked(P2)
        awaitCleanup()

        val settings = File(layout.vaultRecords, VaultRecordNames.fileName(decoy.key, "settings"))
        assertContentEquals(damaged.getValue("settings"), settings.readBytes(), "the claim keeps the damaged settings record")
        assertTrue(runCatching { promoted.getVaultRecord("settings") }.exceptionOrNull() is VaultException)
        assertNull(promoted.getVaultRecord(RESET_RECORD), "another damaged record is reset to no value")
        promoted.putVaultRecord("settings", byteArrayOf(7))
        assertContentEquals(byteArrayOf(7), promoted.getVaultRecord("settings"))
        promoted.close()
        decoy.key.fill(0)
    }

    /**
     * A settings record whose file was deleted before the promotion gets a spare from the claim and keeps its random bytes, so it reads as
     * one that cannot be read, never as one that holds no value (#3561). Another deleted record is still reset, and a save replaces the kept one.
     */
    @Test
    fun theClaimKeepsADeletedSettingsRecordUnreadable() {
        create(P1)
        val real = unlocked(P1)
        val decoy = setDuress(real, P2)
        real.close()
        listOf("settings", RESET_RECORD).forEach { assertTrue(File(layout.vaultRecords, VaultRecordNames.fileName(decoy.key, it)).delete()) }

        val promoted = unlocked(P2)
        awaitCleanup()

        val settings = File(layout.vaultRecords, VaultRecordNames.fileName(decoy.key, "settings"))
        assertTrue(settings.isFile, "the claim gives the settings record a spare")
        assertTrue(runCatching { promoted.getVaultRecord("settings", missingIsDamage = true) }.exceptionOrNull() is VaultException)
        assertNull(promoted.getVaultRecord(RESET_RECORD), "another deleted record is reset to no value")
        promoted.putVaultRecord("settings", byteArrayOf(7))
        assertContentEquals(byteArrayOf(7), promoted.getVaultRecord("settings"))
        promoted.close()
        decoy.key.fill(0)
    }

    /**
     * A decoy that a kill left before its claim has a spare under a random name in place of its settings record. The claim of the
     * promotion gives it the spare and keeps the random bytes, so the record reads as one that cannot be read (#3561).
     */
    @Test
    fun aSettingsRecordThatAKillLeftUnclaimedReadsAsOneThatCannotBeRead() {
        create(P1)
        val real = unlocked(P1)
        val decoy = setDuress(real, P2)
        real.close()
        val file = File(layout.vaultRecords, VaultRecordNames.fileName(decoy.key, "settings"))
        val size = file.length().toInt()
        // The file goes back to being a spare: random bytes under a random name.
        val spare = File(layout.vaultRecords, VaultRecordNames.randomFileName(java.security.SecureRandom()))
        assertTrue(file.renameTo(spare))
        spare.writeBytes(ByteArray(size).also { java.security.SecureRandom().nextBytes(it); it[0] = BLOB_VERSION })

        val promoted = unlocked(P2)
        awaitCleanup()

        assertTrue(file.isFile, "the claim gives the settings record a spare")
        assertTrue(runCatching { promoted.getVaultRecord("settings", missingIsDamage = true) }.exceptionOrNull() is VaultException)
        promoted.close()
        decoy.key.fill(0)
    }

    /**
     * A claim whose mark cannot be made durable is not left to the next unlock, which would claim again over a record damaged in between.
     * The vault is erased instead, so no later unlock finds a record to reset.
     */
    @Test
    fun aClaimedMarkThatCannotBeSyncedErasesTheVaultSoNoLaterUnlockClaimsAgain() {
        create(P1)
        val real = unlocked(P1)
        val decoy = setDuress(real, P2)
        real.close()
        val record = File(layout.vaultRecords, VaultRecordNames.fileName(decoy.key, "settings"))
        vault.syncMarkerFolder = { dir ->
            if (markIs("claimed")) {
                // The record is damaged after the claim, while the mark is not yet durable.
                record.writeBytes(record.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
                throw IOException("the folder cannot be synced")
            }
            syncDirectory(dir)
        }

        assertEquals(UnlockResult.Erased, attempt(P2))

        assertFalse(vault.exists())
        assertFalse(record.exists(), "the damaged record is erased, not reset")
        decoy.key.fill(0)
    }

    /**
     * A claim that fails before its mark is written is not left to the next unlock either: the claim is run again over a record damaged in
     * between. The vault is erased instead. Here the claim fails at its first write, a spare that cannot be renamed onto the record.
     */
    @Test
    fun aClaimThatFailsBeforeItsMarkErasesTheVaultSoNoLaterUnlockClaimsAgain() {
        create(P1)
        val real = unlocked(P1)
        val decoy = setDuress(real, P2)
        real.close()
        // A folder stands where the claimed record goes, so the spare cannot be renamed onto it and the claim throws before its mark.
        val record = File(layout.vaultRecords, VaultRecordNames.fileName(decoy.key, "settings"))
        record.delete()
        record.mkdirs()

        assertEquals(UnlockResult.Erased, attempt(P2))

        assertFalse(vault.exists())
        decoy.key.fill(0)
    }

    /** The folder is synced while the claimed mark is in place, so the sync is the one that makes the mark durable. */
    @Test
    fun theFolderIsSyncedWithTheClaimedMarkInPlace() {
        create(P1)
        val real = unlocked(P1)
        setDuress(real, P2).key.fill(0)
        real.close()
        vault.skipCleanupForTesting = true
        val synced = mutableListOf<String>()
        vault.syncMarkerFolder = { dir ->
            synced += listOf("pending", "claimed").firstOrNull { markIs(it) } ?: "none"
            syncDirectory(dir)
        }

        unlocked(P2).close()

        assertTrue("claimed" in synced, "the claimed mark is synced in place: $synced")
    }

    /** A marker that is not the mark of the vault's digest, in any length or label, is taken for none: it claims and cleans nothing. */
    @Test
    fun aMalformedMarkerIsDroppedAndNeverClaimsOrCleansAnything() {
        val digest = VaultKeyFile.digestOf(ByteArray(4))
        val bad = listOf<() -> ByteArray>(
            { ByteArray(MARKER_SIZE) { 7 } },
            { markerBytes("pending", digest) },
            { markerBytes("other", inPlaceDigest()) },
            { markerBytes("pending", inPlaceDigest()).copyOf(MARKER_SIZE - 1) },
            { markerBytes("pending", inPlaceDigest()) + byteArrayOf(0) },
        )
        bad.forEachIndexed { index, bytes ->
            layout = layoutAt("v$index")
            vault = Vault(layout, keys, clock, KDF)
            create(P1)
            val real = unlocked(P1)
            val decoy = setDuress(real, P2)
            real.close()
            vault.skipCleanupForTesting = true
            val first = unlocked(P2)
            first.putVaultRecord(RESET_RECORD, byteArrayOf(7))
            val file = File(layout.vaultRecords, VaultRecordNames.fileName(first.copyOfVaultKey(), RESET_RECORD))
            first.close()
            layout.promotionMarker.writeBytes(bytes().also { check(it.isNotEmpty()) })
            val keyFile = layout.vaultKey.readBytes()
            val damaged = file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
            file.writeBytes(damaged)

            vault = Vault(layout, keys, clock, KDF)
            val again = unlocked(P2)

            assertFalse(promotionMarked(), "marker [$index] is not a mark of the vault and is dropped")
            assertContentEquals(keyFile, layout.vaultKey.readBytes())
            assertContentEquals(damaged, file.readBytes(), "nothing is claimed for [$index]")
            again.close()
            decoy.key.fill(0)
        }
    }

    @Test
    fun anOverwriteThatFailsWithAnyExceptionStillCommitsThePromotionAndNothingAfterItIsSkipped() {
        val (_, decoy) = setUpForPromotion()
        val sealedKey = File(layout.root, BiometricUnlock.BLOB_FILE_NAME).apply { writeBytes(ByteArray(64) { 7 }) }
        vault.overwriteKeyFile = { throw IllegalStateException("the disk refused") }
        vault.skipCleanupForTesting = true

        val session = unlocked(P2)

        // The commit stands and every step after it ran: the new file is in place, the sealed key is sealed again, the count is clear.
        assertTrue(promotionMarked(), "the marker is the mark of the promotion")
        assertEquals(emptyList(), keyFileTemps())
        assertFalse(sealedKey.readBytes().contentEquals(ByteArray(64) { 7 }), "the sealed key is sealed again for the promoted vault")
        assertEquals(0, vault.failureCountForTesting())
        assertEquals(decoy.wallets, session.listWallets())
        session.close()
        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        assertRejected(attempt(P1))
        assertEquals(decoy.wallets, walletsOf(P2))
        decoy.key.fill(0)
    }

    @Test
    fun aReplaceThatFailsAfterTheOverwriteLeavesAPromotionTheNextUnlockFinishes() {
        val probe = tmp.newFolder("probe")
        probe.setWritable(false)
        val refusesWrites = !probe.canWrite()
        probe.setWritable(true)
        assumeTrue("a folder cannot be made read-only here (running as root)", refusesWrites)
        val (oldBytes, decoy) = setUpForPromotion()
        // The folder refuses the rename and still lets the file in it be written, as a full or read-only folder does.
        vault.overwriteKeyFile = { file ->
            overwriteInPlace(file)
            layout.root.setWritable(false)
        }
        try {
            assertRejected(attempt(P2))
        } finally {
            layout.root.setWritable(true)
        }

        assertTrue(promotionMarked())
        assertEquals(1, keyFileTemps().size)
        assertEquals(emptyList(), filesHolding(oldBytes))
        assertPromotedAfterReopen(oldBytes, decoy)
    }

    @Test
    fun aNewUnlockFileThatIsGoneAfterTheStateNamedItIsUnverifiableAndTheNextUnlockErases() {
        val (_, decoy) = setUpForPromotion()
        vault.overwriteKeyFile = { file ->
            overwriteInPlace(file)
            throw Killed()
        }
        assertFailsWith<Killed> { attempt(P2) }
        keyFileTemps().forEach { it.delete() }

        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        assertEquals(UnlockResult.Erased, attempt(P2))
        assertFalse(vault.exists())
        assertFalse(promotionMarked())
        decoy.key.fill(0)
    }

    @Test
    fun nothingThatRunsBeforeAnUnlockRemovesTheNewUnlockFileOfAnInterruptedPromotion() {
        val (_, decoy) = setUpForPromotion()
        vault.overwriteKeyFile = { file ->
            overwriteInPlace(file)
            throw Killed()
        }
        assertFailsWith<Killed> { attempt(P2) }

        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        // What the gate runs when the app starts.
        assertTrue(vault.exists())
        assertFalse(vault.isPartial())
        assertTrue(runBlocking { vault.finishPendingWipe() })
        runBlocking { vault.waitRemainingMs() }
        VaultRecordNames.rewriteAll(layout.vaultRecords)

        assertEquals(1, keyFileTemps().size, "the new file is still there for the roll forward")
        assertEquals(decoy.wallets, walletsOf(P2))
        decoy.key.fill(0)
    }

    @Test
    fun aCrashHalfWayThroughTheCleanupIsFinishedByTheNextUnlockAndTheVaultIsThatOfOneThatNeverHadADuressPassword() {
        val fresh = freshShape("before", "after")
        create(P1)
        val real = unlocked(P1)
        val wallets = List(3) { real.createWallet() }
        savePhotos(layout, "before")
        val realKey = real.copyOfVaultKey()
        val decoy = setDuress(real, P2)
        savePhotos(layout, "after")
        real.close()

        // The process dies as the second wallet folder of the old vault is released. Unused slots are released too, in any order. A dead
        // process deletes no key after that, though the cleanup goes on to its other folders (#2956).
        var armed = false
        var dead = false
        val dying = object : VaultKeys by keys {
            override fun deleteFolderKey(keyId: String) {
                if (dead) throw IllegalStateException("The process is dead.")
                val before = wallets.count { ownsWallet(keys, layout, realKey, it) }
                keys.deleteFolderKey(keyId)
                if (armed && before == 2 && wallets.count { ownsWallet(keys, layout, realKey, it) } == 1) {
                    dead = true
                    throw IllegalStateException("The process died.")
                }
            }
        }
        vault = Vault(layout, dying, clock, KDF)
        armed = true
        val promoted = unlocked(P2)
        awaitCleanup()
        promoted.close()
        armed = false

        val kept = wallets.count { ownsWallet(keys, layout, realKey, it) }
        assertTrue(kept in 1 until wallets.size, "the purge stopped half way: $kept of ${wallets.size} old wallets are still there")
        assertTrue(promotionMarked(), "an unfinished cleanup keeps its marker")

        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        val again = unlocked(P2)
        awaitCleanup()

        assertFalse(promotionMarked())
        assertEquals(decoy.wallets, again.listWallets())
        assertTrue(wallets.all { WalletFolder.isUnused(layout.walletDir(it)) })
        assertFalse(ownsWallet(keys, layout, realKey, wallets[0]))
        assertSameShape(fresh, shape(layout, keys))
        again.close()
        realKey.fill(0)
        decoy.key.fill(0)
    }

    @Test
    fun theSessionIsNotBlockedWhileTheCleanupWorksBetweenItsSteps() {
        create(P1)
        val real = unlocked(P1)
        real.createWallet()
        setDuress(real, P2).key.fill(0)
        real.close()
        // The third call of this is the cleanup's last step, after the purge: it must run outside the session's lock. The commit and the
        // claim each write the marker first. The test waits for the cleanup to park or to end, whichever comes first, so no clock decides
        // the result. The guard only stops a deadlock from hanging the test; a healthy run never reaches it.
        val deadlockGuardSeconds = 60L
        val parked = CompletableFuture<Unit>()
        val release = CountDownLatch(1)
        val guardFired = AtomicBoolean(false)
        var calls = 0
        vault = Vault(layout, keys, clock, KDF)
        vault.syncMarkerFolder = { dir ->
            if (++calls == 3) {
                parked.complete(Unit)
                guardFired.set(!release.await(deadlockGuardSeconds, TimeUnit.SECONDS))
            }
            syncDirectory(dir)
        }

        val promoted = unlocked(P2)
        val cleanupEnded = CompletableFuture.runAsync { awaitCleanup() }
        try {
            CompletableFuture.anyOf(parked, cleanupEnded).get(deadlockGuardSeconds, TimeUnit.SECONDS)
            assertTrue(parked.isDone, "the cleanup reached its last step")
            val listing = Executors.newSingleThreadExecutor().submit<List<String>> { promoted.listWallets() }
            // The wait ends when the listing answers. The guard bound only stops a hang; it is not a time the listing is expected to take.
            assertEquals(1, listing.get(deadlockGuardSeconds, TimeUnit.SECONDS).size, "the promoted vault answers while the cleanup runs")
            assertFalse(guardFired.get(), "the deadlock guard fired, so the listing only answered because the cleanup freed the session lock")
        } finally {
            release.countDown()
        }
        awaitCleanup()
        assertFalse(promotionMarked())
        promoted.close()
    }

    @Test
    fun aPhotoSavedWhileTheCleanupRunsKeepsItsTwinAndAHalfWrittenOneIsNotShredded() {
        create(P1)
        val real = unlocked(P1)
        setDuress(real, P2).key.fill(0)
        real.close()
        val sawPhotoStep = CountDownLatch(1)
        var calls = 0
        vault = Vault(layout, keys, clock, KDF)
        vault.syncMarkerFolder = { dir ->
            // The third call is the cleanup's last step, which comes after its photo step. The commit and the claim write the marker first.
            if (++calls == 3) sawPhotoStep.countDown()
            syncDirectory(dir)
        }
        layout.makePhotoFolders()
        // A cover save that is half done: the photo is in the old lane, and its twin is not in the promoted lane yet.
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        PhotoStore.sealer.execute {
            File(layout.photoDir(0), "new").writeBytes(ByteArray(8))
            started.countDown()
            finish.await(10, TimeUnit.SECONDS)
            File(layout.photoDir(1), "new").writeBytes(ByteArray(8))
        }
        assertTrue(started.await(10, TimeUnit.SECONDS))

        val promoted = unlocked(P2)
        // The cleanup waits for the save: it does not get past the photo step while the save runs.
        assertFalse(sawPhotoStep.await(700, TimeUnit.MILLISECONDS), "the photo step ran while a save was half done")
        assertTrue(File(layout.photoDir(0), "new").exists(), "the half-written photo was not shredded")
        finish.countDown()
        awaitCleanup()

        assertTrue(File(layout.photoDir(0), "new").exists() && File(layout.photoDir(1), "new").exists(), "the saved photo kept its twin")
        assertFalse(promotionMarked())
        promoted.close()
    }

    @Test
    fun theCleanupWithSixteenWalletsLeavesTheShapeOfAFreshVaultAndNeverBlocksTheSessionLong() {
        val fresh = freshShape("before", "after")
        create(P1)
        val real = unlocked(P1)
        repeat(16) { real.createWallet() }
        savePhotos(layout, "before")
        val decoy = setDuress(real, P2)
        savePhotos(layout, "after")
        real.close()
        val folders = layout.wallets.list().orEmpty().size

        val promoteStart = System.nanoTime()
        val promoted = unlocked(P2)
        val promoteMs = (System.nanoTime() - promoteStart) / 1_000_000
        // A reader on the promoted session, as the first screen is: how long does one call wait during the cleanup?
        var worstMs = 0L
        var reads = 0
        val cleanupStart = System.nanoTime()
        val done = AtomicBoolean(false)
        val reader = Thread {
            while (!done.get()) {
                val start = System.nanoTime()
                promoted.listWallets()
                worstMs = maxOf(worstMs, (System.nanoTime() - start) / 1_000_000)
                reads++
                Thread.sleep(2)
            }
        }
        reader.start()
        awaitCleanup()
        done.set(true)
        reader.join()
        val cleanupMs = (System.nanoTime() - cleanupStart) / 1_000_000
        println("promotion with 16 wallets: unlock ${promoteMs} ms, cleanup ${cleanupMs} ms, $reads reads, longest wait of one read ${worstMs} ms")

        assertFalse(promotionMarked())
        // The store grew for the decoy's wallet and is trimmed back once the old vault is gone. The folders are compared by count: each is the decoy's wallet or unused.
        val after = shape(layout, keys)
        assertEquals(fresh.rootFiles, after.rootFiles)
        assertEquals(fresh.records, after.records)
        assertEquals(fresh.pool, after.pool)
        assertEquals(fresh.lanes, after.lanes)
        assertEquals(WALLET_SLOT_STEP * 2, folders)
        assertEquals(WALLET_SLOT_STEP, layout.wallets.list().orEmpty().size)
        assertEquals(decoy.wallets, promoted.listWallets())
        decoy.key.fill(0)
        assertTrue(worstMs < cleanupMs || reads == 0, "a read waited as long as the whole cleanup")
        promoted.close()
    }

    /** A process that dies at the point where it is thrown: nothing catches it, so no cleanup after it runs. */
    @Test
    fun aVaultThatNeverHadADuressPasswordHasAFixedSizeMarker() {
        create(P1)
        assertEquals(MARKER_SIZE, layout.promotionMarker.readBytes().size)

        unlocked(P1).close()

        assertEquals(MARKER_SIZE, layout.promotionMarker.readBytes().size)
    }

    @Test
    fun aPendingPromotionLeavesAFixedSizeMarkerThatHoldsNoDigestOfTheVaultFile() {
        create(P1)
        val real = unlocked(P1)
        setDuress(real, P2).key.fill(0)
        real.close()
        vault.skipCleanupForTesting = true

        unlocked(P2).close()

        val marker = layout.promotionMarker.readBytes()
        val keyFile = layout.vaultKey.readBytes()
        assertEquals(MARKER_SIZE, marker.size)
        assertFalse(marker.contentEquals(MessageDigest.getInstance("SHA-256").digest(keyFile)), "the raw digest of unlock.bin")
        assertFalse(String(marker, Charsets.ISO_8859_1).contains(VaultKeyFile.digestOf(keyFile)), "the hex digest of unlock.bin")
        assertTrue(promotionMarked(), "the promotion is still pending for the vault in place")
    }

    @Test
    fun aFinishedCleanupReplacesThePendingMarkerWithRandomBytes() {
        create(P1)
        val real = unlocked(P1)
        setDuress(real, P2).key.fill(0)
        real.close()
        vault.skipCleanupForTesting = true
        unlocked(P2).close()
        val pending = layout.promotionMarker.readBytes()

        vault.skipCleanupForTesting = false
        unlocked(P2).also { awaitCleanup() }.close()

        val finished = layout.promotionMarker.readBytes()
        assertEquals(MARKER_SIZE, finished.size)
        assertFalse(finished.contentEquals(pending), "the pending bytes are overwritten")
        assertFalse(promotionMarked(), "no promotion is pending once the cleanup is done")
    }

    /** #4296: a kill during a write of a root-level atomic file leaves `<name>.<random>.tmp`; the next unlock shreds it and nothing else. */
    @Test
    fun aRootTempLeftByAKillIsShreddedAtUnlockAndRealFilesStay() {
        create(P1)
        unlocked(P1).close()
        val names = listOf("unlock.bin", "header.bin", "promote.bin", "wipe.bin", "setup.bin", "failures.bin", "failures.bak")
        val temps = names.map { File(layout.root, "$it.k1.tmp").apply { writeBytes(ByteArray(40) { 7 }) } }
        val unrelated = File(layout.root, "keep.k1.tmp").apply { writeBytes(ByteArray(3)) }
        val real = names.map { File(layout.root, it) }.filter { it.exists() }.associateWith { it.readBytes().size }

        unlocked(P1).close()

        assertTrue(temps.none { it.exists() }, "a root temp survived: " + temps.filter { it.exists() }.map { it.name })
        assertTrue(unrelated.exists(), "a file that is no atomic target's temp was removed")
        real.forEach { (file, size) -> assertTrue(file.exists() && file.length() > 0, "${file.name} was removed or emptied (was $size)") }
    }

    /** #4306: the root sweep leaves `spare.bin` temps (the wallet pad's own lock); the pad sweeps them inside the session open, under that lock. */
    @Test
    fun aSpareTempIsShreddedAtUnlockBySessionPadSweep() {
        create(P1)
        unlocked(P1).close()
        val spare = File(layout.root, "spare.bin.k1.tmp").apply { writeBytes(ByteArray(40) { 7 }) }
        val real = File(layout.root, "spare.bin")
        val size = real.length()
        unlocked(P1).close()
        assertFalse(spare.exists(), "a spare.bin temp survived the unlock")
        assertEquals(size, real.length(), "spare.bin itself changed size")
    }

    /** #4304, #4305, #4306: temps of wallet folders (layout names only), the Review Pool, the records folder and the photo key files go at unlock; real files stay. */
    @Test
    fun storeTempsLeftByAKillAreShreddedAtUnlockAndRealFilesStay() {
        create(P1)
        val first = unlocked(P1)
        val walletDir = layout.walletDir(first.createWallet())
        first.close()
        val tmp = { dir: File, name: String -> File(dir, name).apply { writeBytes(ByteArray(40) { 7 }) } }
        val pending = tmp(layout.photos, "pending.bin.k1.tmp")
        val gone = listOf(
            tmp(walletDir, "0.bin.k1.tmp"), tmp(walletDir, "${WalletFolder.KEY_FILE_NAME}.k1.tmp"),
            tmp(layout.reviewPool, "abc.bin.k1.tmp"), tmp(layout.vaultRecords, "abc.bin.k1.tmp"),
            tmp(layout.photos, "0.bin.k1.tmp"), tmp(layout.photos, "1.bin.k1.tmp"), pending,
        )
        val stays = listOf(tmp(walletDir, "other.k1.tmp"), tmp(layout.photos, "other.k1.tmp"))
        val real = listOf(walletDir, layout.reviewPool, layout.vaultRecords, layout.photos).flatMap { it.listFiles().orEmpty().filter { f -> f.isFile && !f.name.endsWith(".tmp") } }
        unlocked(P1).close()
        CountDownLatch(1).also { done -> PhotoStore.sealer.execute { done.countDown() } }.await(30, TimeUnit.SECONDS)
        assertTrue(gone.none { it.exists() }, "a store temp survived: " + gone.filter { it.exists() }.map { it.path })
        assertTrue(stays.all { it.exists() }, "a file outside the known names was removed")
        assertTrue(real.all { it.exists() }, "a real file was removed")
    }

    /** #4304, #4305: a write that is half way in an open session keeps its temp: the sweep of a second unlock (a password check) waits for it. */
    @Test
    fun theStoreSweepWaitsForAnAtomicWriteThatIsHalfWay() {
        create(P1)
        val first = unlocked(P1)
        val walletDir = layout.walletDir(first.createWallet())
        val live = File(walletDir, "0.bin.k1.tmp").apply { writeBytes(ByteArray(40) { 7 }) }
        val swept = CountDownLatch(1)
        whileNoAtomicWrite {
            Thread { vault.sweepStoreTempsLocked(first); swept.countDown() }.start()
            assertFalse(swept.await(1, TimeUnit.SECONDS), "the sweep did not wait for the write that is half way")
            assertTrue(live.exists(), "the sweep shredded the temp of a write that is half way")
        }
        assertTrue(swept.await(30, TimeUnit.SECONDS))
        assertFalse(live.exists(), "the temp survived once the write was over")
        first.close()
    }

    /** #4296: the biometric unlock path shreds root temps too. */
    @Test
    fun aRootTempLeftByAKillIsShreddedAtBiometricUnlock() {
        create(P1)
        val first = unlocked(P1)
        val vaultKey = first.copyOfVaultKey()
        first.close()
        val temps = listOf("unlock.bin", "header.bin", "failures.bin").map { File(layout.root, "$it.k1.tmp").apply { writeBytes(ByteArray(40) { 7 }) } }
        assertNotNull(runBlocking { vault.unlockWithVaultKey(vaultKey, 0) }).close()
        assertTrue(temps.none { it.exists() }, "a root temp survived: " + temps.filter { it.exists() }.map { it.name })
        assertTrue(layout.vaultKey.isFile && layout.header.isFile)
    }

    private class Killed : Error()

    private fun create(password: String) {
        assertEquals(CreateResult.Created, runBlocking { vault.create(password.toCharArray()) })
    }

    private fun attempt(password: String): UnlockResult {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        return runBlocking { vault.unlock(password.toCharArray()) }
    }

    private fun verify(password: String): UnlockResult {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        return runBlocking { vault.verify(password.toCharArray()) }
    }

    private fun unlocked(password: String): VaultSession {
        val result = attempt(password)
        assertTrue(result is UnlockResult.Unlocked, "Expected Unlocked but was $result")
        return (result as UnlockResult.Unlocked).session
    }

    private fun assertRejected(result: UnlockResult) {
        assertEquals(UnlockResult.Rejected, result)
    }

    /** A vault with a Duress Password, closed. Returns the bytes of its `unlock.bin` and the decoy. The caller zeroes the decoy's key. */
    private fun setUpForPromotion(): Pair<ByteArray, Decoy> {
        create(P1)
        val real = unlocked(P1)
        real.createWallet()
        val decoy = setDuress(real, P2)
        real.close()
        return layout.vaultKey.readBytes() to decoy
    }

    /** The temp files that a commit of `unlock.bin` leaves beside it. */
    private fun keyFileTemps(): List<File> =
        layout.root.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("unlock.bin.") && it.name.endsWith(".tmp") }

    /** The files under the test folder that hold [bytes] anywhere in them. */
    private fun filesHolding(bytes: ByteArray): List<File> = tmp.root.walkTopDown().filter { file ->
        file.isFile && file.length() >= bytes.size && file.readBytes().let { data ->
            (0..data.size - bytes.size).any { start -> bytes.indices.all { data[start + it] == bytes[it] } }
        }
    }.toList()

    /**
     * A new process opens the vault that a crash interrupted: the Duress Password's vault is the vault, the old password and the old bytes
     * are gone, and the marker, the temp file and the old vault's files go with the cleanup.
     */
    private fun assertPromotedAfterReopen(oldBytes: ByteArray, decoy: Decoy, onReopen: (Vault) -> Unit = {}) {
        FailureStore.forget(layout.root)
        vault = Vault(layout, keys, clock, KDF)
        onReopen(vault)
        val promoted = unlocked(P2)
        awaitCleanup()

        assertEquals(decoy.wallets, promoted.listWallets())
        assertEquals(1, promoted.side)
        assertFalse(promotionMarked())
        assertEquals(emptyList(), keyFileTemps())
        assertEquals(emptyList(), filesHolding(oldBytes), "the old unlock.bin is nowhere on disk")
        promoted.close()
        assertRejected(attempt(P1))
        assertEquals(decoy.wallets, walletsOf(P2))
        decoy.key.fill(0)
    }

    private fun walletsOf(password: String): List<String> {
        val session = unlocked(password)
        awaitCleanup()
        return session.listWallets().also { session.close() }
    }

    private fun awaitCleanup() = runBlocking { vault.awaitCleanup() }

    /** The SHA-256 hex digest of the `unlock.bin` in place. */
    private fun inPlaceDigest() = VaultKeyFile.digestOf(layout.vaultKey.readBytes())

    /** The marker's bytes for [label] and [digest], made with the test Keystore in the format of `Vault.markerMac`. */
    private fun markerBytes(label: String, digest: String): ByteArray =
        keys.slotMac("lensly-promote-v1|$label|$digest".toByteArray(Charsets.US_ASCII))

    /** True when the marker is the mark [label] of [digest], by default the `unlock.bin` in place. */
    private fun markIs(label: String, digest: String = inPlaceDigest()): Boolean =
        layout.promotionMarker.isFile && MessageDigest.isEqual(layout.promotionMarker.readBytes(), markerBytes(label, digest))

    /**
     * True while a promotion is pending or claimed: the marker is the mark of the `unlock.bin` in place, or of a temp file that a commit
     * left beside it (a commit that a kill cut short, before its rename).
     */
    private fun promotionMarked(): Boolean {
        val inPlace = if (layout.vaultKey.isFile) listOf(inPlaceDigest()) else emptyList()
        val digests = inPlace + keyFileTemps().map { VaultKeyFile.digestOf(it.readBytes()) }
        return digests.any { markIs("pending", it) || markIs("claimed", it) }
    }

    /** The decoy that [setDuress] made: its key and wallet ids, as populate saw them. The caller zeroes the key. */
    private class Decoy(val key: ByteArray, val wallets: List<String>)

    /** Sets the Duress Password with one decoy wallet. */
    private fun setDuress(session: VaultSession, password: String): Decoy {
        var key = ByteArray(0)
        var ids = emptyList<String>()
        val result = runBlocking {
            vault.setDuress(session, password.toCharArray()) { decoy ->
                decoy.createWallet()
                key = decoy.copyOfVaultKey()
                ids = decoy.listWallets()
            }
        }
        assertEquals(DuressResult.Enabled, result)
        // The photo copies are made after the setup returns.
        settlePhotos()
        return Decoy(key, ids)
    }

    /**
     * Waits for what the unlocks and the setup left on the photo sealer: the repair of the photo folders and the copies of a Duress
     * Password, with the clearing of their mark. A test that reads the folders afterwards needs it.
     */
    private fun settlePhotos() {
        PhotoStore.whileNoSaveRuns {}
        runBlocking { vault.awaitPhotoCopies() }
    }

    /** Both photo folders get the same two files, as the cover makes them, so the shape of the folders counts for something. */
    private fun savePhotos(layout: VaultLayout, tag: String = "x") {
        // The cover writes both files on the sealer, so the repair that an unlock queued, which shreds a photo whose twin is not there yet,
        // cannot run between the two writes.
        PhotoStore.whileNoSaveRuns {
            listOf("$tag-a" to 100, "$tag-b" to 200).forEach { (name, size) ->
                listOf(0, 1).forEach { side -> File(layout.photoDir(side).apply { mkdirs() }, name).writeBytes(ByteArray(size)) }
            }
        }
    }

    private var freshCount = 0

    private fun layoutAt(name: String) = VaultLayout(File(tmp.root, name), File(tmp.root, "$name-photos"))

    /** What a vault that never had a Duress Password looks like with one wallet and the two photos. */
    private fun freshShape(vararg photoTags: String = arrayOf("x")): Shape {
        val freshLayout = layoutAt("fresh${freshCount++}")
        val freshKeys = MemoryKeystore()
        val freshVault = Vault(freshLayout, freshKeys, FakeClock(), KDF)
        runBlocking { freshVault.create(P[0].toCharArray()) }
        val session = (runBlocking { freshVault.unlock(P[0].toCharArray()) } as UnlockResult.Unlocked).session
        session.createWallet()
        photoTags.forEach { savePhotos(freshLayout, it) }
        val shape = shape(freshLayout, freshKeys)
        session.close()
        return shape
    }

    private fun assertSameShape(expected: Shape, actual: Shape, message: String = "") {
        assertEquals(expected.rootFiles, actual.rootFiles, "$message root files")
        assertEquals(expected.records, actual.records, "$message record files")
        assertEquals(expected.pool, actual.pool, "$message review pool")
        assertEquals(expected.folders, actual.folders, "$message wallet folders")
        assertEquals(expected.lanes, actual.lanes, "$message photo lanes")
        assertEquals(expected.photoKeys, actual.photoKeys, "$message photo keys")
        assertEquals(expected.folderKeys, actual.folderKeys, "$message folder keys")
    }

    /** The names that exist whatever the vault holds, and the sizes of everything else. Names that a key makes, or that are random, are not compared. */
    private data class Shape(
        val rootFiles: List<String>,
        val records: List<Long>,
        val pool: List<Long>,
        val folders: List<String>,
        val lanes: List<List<Long>>,
        val photoKeys: List<Long>,
        val folderKeys: Int,
    )

    private fun shape(layout: VaultLayout, keys: MemoryKeystore): Shape {
        fun sizes(dir: File) = dir.listFiles().orEmpty().filter { it.isFile }.map { it.length() }.sorted()
        return Shape(
            rootFiles = layout.root.listFiles().orEmpty().filter { it.isFile }.map { "${it.name}:${it.length()}" }.sorted(),
            records = sizes(layout.vaultRecords),
            pool = sizes(layout.reviewPool),
            folders = layout.wallets.listFiles().orEmpty().filter { it.isDirectory }
                .map { dir -> dir.listFiles().orEmpty().map { "${it.name}:${it.length()}" }.sorted().toString() }.sorted(),
            lanes = listOf(0, 1).map { sizes(layout.photoDir(it)) },
            photoKeys = listOf(0, 1).map { layout.photoKeyFile(it).length() },
            folderKeys = keys.folderKeyIds().size,
        )
    }

    private companion object {
        const val MARKER_SIZE = 32

        /** A record that the claim resets when it fails authentication. The settings record is kept instead (#3554). */
        const val RESET_RECORD = "address-book"
        const val P1 = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val P2 = "Hj3\$kP9wQz!Lm6Tn2Ysd"
        const val P3 = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        val P = listOf(P1, P2, P3, "Zt4&Mv8!Cn1%Bx6^Lk2Ra", "Wc6!Jd9#Fp2@Hy7&Gb3Ks")
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
