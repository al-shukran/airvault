package app.lensly.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.segmentTrack
import app.lensly.ui.theme.LenslyPillShape
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLenslyClearPalette
import app.lensly.ui.theme.lenslyClearPalette

/** The height of a segmented control's track. */
private val TRACK_HEIGHT = 48.dp

/**
 * A segmented control: one choice of [options], shown as a row of segments in one pill. The chosen segment is filled and reads as
 * selected to a screen reader. A tap on another segment calls [onSelect] with it. Use it for a choice between two or three
 * settings that the reader sees side by side, such as a network side. It is not a button: a tap only chooses.
 */
@Composable
fun <T> LenslySegmentedControl(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    if (LocalLenslyClearPalette.current != null) {
        // The approved Lensly look: the raised fill, 2 dp of padding, and segments of at least 36 dp, the chosen one on the sheet colour.
        val palette = lenslyClearPalette()
        Row(
            modifier = modifier
                .segmentTrack(fill = palette.raised, outset = 4.dp)
                .padding(horizontal = 2.dp)
                .selectableGroup(),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .widthIn(min = 48.dp)
                        .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(option) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(vertical = 6.dp)
                            .heightIn(min = 36.dp)
                            .clip(LenslyPillShape)
                            .background(if (isSelected) palette.sheet else Color.Transparent)
                            .border(1.dp, if (isSelected) palette.ink3 else Color.Transparent, LenslyPillShape)
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = label(option), style = ClearAirType.label, color = if (isSelected) palette.ink else palette.ink2, maxLines = 1)
                    }
                }
            }
        }
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(TRACK_HEIGHT)
            .clip(LenslyPillShape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outline, LenslyPillShape)
            .padding(LenslySpacing.xxs)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(LenslySpacing.xxs),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(LenslyPillShape)
                    .background(if (isSelected) colors.surfaceVariant else colors.surfaceContainer)
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = { onSelect(option) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label(option),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected) colors.onSurface else colors.onSurfaceVariant,
                )
            }
        }
    }
}
