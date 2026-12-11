package app.lensly.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.app.HideDelay
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.wallet.BulkCap
import app.lensly.ui.settings.Catalog
import app.lensly.ui.settings.FailureCapChoice
import app.lensly.ui.settings.SettingsScreen
import app.lensly.ui.shippedRegistry
import app.lensly.ui.theme.LenslyClearTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val CLEAR_THEME: @Composable (@Composable () -> Unit) -> Unit = { LenslyClearTheme(content = it) }

/** Settings with its values read, and while the saved lockout and the catalog are still being read. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun settingsLoaded() = compose.snapshot("settings_loaded", theme = CLEAR_THEME) {
        val registry = shippedRegistry()
        SettingsScreen(
            bulkCap = BulkCap.HUNDRED,
            onBulkCap = {},
            onChangePassword = {},
            failureDelayCap = FailureCapChoice.DEFAULT,
            onFailureDelayCap = {},
            hideDelay = HideDelay.DEFAULT,
            catalog = Catalog(
                networks = registry.networks(),
                tokens = registry.tokens(),
                whitelist = registry.whitelistEntries(),
                denylist = registry.denylistEntries(),
                wallets = registry.walletEntries(),
            ),
            onNetworks = {},
            onTokens = {},
            proxyPolicy = ProxyPolicy.DEFAULT,
            onUpdateCatalog = {},
            onWipe = {},
            versionName = "1.0",
            versionCode = 1,
            onBack = {},
        )
    }

    @Test
    fun settingsLoading() = compose.snapshot("settings_loading", theme = CLEAR_THEME) {
        SettingsScreen(
            bulkCap = null,
            onBulkCap = {},
            onChangePassword = {},
            failureDelayCap = null,
            onFailureDelayCap = {},
            catalog = null,
            onNetworks = {},
            onTokens = {},
            onUpdateCatalog = {},
            onWipe = {},
            versionName = "1.0",
            versionCode = 1,
            onBack = {},
        )
    }
}
