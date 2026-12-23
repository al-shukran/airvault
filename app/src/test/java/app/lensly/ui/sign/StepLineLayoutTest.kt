package app.lensly.ui.sign

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.Review
import app.airvault.core.model.SectionStyle
import app.airvault.core.model.text
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.groupAddress
import app.lensly.ui.screenshot.EvmReviewScreen
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.screenshot.aaveSupplySample
import app.lensly.ui.screenshot.urBatchPayingOtherSample
import app.lensly.ui.screenshot.urBatchRealSample
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The step lines of an EVM review, and the warnings its steps raise, name accounts in groups of four: a step line in full, and a warning
 * that pays another account by its ends, such as `0x1593 D398 … 3eA2 5343`. A step sentence may take more than one line, but it is never
 * clipped or cut with an ellipsis, and a line never runs past the width of the screen. A short address is never split across two lines,
 * which joining its groups with no-break spaces shows; an address in full wraps only between its groups, as an address row does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StepLineLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aUniversalRouterBatchPayingAnotherAccountFitsTheScreen() = assertStepTextFits(urBatchPayingOtherSample())

    @Test
    fun aUniversalRouterBatchPayingTheSignerFitsTheScreen() = assertStepTextFits(urBatchRealSample())

    @Test
    fun anAaveSupplyForAnotherAccountFitsTheScreen() = assertStepTextFits(aaveSupplySample())

    @Test
    fun anAddressInAUniversalRouterStepLineWrapsOnlyBetweenItsGroups() = assertAddressesStayWhole(urBatchPayingOtherSample(), expectRecipient = true)

    @Test
    fun anAddressInAnAaveStepLineWrapsOnlyBetweenItsGroups() = assertAddressesStayWhole(aaveSupplySample(), expectRecipient = false)

    @Test
    fun onlyTheGroupsOfAnAddressAreJoined() {
        val nb = NO_BREAK_SPACE
        assertEquals("Pay 0x1593${nb}D398${nb}…${nb}3eA2${nb}5343 now", keepAddressesWhole("Pay 0x1593 D398 … 3eA2 5343 now"))
        // An address in full is wider than a line, so it keeps its plain spaces and wraps between its groups.
        val whole = "0x1111 2222 3333 4444 5555 6666 7777 8888 9999 aaaa"
        assertEquals("$whole beef", keepAddressesWhole("$whole beef"))
        assertEquals("Unknown bulker action 0x1234 56789: raw", keepAddressesWhole("Unknown bulker action 0x1234 56789: raw"))
    }

    @Test
    fun aStepLineSetsEachAddressAndOrderDigestInFullInMono() {
        val digest = "0x9153 4a42 a731 bf5c 3dc1 05cd 8b7d 5b28 c415 9209 d90d b698 fa33 033b 85f5 8843"
        val text = "Pre-sign CoW order $digest for $HOOK, valid until 2026-11-16 03:43:35 UTC"
        val styled = sentenceText(text, FontFamily.Monospace)

        listOf(digest, HOOK).forEach { value ->
            val at = text.indexOf(value)
            assertTrue(styled.spanStyles.any { it.start == at && it.end == at + value.length && it.item.fontFamily != null }, "$value is in the mono face")
        }
    }

    @Test
    fun aWarningShowsAnAddressInFullInMonoAndWrapsItOnlyBetweenGroups() {
        val warning = "A pool hook at $HOOK runs its own code during this swap, so the amounts can differ from those shown."
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(DENSITY)) {
                LumenTheme {
                    // Narrower than the address, so the address itself must wrap.
                    Box(Modifier.requiredWidth(200.dp).background(MaterialTheme.colorScheme.background)) {
                        RiskBanner(listOf(RiskItem(warning, BannerTone.Warning)))
                    }
                }
            }
        }
        compose.waitForIdle()
        val layout = layoutOf(warning)
        val shown = layout.layoutInput.text
        val address = shown.text.indexOf(HOOK).let { it until it + HOOK.length }
        assertTrue(address.first >= 0, "the warning shows the hook in full")
        assertTrue(layout.getLineForOffset(address.last) > layout.getLineForOffset(address.first), "the address wraps")
        (0 until layout.lineCount).forEach { line ->
            val start = maxOf(layout.getLineStart(line), address.first)
            val end = minOf(layout.getLineEnd(line), address.last + 1)
            if (start < end) {
                shown.text.substring(start, end).trim().split(' ').forEach { group ->
                    assertTrue(GROUP.matches(group), "line ${line + 1} of the warning breaks inside the group \"$group\"")
                }
            }
        }
        assertTrue(
            shown.spanStyles.any { it.start == address.first && it.end == address.last + 1 && it.item.fontFamily != null },
            "the address is in the mono face",
        )
    }

    private fun assertAddressesStayWhole(review: Review, expectRecipient: Boolean) {
        show(review)
        val recipients = recipientTexts(review)
        // A top-level call adds no Recipient row; only a step called by a batch does. Pinning which, so the loop below can never pass on zero rows.
        assertEquals(expectRecipient, recipients.isNotEmpty(), "the review ${if (expectRecipient) "has" else "has no"} Recipient row")
        recipients.forEach { text ->
            // A Recipient row wraps between groups, as every address row does, so each line holds whole groups of four.
            layoutOf(text).let { layout ->
                val shown = layout.layoutInput.text.text
                (0 until layout.lineCount).forEach { line ->
                    shown.substring(layout.getLineStart(line), layout.getLineEnd(line)).trim().split(' ').forEach { group ->
                        assertTrue(GROUP.matches(group), "line ${line + 1} of the Recipient $text breaks inside the group \"$group\"")
                    }
                }
            }
        }
        var addresses = 0
        stepTexts(review).forEach { text ->
            val layout = layoutOf(text)
            val shown = layout.layoutInput.text.text
            ADDRESS.findAll(shown).forEach { address ->
                addresses++
                if ('…' in address.value) {
                    assertEquals(
                        layout.getLineForOffset(address.range.first),
                        layout.getLineForOffset(address.range.last),
                        "the short address ${address.value} in \"$text\" is split across lines",
                    )
                } else {
                    (0 until layout.lineCount).forEach { line ->
                        val start = maxOf(layout.getLineStart(line), address.range.first)
                        val end = minOf(layout.getLineEnd(line), address.range.last + 1)
                        if (start < end) {
                            shown.substring(start, end).trim().split(' ', NO_BREAK_SPACE).forEach { group ->
                                assertTrue(GROUP.matches(group), "line ${line + 1} of \"$text\" breaks inside the group \"$group\"")
                            }
                        }
                    }
                }
            }
        }
        assertTrue(addresses > 0, "the steps of the review name an account in groups of four")
    }

    /** The grouped text of each Recipient row, which the review adds for an account other than the signer that a step called by a Universal Router batch pays. A top-level call, such as an Aave supply, has none. It is an address row, not plain text. */
    private fun recipientTexts(review: Review): List<String> {
        val rows = review.sections.flatMap { it.rows }.filter { it.label == "Recipient" }
        return rows.map { row -> groupAddress(assertIs<DisplayValue.Address>(row.value).text()) }
    }

    private fun stepTexts(review: Review): List<String> =
        review.sections.filter { it.style == SectionStyle.Steps }.flatMap { section -> section.rows.map { it.label } } +
            review.warnings.filter { it.code == "evm.steps" }.map { it.message }

    private fun show(review: Review) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(DENSITY)) {
                LumenTheme {
                    Box(Modifier.requiredSize((720f / DENSITY).dp, (1600f / DENSITY).dp).background(MaterialTheme.colorScheme.background)) {
                        EvmReviewScreen(review = review)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertStepTextFits(review: Review) {
        val texts = stepTexts(review) + recipientTexts(review)
        assertTrue(texts.isNotEmpty(), "the review has step lines")
        show(review)
        texts.forEach { text ->
            val layout = layoutOf(text)
            assertFalse(layout.didOverflowHeight, "\"$text\" is clipped")
            val shown = layout.layoutInput.text.text
            assertEquals(shown, (0 until layout.lineCount).joinToString("") { shown.substring(layout.getLineStart(it), layout.getLineEnd(it)) }.trimEnd(), "\"$text\" shows whole")
            (0 until layout.lineCount).forEach { line ->
                assertFalse(layout.isLineEllipsized(line), "line ${line + 1} of \"$text\" ends in an ellipsis")
                assertTrue(layout.getLineRight(line) <= layout.layoutInput.constraints.maxWidth, "line ${line + 1} of \"$text\" runs past the screen")
            }
        }
    }

    private fun layoutOf(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onAllNodes(SemanticsMatcher("shows \"$text\"") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.replace(NO_BREAK_SPACE, ' ') == text } == true
        }).onFirst().fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.single()
    }

    private companion object {
        const val DENSITY = 1.75f

        /** An account in groups of four, as a step line shows it. */
        val ADDRESS = Regex("0x[0-9A-Fa-f]{4}([ \u00A0][0-9A-Fa-f]{4}|[ \u00A0]…)+")
        val GROUP = Regex("(0x)?[0-9A-Fa-f]{4}")
        const val NO_BREAK_SPACE = '\u00A0'

        /** A v4 pool hook in full, as its warning shows it. */
        const val HOOK = "0x3Dc1 0d9E 655b DEc1 00EC 4C3D 5066 639d dc27 a145"
    }
}
