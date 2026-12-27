package app.lensly.ui.camera

import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.impl.ImageCaptureConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The temp files of a still capture are cleared when it ends, whichever way it ends. */
@RunWith(RobolectricTestRunner::class)
class CaptureTempFilesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private var photo: ByteArray? = null
    private var failed = false

    private fun callback(cacheDir: File, buffer: WipingBuffer = WipingBuffer()) =
        stillSavedCallback(cacheDir, buffer, onCaptured = { photo = it }, onFailure = { failed = true })

    /** One file of each kind, named as CameraX and ExifInterface name theirs. */
    private fun captureTemps(cacheDir: File): List<File> =
        listOf(File.createTempFile("CameraX", ".tmp", cacheDir), File.createTempFile("temp", "tmp", cacheDir))
            .onEach { it.writeBytes(ByteArray(64) { 7 }) }

    private fun awaitSaver() {
        captureSaver.submit {}.get(5, TimeUnit.SECONDS)
    }

    @Test
    fun aSavedCaptureClearsTheTempFiles() {
        val temps = captureTemps(folder.root)
        val other = folder.newFile("recording.mp4")
        val buffer = WipingBuffer().apply { write(byteArrayOf(1, 2, 3)) }

        callback(folder.root, buffer).onImageSaved(ImageCapture.OutputFileResults(null))
        awaitSaver()

        assertEquals(emptyList(), temps.filter { it.exists() })
        assertTrue(other.exists())
        assertContentEquals(byteArrayOf(1, 2, 3), photo)
    }

    @Test
    fun aFailedCaptureClearsTheTempFiles() {
        val temps = captureTemps(folder.root)

        callback(folder.root).onError(ImageCaptureException(ImageCapture.ERROR_FILE_IO, "no EXIF", null))
        awaitSaver()

        assertEquals(emptyList(), temps.filter { it.exists() })
        assertTrue(failed)
    }

    @Test
    fun clearingWaitsForACaptureThatIsBeingSaved() {
        val temps = captureTemps(folder.root)
        val release = CountDownLatch(1)
        captureSaver.execute { release.await(10, TimeUnit.SECONDS) }

        val cleared = clearCaptureTemps(folder.root)
        assertFailsWith<TimeoutException> { cleared.get(200, TimeUnit.MILLISECONDS) }
        assertEquals(temps, temps.filter { it.exists() })

        release.countDown()
        cleared.get(5, TimeUnit.SECONDS)
        assertEquals(emptyList(), temps.filter { it.exists() })
    }

    @Test
    fun stillCapturesAreSavedOnTheClearingThread() {
        val config = stillCapture().currentConfig as ImageCaptureConfig

        assertSame(captureSaver, config.getIoExecutor(null))
    }

    @Test
    fun theTempFileThatCameraXCreatesIsCleared() {
        // CameraX's own naming, so a new version that names the file otherwise fails here.
        val create = Class.forName("androidx.camera.core.imagecapture.FileUtil")
            .getDeclaredMethod("createTempFile", ImageCapture.OutputFileOptions::class.java)
            .apply { isAccessible = true }
        val tmpdir = System.getProperty("java.io.tmpdir")
        val temp = try {
            System.setProperty("java.io.tmpdir", folder.root.path)
            create.invoke(null, ImageCapture.OutputFileOptions.Builder(ByteArrayOutputStream()).build()) as File
        } finally {
            System.setProperty("java.io.tmpdir", tmpdir)
        }
        assertEquals(folder.root, temp.parentFile)

        clearCaptureTemps(folder.root).get(5, TimeUnit.SECONDS)

        assertEquals(false, temp.exists())
    }
}
