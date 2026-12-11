package app.lensly.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.LocalLenslyClearPalette

/**
 * Standard screen frame: the [DetailTopBar] with Back and the [title], then the content with the page gutter. The content scrolls when it
 * is taller than the space left, unless [scrollable] is false. [bottomAction] is pinned under the content. Safe insets apply on every edge.
 *
 * Under LenslyClearTheme the page gutter is 20 dp and [bottomAction] has 8 dp above it and 16 dp below it, as the approved 2026-12-11 Lensly pages
 * have them. With [keyboardFooter] set, [bottomAction] holds the in-app keyboard: it is 16 dp in from the sides and 16 dp above the bottom edge, and what
 * else the footer holds sits 4 dp further in to line up with the page gutter.
 */
@Composable
fun LenslyScreen(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    scrollable: Boolean = true,
    keyboardFooter: Boolean = false,
    bottomAction: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val clear = LocalLenslyClearPalette.current != null
    val gutter = if (clear) 20.dp else LenslySpacing.md
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        DetailTopBar(title = title, onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = gutter),
            content = content,
        )
        if (bottomAction != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (clear && keyboardFooter) Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                        else if (clear) Modifier.padding(start = gutter, end = gutter, top = 8.dp, bottom = 16.dp)
                        else Modifier.padding(horizontal = LenslySpacing.md, vertical = LenslySpacing.md),
                    ),
                content = bottomAction,
            )
        }
    }
}
