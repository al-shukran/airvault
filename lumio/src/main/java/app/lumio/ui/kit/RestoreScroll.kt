package app.lumio.ui.kit

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Returns [scroll] to where the page was left. A page comes back before its reads end, such as of Recent and the positions, so it is shorter then
 * and the first layout cuts the saved position. It is set again once the page is tall enough. A scroll by the person, or [RESTORE_MS] without that
 * height, ends it.
 */
@Composable
internal fun RestoreScroll(scroll: ScrollState) {
    // Read in the first composition, before any layout.
    val left = remember { scroll.value }
    LaunchedEffect(scroll) {
        if (left == 0) return@LaunchedEffect
        withTimeoutOrNull(RESTORE_MS) {
            val (moved, _) = snapshotFlow { scroll.isScrollInProgress to scroll.maxValue }
                // The maximum is Int.MAX_VALUE until the first layout.
                .first { (moved, max) -> moved || (max != Int.MAX_VALUE && max >= left) }
            if (!moved) scroll.scrollTo(left)
        }
    }
}

private const val RESTORE_MS = 2_000L
