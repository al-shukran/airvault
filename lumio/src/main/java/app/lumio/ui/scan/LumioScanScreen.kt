package app.lumio.ui.scan

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.lensly.ui.camera.FrameSource
import app.lensly.ui.camera.hasCameraPermission
import app.lensly.ui.camera.openAppSettings
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.navigation.PickerStop
import app.lensly.ui.qr.QrScanner
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalClearAirPalette
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.LumenMotion
import app.lumio.ui.firstrun.PageBody
import app.lumio.ui.firstrun.PageSmall
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.rememberLumioHaptics

/** The corner radius of the viewfinder, the ring's width, and the gap between the ring and the camera (section 2.1). */
private val VIEWFINDER_RADIUS = 28.dp
private val RING_WIDTH = 3.dp
private val RING_GAP = 6.dp

/** The height of the viewfinder of a pairing code, as the Clear Air mock draws it (I10). */
private val SCAN_FRAME_HEIGHT = 300.dp

/** The corner brackets: how far they sit inside the viewfinder, how long each arm is, and their stroke. */
private val BRACKET_INSET = 16.dp
private val BRACKET_ARM = 22.dp
private val BRACKET_WIDTH = 3.dp

/** One breath of the corner brackets, in milliseconds: they fade between [BREATH_FLOOR] and full (section 2.1). */
private const val BREATH_MS = 1600
private const val BREATH_FLOOR = 0.45f

/** The check that closes a completed code. */
private val CHECK_SIZE = 56.dp

/** A tick is at least this far from the last one, in milliseconds (section 3.5). */
private const val TICK_GAP_MS = 80L

/**
 * The scan of a code (section 2.1): [title] in the shell, the live camera in a rounded viewfinder, and [statusText] under it. There is no button: back
 * cancels. [progress] is how much of an animated code is in, as a fraction, or null for a single code. The ring hugs the viewfinder and springs to
 * each new part, with a tick per part. [complete] closes the ring, shows a check and gives the success haptic.
 *
 * The Camera Denied note takes the camera's place and blanks [statusText], which can be the reason the last code was refused. So when the note takes
 * over, [onStatusHidden] is called and the caller puts its scan hint back: the scan never holds a refusal it does not show, and a refusal does not come
 * back about a code that is no longer being scanned once the camera is allowed again (issue #3084).
 *
 * [frameSource] is passed to [QrScanner]. Leave it null on a device, where the camera feeds the scanner. A test passes its own source of frames.
 */
@Composable
fun LumioScanScreen(
    title: String,
    progress: Float?,
    statusText: String,
    onText: (String) -> Unit,
    onCancel: () -> Unit,
    onStatusHidden: () -> Unit,
    modifier: Modifier = Modifier,
    complete: Boolean = false,
    frameSource: FrameSource? = null,
) {
    val camera = rememberCameraAccess(frameSource)
    val context = LocalContext.current
    val denied = camera.refused && !camera.granted
    LaunchedEffect(denied) { if (denied) onStatusHidden() }
    LumioScanFrame(
        title = title,
        progress = progress,
        // The camera's hint says what to point it at. While the camera is refused, the note says what is needed instead.
        statusText = if (denied) "" else statusText,
        complete = complete,
        onCancel = onCancel,
        modifier = modifier,
    ) { viewport ->
        when {
            camera.granted -> QrScanner(onText = onText, modifier = viewport, frameSource = frameSource)
            camera.refused -> CameraDeniedNote(onOpenSettings = { context.openAppSettings() }, modifier = viewport)
        }
    }
}

/** Whether the camera may be used: [granted] once the owner allowed it, and [refused] once the owner said no. */
class CameraAccess(val granted: Boolean, val refused: Boolean)

/**
 * Asks for the camera when a scanner is shown, and reads the answer again each time the app comes back from Settings. A test's own [frameSource]
 * needs no camera.
 *
 * The scanner itself is a Lumio screen, so the chosen Auto-Lock time runs while it is shown. Only the camera permission prompt, an outside launch,
 * holds the idle lock, from the ask until the answer or until the scanner goes (#3656).
 */
@Composable
fun rememberCameraAccess(frameSource: FrameSource? = null): CameraAccess {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(frameSource != null || context.hasCameraPermission()) }
    var refused by rememberSaveable { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { answer ->
        if (asking) {
            asking = false
            PickerStop.release()
        }
        granted = answer
        refused = !answer
    }
    DisposableEffect(Unit) {
        onDispose { if (asking) PickerStop.release() }
    }
    LaunchedEffect(Unit) {
        if (!granted) {
            PickerStop.hold()
            asking = true
            askCamera.launch(Manifest.permission.CAMERA)
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = frameSource != null || context.hasCameraPermission()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return CameraAccess(granted = granted, refused = refused)
}

/** The Camera Denied words wherever the camera reads any code. Pairing names the code it reads, Lensly's, instead. */
const val CAMERA_DENIED_TEXT = "Lumio needs the camera to read codes. Nothing is recorded."

/**
 * The Camera Denied state (K6): a dashed note in place of the viewfinder, in its exact place and size, so the page does not move when the owner
 * allows the camera and the scan starts by itself. It is the mock's camera mark, the words and the way to Settings, on the sunk surface. With
 * [onOpenSettings] the note carries Open Settings, because the system does not ask a second time. A page that keeps that capsule at its foot, as the
 * mock's pairing page does, passes null.
 */
@Composable
fun CameraDeniedNote(
    onOpenSettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
    text: String = CAMERA_DENIED_TEXT,
    textWidth: Dp = DENIED_TEXT_WIDTH,
) {
    val palette = LocalClearAirPalette.current
    Column(
        modifier = modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .clip(RoundedCornerShape(DENIED_RADIUS))
            .background(palette.raised)
            .drawBehind {
                val width = DENIED_DASH_WIDTH.toPx()
                drawRoundRect(
                    color = palette.ink3,
                    topLeft = Offset(width / 2, width / 2),
                    size = Size(size.width - width, size.height - width),
                    cornerRadius = CornerRadius(DENIED_RADIUS.toPx()),
                    style = Stroke(
                        width = width,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(DENIED_DASH_ON.toPx(), DENIED_DASH_OFF.toPx())),
                    ),
                )
            }
            .padding(DENIED_PADDING),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ClearAirIcon(glyph = ClearAirGlyph.CAMERA_OFF, color = palette.ink2, size = DENIED_ICON)
        Spacer(Modifier.height(DENIED_GAP))
        Text(
            text = text,
            modifier = Modifier.widthIn(max = textWidth),
            style = PageBody,
            color = palette.ink,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(DENIED_GAP))
        Text(
            text = "Allow Camera in Settings, then come back here.",
            style = PageSmall,
            color = palette.ink2,
            textAlign = TextAlign.Center,
        )
        if (onOpenSettings != null) {
            Spacer(Modifier.height(ClearAirSpacing.md))
            ClearAirPrimaryButton(text = "Open Settings", onClick = onOpenSettings)
        }
    }
}

/** The dashes of the Camera Denied frame: the stroke, and the length of each dash and of the gap after it, as the approved Pair frame p2-35 draws them. */
internal val DENIED_DASH_WIDTH = 1.dp
internal val DENIED_DASH_ON = 2.5.dp
internal val DENIED_DASH_OFF = 2.5.dp

/** The note's corner radius, 2 dp under the viewfinder's, as the mock draws it. */
private val DENIED_RADIUS = 26.dp

/** The padding, the camera mark, the gap between the parts and the widest the words run, as the mock draws the note. */
private val DENIED_PADDING = 24.dp
private val DENIED_ICON = 40.dp
private val DENIED_GAP = 12.dp
private val DENIED_TEXT_WIDTH = 250.dp

/**
 * The scan layout around a viewport: the shell, the ring, the check and the status line. [LumioScanScreen] puts the live scanner in [viewport]. The
 * screenshot tests put a placeholder there, because a camera feed cannot be rendered off the device.
 */
@Composable
fun LumioScanFrame(
    title: String,
    progress: Float?,
    statusText: String,
    complete: Boolean,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    viewport: @Composable (Modifier) -> Unit,
) {
    LenslyScreen(title = title, modifier = modifier, onBack = onCancel, scrollable = false) {
        ScanViewfinder(progress = progress, complete = complete, viewport = viewport)
        Spacer(Modifier.height(LenslySpacing.md))
        Text(
            text = statusText,
            style = ClearAirType.body,
            color = LocalClearAirPalette.current.ink2,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(LenslySpacing.md))
    }
}

/**
 * The viewfinder of a scan, [SCAN_FRAME_HEIGHT] tall: the camera in [viewport], the corner brackets, the ring and the check. A tick sounds for each new
 * part of [progress], and the success haptic when the code is [complete].
 */
@Composable
fun ScanViewfinder(progress: Float?, complete: Boolean, modifier: Modifier = Modifier, viewport: @Composable (Modifier) -> Unit) {
    ScanFeedback(progress = progress, complete = complete)
    Box(modifier = modifier.fillMaxWidth().height(SCAN_FRAME_HEIGHT)) {
        viewport(Modifier.fillMaxSize().padding(RING_GAP).clip(RoundedCornerShape(VIEWFINDER_RADIUS)))
        ViewfinderCorners(modifier = Modifier.fillMaxSize().padding(RING_GAP))
        PerimeterRing(fraction = if (complete) 1f else progress ?: 0f, modifier = Modifier.fillMaxSize())
        CheckMark(visible = complete, modifier = Modifier.align(Alignment.Center))
    }
}

/** The tick for each new part of [progress] and the success haptic for a [complete] code, shared by the viewfinders. */
@Composable
internal fun ScanFeedback(progress: Float?, complete: Boolean) {
    val haptics = rememberLumioHaptics()
    var lastTickMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(progress) {
        if (progress != null && !complete) {
            val now = System.currentTimeMillis()
            if (now - lastTickMs >= TICK_GAP_MS) {
                haptics.tick()
                lastTickMs = now
            }
        }
    }
    LaunchedEffect(complete) {
        if (complete) haptics.success()
    }
}

/** The height of a viewfinder: the frame of the scan, whichever art it wears. */
internal val ViewfinderHeight get() = SCAN_FRAME_HEIGHT

/**
 * The ring that hugs the viewfinder: a faint track all the way round, and the arc of the code that has been read. The arc springs to each new part
 * (section 3.1). It is read in the draw phase, so a new part redraws the ring without a recomposition.
 */
@Composable
private fun PerimeterRing(fraction: Float, modifier: Modifier) {
    val arc by animateFloatAsState(targetValue = fraction.coerceIn(0f, 1f), animationSpec = LumenMotion.spatial, label = "scan ring")
    val track = LocalClearAirPalette.current.hairline
    val spark = LocalClearAirPalette.current.spark
    Box(
        modifier = modifier.drawWithCache {
            val width = RING_WIDTH.toPx()
            val inset = width / 2f
            val path = Path().apply {
                addRoundRect(
                    RoundRect(
                        Rect(inset, inset, size.width - inset, size.height - inset),
                        CornerRadius((VIEWFINDER_RADIUS + RING_GAP).toPx()),
                    ),
                )
            }
            val measure = PathMeasure().apply { setPath(path, false) }
            val length = measure.length
            val segment = Path()
            val trackStyle = Stroke(width = width)
            val arcStyle = Stroke(width = width, cap = StrokeCap.Round)
            onDrawBehind {
                drawPath(path, track, style = trackStyle)
                if (arc > 0f) {
                    segment.reset()
                    measure.getSegment(0f, length * arc, segment, true)
                    drawPath(segment, spark, style = arcStyle)
                }
            }
        },
    )
}

/**
 * The paper corner brackets inside the viewfinder (section 2.1). They breathe between [BREATH_FLOOR] and full while the scan runs, and stay full under
 * reduced motion. The alpha is read in the draw phase, so a breath redraws the brackets without a recomposition.
 */
@Composable
private fun ViewfinderCorners(modifier: Modifier) {
    val paper = LocalClearAirPalette.current.paper
    val breath: State<Float>? = if (LocalReducedMotion.current) {
        null
    } else {
        rememberInfiniteTransition(label = "viewfinder corners").animateFloat(
            initialValue = BREATH_FLOOR,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(BREATH_MS), RepeatMode.Reverse),
            label = "corner breath",
        )
    }
    Box(
        modifier = modifier.drawWithCache {
            val inset = BRACKET_INSET.toPx()
            val arm = BRACKET_ARM.toPx()
            val right = size.width - inset
            val bottom = size.height - inset
            val brackets = Path().apply {
                moveTo(inset, inset + arm)
                lineTo(inset, inset)
                lineTo(inset + arm, inset)
                moveTo(right - arm, inset)
                lineTo(right, inset)
                lineTo(right, inset + arm)
                moveTo(right, bottom - arm)
                lineTo(right, bottom)
                lineTo(right - arm, bottom)
                moveTo(inset + arm, bottom)
                lineTo(inset, bottom)
                lineTo(inset, bottom - arm)
            }
            val style = Stroke(width = BRACKET_WIDTH.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            onDrawBehind {
                drawPath(brackets, paper.copy(alpha = breath?.value ?: 1f), style = style)
            }
        },
    )
}

/** The check that closes a completed code. It pops in on the bouncy spring, and fades when the screen leaves. */
@Composable
internal fun BoxScope.CheckMark(visible: Boolean, modifier: Modifier) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = scaleIn(LumenMotion.bouncy, initialScale = 0.6f) + fadeIn(LumenMotion.effects),
        exit = fadeOut(LumenMotion.effects),
    ) {
        ClearAirIcon(glyph = ClearAirGlyph.CHECK, color = LocalClearAirPalette.current.spark, size = CHECK_SIZE)
    }
}
