package app.lumio.ui.scan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.ui.camera.FrameSource
import app.lensly.ui.camera.openAppSettings
import app.lensly.ui.qr.DECODE_FAILED_TEXT
import app.lensly.ui.qr.QrScanner
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.rememberLumioHaptics

/** How far a reply has been read: [received] of its [expected] parts. */
data class ReplyReading(val received: Int, val expected: Int)

/**
 * The camera card of the reply scan, as the Send mock draws it: a dark card with the live camera, four paper corner brackets, the words that say how many
 * parts are read, and a bar with a segment per part that fills amber, with a tick, as each one is read. While the scanner cannot read, those words say so.
 * While the camera is refused, the Camera Denied note takes the card's place. With [onStartAgain], the scan read a code that is not part of the reply
 * being read: under the card, 12 dp down, a card says so above Start Scan Again (issue #3695). The Camera Denied note shows neither, as no scan runs.
 * [frameSource] is for tests, which pass their own frames.
 */
@Composable
fun ReplyScanCard(
    reading: ReplyReading?,
    onText: (String) -> Unit,
    modifier: Modifier = Modifier,
    onStartAgain: (() -> Unit)? = null,
    frameSource: FrameSource? = null,
    compact: Boolean = false,
) {
    val camera = rememberCameraAccess(frameSource)
    val context = LocalContext.current
    val haptics = rememberLumioHaptics()
    LaunchedEffect(reading?.received) {
        if (reading != null) haptics.tick()
    }
    if (camera.refused && !camera.granted) {
        // The note takes the card's size, so a compact page keeps the words under it in view at a large font (#4247).
        val size = if (compact) Modifier.size(COMPACT_WIDTH, COMPACT_HEIGHT) else Modifier.fillMaxWidth().height(CARD_HEIGHT)
        Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            CameraDeniedNote(onOpenSettings = { context.openAppSettings() }, modifier = size)
        }
        return
    }
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        val size = if (compact) Modifier.size(COMPACT_WIDTH, COMPACT_HEIGHT) else Modifier.fillMaxWidth().height(CARD_HEIGHT)
        CameraCard(reading = reading, onText = onText, granted = camera.granted, frameSource = frameSource, size = size, brackets = if (compact) COMPACT_BRACKETS else 1f)
        onStartAgain?.let {
            Spacer(Modifier.height(12.dp))
            NotPartOfRequest(onStartAgain = it)
        }
    }
}

/** The dark card with the live camera, the brackets, the words that say how many parts are read, and the part bar. */
@Composable
private fun CameraCard(reading: ReplyReading?, onText: (String) -> Unit, granted: Boolean, frameSource: FrameSource?, size: Modifier, brackets: Float) {
    val palette = LocalClearAirPalette.current
    var unreadable by remember { mutableStateOf(false) }
    Box(
        modifier = size
            .clip(RoundedCornerShape(CARD_CORNER))
            .drawBehind { drawCameraBackdrop() },
    ) {
        if (granted) QrScanner(onText = onText, modifier = Modifier.fillMaxSize(), frameSource = frameSource, viewfinder = false, onDecodeFailed = { unreadable = it })
        Box(
            modifier = Modifier.fillMaxSize().drawBehind {
                drawCameraScrim()
                // The brackets are those of a card 1/[brackets] times this size, drawn at [brackets] of their size.
                scale(brackets, pivot = Offset.Zero) {
                    inset(right = this.size.width * (1 - 1 / brackets), bottom = this.size.height * (1 - 1 / brackets), left = 0f, top = 0f) {
                        drawCameraBrackets(palette.paper)
                    }
                }
            },
        )
        val caption = if (unreadable) DECODE_FAILED_TEXT else reading?.let { "Reading Lensly's reply · ${it.received} of ${it.expected}" }
        caption?.let {
            Text(
                text = it,
                style = ClearAirType.time,
                color = palette.paper.copy(alpha = CAPTION_ALPHA),
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 30.dp).semantics { if (unreadable) liveRegion = LiveRegionMode.Polite },
            )
        }
        reading?.let {
            Row(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                repeat(it.expected) { part ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (part < it.received) palette.spark else palette.paper.copy(alpha = TRACK_ALPHA)),
                    )
                }
            }
        }
    }
}

private val CARD_HEIGHT = 316.dp

/** The card of a compact scan page, a site's reply at a large font, so that the words under it show without a scroll (#3889). */
private val COMPACT_WIDTH = 196.dp
private val COMPACT_HEIGHT = 166.dp
private const val COMPACT_BRACKETS = 0.6f
private val CARD_CORNER = 26.dp
private const val CAPTION_ALPHA = 0.85f
private const val TRACK_ALPHA = 0.22f
