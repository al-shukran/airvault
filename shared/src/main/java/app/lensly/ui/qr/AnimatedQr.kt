package app.lensly.ui.qr

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.PillChip
import app.lensly.ui.theme.ClearAirPalette
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.fullLine
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.delay

private val CARD_CORNER = 24.dp
/** The card corner of the 2026-12-11 Lensly look. */
private val CLEAR_CARD_CORNER = 16.dp
private val CARD_PADDING = 16.dp
private val CARD_PAPER = Color.White

/** The white disc behind a centre logo, which keeps the modules around the logo clear. */
private val CENTRE_DISC = 52.dp

/** The size [centreLogo] is drawn at. */
private val CENTRE_LOGO = 33.dp

/** The test tag of the disc that holds a centre logo. */
const val CENTRE_LOGO_TAG = "qr-centre-logo"

/**
 * Shows one or more QR codes as a black-on-white card, the layout scanners expect.
 *
 * With more than one part, the parts cycle every [frameMillis] (under reduced motion they hold on the first part) and a "PART 3 OF 12"
 * chip sits under the card. Each part is encoded and rendered once per [parts] value and kept in memory.
 * The screen stays awake while this composable is shown. [keepCase] encodes the parts as written, see
 * [QrMatrix.encode]. [centreLogo], when set, draws a logo on a white disc at the centre of every part, at [CENTRE_LOGO]; the parts
 * then carry error correction H, so the logo hides some modules and the code still scans.
 *
 * Throws [com.google.zxing.WriterException] if a part does not fit in a QR code.
 */
@Composable
fun AnimatedQr(
    parts: List<String>,
    modifier: Modifier = Modifier,
    frameMillis: Long = 200,
    keepCase: Boolean = false,
    centreLogo: (@Composable (logoSize: Dp) -> Unit)? = null,
) {
    val frames: List<ImageBitmap> = remember(parts, keepCase, centreLogo != null) {
        val level = if (centreLogo != null) ErrorCorrectionLevel.H else ErrorCorrectionLevel.L
        parts.map { part -> QrMatrix.toPixels(QrMatrix.encode(part, keepCase, level)).toImageBitmap() }
    }
    var index by remember(parts) { mutableIntStateOf(0) }
    val reduced = LocalReducedMotion.current

    // Under reduced motion the parts hold on the first one, so the code does not move.
    LaunchedEffect(parts, frameMillis, reduced) {
        if (parts.size > 1 && !reduced) {
            while (true) {
                delay(frameMillis)
                index = (index + 1) % parts.size
            }
        }
    }

    val view = LocalView.current
    DisposableEffect(view) {
        val wasOn = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = wasOn }
    }

    val clear = LocalLenslyClearPalette.current
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(if (clear != null) CLEAR_CARD_CORNER else CARD_CORNER))
                .background(CARD_PAPER)
                .padding(CARD_PADDING),
        ) {
            val frame = frames.getOrNull(index)
            if (frame != null) {
                Image(
                    bitmap = frame,
                    contentDescription = if (frames.size > 1) "QR code in ${frames.size} parts" else "QR code",
                    filterQuality = FilterQuality.None,
                    modifier = Modifier.fillMaxSize(),
                )
                centreLogo?.let { logo ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(CENTRE_DISC)
                            .testTag(CENTRE_LOGO_TAG)
                            .clip(CircleShape)
                            .background(CARD_PAPER),
                        contentAlignment = Alignment.Center,
                    ) {
                        logo(CENTRE_LOGO)
                    }
                }
            }
        }
        if (frames.size > 1) {
            Spacer(Modifier.height(if (clear != null) 16.dp else 12.dp))
            val label = "Part ${index + 1} of ${frames.size}"
            if (clear != null) PartChip(label, clear) else PillChip(text = label)
        }
    }
}

/** The part chip of the 2026-12-11 Lensly look: a hairline outline, 6 dp above and below and 12 dp at the sides, the label style in ink. */
@Composable
internal fun PartChip(text: String, palette: ClearAirPalette, modifier: Modifier = Modifier) {
    Box(modifier = modifier.border(1.dp, palette.hairline, CircleShape).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(text = text, style = ClearAirType.label.fullLine(), color = palette.ink)
    }
}

private fun QrPixels.toImageBitmap(): ImageBitmap =
    Bitmap.createBitmap(argb, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
