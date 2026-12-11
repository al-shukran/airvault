package app.lensly.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints

/**
 * The body of a password step under LenslyClearTheme: [top] (the step line, the headline and the words) above a [field] block (the password
 * field and its status line). The field block keeps its own height and sits centred in the room [top] leaves. When large text makes [top] taller
 * than that room it scrolls, and the field block stays where it is, so the keyboard below and the field never move off the screen.
 */
@Composable
fun PinnedFieldLayout(
    top: @Composable ColumnScope.() -> Unit,
    field: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        content = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), content = top)
            Column(content = field)
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = constraints.maxWidth, minHeight = 0)
        val fieldPlaceable = measurables[1].measure(loose)
        val topMax = (constraints.maxHeight - fieldPlaceable.height).coerceAtLeast(0)
        val topPlaceable = measurables[0].measure(Constraints(constraints.maxWidth, constraints.maxWidth, 0, topMax))
        val height = constraints.maxHeight
        val free = (height - topPlaceable.height - fieldPlaceable.height).coerceAtLeast(0)
        layout(constraints.maxWidth, height) {
            topPlaceable.placeRelative(0, 0)
            fieldPlaceable.placeRelative(0, topPlaceable.height + free / 2)
        }
    }
}
