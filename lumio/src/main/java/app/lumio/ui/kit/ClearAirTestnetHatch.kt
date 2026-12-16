package app.lumio.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette

/** The height of the testnet band, from the proposal. */
internal val TESTNET_HATCH_HEIGHT = 24.dp

/** The height the band takes: [TESTNET_HATCH_HEIGHT], or one line of its text and its 2 dp padding when the text is set larger. */
@Composable
internal fun testnetHatchHeight(): Dp = maxOf(TESTNET_HATCH_HEIGHT, with(LocalDensity.current) { 12.sp.toDp() } + 4.dp)

/** The test tag of the testnet band, so a screen test can find it. */
const val TESTNET_HATCH_TAG = "testnet-hatch"

/** The mock's hatch: stripes 5 dp wide, one every 10 dp across the stripes, at 45 degrees. */
private val HATCH_STRIPE = 5.dp
private val HATCH_PERIOD = 10.dp

/**
 * The testnet band: diagonal hatch lines across the full width, with [text] set over them in small mono capitals. The hatch is a texture, not
 * another colour, so the band marks a test side without a colour signal.
 */
@Composable
fun ClearAirTestnetHatch(text: String, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = TESTNET_HATCH_HEIGHT)
            .testTag(TESTNET_HATCH_TAG)
            .clipToBounds()
            .drawBehind { drawHatch(palette.testHatch) },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = ClearAirType.address.copy(fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.em),
            color = palette.ink2,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter, vertical = 2.dp),
        )
    }
}

/** Stripes at 45 degrees, from the bottom left to the top right. The band clips the ends that run past its edges. */
private fun DrawScope.drawHatch(color: Color) {
    val step = HATCH_PERIOD.toPx() * SQRT2
    val stroke = HATCH_STRIPE.toPx()
    var x = -size.height
    while (x < size.width) {
        drawLine(color = color, start = Offset(x, size.height), end = Offset(x + size.height, 0f), strokeWidth = stroke)
        x += step
    }
}

private const val SQRT2 = 1.4142135f
