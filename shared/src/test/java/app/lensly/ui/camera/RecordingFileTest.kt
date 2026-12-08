package app.lensly.ui.camera

import androidx.camera.video.VideoRecordEvent
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.overwriteInPlace
import app.lensly.core.vault.shredFile
import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A closed recording counts as saved only when its file is worth keeping. A source that goes inactive still keeps what it
 * wrote, but an empty or missing file is removed and reported as failed.
 */
class RecordingFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun newFile(bytes: Int = 0): File =
        folder.newFile("VID_0.mp4").apply { writeBytes(ByteArray(bytes)) }

    @Test
    fun aRecordingWithoutAnErrorIsSaved() {
        val file = newFile()

        assertTrue(recordingFileSaved(hasError = false, error = 0, file = file))
        assertTrue(file.exists())
    }

    @Test
    fun aRecordingCutShortByAnInactiveSourceIsKeptWhenItHasContent() {
        val file = newFile(bytes = 16)

        assertTrue(
            recordingFileSaved(
                hasError = true,
                error = VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE,
                file = file,
            ),
        )
        assertTrue(file.exists())
        assertEquals(16L, file.length())
    }

    @Test
    fun anEmptyRecordingCutShortByAnInactiveSourceIsRemovedAndFailed() {
        val file = newFile()

        assertFalse(
            recordingFileSaved(
                hasError = true,
                error = VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE,
                file = file,
            ),
        )
        assertFalse(file.exists())
    }

    @Test
    fun aRecordingCutShortByAnInactiveSourceWithNoFileFails() {
        val file = File(folder.root, "VID_missing.mp4")

        assertFalse(
            recordingFileSaved(
                hasError = true,
                error = VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE,
                file = file,
            ),
        )
        assertFalse(file.exists())
    }

    @Test
    fun aScratchFileThatIsNotKeptIsShredded() {
        // The camera screen shreds the scratch file this way when a recording is not saved.
        val file = newFile(bytes = 16)
        val original = file.readBytes()
        val seen = mutableListOf<ByteArray>()

        // The overwrite runs before the delete, and the bytes it leaves are read while the file still exists.
        assertTrue(shredFile(file) { target -> overwriteInPlace(target); seen += target.readBytes() })
        assertFalse(file.exists())
        assertEquals(1, seen.size, "the scratch file was overwritten once before it was deleted")
        assertFalse(seen.single().contentEquals(original), "the overwrite left the original bytes in the file")
    }

    @Test
    fun aFileWhoseOverwriteFailsIsStillDeleted() {
        // An overwrite can fail with a checked IOException, a RuntimeException (such as SecurityException on open), or an
        // OutOfMemoryError for its buffer. In every case the plain file is still deleted.
        val failures = listOf<Throwable>(IOException("disk"), SecurityException("denied"), OutOfMemoryError("buffer"))
        for (failure in failures) {
            val file = newFile(bytes = 16)

            assertTrue(shredFile(file) { throw failure }, "shredFile reports the file gone after ${failure::class.simpleName}")
            assertFalse(file.exists(), "the file survived an overwrite that threw ${failure::class.simpleName}")
            file.delete()
        }
    }

    @Test
    fun anErrorInTheOverwriteStillDeletesTheFileAndIsRethrown() {
        val file = newFile(bytes = 16)
        val error = InternalError("vm")

        val thrown = assertFailsWith<InternalError> { shredFile(file) { throw error } }
        assertSame(error, thrown)
        assertFalse(file.exists(), "the file survived an overwrite that threw an Error")
    }

    @Test
    fun theVaultShredOfTheRecordingStillDeletesItWhenTheOverwriteThrowsAnError() {
        // The startup, camera and wipe shreds of the plain recording run through VaultLayout.shredLocked. An Error that the best-effort
        // overwrite does not catch still leaves no file, and is rethrown.
        for (error in listOf<Error>(InternalError("vm"), StackOverflowError("deep"))) {
            val recording = File(folder.root, "cache/recording.mp4").apply { parentFile.mkdirs(); writeBytes(ByteArray(16) { 7 }) }
            val layout = VaultLayout(File(folder.root, "vault"), File(folder.root, "photos"), recording)

            val thrown = assertFailsWith<Error> { layout.shredRecording(overwrite = { throw error }) }
            assertSame(error, thrown)
            assertFalse(recording.exists(), "the plain recording survived an overwrite that threw ${error::class.simpleName}")
        }
    }

    @Test
    fun aRecordingThatFailedForAnotherReasonIsRemovedAndFailed() {
        val file = newFile(bytes = 16)

        assertFalse(
            recordingFileSaved(
                hasError = true,
                error = VideoRecordEvent.Finalize.ERROR_ENCODING_FAILED,
                file = file,
            ),
        )
        assertFalse(file.exists())
    }
}
