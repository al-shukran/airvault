package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isEditable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.app.export.PairingPayload
import app.lumio.pair.PairFixtures
import app.lumio.ui.pair.PairReviewScreen
import app.lumio.ui.update.LenslyUpdateGate
import app.lumio.ui.update.LenslyUpdateGuide
import app.lumio.ui.update.outdatedLine
import app.lumio.ui.update.pairedRows
import app.lumio.ui.update.warningBody
import app.lumio.update.LenslyPairing
import app.lumio.update.LenslyVersion
import app.lumio.update.WarningStage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goldens of the last warning about an out-of-date Lensly, of the page that says how to update it, and of the line in the pairing review. The cards
 * and the banner inside Home are in [HomeScreenshotTest]. A long frame at font scale 2.0 is taken at its top and at its end.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LenslyUpdateScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun gateLight() = frame("lensly_update_gate_light") { Gate(OUTDATED) }

    @Test
    @Config(qualifiers = LUMIO_DARK_QUALIFIERS)
    fun gateDark() = frame("lensly_update_gate_dark") { Gate(OUTDATED) }

    @Test
    fun gateErrorLight() = frame("lensly_update_gate_error_light", step = { refuse() }) { Gate(OUTDATED) }

    @Test
    @Config(qualifiers = LUMIO_DARK_QUALIFIERS)
    fun gateErrorDark() = frame("lensly_update_gate_error_dark", step = { refuse() }) { Gate(OUTDATED) }

    @Test
    fun gateMatchLight() = frame("lensly_update_gate_match_light", step = { type("KEEP") }) { Gate(OUTDATED) }

    @Test
    @Config(qualifiers = LUMIO_DARK_QUALIFIERS)
    fun gateMatchDark() = frame("lensly_update_gate_match_dark", step = { type("KEEP") }) { Gate(OUTDATED) }

    @Test
    fun gateSeveralLight() = frame("lensly_update_gate_several_light") { Gate(OUTDATED, UNKNOWN) }

    @Test
    @Config(qualifiers = LUMIO_DARK_QUALIFIERS)
    fun gateSeveralDark() = frame("lensly_update_gate_several_dark") { Gate(OUTDATED, UNKNOWN) }

    @Test
    fun gateShortFont20Light() = frame("lensly_update_gate_360x592_font_2_light", SHORT, fontScale = 2f) { Gate(OUTDATED) }

    @Test
    fun gateShortKeepFont20Light() = frame("lensly_update_gate_keep_360x592_font_2_light", SHORT, fontScale = 2f, step = { type("KEEP") }) { Gate(OUTDATED) }

    @Test
    @Config(qualifiers = LUMIO_DARK_QUALIFIERS)
    fun gateShortKeepFont20Dark() = frame("lensly_update_gate_keep_360x592_font_2_dark", SHORT, fontScale = 2f, step = { type("KEEP") }) { Gate(OUTDATED) }

    /** The room that a keyboard leaves on the short phone: the field and the button both stay in sight. */
    @Test
    fun gateAboveKeyboardFont20Light() =
        frame("lensly_update_gate_keyboard_360x592_font_2_light", ABOVE_KEYBOARD, fontScale = 2f, gestureArea = 0, step = { type("KE") }) { Gate(OUTDATED) }

    @Test
    fun guideLight() = frame("lensly_update_guide_light") { Guide(OUTDATED) }

    @Test
    @Config(qualifiers = LUMIO_DARK_QUALIFIERS)
    fun guideDark() = frame("lensly_update_guide_dark") { Guide(OUTDATED) }

    @Test
    fun guideNarrowFont20Light() = frame("lensly_update_guide_narrow_360_font_2_light", NARROW, fontScale = 2f) { Guide(OUTDATED) }

    @Test
    @Config(qualifiers = LUMIO_DARK_QUALIFIERS)
    fun guideNarrowEndFont20Dark() = frame("lensly_update_guide_narrow_360_font_2_end_dark", NARROW, fontScale = 2f, step = { scrollTo("Pair Again") }) { Guide(OUTDATED) }

    @Test
    fun reviewLight() = frame("pair_review_outdated_light") { Review(LenslyVersion(2, 0, 0)) }

    @Test
    @Config(qualifiers = LUMIO_DARK_QUALIFIERS)
    fun reviewDark() = frame("pair_review_outdated_dark") { Review(LenslyVersion(2, 0, 0)) }

    @Test
    fun reviewNarrowFont20Light() = frame("pair_review_outdated_narrow_360_font_2_light", NARROW, fontScale = 2f) { Review(version = null) }

    /** A golden of [content] with the 24 dp gesture area that a phone's navigation inset gives it. */
    private fun frame(
        name: String,
        size: DpSize = WIDE,
        fontScale: Float = 1f,
        gestureArea: Int = 24,
        step: (ComposeContentTestRule.() -> Unit)? = null,
        content: @Composable () -> Unit,
    ) = compose.lumioSnapshot(name = name, frame = size, fontScale = fontScale, beforeCapture = {
        // The snapshot holds the clock still, but scrolling needs its frames and typing needs the field's focus to land first.
        if (step != null) {
            mainClock.autoAdvance = true
            step()
        }
    }) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.weight(1f)) { content() }
            Spacer(Modifier.height(gestureArea.dp))
        }
    }

    @Composable
    private fun Gate(vararg affected: LenslyPairing) = LenslyUpdateGate(
        body = warningBody(WarningStage.GATE, affected.toList(), selectedId = "air-1"),
        paired = pairedRows(affected.toList()),
        safe = SAFE.toString(),
        onHowTo = {},
        onPairAgain = {},
        onKeep = {},
        onLock = {},
    )

    @Composable
    private fun Guide(affected: LenslyPairing) =
        LenslyUpdateGuide(paired = pairedRows(listOf(affected)), safe = SAFE.toString(), onPairAgain = {}, onBack = {}, onLock = {})

    @Composable
    private fun Review(version: LenslyVersion?) = PairReviewScreen(
        pairing = PairingPayload(fingerprint = 0x1a2b3c4dL, name = "Air 1", autoNameBase = "Air", accounts = listOf(PairFixtures.ethereumAccount(0, "Air 0"))),
        alreadyPaired = true,
        error = null,
        onSave = {},
        onCancel = {},
        onLock = {},
        outdated = outdatedLine(version, SAFE),
    )

    private fun ComposeContentTestRule.type(word: String) {
        onNode(isEditable()).performScrollTo().performTextInput(word)
        settle()
        scrollTo("Go On without the Fix")
    }

    private fun ComposeContentTestRule.refuse() {
        onNode(isEditable()).performScrollTo().performTextInput("KEP")
        onNode(isEditable()).performImeAction()
        settle()
        scrollTo("Go On without the Fix")
    }

    private fun ComposeContentTestRule.scrollTo(text: String) {
        onNodeWithText(text).performScrollTo()
        settle()
    }

    private fun ComposeContentTestRule.settle() {
        waitForIdle()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
    }

    private companion object {
        val WIDE = DpSize(411.dp, 851.dp)
        val NARROW = DpSize(360.dp, 740.dp)
        val SHORT = DpSize(360.dp, 592.dp)

        /** What a 300 dp keyboard leaves of [SHORT], as in the design's keyboard frame. */
        val ABOVE_KEYBOARD = DpSize(360.dp, 292.dp)
        val SAFE = LenslyVersion(2, 1, 0)
        val OUTDATED = LenslyPairing("air-1", "Air 1", LenslyVersion(2, 0, 0))
        val UNKNOWN = LenslyPairing("air-2", "Air 2", version = null)
        const val SETTLE_MS = 1_000L
    }
}
