package app.lensly.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLenslyClearPalette

/**
 * An island: the rows of one group on one rounded surface (section 1.3). It has no shadow. The light theme draws a 1 dp hairline instead,
 * because a light surface has no elevation to set it apart from the page.
 */
@Composable
fun LumioIsland(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = MaterialTheme.shapes.large
    val hairline = if (isSystemInDarkTheme()) Modifier else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(hairline),
        content = content,
    )
}

/** The hairline between two rows of an island. Under LenslyClearTheme it runs the whole width of the rows, which have no island around them. */
@Composable
fun IslandDivider() {
    if (LocalLenslyClearPalette.current != null) {
        // The hairline of the approved look is drawn over the first dp of the row below it, so it adds no height of its own.
        val color = MaterialTheme.colorScheme.outlineVariant
        Spacer(
            Modifier.fillMaxWidth().height(0.dp).drawBehind {
                drawRect(color, size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx()))
            },
        )
        return
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = LenslySpacing.md))
}
