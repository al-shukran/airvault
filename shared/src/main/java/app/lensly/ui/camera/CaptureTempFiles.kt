package app.lensly.ui.camera

import app.lensly.core.vault.forEachThenRethrow
import app.lensly.core.vault.shredFile
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * The one thread that still captures are saved on. [clearCaptureTemps] runs there too, so it never takes a temp file from a save that
 * is under way.
 */
internal val captureSaver: ExecutorService = Executors.newSingleThreadExecutor { task ->
    Thread(task, "capture-saver").apply { isDaemon = true }
}

/** The temp files of a still capture: CameraX's own, and the ones ExifInterface makes while it writes the EXIF data. */
private val CAPTURE_TEMP = Regex("""CameraX.*\.tmp|temp.*tmp""")

/**
 * Overwrites, then deletes, the capture temp files in [cacheDir], the app's cache folder, which is where `java.io.tmpdir` points. It
 * returns at once, and the work runs on [captureSaver].
 */
fun clearCaptureTemps(cacheDir: File): Future<*> = captureSaver.submit {
    cacheDir.listFiles { file -> CAPTURE_TEMP.matches(file.name) }?.asList()?.forEachThenRethrow { shredFile(it) }
}
