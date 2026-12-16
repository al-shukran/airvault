package app.lensly.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.lenslyClearPalette
import app.lensly.ui.theme.fullLine

// The settings controls of the Lensly look approved on 2026-12-11 (design/approved/2026-12-11-lensly/settings/spec.md, SET-6 to SET-11): the radio
// row, the number field and the slider. RadioRow, NumberField and SliderSetting draw these under LenslyClearTheme and keep their earlier look
// elsewhere. Each is drawn only under that theme.

private const val DISABLED_ALPHA = 0.4f
private val FieldShape = RoundedCornerShape(16.dp)

/** One choice of a list, as a flat row: the title, the description 2 dp under it, and a 20 dp radio at the end. At least 62 dp high. */
@Composable
internal fun ClearRadioRow(
    title: String,
    description: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = lenslyClearPalette()
    val interaction = remember { MutableInteractionSource() }
    val haptics = rememberKeyHaptics()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressFeedback(interaction, enabled)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                interactionSource = interaction,
                indication = null,
                onClick = onSelect,
            )
            .tapHaptic(haptics, enabled)
            .then(if (enabled) Modifier else Modifier.alpha(DISABLED_ALPHA))
            .heightIn(min = 62.dp)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = ClearAirType.rowTitle.fullLine(), color = palette.ink)
            Text(text = description, style = ClearAirType.small.fullLine(), color = palette.ink2, modifier = Modifier.padding(top = 2.dp))
        }
        Box(
            modifier = Modifier.size(20.dp).border(2.dp, if (selected) palette.ink else palette.ink3, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(palette.ink))
        }
    }
}

/**
 * A whole number typed into a field, as the approved look draws it: the title, then a field at least 56 dp high with 16 dp corners and a 2 dp
 * ink edge (the line colour while it is off, the refusal colour with an [error]), the digits in the row value face and [suffix] at the end.
 * The [error] sits 4 dp under the field in the caption face.
 */
@Composable
internal fun ClearNumberField(
    title: String,
    text: String,
    onText: (String) -> Unit,
    suffix: String,
    maxDigits: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    error: String? = null,
) {
    val palette = lenslyClearPalette()
    val edge = when {
        error != null -> palette.rose
        !enabled -> palette.hairline
        else -> palette.ink
    }
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Text(text = title, style = ClearAirType.rowTitle.fullLine(), color = palette.ink)
        Spacer(Modifier.height(8.dp))
        BasicTextField(
            value = text,
            onValueChange = { typed -> if (typed.length <= maxDigits && typed.all { it.isDigit() }) onText(typed) },
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = title
                if (error != null) error(error)
            },
            enabled = enabled,
            singleLine = true,
            textStyle = ClearAirType.rowValue.copy(color = palette.ink).fullLine(),
            cursorBrush = SolidColor(palette.ink),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            decorationBox = { field ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .border(2.dp, edge, FieldShape)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(modifier = Modifier.weight(1f)) { field() }
                    Text(text = suffix, style = ClearAirType.body.fullLine(), color = palette.ink2)
                }
            },
        )
        if (error != null) {
            Text(text = error, style = ClearAirType.caption.fullLine(), color = palette.rose, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp))
        }
    }
}

/** The big number above a slider: the title size of a screen in the mono face. */
private val BigValueStyle = ClearAirType.titleXL.copy(fontFamily = ClearAirType.addressBold.fontFamily, fontWeight = FontWeight.Bold).fullLine()

/** The most stops a slider draws a dot for. A slider with more stops has none, so a hundred of them do not crowd the track. */
private const val MAX_DOTTED_STOPS = 20

/**
 * A value picked from a short ordered list, as the approved look draws it: the title, the chosen value big in the mono face, the [caption] line (which
 * keeps its height when empty) and the slider.
 */
@Composable
internal fun ClearSliderSetting(
    title: String,
    shown: String,
    caption: String?,
    position: Float,
    stops: Int,
    enabled: Boolean,
    onPosition: (Float) -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = lenslyClearPalette()
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Text(text = title, style = ClearAirType.rowTitle.fullLine(), color = palette.ink)
        Text(text = shown, style = BigValueStyle, color = palette.ink)
        if (caption != null) Text(text = caption, style = ClearAirType.caption.fullLine(), color = palette.ink2)
        ClearSlider(
            value = position,
            onValueChange = onPosition,
            onValueChangeFinished = onFinished,
            lastIndex = stops - 1,
            enabled = enabled,
            modifier = Modifier.semantics {
                contentDescription = title
                stateDescription = shown
            },
        )
    }
}

/** The thumb of the slider: a 4 by 44 dp bar in a 16 by 48 dp slot, which is also the touch target. */
private val ThumbSlot = 16.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClearSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    lastIndex: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = lenslyClearPalette()
    val barColor = if (enabled) palette.primary else palette.ink2
    val state = remember(lastIndex) { SliderState(value, lastIndex - 1, 0f..lastIndex.toFloat()) }
    // A value the screen sets (the saved value, once it is read) moves the thumb too.
    SideEffect { if (state.value != value) state.value = value }
    Slider(
        state = state,
        onValueChange = {
            state.value = it
            onValueChange(it)
        },
        modifier = modifier.fillMaxWidth().height(48.dp).then(if (enabled) Modifier else Modifier.alpha(DISABLED_ALPHA)),
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
        thumb = {
            Box(modifier = Modifier.size(width = ThumbSlot, height = 48.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 4.dp, height = 44.dp).clip(RoundedCornerShape(2.dp)).background(barColor))
            }
        },
        track = { sliderState -> ClearTrack(sliderState, lastIndex, palette.primary, palette.raised, palette.onPrimary, palette.ink2) },
    )
}

/**
 * The track: a 16 dp bar, filled with [fill] up to the thumb and [rest] after it, with 8 dp each side of the thumb's centre left open. A slider of 20
 * stops or fewer has a 4 dp dot at each stop but the chosen one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClearTrack(state: SliderState, lastIndex: Int, fill: Color, rest: Color, dotOn: Color, dotOff: Color) {
    val fraction = state.coercedValueAsFraction
    val chosen = kotlin.math.round(state.value).toInt()
    Canvas(modifier = Modifier.fillMaxWidth().height(48.dp)) {
        // The slot the slider gives the track is half a thumb in from each side, and the thumb's centre runs from one end of the slot to the other.
        val half = ThumbSlot.toPx() / 2f
        val travel = size.width
        val centre = fraction * travel
        val gap = half
        val top = (size.height - 16.dp.toPx()) / 2f
        val barHeight = 16.dp.toPx()
        val outer = 8.dp.toPx()
        val inner = 2.dp.toPx()
        val leftEnd = centre - gap
        if (leftEnd > -half) {
            drawPath(
                Path().apply {
                    addRoundRect(
                        androidx.compose.ui.geometry.RoundRect(
                            left = -half, top = top, right = leftEnd, bottom = top + barHeight,
                            topLeftCornerRadius = CornerRadius(outer), bottomLeftCornerRadius = CornerRadius(outer),
                            topRightCornerRadius = CornerRadius(inner), bottomRightCornerRadius = CornerRadius(inner),
                        ),
                    )
                },
                color = fill,
            )
        }
        val rightStart = centre + gap
        if (rightStart < size.width + half) {
            drawPath(
                Path().apply {
                    addRoundRect(
                        androidx.compose.ui.geometry.RoundRect(
                            left = rightStart, top = top, right = size.width + half, bottom = top + barHeight,
                            topLeftCornerRadius = CornerRadius(inner), bottomLeftCornerRadius = CornerRadius(inner),
                            topRightCornerRadius = CornerRadius(outer), bottomRightCornerRadius = CornerRadius(outer),
                        ),
                    )
                },
                color = rest,
            )
        }
        if (lastIndex in 1..MAX_DOTTED_STOPS) {
            val radius = 2.dp.toPx()
            for (index in 0..lastIndex) {
                if (index == chosen) continue
                drawCircle(
                    color = if (index < chosen) dotOn else dotOff,
                    radius = radius,
                    center = Offset(index.toFloat() / lastIndex * travel, size.height / 2f),
                )
            }
        }
    }
}
