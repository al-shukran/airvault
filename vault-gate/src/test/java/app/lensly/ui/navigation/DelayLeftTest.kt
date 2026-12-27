package app.lensly.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.wallet.PasswordStep
import java.time.Duration
import kotlin.test.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock

/** The wait a password step shows after a try made during a Failure Delay counts down, is spoken once, and goes once it is over (#4339). */
@RunWith(RobolectricTestRunner::class)
class DelayLeftTest {

    @get:Rule
    val compose = createComposeRule()

    private var delayed by mutableStateOf(true)
    private var remaining = 3_000L

    @Test
    fun theWaitCountsDownAndIsSpokenOnce() {
        show()
        text("Next try in 3 s").assertExists()
        assertFalse(SemanticsProperties.LiveRegion in text("Next try in 3 s").fetchSemanticsNode().config, "the count is not spoken each second")

        pass(1_000)
        text("Next try in 2 s").assertExists()
        spoken("Next try in 3 s").assertExists()
        spoken("Next try in 2 s").assertDoesNotExist()

        pass(2_000)
        compose.onNodeWithText("Next try in", substring = true, ignoreCase = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Next try in", substring = true).assertDoesNotExist()
    }

    /**
     * A try refused in the last second of the Failure Delay finds the wait over when the step reads it: it still shows and speaks the
     * shortest wait, "Next try in 1 s", for a second, and then the wait goes (#4358).
     */
    @Test
    fun aTryRefusedInTheLastSecondShowsAndSpeaksTheShortestWait() {
        remaining = 0L
        show()
        text("Next try in 1 s").assertExists()
        spoken("Next try in 1 s").assertExists()

        pass(1_000)
        compose.onNodeWithText("Next try in", substring = true, ignoreCase = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Next try in", substring = true).assertDoesNotExist()
    }

    @Test
    fun aSecondDelayedTryReadsAndSpeaksTheWaitAgain() {
        show()
        delayed = false
        compose.waitForIdle()
        compose.onNodeWithText("Next try in", substring = true, ignoreCase = true, useUnmergedTree = true).assertDoesNotExist()

        remaining = 2_000L
        delayed = true
        compose.waitForIdle()

        text("Next try in 2 s").assertExists()
        spoken("Next try in 2 s").assertExists()
    }

    private fun show() {
        compose.setContent {
            PasswordStep(
                busy = false,
                length = 0,
                onKey = {},
                onBackspace = {},
                onSubmit = {},
                onBack = {},
                modifier = Modifier,
                title = "Show Secret",
                prompt = "Enter your Application Password.",
                stepCount = 2,
                waitMs = rememberDelayLeft(delayed) { remaining },
            )
        }
        compose.waitForIdle()
    }

    private fun pass(ms: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
        compose.mainClock.advanceTimeBy(ms + 100)
        compose.waitForIdle()
    }

    private fun text(line: String) = compose.onNodeWithText(line, ignoreCase = true, useUnmergedTree = true)

    private fun spoken(line: String) = compose.onNodeWithContentDescription(line)
}
