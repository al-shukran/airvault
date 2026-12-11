package app.lensly.ui.navigation

import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The cover's gallery before and after the first setup. Both states draw the same password screen with the same nodes, and a password
 * typed before setup leaves that screen in place with no photo shown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class GalleryGateScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()

    /** Flips once the vault exists, so the gate is composed again for it. */
    private var afterSetup by mutableStateOf(false)

    private fun newVault(): Vault = Vault(VaultLayout(File(tmp.root, "vault"), File(tmp.root, "photos")), keys, FakeClock(), KDF)

    @Test
    fun theGalleryDrawsTheSameNodesWithAndWithoutAVault() {
        val vault = newVault()
        compose.setContent { key(afterSetup) { GalleryGate(vault = vault, onBack = {}, onErased = {}) } }
        val withoutVault = visibleShape()

        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        compose.runOnIdle { afterSetup = true }
        compose.waitForIdle()

        assertEquals(withoutVault, visibleShape())
    }

    @Test
    fun aPasswordTypedBeforeSetupLeavesThePasswordScreenAndShowsNoPhoto() {
        compose.setContent { GalleryGate(vault = newVault(), onBack = {}, onErased = {}) }

        compose.onNodeWithContentDescription("a").performClick()
        compose.onNodeWithContentDescription("Done").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Application Password", ignoreCase = true).assertExists()
        compose.onNodeWithText("Unlock", ignoreCase = true).assertExists()
        assertEquals(0, compose.onAllNodesWithContentDescription("Photo").fetchSemanticsNodes().size)
    }

    /** The nodes on screen, with their bounds, and the text, description, tag, role and focus of each. Actions and painters are not compared. */
    private fun visibleShape(): List<String> = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode().shape(0)

    private fun SemanticsNode.shape(depth: Int): List<String> {
        val props = config.filter { (key, _) -> key in SHOWN }.joinToString(" ") { (key, value) -> "${key.name}=$value" }
        return listOf("${"  ".repeat(depth)}bounds=$boundsInRoot $props") + children.flatMap { it.shape(depth + 1) }
    }

    private companion object {
        val SHOWN = setOf(
            SemanticsProperties.Text,
            SemanticsProperties.ContentDescription,
            SemanticsProperties.Role,
            SemanticsProperties.TestTag,
            SemanticsProperties.Focused,
        )
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
