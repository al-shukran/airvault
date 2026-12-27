package app.lensly.ui.camera

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import app.lensly.ui.components.focusRing
import app.lensly.ui.components.pressOutset
import app.lensly.ui.components.segmentTrack
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalLenslyClearPalette
import android.Manifest
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.lensly.core.vault.KeystoreBackend
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.shredFile
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.ErrorState
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.pressFeedback
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.LenslyPillShape
import app.lensly.ui.theme.LenslySpacing
import java.io.File
import java.util.Locale
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


/** How long a failed capture stays on screen, in milliseconds. */
private const val CAPTURE_NOTICE_MS = 3500L

/** What the notice under the top bar says when a photo or a video could not be saved. */
private const val PHOTO_NOT_SAVED = "Photo not saved. Try again."
private const val VIDEO_NOT_SAVED = "Video not saved. Try again."

/** How often the recording timer redraws, in milliseconds. */
private const val TIMER_TICK_MS = 250L

/** How long the notice about a lens switch during a recording stays, in milliseconds. */
private const val FLIP_HINT_MS = 2000L

/** What the notice under the top bar says when the camera switch is pressed during a recording. */
private const val FLIP_HINT_TEXT = "Can't switch camera while recording"

/** The white wash over the preview when a photo is saved: its peak opacity and how long it takes to fade. */
private const val SHUTTER_FLASH_ALPHA = 0.7f
private const val SHUTTER_FLASH_MS = 220

/** The gallery thumbnail on the practice pad, where it does nothing: it is drawn faded. */
private const val GALLERY_DISABLED_ALPHA = 0.38f

private val FLASH_SIZE = 44.dp

/** How far one Zoom in or Zoom out action moves the zoom, as a pinch does by its span. */
private const val ZOOM_STEP = 1.5f

/** How far a rightward swipe must travel to complete the thumbnail gesture. */
internal val ENTRY_SWIPE_DISTANCE: Dp = 40.dp

/**
 * The camera face of the app: a plain photo and video viewfinder. [onHiddenEntry] fires when the viewfinder receives the
 * hidden entry gesture that [entryGesture] names; nothing on screen reveals it. [ensurePendingPhotoKey] runs on the sealing thread before
 * each shot is saved: it makes the pending photo key pair when there is none (see [app.lensly.core.vault.PendingPhotoKey.ensure]). The
 * vault gate supplies it, since the Keystore backend lives in :vault, and [photoKeys], which check the tag of each key file the cover seals
 * to (see [app.lensly.core.vault.PhotoKeyFile]).
 */
@Composable
fun CameraScreen(
    onOpenGallery: () -> Unit,
    onHiddenEntry: () -> Unit,
    entryGesture: EntryGesture,
    ensurePendingPhotoKey: () -> Unit,
    photoKeys: KeystoreBackend,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(context.hasCameraPermission()) }
    var requested by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { result -> granted = result }

    // Settings may have changed while the app was away, so re-check whenever it resumes.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = context.hasCameraPermission()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (granted) {
        // The cover has no open session, so every photo it takes is saved for both vaults.
        val store = remember(context, photoKeys) { PhotoStore.forCover(VaultLayout.of(context), photoKeys) }
        CameraViewfinder(
            store = store,
            onOpenGallery = onOpenGallery,
            onHiddenEntry = onHiddenEntry,
            gesture = entryGesture,
            ensurePendingPhotoKey = ensurePendingPhotoKey,
            modifier = modifier,
        )
    } else {
        CameraPermissionRationale(
            canOpenSettings = requested,
            onAllow = {
                requested = true
                permissionLauncher.launch(Manifest.permission.CAMERA)
            },
            onOpenSettings = { context.openAppSettings() },
            modifier = modifier,
        )
    }
}

@Composable
private fun CameraViewfinder(
    store: PhotoStore,
    onOpenGallery: () -> Unit,
    onHiddenEntry: () -> Unit,
    gesture: EntryGesture,
    ensurePendingPhotoKey: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val controller = remember { CameraController() }
    // A video is recorded in the app's cache, sealed into the vault, then shredded. Nothing is recorded anywhere else.
    val scratch = remember(context) { File(context.cacheDir, VaultLayout.RECORDING_NAME) }
    val slopPx = LocalViewConfiguration.current.touchSlop
    val swipePx = with(LocalDensity.current) { ENTRY_SWIPE_DISTANCE.toPx() }
    // One touch state for the life of the screen, so its control positions survive a change of gesture.
    val touch = remember(slopPx, swipePx) { EntryTouch(slopPx, swipePx) }
    SideEffect { touch.select(gesture) }
    val currentOnHiddenEntry by rememberUpdatedState(onHiddenEntry)

    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var lensFacing by rememberSaveable { mutableStateOf(CameraSelector.LENS_FACING_BACK) }
    var flashOn by rememberSaveable { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    // The zoom level that screen readers hear, and the range the lens offers.
    var zoom by remember { mutableStateOf(1f) }
    var zoomRange by remember { mutableStateOf(1f..1f) }
    val zoomBy: (Float) -> Unit = { scale ->
        controller.zoomBy(scale)
        zoom = controller.currentZoomRatio
    }
    var unavailable by remember { mutableStateOf(false) }
    var bindAttempt by remember { mutableIntStateOf(0) }
    var captureFailures by remember { mutableIntStateOf(0) }
    var showCaptureFailure by remember { mutableStateOf(false) }
    var failureNotice by remember { mutableStateOf(PHOTO_NOT_SAVED) }
    val shutterFlash = remember { Animatable(0f) }
    var mode by rememberSaveable { mutableStateOf(CameraMode.PHOTO) }
    var videoSupported by remember { mutableStateOf(false) }
    // When the recording in progress started, or null when none is. Its timer runs while it is set.
    var recordingSince by remember { mutableStateOf<Long?>(null) }
    // True from the tap that starts a video until the recording has begun, while the scratch file is shredded. Taps wait for it.
    var startingVideo by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    // Each ignored lens switch restarts the brief notice, so a second press shows it again for the full time.
    var flipHints by remember { mutableIntStateOf(0) }
    var showFlipHint by remember { mutableStateOf(false) }

    // Leaving the camera ends a recording, so its file is closed and kept rather than left open.
    DisposableEffect(controller) {
        onDispose { controller.stopRecording() }
    }
    recordingSince?.let { start ->
        LaunchedEffect(start) {
            while (true) {
                elapsedMs = SystemClock.uptimeMillis() - start
                delay(TIMER_TICK_MS)
            }
        }
    }

    LaunchedEffect(previewView, lensFacing, bindAttempt) {
        val view = previewView ?: return@LaunchedEffect
        val selector = if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
        controller.flashEnabled = flashOn
        if (controller.bind(context, lifecycleOwner, view, selector)) {
            hasFlash = controller.hasFlashUnit
            zoom = controller.currentZoomRatio
            zoomRange = controller.zoomRange
            videoSupported = controller.videoAvailable
            if (!videoSupported) mode = CameraMode.PHOTO
            unavailable = false
        } else if (lensFacing != CameraSelector.LENS_FACING_BACK) {
            // This device has no such lens. Fall back to the back camera.
            lensFacing = CameraSelector.LENS_FACING_BACK
        } else {
            // The back camera cannot be bound, for example because another app holds it.
            unavailable = true
        }
    }

    // Each failed capture restarts the notice, so a second failure shows it again for the full time.
    LaunchedEffect(captureFailures) {
        if (captureFailures > 0) {
            showCaptureFailure = true
            delay(CAPTURE_NOTICE_MS)
            showCaptureFailure = false
        }
    }

    LaunchedEffect(flipHints) {
        if (flipHints > 0) {
            showFlipHint = true
            delay(FLIP_HINT_MS)
            showFlipHint = false
        }
    }

    fun showFailure(notice: String) {
        failureNotice = notice
        captureFailures++
    }

    fun beginVideo() {
        startingVideo = true
        scope.launch {
            val started = try {
                // A scratch file that an interrupted recording left behind is shredded before this one starts, off the main thread
                // and after any shred that the start of the app is still running, so the recording never writes into the file being
                // shredded. A leftover that cannot be deleted stops the recording.
                shredThenStart(
                    shred = { VaultLayout.of(context).shredRecording() },
                    shredContext = PhotoStore.sealer.asCoroutineDispatcher(),
                    start = {
                        controller.startRecording(
                            context = context,
                            file = scratch,
                            executor = ContextCompat.getMainExecutor(context),
                            onFinished = { saved ->
                                recordingSince = null
                                val main = ContextCompat.getMainExecutor(context)
                                PhotoStore.sealer.execute {
                                    if (!saved) shredFile(scratch)
                                    ensurePendingPhotoKey()
                                    val kept = saved && store.saveVideo(scratch)
                                    if (!kept) main.execute { showFailure(VIDEO_NOT_SAVED) }
                                }
                            },
                        )
                    },
                )
            } finally {
                startingVideo = false
            }
            if (started) {
                // The timer starts from zero for this recording, whatever the last one reached.
                elapsedMs = 0L
                recordingSince = SystemClock.uptimeMillis()
            } else {
                showFailure(VIDEO_NOT_SAVED)
            }
        }
    }

    val onShutter: () -> Unit = {
        touch.onShutterClick {
            when {
                mode == CameraMode.PHOTO -> controller.takePhoto(
                    context = context,
                    executor = ContextCompat.getMainExecutor(context),
                    onCaptured = { jpeg ->
                        scope.launch {
                            shutterFlash.snapTo(SHUTTER_FLASH_ALPHA)
                            shutterFlash.animateTo(0f, tween(SHUTTER_FLASH_MS))
                        }
                        val main = ContextCompat.getMainExecutor(context)
                        PhotoStore.sealer.execute {
                            ensurePendingPhotoKey()
                            if (!store.savePhoto(jpeg)) main.execute { showFailure(PHOTO_NOT_SAVED) }
                        }
                    },
                    onFailure = { showFailure(PHOTO_NOT_SAVED) },
                )
                recordingSince != null -> controller.stopRecording()
                !startingVideo -> beginVideo()
            }
        }
    }

    val onModeChange: (CameraMode) -> Unit = { next ->
        if (!startingVideo) {
            if (recordingSince != null) controller.stopRecording()
            mode = next
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onGloballyPositioned { touch.root = it }
            .pointerInput(touch) {
                detectEntryGestures(
                    touch = touch,
                    zoomRatio = { controller.currentZoomRatio },
                    onFocus = { position -> controller.focusAt(position.x, position.y) },
                    onZoom = zoomBy,
                    onHiddenEntry = { currentOnHiddenEntry() },
                )
            },
    ) {
        AndroidView(
            factory = { viewContext ->
                PreviewView(viewContext)
                    .apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
                    .also { previewView = it }
            },
            modifier = Modifier.fillMaxSize(),
        )
        if (unavailable) {
            CameraUnavailable(
                onRetry = { bindAttempt++ },
                onCameraOptions = { currentOnHiddenEntry() },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            ViewfinderOverlay(
                flashAvailable = hasFlash,
                flashOn = flashOn,
                onToggleFlash = {
                    flashOn = !flashOn
                    controller.flashEnabled = flashOn
                },
                showCaptureFailure = showCaptureFailure,
                captureFailureText = failureNotice,
                onOpenGallery = onOpenGallery,
                mode = mode,
                onModeChange = onModeChange,
                videoAvailable = videoSupported,
                recording = recordingSince != null,
                elapsedMs = elapsedMs,
                flipHint = showFlipHint,
                onShutter = onShutter,
                onFlip = {
                    // Switching lenses rebinds the camera, which would cut a recording short, so the lens waits for the
                    // recording to end. The press still counts toward the hidden gesture, which does not depend on the lens.
                    if (recordingSince == null && !startingVideo) {
                        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
                            CameraSelector.LENS_FACING_BACK
                        } else {
                            CameraSelector.LENS_FACING_FRONT
                        }
                    } else {
                        flipHints++
                    }
                    touch.onModeSwitch(SystemClock.uptimeMillis())
                },
                modifier = Modifier.fillMaxSize(),
                viewfinderModifier = Modifier.viewfinderSemantics(
                    zoom = zoom,
                    zoomRange = zoomRange,
                    onZoomBy = zoomBy,
                    onCameraOptions = { currentOnHiddenEntry() },
                ),
                onViewfinderBounds = { touch.viewfinder = it },
                onControlPlaced = { region, coords -> touch.placeControl(region, coords) },
            )
        }
        // A white wash over the preview confirms each saved photo. It is transparent between shots and lets touches through.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.White.copy(alpha = shutterFlash.value)),
        )
    }
}

/**
 * The viewfinder controls: the Photo and Video switch, the flash toggle and the recording timer on top, the gallery
 * thumbnail, shutter and camera switch at the bottom. Under the top bar sits, after a failed capture, its notice. The space
 * between is the touch area for focus and zoom, and [onViewfinderBounds] reports it.
 */
@Composable
fun ViewfinderOverlay(
    flashAvailable: Boolean,
    flashOn: Boolean,
    onToggleFlash: () -> Unit,
    showCaptureFailure: Boolean,
    onOpenGallery: () -> Unit,
    onShutter: () -> Unit,
    onFlip: () -> Unit,
    modifier: Modifier = Modifier,
    captureFailureText: String = PHOTO_NOT_SAVED,
    mode: CameraMode = CameraMode.PHOTO,
    onModeChange: (CameraMode) -> Unit = {},
    videoAvailable: Boolean = true,
    recording: Boolean = false,
    elapsedMs: Long = 0L,
    flipHint: Boolean = false,
    onViewfinderBounds: (Rect) -> Unit = {},
    onControlPlaced: (EntryRegion, LayoutCoordinates) -> Unit = { _, _ -> },
    viewfinderModifier: Modifier = Modifier,
    galleryEnabled: Boolean = true,
    keepFlashHeight: Boolean = false,
) {
    Column(modifier = modifier.fillMaxSize()) {
        ViewfinderTopBar(
            flashAvailable = flashAvailable,
            flashOn = flashOn,
            onToggleFlash = onToggleFlash,
            mode = mode,
            onModeChange = onModeChange,
            videoAvailable = videoAvailable,
            recording = recording,
            elapsedMs = elapsedMs,
            keepFlashHeight = keepFlashHeight,
        )
        if (showCaptureFailure) {
            CaptureFailedBanner(message = captureFailureText)
        }
        if (flipHint) {
            CameraHint(message = FLIP_HINT_TEXT)
        }
        Spacer(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(viewfinderModifier)
                .onGloballyPositioned { coords ->
                    // The Column fills the root box, so bounds relative to the Column match pointer coordinates.
                    val origin = coords.parentLayoutCoordinates?.localPositionOf(coords, Offset.Zero)
                    onViewfinderBounds(
                        Rect(
                            offset = origin ?: Offset.Zero,
                            size = Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                        ),
                    )
                },
        )
        ViewfinderBottomBar(
            onOpenGallery = onOpenGallery,
            galleryEnabled = galleryEnabled,
            onShutter = onShutter,
            onFlip = onFlip,
            mode = mode,
            recording = recording,
            onControlPlaced = onControlPlaced,
        )
    }
}

/** Notice under the top bar after a photo or video could not be saved. It sits on black, so it reads over any preview. */
@Composable
internal fun CaptureFailedBanner(message: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = LenslySpacing.md, vertical = LenslySpacing.xs)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.background),
    ) {
        InlineBanner(message = message, tone = BannerTone.Error)
    }
}

/**
 * A brief notice under the top bar for a press the camera cannot act on, such as the lens switch during a recording. It
 * lives inside the camera UI, not in a system toast. It sits on black, so it reads over any preview.
 */
@Composable
internal fun CameraHint(message: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = LenslySpacing.md, vertical = LenslySpacing.xs)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.background),
    ) {
        InlineBanner(message = message, tone = BannerTone.Info)
    }
}

/**
 * What a screen reader and Switch Access see of the viewfinder (#4129, #4105): the zoom level as its state, and three actions. Zoom in and
 * Zoom out call [onZoomBy] with the factor a pinch would use. "Camera options" runs the hidden entry under a neutral name, and shows nothing.
 */
internal fun Modifier.viewfinderSemantics(
    zoom: Float,
    zoomRange: ClosedFloatingPointRange<Float>,
    onZoomBy: (Float) -> Unit,
    onCameraOptions: () -> Unit,
): Modifier = semantics {
    contentDescription = "Viewfinder"
    stateDescription = String.format(Locale.US, "Zoom %.1fx. Range %.1fx to %.1fx", zoom, zoomRange.start, zoomRange.endInclusive)
    customActions = listOf(
        CustomAccessibilityAction("Zoom in") { onZoomBy(ZOOM_STEP); true },
        CustomAccessibilityAction("Zoom out") { onZoomBy(1f / ZOOM_STEP); true },
        cameraOptionsAction(onCameraOptions),
    )
}

internal fun cameraOptionsAction(onCameraOptions: () -> Unit): CustomAccessibilityAction =
    CustomAccessibilityAction("Camera options") { onCameraOptions(); true }

/**
 * Shown in place of the viewfinder when the back camera cannot be opened. RETRY binds it again. The screen-reader action "Camera options" is
 * the hidden entry, as on the viewfinder.
 */
@Composable
fun CameraUnavailable(onRetry: () -> Unit, onCameraOptions: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .semantics {
                contentDescription = "Viewfinder"
                customActions = listOf(cameraOptionsAction(onCameraOptions))
            },
        contentAlignment = Alignment.Center,
    ) {
        ErrorState(
            icon = CameraIcons.Camera,
            title = "Camera Unavailable",
            body = "Another application may be using the camera. Close it, then try again.",
            actionLabel = "Try Again",
            onAction = onRetry,
        )
    }
}

@Composable
private fun ViewfinderTopBar(
    flashAvailable: Boolean,
    flashOn: Boolean,
    onToggleFlash: () -> Unit,
    mode: CameraMode,
    onModeChange: (CameraMode) -> Unit,
    videoAvailable: Boolean,
    recording: Boolean,
    elapsedMs: Long,
    keepFlashHeight: Boolean,
) {
    // Under LenslyClearTheme the bar sits on the page's gutter, which the screen around it sets, so it adds none.
    val clear = LocalLenslyClearPalette.current != null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = if (clear) 0.dp else LenslySpacing.md, vertical = if (clear) 12.dp else LenslySpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ModeSwitch(mode = mode, videoAvailable = videoAvailable, onChange = onModeChange)
        Spacer(modifier = Modifier.weight(1f))
        if (recording) {
            RecordingTimer(elapsedMs = elapsedMs)
            Spacer(modifier = Modifier.weight(1f))
        }
        if (flashAvailable) {
            RoundControl(
                size = FLASH_SIZE,
                contentDescription = if (flashOn) "Flash on" else "Flash off",
                onClick = onToggleFlash,
            ) {
                Icon(
                    imageVector = if (flashOn) CameraIcons.FlashOn else CameraIcons.FlashOff,
                    contentDescription = null,
                    tint = if (flashOn) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
        } else if (keepFlashHeight) {
            // The practice pad shows no flash control, and the bar keeps its height so that nothing else moves.
            Spacer(modifier = Modifier.height(FLASH_SIZE))
        }
    }
}

/** Photo or Video, with the chosen one filled in. Video is left out on a lens that cannot record it. */
@Composable
private fun ModeSwitch(mode: CameraMode, videoAvailable: Boolean, onChange: (CameraMode) -> Unit) {
    val clear = LocalLenslyClearPalette.current
    if (clear != null) {
        // The approved Lensly look: a raised track, the chosen mode on the sheet colour, and the labels as they are written.
        Row(modifier = Modifier.segmentTrack(fill = clear.raised, outset = 4.dp).padding(horizontal = 2.dp)) {
            val modes = if (videoAvailable) CameraMode.entries else listOf(CameraMode.PHOTO)
            modes.forEach { option ->
                val selected = option == mode
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .widthIn(min = 48.dp)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onChange(option) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(vertical = 6.dp)
                            .heightIn(min = 36.dp)
                            .clip(LenslyPillShape)
                            .background(if (selected) clear.sheet else Color.Transparent)
                            .border(1.dp, if (selected) clear.ink3 else Color.Transparent, LenslyPillShape)
                            .padding(horizontal = LenslySpacing.sm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = option.name.lowercase().replaceFirstChar { it.titlecase() },
                            style = ClearAirType.label.fullLine(),
                            color = if (selected) clear.ink else clear.ink2,
                        )
                    }
                }
            }
        }
        return
    }
    Row(
        modifier = Modifier
            .segmentTrack(
                fill = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                outset = 5.dp,
                border = MaterialTheme.colorScheme.outlineVariant,
            )
            .padding(horizontal = LenslySpacing.xxs),
    ) {
        val modes = if (videoAvailable) CameraMode.entries else listOf(CameraMode.PHOTO)
        modes.forEach { option ->
            val selected = option == mode
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .selectable(selected = selected, role = Role.Tab, onClick = { onChange(option) }),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .padding(vertical = 9.dp)
                        .heightIn(min = 30.dp)
                        .clip(LenslyPillShape)
                        .background(if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent)
                        .padding(horizontal = LenslySpacing.sm),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = option.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

/** A red dot and the length of the recording so far. */
@Composable
private fun RecordingTimer(elapsedMs: Long) {
    // A dark backing keeps the timer readable over a bright preview.
    Row(
        modifier = Modifier
            .clip(LenslyPillShape)
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.6f))
            .padding(horizontal = LenslySpacing.sm, vertical = LenslySpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(LenslySpacing.xs).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        Spacer(modifier = Modifier.width(LenslySpacing.xs))
        Text(
            text = formatDuration(elapsedMs),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ViewfinderBottomBar(
    onOpenGallery: () -> Unit,
    galleryEnabled: Boolean,
    onShutter: () -> Unit,
    onFlip: () -> Unit,
    mode: CameraMode,
    recording: Boolean,
    onControlPlaced: (EntryRegion, LayoutCoordinates) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = LenslySpacing.xl, vertical = LenslySpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        GalleryThumbnail(
            onClick = onOpenGallery,
            enabled = galleryEnabled,
            onPlaced = { onControlPlaced(EntryRegion.THUMBNAIL, it) },
        )
        ShutterButton(
            mode = mode,
            recording = recording,
            onClick = onShutter,
            onPlaced = { onControlPlaced(EntryRegion.SHUTTER, it) },
        )
        RoundControl(
            size = 56.dp,
            contentDescription = "Switch camera",
            onClick = onFlip,
        ) {
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
internal fun GalleryThumbnail(onClick: () -> Unit, enabled: Boolean, onPlaced: (LayoutCoordinates) -> Unit) {
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(56.dp)
            .onGloballyPositioned(onPlaced)
            .pressFeedback(interaction, enabled = enabled)
            .focusRing(interaction, CircleShape, MaterialTheme.colorScheme.onSurface)
            .clip(CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
            .alpha(if (enabled) 1f else GALLERY_DISABLED_ALPHA)
            .tapHaptic(haptics, enabled = enabled)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .semantics {
                contentDescription = "Open gallery"
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center,
    ) {
        // The newest photo is not shown here: the cover is locked, and the gallery asks for a password first.
        Icon(
            imageVector = CameraIcons.Photos,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(26.dp),
        )
    }
}

/** Takes a photo in photo mode. In video mode it starts a recording, and a second press stops it. */
@Composable
internal fun ShutterButton(
    mode: CameraMode,
    recording: Boolean,
    onClick: () -> Unit,
    onPlaced: (LayoutCoordinates) -> Unit,
) {
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    val label = when {
        mode == CameraMode.PHOTO -> "Take photo"
        recording -> "Stop recording"
        else -> "Start recording"
    }
    Box(
        modifier = Modifier
            .size(80.dp)
            .onGloballyPositioned(onPlaced)
            .pressFeedback(interaction, enabled = true)
            .focusRing(interaction, CircleShape, MaterialTheme.colorScheme.background, inset = 4.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurface)
            .tapHaptic(haptics)
            .clickable(
                role = Role.Button,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        // A red disc while idle and a red square while recording, the usual video shutter.
        if (mode == CameraMode.VIDEO && recording) {
            Box(Modifier.size(28.dp).clip(MaterialTheme.shapes.extraSmall).background(MaterialTheme.colorScheme.primary))
        } else if (mode == CameraMode.VIDEO) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        }
    }
}

@Composable
internal fun RoundControl(
    size: Dp,
    contentDescription: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    // A control under 48 dp keeps its drawn size and gets the rest of the 48 dp target as an outset press area.
    val outset = ((48.dp - size) / 2f).coerceAtLeast(0.dp)
    Box(
        modifier = Modifier
            .pressOutset(
                Modifier
                    .tapHaptic(haptics)
                    .clickable(
                        role = Role.Button,
                        interactionSource = interaction,
                        indication = null,
                        onClick = onClick,
                    ),
                horizontal = outset,
                vertical = outset,
            )
            .size(size)
            .pressFeedback(interaction, enabled = true)
            .focusRing(interaction, CircleShape, MaterialTheme.colorScheme.onSurface)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
