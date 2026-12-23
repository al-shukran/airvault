package app.lensly.ui.home

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.core.wallet.BulkCap
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Bulk derivation progress and the catalog import's progress and result are polite live regions (#4118). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class ProgressAndResultLiveRegionTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theBulkProgressIsAPoliteLiveRegion() {
        compose.setContent {
            BulkGenerateScreen(
                existingAccounts = 3,
                autoNameBase = "Seed wallet",
                cap = BulkCap.HUNDRED,
                digits = "5",
                running = true,
                derived = 2,
                failure = null,
                onDigits = {},
                onGenerate = {},
                onBack = {},
            )
        }

        assertPolite("Deriving 2 of 5")
    }

    @Test
    fun theCatalogCheckIsAPoliteLiveRegion() {
        compose.setContent { LumenTheme { RegistryImportScreen(state = ImportState.Checking, onChooseFile = {}, onBack = {}) } }

        assertPolite("Checking the Package")
    }

    @Test
    fun theCatalogResultIsAPoliteLiveRegion() {
        val installed = ImportState.Installed(sequence = 4, networks = emptyList(), tokens = emptyList())
        compose.setContent { LumenTheme { RegistryImportScreen(state = installed, onChooseFile = {}, onBack = {}) } }

        assertPolite("INSTALLED · SEQUENCE 4")
        assertPolite("+0 NETWORKS  +0 TOKENS")
    }

    private fun assertPolite(text: String) {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, node.config.getOrNull(SemanticsProperties.LiveRegion))
    }
}
