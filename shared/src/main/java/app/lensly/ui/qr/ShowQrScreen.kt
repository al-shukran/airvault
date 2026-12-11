package app.lensly.ui.qr

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.lenslyClearPalette

/**
 * Show screen: the [title] in the top bar, a [subtitle] line that says what to do with the code, the animated QR code at
 * full width, and a Done capsule. [parts] is one UR fragment per frame; a single part shows a still code. [subtitleLeading],
 * when set, sits before the subtitle, for example the Ethereum logo on a pairing screen. [onBack], when set, adds a back
 * arrow to the top bar. [details], when set, sits under the code, for example the text of an address. [keepCase]
 * encodes the parts as written, for a payload whose letter case matters.
 */
@Composable
fun ShowQrScreen(
    title: String,
    subtitle: String,
    parts: List<String>,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    subtitleLeading: (@Composable () -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    details: (@Composable () -> Unit)? = null,
    keepCase: Boolean = false,
) {
    LenslyClearTheme {
        LenslyScreen(
            title = title,
            modifier = modifier,
            onBack = onBack,
            scrollable = false,
            bottomAction = {
                PillButton(
                    text = "Done",
                    onClick = onDone,
                    accent = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        ) {
            Spacer(Modifier.height(ClearAirSpacing.xxs))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                subtitleLeading?.let { leading ->
                    leading()
                    Spacer(Modifier.width(ClearAirSpacing.xs))
                }
                Text(
                    text = subtitle,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium.fullLine(),
                    color = lenslyClearPalette().ink2,
                )
            }
            Spacer(Modifier.weight(1f))
            // The card sits 16 dp from the screen edges, 4 dp outside the page gutter.
            AnimatedQr(parts = parts, modifier = Modifier.fillMaxWidth().outsetBy(ClearAirSpacing.xxs), keepCase = keepCase)
            details?.let { show ->
                Spacer(Modifier.height(ClearAirSpacing.md))
                show()
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

/** Widens a layout by [by] on each side, so it reaches past the gutter of the page it sits in. */
private fun Modifier.outsetBy(by: Dp): Modifier = layout { measurable, constraints ->
    val extra = by.roundToPx()
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + 2 * extra, maxWidth = constraints.maxWidth + 2 * extra))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}
