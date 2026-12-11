package app.lensly.ui.qr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lensly.ui.camera.FrameSource
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.ScanFrame as KitScanFrame
import app.lensly.ui.navigation.PickerStop
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.lenslyClearPalette
import kotlin.math.roundToInt

/**
 * Scan screen: the title, the live [QrScanner] in a rounded viewport, an optional progress readout for multi-part UR
 * payloads, a status note, and a Cancel capsule pinned at the bottom.
 *
 * [progress] is a fraction from 0 to 1, or null when the payload is a single code. [statusText] is free text, such as
 * the hint, the last decoded payload, or why a code was not accepted. It is announced to TalkBack when it changes.
 *
 * [frameSource] is passed to [QrScanner]. Leave it null on a device: the camera feeds the scanner, and the permission
 * gate is unchanged. A test passes its own source of generated frames instead. [signing] is the scan of a sign request, which has its own
 * gap under the viewport and an ink Cancel.
 */
@Composable
fun ScanScreen(
    title: String,
    progress: Float?,
    statusText: String,
    onText: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    frameSource: FrameSource? = null,
    signing: Boolean = false,
) {
    // The camera is a launch of its own: while the scanner is shown, a policy that keeps own launches unlocked waits on the idle lock.
    DisposableEffect(Unit) {
        PickerStop.hold()
        onDispose { PickerStop.release() }
    }
    ScanFrame(
        title = title,
        progress = progress,
        statusText = statusText,
        onCancel = onCancel,
        modifier = modifier,
        signing = signing,
    ) { viewportModifier ->
        QrScanner(onText = onText, modifier = viewportModifier, frameSource = frameSource)
    }
}

/**
 * The scan layout around a viewport. [ScanScreen] puts the live scanner in it. The screenshot tests put a placeholder
 * in it, because a camera feed cannot be rendered off the device.
 */
@Composable
fun ScanFrame(
    title: String,
    progress: Float?,
    statusText: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    signing: Boolean = false,
    viewport: @Composable (Modifier) -> Unit,
) {
    LenslyClearTheme {
        LenslyScreen(
            title = title,
            modifier = modifier,
            scrollable = false,
            bottomAction = {
                PillButton(
                    text = "Cancel",
                    onClick = onCancel,
                    accent = signing,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        ) {
            // The approved look: 4 dp under the top bar and a black viewport with 24 dp corners. The signing scan has 16 dp before the progress or the status note and an ink Cancel; the Address Book scan has 12 dp and the tonal one.
            Spacer(Modifier.height(ClearAirSpacing.xxs))
            KitScanFrame(modifier = Modifier.fillMaxWidth().weight(1f)) { viewport(Modifier.fillMaxSize()) }
            Spacer(Modifier.height(if (signing) ClearAirSpacing.md else ClearAirSpacing.sm))
            if (progress != null) {
                ScanProgress(progress = progress)
                Spacer(Modifier.height(ClearAirSpacing.sm))
            }
            InlineBanner(message = statusText, tone = BannerTone.Info)
        }
    }
}

/** The progress of a multi-part request: the label and the percentage above a 6 dp bar, ink over the raised fill. It reports its fraction to accessibility services. */
@Composable
private fun ScanProgress(progress: Float) {
    val palette = lenslyClearPalette()
    val fraction = progress.coerceIn(0f, 1f)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = "Scanning", style = ClearAirType.label.fullLine(), color = palette.ink2)
            Text(text = "${(fraction * 100).roundToInt()}%", style = ClearAirType.label.fullLine(), color = palette.ink2)
        }
        Spacer(Modifier.height(ClearAirSpacing.xs))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(palette.raised)
                .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) },
        ) {
            Box(Modifier.fillMaxWidth(fraction).height(6.dp).background(palette.ink))
        }
    }
}
