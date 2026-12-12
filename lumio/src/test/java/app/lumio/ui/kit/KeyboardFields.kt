package app.lumio.ui.kit

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performSemanticsAction
import app.lensly.ui.components.typeOnKeyboard

/**
 * Taps the password field at [index] of the page, in the order the page shows them, types [text] into it on Lumio's own keyboard, then hides the
 * keyboard with its down-arrow key, as the owner does to reach the page's button. The taps go through click actions, so a field or key that the
 * keyboard pushed out of a small test window is still reached.
 */
fun ComposeTestRule.typeInField(index: Int, text: String) {
    onAllNodesWithTag(KEYBOARD_FIELD_TAG)[index].performSemanticsAction(SemanticsActions.OnClick)
    waitForIdle()
    typeOnKeyboard(text)
    onAllNodes(hasContentDescription(HIDE_KEYBOARD))[0].performSemanticsAction(SemanticsActions.OnClick)
    waitForIdle()
}

private const val HIDE_KEYBOARD = "Hide keyboard"
