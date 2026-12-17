package app.lumio.ui.kit

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics

/**
 * A mark that only decorates the words beside it: a warning's "!", or a site's initial in a disc. Its text is cleared from the semantics tree, so a
 * screen reader does not speak it before the words it marks. The words keep their own semantics.
 */
internal fun Modifier.decorativeMark(): Modifier = clearAndSetSemantics {}
