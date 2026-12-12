package app.lensly.ui.components

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction

/**
 * Waits until the in-app keyboard has slid out. Its keys leave the tree when the slide ends, and no key is left to find. The DONE key
 * is the one a test can name, since every screen with the keyboard has one.
 */
fun ComposeTestRule.waitUntilKeyboardHidden() {
    waitUntil(timeoutMillis = 2_000L) {
        onAllNodes(hasContentDescription("Done")).fetchSemanticsNodes().isEmpty()
    }
}

/**
 * Types [text] on the in-app keyboard that is up, one key at a time, as the owner taps it: a capital through Shift, a digit on the number row
 * that every page has, and any other character on the page that holds it.
 */
fun ComposeTestRule.typeOnKeyboard(text: String) {
    for (c in text) {
        val key = if (c == ' ') "Space" else c.toString()
        if (c.isLetter()) {
            if (hasKey("Letters")) tapKey("Letters")
            if (c.isUpperCase()) tapKey("Shift")
        } else {
            // From letters, the symbols page; from there, the more-symbols page, or back from it.
            if (!hasKey(key) && !hasKey("Letters")) tapKey("Symbols")
            if (!hasKey(key)) tapKey(if (hasKey("More symbols")) "More symbols" else "Symbols")
        }
        tapKey(key)
    }
}

private fun ComposeTestRule.hasKey(description: String): Boolean =
    onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty()

/** Taps a key through its click action, which reaches a key wherever it sits, even past the edge of a small test window. */
private fun ComposeTestRule.tapKey(description: String) {
    onAllNodes(hasContentDescription(description))[0].performSemanticsAction(SemanticsActions.OnClick)
    waitForIdle()
}
