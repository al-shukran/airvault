package app.lensly.ui.camera

import app.lensly.core.vault.MediaEnvelope
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.PhotoKeyFile
import app.lensly.core.vault.VaultLayout
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PhotoStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun layout() = VaultLayout(folder.root, File(folder.root, "photos"))

    private fun jpeg(seed: Int): ByteArray = Random(seed).nextBytes(300)

    @Test
    fun aSavedPhotoOpensToTheBytesItWasSavedFrom() {
        val store = keyedStore(folder.root)
        val photo = jpeg(1)

        assertTrue(store.savePhoto(photo.copyOf(), nowMs = 1_000L))

        val saved = store.list().single()
        assertFalse(saved.isVideo)
        assertContentEquals(photo, store.photoBytes(saved.file))
    }

    @Test
    fun theFolderTimesDoNotShowWhenAShotWasSavedOrDeleted() {
        val layout = layout()
        val keys = MemoryKeystore()
        layout.photos.mkdirs()
        (0..1).forEach { PhotoKeyFile.write(layout, it, MediaEnvelope.publicKeyOf(MediaEnvelope.newPrivateKey()), keys) }
        fun assertNoFolderTime(step: String) = (0..1).forEach {
            assertEquals(0L, layout.photoDir(it).lastModified(), "side $it after $step")
        }

        val cover = PhotoStore.forCover(layout, keys)
        assertTrue(cover.savePhoto(jpeg(1), nowMs = 1_000L))
        assertNoFolderTime("a save")

        assertFalse(cover.saveVideo(File(folder.root, "missing.mp4"), nowMs = 2_000L))
        assertNoFolderTime("a failed save")

        (0..1).forEach { layout.photoDir(it).setLastModified(5_000L) }
        assertTrue(PhotoStore.of(layout, side = 0).delete(layout.photoDir(0).listFiles()!!.single()))
        assertNoFolderTime("a delete")
    }

    @Test
    fun aSaveWhoseSecondCopyFailsLeavesNoFolderTime() {
        val layout = layout()
        val keys = MemoryKeystore()
        layout.photos.mkdirs()
        (0..1).forEach { PhotoKeyFile.write(layout, it, MediaEnvelope.publicKeyOf(MediaEnvelope.newPrivateKey()), keys) }
        val cover = PhotoStore.forCover(layout, keys)
        layout.photoKeyFile(1).delete()

        assertFalse(cover.savePhoto(jpeg(1), nowMs = 1_000L))

        assertEquals(0L, layout.photoDir(0).lastModified())
    }

    @Test
    fun aKeyFileWrittenAgainLeavesNoFileOrFolderTime() {
        val layout = layout()
        val keys = MemoryKeystore()
        layout.photos.mkdirs()

        PhotoKeyFile.write(layout, 1, MediaEnvelope.publicKeyOf(MediaEnvelope.newPrivateKey()), keys)

        assertEquals(0L, layout.photoKeyFile(1).lastModified())
        assertEquals(0L, layout.photos.lastModified())
    }

    @Test
    fun theFolderHoldsNoPlainPhoto() {
        val store = keyedStore(folder.root)
        val photo = jpeg(2)

        store.savePhoto(photo.copyOf(), nowMs = 1_000L)

        val files = store.directory.listFiles().orEmpty()
        assertEquals(1, files.size)
        assertFalse(files.single().readBytes().holds(photo))
    }

    @Test
    fun aSavedVideoIsSealedAndItsRecordingIsShredded() {
        val key = MediaEnvelope.newPrivateKey()
        val store = keyedStore(folder.root, key)
        val bytes = Random(3).nextBytes(500)
        val recording = folder.newFile("recording.mp4").apply { writeBytes(bytes) }
        val kept = Files.createLink(File(folder.root, "kept.mp4").toPath(), recording.toPath())

        assertTrue(store.saveVideo(recording, nowMs = 2_000L))

        assertFalse(recording.exists())
        assertFalse(Files.readAllBytes(kept).contentEquals(bytes), "the recording was deleted without being overwritten")
        val video = store.list().single()
        assertTrue(video.isVideo)
        assertFalse(video.file.readBytes().holds(bytes))
        assertContentEquals(bytes, store.photoBytes(video.file))
    }

    @Test
    fun aVideoThatCannotBeSealedIsStillShreddedFromTheRecording() {
        // No key file yet, so the seal fails. The plain recording must go anyway, overwritten first.
        val store = PhotoStore.of(layout(), side = 0)
        val bytes = Random(7).nextBytes(500)
        val recording = folder.newFile("recording.mp4").apply { writeBytes(bytes) }
        // A hard link keeps the file's bytes readable after the delete, so the test sees what the shred left in the blocks.
        val kept = Files.createLink(File(folder.root, "kept.mp4").toPath(), recording.toPath())

        assertFalse(store.saveVideo(recording, nowMs = 2_000L))

        assertFalse(recording.exists())
        assertFalse(Files.readAllBytes(kept).contentEquals(bytes), "the plain recording was deleted without being overwritten")
    }

    @Test
    fun listShowsPhotosAndVideosNewestFirst() {
        val store = keyedStore(folder.root)
        store.savePhoto(jpeg(4), nowMs = 1_000L)
        store.savePhoto(jpeg(5), nowMs = 2_000L)
        store.saveVideo(folder.newFile("recording.mp4").apply { writeBytes(jpeg(6)) }, nowMs = 3_000L)

        val listed = store.list()

        assertEquals(3, listed.size)
        assertTrue(listed[0].isVideo)
        assertEquals(3_000L, listed[0].capturedMs)
        assertContentEquals(jpeg(5), store.photoBytes(listed[1].file))
        assertContentEquals(jpeg(4), store.photoBytes(listed[2].file))
    }

    @Test
    fun listLeavesOutFilesThatAreNotSealedMedia() {
        val store = keyedStore(folder.root)
        store.savePhoto(jpeg(7), nowMs = 1_000L)
        // A plain photo, which is not sealed, and a stray file.
        File(store.directory, "IMG_0.jpg").writeBytes(jpeg(8))
        File(store.directory, "notes.txt").writeBytes(ByteArray(1))

        assertEquals(1, store.list().size)
    }

    @Test
    fun aPhotoIsNotSavedBeforeTheVaultHasAKey() {
        // No key file yet: the vault has not been created or unlocked.
        val store = PhotoStore.of(layout(), side = 0)

        assertFalse(store.savePhoto(jpeg(9), nowMs = 1_000L))

        assertTrue(store.directory.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun theCoversStoreSavesButOpensNothing() {
        val keys = MemoryKeystore()
        keyedStore(folder.root, keys = keys)
        // The cover's store holds no private key, so it can save a photo and cannot open one.
        val cover = PhotoStore.of(layout(), side = 0, keys = keys)

        assertTrue(cover.savePhoto(jpeg(10), nowMs = 1_000L))

        assertTrue(cover.list().isEmpty())
        assertNull(cover.photoBytes(cover.directory.listFiles().orEmpty().single()))
    }

    @Test
    fun aClosedStoreOpensNoPhoto() {
        val store = keyedStore(folder.root)
        store.savePhoto(jpeg(11), nowMs = 1_000L)
        val saved = store.list().single()

        store.close()

        assertNull(store.photoBytes(saved.file))
    }

    @Test
    fun deleteRemovesThePhoto() {
        val store = keyedStore(folder.root)
        store.savePhoto(jpeg(12), nowMs = 1_000L)

        assertTrue(store.delete(store.list().single().file))

        assertTrue(store.list().isEmpty())
    }

    @Test
    fun aRecordingStartsOnlyAfterTheScratchFileIsShredded() {
        val order = mutableListOf<String>()
        val caller = Thread.currentThread()
        var shredThread: Thread? = null

        val started = runBlocking {
            shredThenStart(
                shred = { shredThread = Thread.currentThread(); order += "shred"; true },
                shredContext = Dispatchers.IO,
                start = { order += "start"; true },
            )
        }

        assertTrue(started)
        assertEquals(listOf("shred", "start"), order)
        assertTrue(shredThread !== caller)
    }

    @Test
    fun aRecordingDoesNotStartWhenTheLeftoverCannotBeDeleted() {
        var startCalled = false

        val started = runBlocking {
            shredThenStart(shred = { false }, shredContext = Dispatchers.IO, start = { startCalled = true; true })
        }

        assertFalse(started)
        assertFalse(startCalled)
    }
}
