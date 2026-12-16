package app.lensly.ui.camera

import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.ClearAirType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.layout
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import java.util.Locale


/** The room the bottom controls take under LenslyClearTheme, and where in the rest the zoom level sits. */
private val PAD_CONTROLS_HEIGHT = 150.dp
private const val PAD_LEVEL_AT = 0.55f

/** The lowest and highest zoom the practice surface simulates. */
private const val PAD_MIN_ZOOM = 1f
private const val PAD_MAX_ZOOM = 5f

/**
 * The practice surface for one entry gesture: the camera's layout with no camera behind it. It runs the same gesture code as
 * the camera, and [onPerformed] runs once, when the gesture completes here. The pinch zoom is simulated, and its level is
 * shown, so the owner can find the target level while practising. The camera itself shows no level.
 */
@Composable
fun EntryGesturePad(
    gesture: EntryGesture,
    onPerformed: () -> Unit,
    onShutterClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val slopPx = LocalViewConfiguration.current.touchSlop
    val swipePx = with(LocalDensity.current) { ENTRY_SWIPE_DISTANCE.toPx() }
    val touch = remember(slopPx, swipePx) { EntryTouch(slopPx, swipePx) }
    SideEffect { touch.select(gesture) }
    val currentOnPerformed by rememberUpdatedState(onPerformed)
    var zoom by remember { mutableFloatStateOf(1f) }
    var performed by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(CameraMode.PHOTO) }
    // The gesture and the screen-reader action Camera options both complete the practice, and only the first counts.
    val performOnce: () -> Unit = {
        if (!performed) {
            performed = true
            currentOnPerformed()
        }
    }
    // The pinch and the screen-reader actions Zoom in and Zoom out change the simulated zoom the same way.
    val zoomBy: (Float) -> Unit = { scale -> zoom = (zoom * scale).coerceIn(PAD_MIN_ZOOM, PAD_MAX_ZOOM) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onGloballyPositioned { touch.root = it }
            .pointerInput(touch) {
                detectEntryGestures(
                    touch = touch,
                    zoomRatio = { zoom },
                    onFocus = {},
                    onZoom = zoomBy,
                    onHiddenEntry = performOnce,
                )
            },
    ) {
        ViewfinderOverlay(
            flashAvailable = false,
            keepFlashHeight = true,
            flashOn = false,
            onToggleFlash = {},
            showCaptureFailure = false,
            onOpenGallery = {},
            galleryEnabled = gesture == EntryGesture.THUMBNAIL_HOLD_SWIPE,
            mode = mode,
            onModeChange = { mode = it },
            onShutter = { touch.onShutterClick(onShutterClick) },
            onFlip = { touch.onModeSwitch(SystemClock.uptimeMillis()) },
            modifier = Modifier.fillMaxSize(),
            viewfinderModifier = Modifier.viewfinderSemantics(
                zoom = zoom,
                zoomRange = PAD_MIN_ZOOM..PAD_MAX_ZOOM,
                onZoomBy = zoomBy,
                onCameraOptions = performOnce,
            ),
            onViewfinderBounds = { touch.viewfinder = it },
            onControlPlaced = { region, coords -> touch.placeControl(region, coords) },
        )
        val clear = LocalLenslyClearPalette.current != null
        Text(
            text = String.format(Locale.US, "%.1fx", zoom),
            style = if (clear) ClearAirType.label.fullLine() else MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = if (clear) {
                // The approved Lensly look puts the level at 55% of the viewfinder, which is the pad above its bottom controls.
                Modifier.align(Alignment.TopCenter).layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    val region = (constraints.maxHeight - PAD_CONTROLS_HEIGHT.roundToPx()).coerceAtLeast(0)
                    layout(placeable.width, placeable.height) { placeable.place(0, (region * PAD_LEVEL_AT).toInt()) }
                }
            } else {
                Modifier.align(Alignment.Center)
            },
        )
    }
}
