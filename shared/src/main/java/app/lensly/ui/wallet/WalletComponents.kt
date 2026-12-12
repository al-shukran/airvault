package app.lensly.ui.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.pressFeedback
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.LocalLumenPalette
import app.lensly.ui.theme.LocalMonoFamily
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.labelCase

private const val DISABLED_ALPHA = 0.4f
private val ERROR_HEIGHT = 24.dp

/** Visual role of a [WalletPill]. Primary is the single white call to action. */
enum class WalletPillStyle { Primary, Secondary, Outline, Accent }

/** Height and type scale of a [WalletPill]. */
enum class WalletPillSize { Compact, Regular, Large }

/**
 * Fully rounded button used across the wallet flow. The label is uppercased. A disabled pill keeps its
 * place in the layout but ignores taps.
 */
@Composable
fun WalletPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: WalletPillStyle = WalletPillStyle.Secondary,
    size: WalletPillSize = WalletPillSize.Regular,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(percent = 50)
    val background: Color = when (style) {
        WalletPillStyle.Primary -> MaterialTheme.colorScheme.onSurface
        WalletPillStyle.Secondary -> colors.surfaceVariant
        WalletPillStyle.Accent -> colors.primary
        WalletPillStyle.Outline -> Color.Transparent
    }
    val labelColor: Color = if (style == WalletPillStyle.Primary) MaterialTheme.colorScheme.background else colors.onSurface
    val height: Dp = when (size) {
        WalletPillSize.Compact -> 40.dp
        WalletPillSize.Regular -> 56.dp
        WalletPillSize.Large -> 88.dp
    }
    val horizontal: Dp = when (size) {
        WalletPillSize.Compact -> 10.dp
        WalletPillSize.Regular -> 24.dp
        WalletPillSize.Large -> 32.dp
    }
    val textStyle = when (size) {
        WalletPillSize.Compact -> MaterialTheme.typography.labelSmall
        WalletPillSize.Regular -> MaterialTheme.typography.labelLarge
        WalletPillSize.Large -> MaterialTheme.typography.titleMedium
    }
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            // A label too wide for one line wraps onto a second, and the pill grows to hold it (#3524).
            .heightIn(min = height)
            // Disabled dimming is the alpha below, so press feedback never dims a second time.
            .pressFeedback(interaction, enabled = true)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .clip(shape)
            .background(background, shape)
            .then(
                if (style == WalletPillStyle.Outline) Modifier.border(1.dp, colors.outline, shape)
                else Modifier,
            )
            .tapHaptic(haptics, enabled)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = horizontal, vertical = LenslySpacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = labelCase(text),
            style = textStyle,
            color = labelColor,
        )
    }
}

/**
 * Page frame for every wallet screen, laid out as LenslyScreen lays out its pages: safe-drawing insets, then the [topBar] on the full
 * width, pinned above the content. The content and the [footer] sit inside the page gutter, and the [footer] sits under the content.
 * With [scrollable] the content scrolls when it is taller than the space left, so it still fits a 720x1600 screen. Without it the
 * content takes the remaining height, which lets children use `Modifier.weight`.
 */
@Composable
fun WalletScaffold(
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    topBar: @Composable () -> Unit = {},
    footer: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        topBar()
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = WALLET_GUTTER),
            content = content,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = WALLET_GUTTER),
            content = footer,
        )
    }
}

/** Horizontal page gutter, matching the gate screens. */
val WALLET_GUTTER = 16.dp

/**
 * Small muted label above a headline, such as "SEED CEREMONY". A label that may be long can be cut with [maxLines] and
 * [overflow]. Under LenslyClearTheme it is the eyebrow of the 2026-12-11 Lensly look, in the secondary ink.
 */
@Composable
fun WalletEyebrow(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val clear = LocalLenslyClearPalette.current != null
    Text(
        text = text.uppercase(),
        modifier = modifier,
        style = if (clear) ClearAirType.eyebrow else MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines,
        overflow = overflow,
    )
}

/** Outlined warning chip in the warning amber. Use it for risks that must not be missed. */
@Composable
fun WalletWarningChip(text: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(percent = 50)
    // Under LenslyClearTheme the chip is the label role with 10 x 2 dp padding.
    val clear = LocalLenslyClearPalette.current != null
    Box(
        modifier = modifier
            .border(1.dp, LocalLumenPalette.current.warning, shape)
            .padding(horizontal = if (clear) 10.dp else 12.dp, vertical = if (clear) 2.dp else 6.dp),
    ) {
        Text(
            text = labelCase(text),
            style = if (clear) MaterialTheme.typography.labelMedium.fullLine() else MaterialTheme.typography.labelSmall,
            color = LocalLumenPalette.current.warning,
        )
    }
}

/**
 * One line of accent error text. The slot always takes the same height, so the layout below does not
 * jump when an error appears or clears. Pass null for an empty slot.
 */
@Composable
fun WalletError(message: String?, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(ERROR_HEIGHT),
        contentAlignment = Alignment.Center,
    ) {
        if (message != null) {
            Text(
                text = labelCase(message),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Display text for counters, check words and recent entries. Like [ScreenHeadline], it is shown in uppercase. */
@Composable
fun DisplayText(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 28.sp,
) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        style = TextStyle(fontFamily = MaterialTheme.typography.displaySmall.fontFamily, fontSize = fontSize, letterSpacing = 2.sp),
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The style of a hash line under LenslyClearTheme: the row value role in regular weight, 14/20 in the mono face. */
val ClearHashStyle: TextStyle = ClearAirType.rowValue.copy(fontWeight = FontWeight.Normal).fullLine()

/** A full hash, grouped in fours, four groups to a line, so it can be compared by eye. */
@Composable
fun HashLines(hex: String, modifier: Modifier = Modifier) {
    val clear = LocalLenslyClearPalette.current != null
    Column(modifier = modifier, verticalArrangement = if (clear) Arrangement.spacedBy(4.dp) else Arrangement.Top) {
        // At large text the approved frames show two groups to a line, so a full hash still fits the page.
        val perLine = if (clear && LocalDensity.current.fontScale >= 1.5f) 2 else 4
        for (line in formatHexLines(hex, perLine)) {
            Text(
                text = line,
                style = if (clear) ClearHashStyle else MaterialTheme.typography.bodyMedium.copy(fontFamily = LocalMonoFamily.current),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
