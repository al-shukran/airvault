package app.lumio.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lumio.approvals.ApprovalCheck
import app.lumio.approvals.ApprovalKey
import app.lumio.approvals.ApprovalsFixture
import app.lumio.ui.approvals.TokenApprovalsScreen
import app.lumio.ui.home.chainIconOf
import app.lumio.ui.home.tokenIcon
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goldens of the Token Approvals screen (#2762 T5) with the approved frames' sample data (ApprovalsFixture), at 411 dp and 100 % and at 360 dp
 * and 130 %, in the dark theme and the light one: checking (t-scanning), the list (t-list), one approval (t-one), none (t-none) and one network not
 * fully checked (t-failed). Recorded with `record-goldens.yml`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TokenApprovalsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    /** The frames' 360 dp phone, at 130 % font. */
    private val SMALL = DpSize(360.dp, 800.dp)

    @Composable
    private fun Approvals(checks: Map<Long, ApprovalCheck>, revoking: Set<ApprovalKey> = emptySet()) = TokenApprovalsScreen(
        page = ApprovalsFixture.page(checks, revoking),
        iconOf = { line ->
            tokenIcon(registry.tokens().firstOrNull { it.chainId == line.chainId && it.symbol == line.symbol }, null, line.symbol)
        },
        networkIconOf = { chainId -> chainIconOf(registry, chainId, ApprovalsFixture.NETWORKS.first { it.chainId == chainId }.name) },
        backLabel = "Settings",
        offline = null,
        onRevoke = {},
        onCheckAgain = {},
        onRetry = {},
        onBack = {},
        onLock = {},
    )

    @Composable
    private fun Scanning() = Approvals(ApprovalsFixture.SCANNING)

    @Composable
    private fun Listed() = Approvals(ApprovalsFixture.done(ApprovalsFixture.LIST), ApprovalsFixture.REVOKING)

    @Composable
    private fun One() = Approvals(ApprovalsFixture.ONE)

    @Composable
    private fun None() = Approvals(ApprovalsFixture.done(emptyList()))

    @Composable
    private fun Failed() = Approvals(ApprovalsFixture.FAILED)

    @Test
    fun scanning() = compose.lumioSnapshot("token_approvals_scanning") { Scanning() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun scanningLight() = compose.lumioSnapshot("token_approvals_scanning_light") { Scanning() }

    @Test
    fun scanningLargeFont() = compose.lumioSnapshot("token_approvals_scanning_font_1_3", frame = SMALL, fontScale = 1.3f) { Scanning() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun scanningLargeFontLight() = compose.lumioSnapshot("token_approvals_scanning_font_1_3_light", frame = SMALL, fontScale = 1.3f) { Scanning() }

    @Test
    fun list() = compose.lumioSnapshot("token_approvals_list") { Listed() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun listLight() = compose.lumioSnapshot("token_approvals_list_light") { Listed() }

    @Test
    fun listLargeFont() = compose.lumioSnapshot("token_approvals_list_font_1_3", frame = SMALL, fontScale = 1.3f) { Listed() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun listLargeFontLight() = compose.lumioSnapshot("token_approvals_list_font_1_3_light", frame = SMALL, fontScale = 1.3f) { Listed() }

    @Test
    fun one() = compose.lumioSnapshot("token_approvals_one") { One() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun oneLight() = compose.lumioSnapshot("token_approvals_one_light") { One() }

    @Test
    fun oneLargeFont() = compose.lumioSnapshot("token_approvals_one_font_1_3", frame = SMALL, fontScale = 1.3f) { One() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun oneLargeFontLight() = compose.lumioSnapshot("token_approvals_one_font_1_3_light", frame = SMALL, fontScale = 1.3f) { One() }

    @Test
    fun none() = compose.lumioSnapshot("token_approvals_none") { None() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun noneLight() = compose.lumioSnapshot("token_approvals_none_light") { None() }

    @Test
    fun noneLargeFont() = compose.lumioSnapshot("token_approvals_none_font_1_3", frame = SMALL, fontScale = 1.3f) { None() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun noneLargeFontLight() = compose.lumioSnapshot("token_approvals_none_font_1_3_light", frame = SMALL, fontScale = 1.3f) { None() }

    @Test
    fun failed() = compose.lumioSnapshot("token_approvals_failed") { Failed() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun failedLight() = compose.lumioSnapshot("token_approvals_failed_light") { Failed() }

    @Test
    fun failedLargeFont() = compose.lumioSnapshot("token_approvals_failed_font_1_3", frame = SMALL, fontScale = 1.3f) { Failed() }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun failedLargeFontLight() = compose.lumioSnapshot("token_approvals_failed_font_1_3_light", frame = SMALL, fontScale = 1.3f) { Failed() }

    private companion object {
        /** The shared registry, read the way the registry tests read it, so the tokens and networks show the logos the app ships. */
        val registry: Registry = RegistryLoader.load { path ->
            listOf("../shared/src/main/assets", "../shared/src/debug/assets").map { File(it, path) }.firstOrNull(File::isFile)?.readText()
        }
    }
}
