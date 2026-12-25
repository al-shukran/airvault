package app.lensly.core.vault

import app.lensly.ui.camera.PhotoStore
import app.lensly.ui.camera.holds
import android.security.keystore.KeyPermanentlyInvalidatedException
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKey
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Photos taken before the first setup. A shot makes the photo key pair, the gallery opens those photos with no vault, the vault takes the
 * pair over when it is created, and a wipe removes the pair and its photos.
 */
class PendingPhotoKeyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private val keys = MemoryKeystore()
    private lateinit var layout: VaultLayout
    private lateinit var vault: Vault

    @Before
    fun setUp() {
        layout = VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos"))
        vault = Vault(layout, keys, clock, KDF)
    }

    @Test
    fun aShotBeforeTheFirstSetupOpensInTheGalleryWithNoVault() {
        val photo = Random(1).nextBytes(300)

        shoot(photo)

        assertOnlyPhotoOpens(photo, pendingPrivateKey())
        assertFalse(vault.exists())
    }

    @Test
    fun thePendingPrivateKeyIsNeverPlainOnDisk() {
        shoot(Random(2).nextBytes(300))
        val privateKey = pendingPrivateKey()

        assertFalse(filesUnder(layout.photos).any { it.readBytes().holds(privateKey) })
    }

    @Test
    fun theVaultAdoptsThePairMadeBeforeTheFirstSetup() {
        val photo = Random(3).nextBytes(300)
        shoot(photo)
        val pending = pendingPrivateKey()

        createVault()

        val session = unlockedSession()
        try {
            val photoKey = session.getVaultRecord(VaultRecordNames.PHOTO_KEY)
            assertContentEquals(pending, photoKey)
            assertOnlyPhotoOpens(photo, photoKey)
        } finally {
            session.close()
        }
    }

    @Test
    fun aShotBeforeSetupIsSavedToBothVaultsBecauseTheDecoyHasAPlaceholderKey() {
        PendingPhotoKey.ensure(layout, keys)

        assertTrue(PhotoStore.forCover(layout, keys).savePhoto(Random(6).nextBytes(300), nowMs = 1_000L))

        assertEquals(1, layout.photoDir(0).listFiles().orEmpty().size)
        assertEquals(1, layout.photoDir(1).listFiles().orEmpty().size)
    }

    @Test
    fun noPendingPrivateKeyIsLeftAfterTheVaultIsCreated() {
        shoot(Random(4).nextBytes(300))
        val pending = pendingPrivateKey()

        createVault()

        assertFalse(layout.pendingKeyFile.exists())
        assertNull(keys.pendingPhotoKey())
        assertFalse(filesUnder(layout.photos).any { it.readBytes().holds(pending) })
    }

    @Test
    fun aShotAfterTheVaultExistsMakesNoPendingPair() {
        createVault()

        PendingPhotoKey.ensure(layout, keys)

        assertFalse(layout.pendingKeyFile.exists())
        assertNull(keys.pendingPhotoKey())
    }

    @Test
    fun aWipeBeforeTheFirstSetupRemovesThePendingKeyAndThePhotos() {
        shoot(Random(5).nextBytes(300))

        runBlocking { vault.wipe() }

        assertFalse(layout.photos.exists())
        assertFalse(layout.pendingKeyFile.exists())
        assertNull(keys.pendingPhotoKey())
        assertTrue(vault.isBeforeSetup())
    }

    @Test
    fun aWipeAfterTheVaultAdoptedThePairRemovesItsPhotos() {
        shoot(Random(6).nextBytes(300))
        createVault()

        runBlocking { vault.wipe() }

        assertFalse(layout.photos.exists())
        assertFalse(vault.exists())
    }

    @Test
    fun aPendingPairThatCannotBeVerifiedIsErasedWithItsPhotos() {
        shoot(Random(7).nextBytes(300))
        layout.pendingKeyFile.writeBytes(ByteArray(80) { 7 })

        assertNull(PendingPhotoKey.read(layout, keys))

        assertTrue(PhotoStore.of(layout, side = 0).list().isEmpty())
        assertFalse(layout.photoKeyFile(0).exists())
    }

    @Test
    fun aPendingPairWithoutItsKeystoreKeyIsErasedWithItsPhotos() {
        shoot(Random(8).nextBytes(300))
        keys.deletePendingPhotoKey()

        assertNull(PendingPhotoKey.read(layout, keys))

        assertTrue(PhotoStore.of(layout, side = 0).list().isEmpty())
    }

    @Test
    fun aKeystoreErrorThatMayPassErasesNothingWhenAShotEnsuresThePair() {
        val photo = Random(20).nextBytes(300)
        shoot(photo)
        val flaky = FlakyKeys(keys).apply { failNextPendingRead = true }

        PendingPhotoKey.ensure(layout, flaky)

        assertTrue(layout.pendingKeyFile.isFile, "the pending key was erased by a Keystore error that may pass")
        assertTrue(layout.photoKeyFile(side = 0).isFile, "the public half was erased by a Keystore error that may pass")
        assertOnlyPhotoOpens(photo, pendingPrivateKey())
    }

    @Test
    fun aKeystoreErrorDuringTheVaultCreateErasesNothingAndTheCreateCanBeRetried() {
        val photo = Random(21).nextBytes(300)
        shoot(photo)
        val flaky = FlakyKeys(keys).apply { failNextPendingRead = true }
        val flakyVault = Vault(layout, flaky, clock, KDF)

        assertEquals(CreateResult.DeviceUnsupported, runBlocking { flakyVault.create(APP.toCharArray()) })

        assertFalse(flakyVault.exists())
        assertOnlyPhotoOpens(photo, pendingPrivateKey())

        createVault()

        val session = unlockedSession()
        try {
            assertOnlyPhotoOpens(photo, session.getVaultRecord(VaultRecordNames.PHOTO_KEY))
        } finally {
            session.close()
        }
    }

    @Test
    fun aKeystoreErrorThatFailsTheCreateKeepsThePendingKeyAndTheCreateCanBeRetried() {
        // A create that fails on a Keystore error removed every vault key, the pending photo key with them, so the next read erased the photos.
        val photo = Random(22).nextBytes(300)
        shoot(photo)
        val flaky = FlakyKeys(keys).apply { atSlotKey = { throw ProviderException("The Keystore is busy.") } }

        assertEquals(CreateResult.DeviceUnsupported, runBlocking { Vault(layout, flaky, clock, KDF).create(APP.toCharArray()) })

        assertNotNull(keys.pendingPhotoKey(), "a failed create removed the pending photo key")
        assertOnlyPhotoOpens(photo, pendingPrivateKey())
        createVault()
        val session = unlockedSession()
        try {
            assertOnlyPhotoOpens(photo, session.getVaultRecord(VaultRecordNames.PHOTO_KEY))
        } finally {
            session.close()
        }
    }

    @Test
    fun aShotTakenWhileTheVaultIsCreatedIsAdopted() {
        // The create read the pending pair before its slow steps, and a pair made by a shot after that read was erased as "no pair".
        val photo = Random(23).nextBytes(300)
        val flaky = FlakyKeys(keys).apply { atSlotKey = { shoot(photo) } }

        assertEquals(CreateResult.Created, runBlocking { Vault(layout, flaky, clock, KDF).create(APP.toCharArray()) })

        val session = unlockedSession()
        try {
            assertOnlyPhotoOpens(photo, session.getVaultRecord(VaultRecordNames.PHOTO_KEY))
        } finally {
            session.close()
        }
    }

    @Test
    fun aFailedStoreOfTheAdoptedPairUndoesTheCreateAndErasesNothing() {
        // The pair was stored after the commit, and a store that failed erased the pair and its photos.
        val photo = Random(24).nextBytes(300)
        shoot(photo)
        val flaky = FlakyKeys(keys).apply { atHeaderMac = { layout.vaultRecords.setWritable(false) } }
        try {
            assertFailsWith<IOException> { runBlocking { Vault(layout, flaky, clock, KDF).create(APP.toCharArray()) } }
        } finally {
            layout.vaultRecords.setWritable(true)
        }

        assertFalse(layout.exists())
        assertOnlyPhotoOpens(photo, pendingPrivateKey())
    }

    @Test
    fun aReadErrorOnThePendingFileErasesNothing() {
        // A pending file that could not be read was taken for a pair that does not open, and the shot erased the photos.
        val photo = Random(26).nextBytes(300)
        shoot(photo)
        layout.pendingKeyFile.setReadable(false)
        try {
            PendingPhotoKey.ensure(layout, keys)
        } finally {
            layout.pendingKeyFile.setReadable(true)
        }

        assertOnlyPhotoOpens(photo, pendingPrivateKey())
    }

    @Test
    fun theGallerysReadGivesNullOnAKeystoreErrorThatMayPassAndErasesNothing() {
        val photo = Random(25).nextBytes(300)
        shoot(photo)
        val flaky = FlakyKeys(keys).apply { failNextPendingRead = true }

        assertNull(Vault(layout, flaky, clock, KDF).readPendingPhotoKey())

        assertOnlyPhotoOpens(photo, pendingPrivateKey())
    }

    @Test
    fun onlyAnInvalidatedKeyOrABlobThatDoesNotOpenCountsAsAPairThatCannotBeOpened() {
        assertNull(PendingPhotoKey.openedOrNull<ByteArray> { throw KeyPermanentlyInvalidatedException() })
        assertNull(PendingPhotoKey.openedOrNull<ByteArray> { throw AEADBadTagException() })
        assertNull(PendingPhotoKey.openedOrNull<ByteArray> { throw IllegalArgumentException() })
        assertFailsWith<VaultException> { PendingPhotoKey.openedOrNull<ByteArray> { throw GeneralSecurityException("busy") } }
        assertFailsWith<VaultException> { PendingPhotoKey.openedOrNull<ByteArray> { throw ProviderException("busy") } }
    }

    @Test
    fun aShotAfterAnErasedPairMakesANewPair() {
        shoot(Random(9).nextBytes(300))
        keys.deletePendingPhotoKey()
        val photo = Random(10).nextBytes(300)

        shoot(photo)

        assertOnlyPhotoOpens(photo, pendingPrivateKey())
    }

    @Test
    fun anEraseWhoseOverwritesFailStillDeletesThePendingKeyAndThePhotos() {
        // #2848: the shred caught only IOException, so a RuntimeException or an OutOfMemoryError from the overwrite skipped the delete.
        for (failure in listOf<Throwable>(SecurityException("denied"), OutOfMemoryError("buffer"))) {
            shoot(Random(10).nextBytes(300))
            val photos = filesUnder(layout.photoDir(side = 0)).filter { it != layout.photoKeyFile(side = 0) }
            assertTrue(photos.isNotEmpty())

            PendingPhotoKey.erase(layout, keys) { throw failure }

            assertFalse(layout.pendingKeyFile.exists(), "the pending key survived an overwrite that threw ${failure::class.simpleName}")
            photos.forEach { assertFalse(it.exists(), "a photo survived an overwrite that threw ${failure::class.simpleName}") }
        }
    }

    @Test
    fun anErrorInTheOverwriteStillDeletesThePendingKeyAndIsRethrown() {
        shoot(Random(11).nextBytes(300))
        val error = InternalError("vm")

        val thrown = assertFailsWith<InternalError> { PendingPhotoKey.discard(layout, keys) { throw error } }

        assertSame(error, thrown)
        assertFalse(layout.pendingKeyFile.exists(), "the pending key survived an overwrite that threw an Error")
    }

    @Test
    fun anEraseTriesEveryPhotoAndTheStepsAfterThemWhenEachOverwriteThrowsAnError() {
        // #2956: the first photo whose overwrite threw an Error ended the erase, so the later photos, the public half and the pending
        // private half with its Keystore key stayed.
        shoot(Random(12).nextBytes(300))
        shoot(Random(13).nextBytes(300))
        val photos = layout.photoDir(side = 0).listFiles().orEmpty().filter { it.isFile }
        assertEquals(2, photos.size)
        val error = InternalError("vm")
        val tried = mutableSetOf<File>()

        val thrown = assertFailsWith<InternalError> {
            PendingPhotoKey.erase(layout, keys) {
                tried += it
                throw error
            }
        }

        assertSame(error, thrown)
        assertTrue(tried.containsAll(photos), "every photo is handed to the overwrite")
        assertTrue(photos.none { it.exists() }, "a photo survived")
        assertFalse(layout.photoKeyFile(side = 0).exists(), "the public half survived")
        assertFalse(layout.pendingKeyFile.exists(), "the pending key survived")
        assertNull(keys.pendingPhotoKey(), "the Keystore key of the pending key survived")
    }

    /** What a shot does before the first setup: make the pair if there is none, then seal the photo to it. */
    private fun shoot(photo: ByteArray) {
        PendingPhotoKey.ensure(layout, keys)
        assertTrue(PhotoStore.forCover(layout, keys).savePhoto(photo.copyOf(), nowMs = 1_000L))
    }

    /** Opens the photo folder with [privateKey] and checks that [photo] is the only photo in it. */
    private fun assertOnlyPhotoOpens(photo: ByteArray, privateKey: ByteArray?) {
        val store = PhotoStore.of(layout, side = 0, privateKey = privateKey)
        val opened = store.list().map { requireNotNull(store.photoBytes(it.file)) }
        assertEquals(1, opened.size)
        assertContentEquals(photo, opened.single())
    }

    private fun pendingPrivateKey(): ByteArray = requireNotNull(PendingPhotoKey.read(layout, keys)) { "No pending photo key." }

    private fun createVault() {
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
    }

    private fun unlockedSession(): VaultSession {
        val result = runBlocking { vault.unlock(APP.toCharArray()) }
        return (result as? UnlockResult.Unlocked)?.session ?: error("The vault did not unlock: $result")
    }

    private fun filesUnder(dir: File): List<File> = dir.walkTopDown().filter { it.isFile }.toList()

    /** The test's keystore, whose next read of the pending photo key can fail with a Keystore error that may pass, and with two hooks into a create. */
    private class FlakyKeys(private val inner: MemoryKeystore) : VaultKeys by inner {
        var failNextPendingRead = false

        /** Runs once, when a create makes its slot key: after the hardware key and before any vault file. A throw fails that step. */
        var atSlotKey: (() -> Unit)? = null

        /** Runs once, at the next header MAC: in a create, after the vault records are written and before the header is. */
        var atHeaderMac: (() -> Unit)? = null

        override fun createSlotKey() {
            atSlotKey?.also { atSlotKey = null }?.invoke()
            inner.createSlotKey()
        }

        override fun headerMac(message: ByteArray): ByteArray {
            atHeaderMac?.also { atHeaderMac = null }?.invoke()
            return inner.headerMac(message)
        }

        override fun pendingPhotoKey(): SecretKey? {
            if (failNextPendingRead) {
                failNextPendingRead = false
                throw ProviderException("The Keystore is busy.")
            }
            return inner.pendingPhotoKey()
        }
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
