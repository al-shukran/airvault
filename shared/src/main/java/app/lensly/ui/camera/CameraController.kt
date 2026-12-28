package app.lensly.ui.camera

import android.content.Context
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import app.lensly.core.vault.shredFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Arrays
import java.util.concurrent.Executor
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine

/** CameraX session behind the viewfinder: binding, focus, zoom, flash, still capture and video recording. */
class CameraController {
    private var previewView: PreviewView? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var zoomRatio = 1f

    /** True when the bound lens also records video. A lens that cannot run video with still capture is bound for photos only. */
    var videoAvailable: Boolean = false
        private set

    /** True when the bound lens has a flash unit. */
    val hasFlashUnit: Boolean
        get() = camera?.cameraInfo?.hasFlashUnit() == true

    /** Whether still captures fire the flash. Has no effect on a lens without a flash unit. */
    var flashEnabled: Boolean = false
        set(value) {
            field = value
            applyFlash()
        }

    /** The zoom ratio the lens is at now, as pinch zoom has set it. */
    val currentZoomRatio: Float
        get() = zoomRatio

    /** The zoom ratios the bound lens reaches. 1f..1f before a lens is bound. */
    val zoomRange: ClosedFloatingPointRange<Float>
        get() = camera?.cameraInfo?.zoomState?.value?.let { it.minZoomRatio..it.maxZoomRatio } ?: 1f..1f

    /** Binds preview, still capture and video to [owner]. Returns false when [selector] is not available. */
    suspend fun bind(
        context: Context,
        owner: LifecycleOwner,
        view: PreviewView,
        selector: CameraSelector,
    ): Boolean = try {
        val provider = awaitProvider(context)
        val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
        val capture = stillCapture()
        val video = VideoCapture.withOutput(
            Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.HD)).build(),
        )
        camera = null
        imageCapture = null
        videoCapture = null
        provider.unbindAll()
        val bound = try {
            provider.bindToLifecycle(owner, selector, preview, capture, video).also {
                videoCapture = video
                videoAvailable = true
            }
        } catch (e: IllegalArgumentException) {
            // This lens cannot record video alongside still capture. Photos still work, so bind without video.
            videoAvailable = false
            provider.bindToLifecycle(owner, selector, preview, capture)
        }
        camera = bound
        imageCapture = capture
        previewView = view
        zoomRatio = bound.cameraInfo.zoomState.value?.zoomRatio ?: 1f
        applyFlash()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /** Tap-to-focus at a point in preview pixels. */
    fun focusAt(x: Float, y: Float) {
        val control = camera?.cameraControl ?: return
        val point = previewView?.meteringPointFactory?.createPoint(x, y) ?: return
        control.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
    }

    /** Pinch zoom. [scale] multiplies the current zoom and is clamped to the lens range. */
    fun zoomBy(scale: Float) {
        val bound = camera ?: return
        val range = bound.cameraInfo.zoomState.value ?: return
        zoomRatio = (zoomRatio * scale).coerceIn(range.minZoomRatio, range.maxZoomRatio)
        bound.cameraControl.setZoomRatio(zoomRatio)
    }

    /**
     * Captures one JPEG into memory and hands its bytes to [onCaptured] on [executor], which then owns them and must zero them. [onFailure]
     * runs on [executor] when the capture fails. CameraX saves by way of temp files in the cache folder, which are cleared when the capture
     * ends, see [clearCaptureTemps].
     */
    fun takePhoto(context: Context, executor: Executor, onCaptured: (ByteArray) -> Unit, onFailure: () -> Unit = {}) {
        val capture = imageCapture ?: return
        val buffer = WipingBuffer()
        capture.takePicture(
            ImageCapture.OutputFileOptions.Builder(buffer).build(),
            executor,
            stillSavedCallback(context.cacheDir, buffer, onCaptured, onFailure),
        )
    }

    /**
     * Starts recording an MP4 to [file]. The video has no sound: the app never records audio. Returns false when no recording
     * can start. Otherwise [onFinished] runs on [executor] once the file is closed, with false when the recording failed; a
     * failed file is removed first. A source that goes away mid-recording still keeps what was recorded.
     */
    fun startRecording(
        context: Context,
        file: File,
        executor: Executor,
        onFinished: (saved: Boolean) -> Unit,
    ): Boolean {
        val output = videoCapture?.output ?: return false
        val prepared = output.prepareRecording(context, FileOutputOptions.Builder(file).build())
        recording = prepared.start(executor) { event ->
            if (event is VideoRecordEvent.Finalize) {
                recording = null
                onFinished(recordingFileSaved(event.hasError(), event.error, file))
            }
        }
        return true
    }

    /** Ends the recording in progress. Its file is saved, and the callback given to [startRecording] runs once it is closed. */
    fun stopRecording() {
        recording?.stop()
    }

    private fun applyFlash() {
        imageCapture?.flashMode =
            if (flashEnabled && hasFlashUnit) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
    }

    private suspend fun awaitProvider(context: Context): ProcessCameraProvider =
        suspendCancellableCoroutine { continuation ->
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener(
                { continuation.resumeWith(runCatching { future.get() }) },
                ContextCompat.getMainExecutor(context),
            )
            continuation.invokeOnCancellation { future.cancel(false) }
        }
}

/** The still capture use case. It saves on [captureSaver], see [clearCaptureTemps]. */
internal fun stillCapture(): ImageCapture = ImageCapture.Builder().setIoExecutor(captureSaver).build()

/** Ends a still capture, saved or failed: the capture temp files in [cacheDir] are cleared, and [buffer] is emptied. */
internal fun stillSavedCallback(
    cacheDir: File,
    buffer: WipingBuffer,
    onCaptured: (ByteArray) -> Unit,
    onFailure: () -> Unit,
): ImageCapture.OnImageSavedCallback = object : ImageCapture.OnImageSavedCallback {
    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
        clearCaptureTemps(cacheDir)
        onCaptured(buffer.takeBytes())
    }

    override fun onError(exception: ImageCaptureException) {
        clearCaptureTemps(cacheDir)
        buffer.wipe()
        onFailure()
    }
}

/**
 * Tells whether a closed recording leaves a file worth keeping. A recording the camera stopped because its source went
 * inactive still keeps what it wrote, but only when it wrote something: a missing or empty file is removed and reported
 * as failed, like any other error.
 */
internal fun recordingFileSaved(hasError: Boolean, error: Int, file: File): Boolean {
    val keptShortRecording = error == VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE &&
        file.isFile && file.length() > 0
    val saved = !hasError || keptShortRecording
    if (!saved) shredFile(file)
    return saved
}

/** A JPEG held in memory while it is captured. [wipe] zeroes the bytes it held, so no copy of the photo is left in the heap. */
internal class WipingBuffer : ByteArrayOutputStream() {
    /** A copy of the bytes written so far. The buffer itself is then wiped. */
    fun takeBytes(): ByteArray = toByteArray().also { wipe() }

    fun wipe() {
        Arrays.fill(buf, 0, count, 0.toByte())
        reset()
    }
}
