package app.lensly.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import app.lensly.ui.theme.ClearAirPalette
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.LocalLumenPalette
import app.lensly.ui.theme.LocalUppercaseLabels
import app.lensly.ui.theme.fullLine

/** Severity of an [InlineBanner]. Each tone has its own icon and colour. */
enum class BannerTone { Info, Warning, Error }

/**
 * Inline message for a form or section: a tinted strip with a tone icon, an optional [title] and the [message]. It is a
 * polite live region, so TalkBack announces it when it appears.
 *
 * Under LenslyClearTheme it is the note of the 2026-12-11 Lensly look: no edge, 16 dp corners, 12 and 14 dp of padding, an outline icon, and a
 * fill of the tone at 16% over the page (amber for a warning, the refusal colour for an error) or the raised fill for information. [large] sets
 * the message in the body size instead of the small one, as the refusal note does.
 */
@Composable
fun InlineBanner(
    message: String,
    tone: BannerTone,
    modifier: Modifier = Modifier,
    title: String? = null,
    large: Boolean = false,
) {
    val clear = LocalLenslyClearPalette.current
    if (clear != null) {
        ClearNote(message, tone, modifier, title, clear, large)
        return
    }
    val colors = MaterialTheme.colorScheme
    val color = when (tone) {
        BannerTone.Info -> colors.onSurface
        BannerTone.Warning -> LocalLumenPalette.current.warning
        BannerTone.Error -> colors.error
    }
    val shape = MaterialTheme.shapes.medium
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.5f), shape)
            .padding(LenslySpacing.sm)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = tone.icon(),
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(20.dp),
        )
        Column(
            modifier = Modifier.padding(start = LenslySpacing.xs),
            verticalArrangement = Arrangement.spacedBy(LenslySpacing.xxs),
        ) {
            if (title != null) {
                Text(
                    text = if (LocalUppercaseLabels.current) title.uppercase() else title,
                    style = MaterialTheme.typography.labelMedium,
                    color = color,
                )
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** The share of a note's tone in its fill, over the page colour. */
private const val NOTE_WASH = 0.16f

/** The size of a note's icon. */
private val ICON_SIZE = 18.dp

@Composable
private fun ClearNote(message: String, tone: BannerTone, modifier: Modifier, title: String?, palette: ClearAirPalette, large: Boolean) {
    val accent = when (tone) {
        BannerTone.Info -> palette.ink2
        BannerTone.Warning -> palette.sparkText
        BannerTone.Error -> palette.rose
    }
    val wash = when (tone) {
        BannerTone.Info -> palette.raised
        BannerTone.Warning -> palette.spark.copy(alpha = NOTE_WASH).compositeOver(palette.background)
        BannerTone.Error -> palette.rose.copy(alpha = NOTE_WASH).compositeOver(palette.background)
    }
    val icon = when (tone) {
        BannerTone.Info -> KitIcons.Info
        BannerTone.Warning -> KitIcons.Warning
        BannerTone.Error -> KitIcons.Cross
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(wash)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // The icon's centre is the centre of the first line, which the first text reports once it is laid out, at every text size.
        var firstLineCentre by remember { mutableFloatStateOf(0f) }
        val reportFirstLine = { layout: TextLayoutResult -> firstLineCentre = (layout.getLineTop(0) + layout.getLineBottom(0)) / 2f }
        val iconHalf = with(LocalDensity.current) { ICON_SIZE.toPx() / 2f }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.offset { IntOffset(0, (firstLineCentre - iconHalf).roundToInt()) }.size(ICON_SIZE),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LenslySpacing.xxs)) {
            if (title != null) {
                Text(text = title, style = ClearAirType.rowTitle.fullLine(), color = if (tone == BannerTone.Info) palette.ink else accent, onTextLayout = reportFirstLine)
            }
            Text(text = message, style = (if (large) ClearAirType.body else ClearAirType.small).fullLine(), color = palette.ink, onTextLayout = if (title == null) reportFirstLine else { _ -> })
        }
    }
}

private fun BannerTone.icon(): ImageVector = when (this) {
    BannerTone.Info -> Icons.Filled.Info
    BannerTone.Warning -> Icons.Filled.Warning
    BannerTone.Error -> Icons.Filled.Close
}
