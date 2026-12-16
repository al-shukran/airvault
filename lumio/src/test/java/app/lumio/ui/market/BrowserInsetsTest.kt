package app.lumio.ui.market

import android.view.View
import android.view.ViewGroup
import android.webkit.TestWebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.BrowserRoute
import app.lumio.LumioApp
import app.lumio.NetworkSelection
import app.lumio.network.NetworkMode
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val SITE = "https://app.aave.com/"
private const val BAR = 48

/** The in-app browser ends above the navigation bar, as with three-button navigation: the site's page, and the footer of the page that did not load, and the page of the Testnet side. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w360dp-h740dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrowserInsetsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theWebViewEndsAboveTheNavigationBar() {
        start()

        assertEndsAboveTheBar(webBottom())
    }

    @Test
    fun theCloseActionOfAPageThatDidNotLoadEndsAboveTheNavigationBar() {
        start()
        compose.runOnUiThread {
            val web = web()
            web.webViewClient.onReceivedError(web, request(), TestWebResourceError())
        }
        compose.waitForIdle()

        // The test runs at 160 dpi, so a pixel is a dp.
        assertEndsAboveTheBar(compose.onNodeWithText("Close").getUnclippedBoundsInRoot().bottom.value)
    }

    @Test
    fun theBackActionOfTheTestnetPageEndsAboveTheNavigationBar() {
        start(NetworkSelection().apply { mode = NetworkMode.TESTNET })

        assertEndsAboveTheBar(compose.onNodeWithText("Back").getUnclippedBoundsInRoot().bottom.value)
    }

    private fun start(selection: NetworkSelection = NetworkSelection()) {
        compose.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(compose.activity.window, false) }
        compose.setContent { ClearAirTheme { BrowserRoute(SITE, selection, onClose = {}, onLock = {}, onLocked = {}, ready = true) } }
        compose.runOnUiThread {
            val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, BAR)).build()
            ViewCompat.dispatchApplyWindowInsets(compose.activity.window.decorView, insets)
        }
        compose.waitForIdle()
    }

    private fun assertEndsAboveTheBar(bottom: Float) {
        val limit = compose.activity.window.decorView.height - BAR
        assertTrue(bottom <= limit, "It ends at $bottom, under the navigation bar that starts at $limit")
    }

    /** The bottom of the holder that Compose lays the web view out in: Robolectric gives the web view itself no size. */
    private fun webBottom(): Float = compose.runOnUiThread {
        val holder = web().parent as View
        val at = IntArray(2).also(holder::getLocationInWindow)
        assertTrue(holder.height > 0, "The web view is not laid out")
        (at[1] + holder.height).toFloat()
    }

    private fun web(): WebView = checkNotNull(find(compose.activity.window.decorView))

    private fun find(view: View): WebView? = view as? WebView
        ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }

    private fun request() = object : WebResourceRequest {
        override fun getUrl() = android.net.Uri.parse(SITE)
        override fun isForMainFrame() = true
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }
}
