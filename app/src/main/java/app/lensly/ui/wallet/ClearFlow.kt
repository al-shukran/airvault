package app.lensly.ui.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.LenslyCheckbox
import app.lensly.ui.components.pressOutset
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.lenslyClearPalette
import app.lensly.ui.theme.fullLine

// The parts the recovery, restore, passphrase, name and key pages share in the Lensly look approved on 2026-12-11 (#3506). Each is drawn only
// under LenslyClearTheme, which the pages put around themselves until the vault takes the theme as a whole.

/** The small capital label above a title, such as "WORD 6 OF 24". */
@Composable
internal fun FlowEyebrow(text: String, modifier: Modifier = Modifier, color: Color = lenslyClearPalette().ink2) {
    Text(text = text.uppercase(), modifier = modifier, style = ClearAirType.eyebrow.fullLine(), color = color)
}

/** The question or name of a page, in the top title role. */
@Composable
internal fun FlowTitle(text: String, modifier: Modifier = Modifier) {
    Text(text = text, modifier = modifier, style = ClearAirType.titleXL.fullLine(), color = lenslyClearPalette().ink)
}

/** Running text of a page, in the ink colour. */
@Composable
internal fun FlowBody(text: String, modifier: Modifier = Modifier) {
    Text(text = text, modifier = modifier, style = ClearAirType.body.fullLine(), color = lenslyClearPalette().ink)
}

/** Secondary text of a page. */
@Composable
internal fun FlowSmall(text: String, modifier: Modifier = Modifier, color: Color = lenslyClearPalette().ink2) {
    Text(text = text, modifier = modifier, style = ClearAirType.small.fullLine(), color = color)
}

/**
 * Progress through a flow with a known number of steps: [count] bars of [barHeight] with [gap] between them, the first [filled] in ink and the
 * rest in the hairline colour. TalkBack reads it as "[filled] of [count]".
 */
@Composable
internal fun FlowSteps(count: Int, filled: Int, barHeight: Dp, gap: Dp, modifier: Modifier = Modifier) {
    val palette = lenslyClearPalette()
    Row(
        modifier = modifier.fillMaxWidth().semantics { contentDescription = "$filled of $count" },
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        repeat(count) { index ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(barHeight)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (index < filled) palette.ink else palette.hairline),
            )
        }
    }
}

/** A small hairline capsule button, 40 dp high: Skip, and Reset on the account name page. */
@Composable
internal fun FlowOutlineButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = lenslyClearPalette()
    val shape = RoundedCornerShape(percent = 50)
    val haptics = rememberKeyHaptics()
    Box(
        modifier = modifier
            .pressOutset(Modifier.clip(shape).tapHaptic(haptics).clickable(role = Role.Button, onClick = onClick), horizontal = 4.dp, vertical = 4.dp)
            .heightIn(min = 40.dp)
            .widthIn(min = 40.dp)
            .clip(shape)
            .border(1.dp, palette.hairline, shape)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = ClearAirType.label.fullLine(), color = palette.ink)
    }
}

/** The outline chip that names the kind of a page, such as "EVM": 24 dp high with a hairline edge. */
@Composable
internal fun FlowChip(text: String, modifier: Modifier = Modifier) {
    val palette = lenslyClearPalette()
    Box(
        modifier = modifier
            .heightIn(min = 24.dp)
            .border(1.dp, palette.hairline, RoundedCornerShape(percent = 50))
            .padding(horizontal = 12.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = ClearAirType.label.fullLine(), color = palette.ink)
    }
}

/** A block of the raised colour, 16 dp corners, padded 12 and 14 dp: a value the page shows, such as a key or an address. */
@Composable
internal fun FlowPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(lenslyClearPalette().raised)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        content = content,
    )
}

/**
 * The owner's explicit confirmation of a write-down, with [label] as its text: the kit's checkbox row, which still plays the key haptic on a
 * press.
 */
@Composable
internal fun CopiedCheck(checked: Boolean, onCheckedChange: (Boolean) -> Unit, label: String) {
    val haptics = rememberKeyHaptics()
    LenslyCheckbox(label = label, checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.tapHaptic(haptics))
}

/** The width of the widest of [texts] in [style] at the current text size, measured once for each style and text size. */
@Composable
internal fun widestTextWidth(texts: List<String>, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    return remember(measurer, texts, style, density) {
        with(density) { texts.maxOf { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width }.toDp() }
    }
}
