package app.lumio.ui.market

import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
import android.webkit.TestSslErrorHandler
import android.webkit.TestWebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.BrowserRoute
import app.lumio.LumioApp
import app.lumio.LumioRoute
import app.lumio.NetworkSelection
import app.lumio.closeBrowser
import app.lumio.market.MarketApps
import java.util.Date
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private const val SITE = "https://app.aave.com/"
private const val OTHER = "https://example.org/"
private const val FAILED = "app.aave.com Did Not Load"

/**
 * Close, Back and the page that did not load. The screens the browser is opened from are stand-ins that keep a filter, a typed text and a
 * scroll position, as a screen of the back stack does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w360dp-h740dp-xhdpi")
class BrowserNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController

    private fun start() = compose.setContent {
        nav = rememberNavController()
        ClearAirTheme {
            NavHost(nav, startDestination = "explore") {
                for (origin in listOf("explore", "category", "more", "position")) composable(origin) { Origin(origin) }
                composable(
                    LumioRoute.BROWSER,
                    arguments = listOf(navArgument(LumioRoute.BROWSER_URL_ARG) { type = NavType.StringType }),
                ) {
                    BrowserRoute(SITE, NetworkSelection(), onClose = { nav.closeBrowser() }, onLock = {}, onLocked = {}, ready = true)
                }
            }
        }
    }

    @Composable
    private fun Origin(name: String) {
        var text by rememberSaveable { mutableStateOf("") }
        var chain by rememberSaveable { mutableStateOf("All") }
        Column {
            Text("On $name")
            BasicTextField(text, { text = it }, Modifier.testTag("field"))
            Text("Chain: $chain", Modifier.clickable { chain = "Solana" })
            LazyColumn(Modifier.height(200.dp).testTag("list")) { items(60) { Text("Row $it", Modifier.height(40.dp)) } }
        }
    }

    private fun openBrowser() {
        compose.runOnUiThread { nav.navigate(LumioRoute.browser(SITE)) }
        compose.waitForIdle()
    }

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun web(): WebView = checkNotNull(find(compose.activity.window.decorView))

    private fun find(view: View): WebView? = view as? WebView
        ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }

    /** The web view reports that the top frame, or a part of the page, did not load. */
    private fun networkError(url: String, mainFrame: Boolean = true) {
        compose.runOnUiThread {
            val web = web()
            web.webViewClient.onReceivedError(web, request(url, mainFrame), TestWebResourceError())
        }
        compose.waitForIdle()
    }

    /** The web view reports a certificate error for [url], a page or a part of one, and returns that the load was cancelled. */
    private fun certificateError(url: String): Boolean {
        val handler = TestSslErrorHandler()
        compose.runOnUiThread {
            val web = web()
            val certificate = SslCertificate("", "", Date(), Date())
            web.webViewClient.onReceivedSslError(web, handler, SslError(SslError.SSL_UNTRUSTED, certificate, url))
        }
        compose.waitForIdle()
        return handler.cancelled
    }

    private fun request(url: String, mainFrame: Boolean = true) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = mainFrame
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    /** The web view asks about a link or a redirect of the top frame to [url]. */
    private fun navigation(url: String) {
        compose.runOnUiThread { web().webViewClient.shouldOverrideUrlLoading(web(), request(url)) }
        compose.waitForIdle()
    }

    /** The web view follows a link to [url] and shows it. */
    private fun follow(url: String) {
        compose.runOnUiThread {
            val web = web()
            shadowOf(web).pushEntryToHistory(url)
            web.webViewClient.doUpdateVisitedHistory(web, url, false)
        }
        compose.waitForIdle()
    }

    @Test
    fun closeReturnsToTheScreenItWasOpenedFromAsItWasLeft() {
        start()
        compose.onNodeWithTag("field").performTextInput("aave")
        compose.onNodeWithText("Chain: All").performClick()
        compose.onNodeWithTag("list").performScrollToIndex(30)
        for (origin in listOf("explore", "category", "more", "position")) {
            if (origin != "explore") {
                compose.runOnUiThread { nav.navigate(origin) }
                compose.onNodeWithText("Chain: All").performClick()
                compose.onNodeWithTag("list").performScrollToIndex(20)
            }
            openBrowser()
            compose.onNodeWithContentDescription("Close").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("On $origin").assertIsDisplayed()
            compose.onNodeWithText("Chain: Solana").assertIsDisplayed()
            compose.onNodeWithText("Row ${if (origin == "explore") 30 else 20}").assertIsDisplayed()
        }
        compose.runOnUiThread { nav.popBackStack("explore", inclusive = false) }
        compose.onNodeWithText("aave").assertIsDisplayed()
        compose.onNodeWithText("Row 30").assertIsDisplayed()
    }

    @Test
    fun closeReturnsToExploreWithItsChainFilter() {
        compose.setContent {
            nav = rememberNavController()
            ClearAirTheme {
                NavHost(nav, startDestination = "explore") {
                    composable("explore") {
                        ExploreMarketScreen(
                            apps = MarketApps.ALL, recent = emptyList(), onClear = {}, onNetwork = {}, onArticle = {},
                            readerApps = emptySet(), onCategory = { _, _ -> }, onMore = {},
                        )
                    }
                    composable(
                        LumioRoute.BROWSER,
                        arguments = listOf(navArgument(LumioRoute.BROWSER_URL_ARG) { type = NavType.StringType }),
                    ) {
                        BrowserRoute(SITE, NetworkSelection(), onClose = { nav.closeBrowser() }, onLock = {}, onLocked = {}, ready = true)
                    }
                }
            }
        }
        compose.onNodeWithText("Solana").performClick()
        openBrowser()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Solana").assertIsSelected()
        compose.onNodeWithText("Drift, Phoenix, Pacifica").assertExists()
    }

    @Test
    fun aSecondCloseDoesNotCloseTheScreenBeneath() {
        start()
        compose.runOnUiThread { nav.navigate("category") }
        openBrowser()
        compose.runOnUiThread {
            nav.closeBrowser()
            nav.closeBrowser()
        }
        compose.waitForIdle()
        compose.onNodeWithText("On category").assertIsDisplayed()
    }

    @Test
    fun backGoesThroughTheSitesHistoryAndThenCloses() {
        start()
        openBrowser()
        compose.runOnUiThread { web().clearHistory() }
        compose.runOnUiThread { shadowOf(web()).pushEntryToHistory(SITE) }
        follow(OTHER)
        pressBack()
        assertEquals(SITE, web().copyBackForwardList().currentItem?.url)
        compose.onNodeWithContentDescription("Close").assertIsDisplayed()
        compose.runOnUiThread { web().clearHistory() }
        pressBack()
        compose.onNodeWithText("On explore").assertIsDisplayed()
    }

    @Test
    fun aPageThatDoesNotLoadSaysSoUntilItIsTriedAgain() {
        start()
        openBrowser()
        networkError("https://app.aave.com/logo.png", mainFrame = false)
        compose.onNodeWithText(FAILED).assertDoesNotExist()
        networkError(SITE)
        compose.onNodeWithText(FAILED).assertIsDisplayed()
        compose.onNodeWithText("Check your connection, then try again.").assertIsDisplayed()
        assertEquals(View.INVISIBLE, web().visibility)
        compose.onNodeWithText("Try Again").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(FAILED).assertDoesNotExist()
        assertEquals(SITE, shadowOf(web()).lastLoadedUrl)
        assertEquals(View.VISIBLE, web().visibility)
        networkError(SITE)
        // The engine's own error page begins as a load of the same address.
        compose.runOnUiThread { web().webViewClient.onPageStarted(web(), SITE, null) }
        compose.onNodeWithText(FAILED).assertIsDisplayed()
    }

    @Test
    fun aCertificateErrorOfAPartOfThePageLeavesThePageShown() {
        start()
        openBrowser()
        compose.runOnUiThread { web().webViewClient.onPageStarted(web(), SITE, null) }
        assertTrue(certificateError("${SITE}logo.png"))
        compose.onNodeWithText(FAILED).assertDoesNotExist()
        assertEquals(View.VISIBLE, web().visibility)
        assertTrue(certificateError(SITE))
        compose.onNodeWithText(FAILED).assertIsDisplayed()
    }

    @Test
    fun aCertificateErrorOfALinkOrRedirectTargetSaysThatThePageDidNotLoad() {
        start()
        openBrowser()
        // A redirect reaches the web view as a navigation, with no start of its own.
        navigation("${SITE}markets")
        assertTrue(certificateError("${SITE}markets"))
        compose.onNodeWithText(FAILED).assertIsDisplayed()
        compose.onNodeWithText("Try Again").performClick()
        compose.waitForIdle()
        assertEquals("${SITE}markets", shadowOf(web()).lastLoadedUrl)
    }

    @Test
    fun aFailedLinkToAnotherSiteNamesThatSiteAndIsTriedAgain() {
        start()
        openBrowser()
        navigation(OTHER)
        compose.onNodeWithText("Open example.org").performClick()
        compose.waitForIdle()
        networkError(OTHER)
        compose.onNodeWithText("example.org Did Not Load").assertIsDisplayed()
        compose.onNodeWithText("Try Again").performClick()
        compose.waitForIdle()
        assertEquals(OTHER, shadowOf(web()).lastLoadedUrl)
    }

    @Test
    fun backOnAFailedPageShowsThePageBefore() {
        start()
        openBrowser()
        compose.runOnUiThread { web().clearHistory() }
        compose.runOnUiThread { shadowOf(web()).pushEntryToHistory(SITE) }
        follow("${SITE}markets")
        networkError("${SITE}markets")
        pressBack()
        compose.onNodeWithText(FAILED).assertDoesNotExist()
        assertEquals(View.VISIBLE, web().visibility)
    }

    @Test
    fun closeOnAFailedPageReturnsToTheOriginAlsoAfterTryAgain() {
        start()
        compose.runOnUiThread { nav.navigate("more") }
        openBrowser()
        networkError(SITE)
        compose.onNodeWithText("Try Again").performClick()
        networkError(SITE)
        compose.onNodeWithText("Close").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("On more").assertIsDisplayed()
    }

    @Test
    fun afterALinkToAnotherSiteCloseStillReturnsToTheOrigin() {
        start()
        compose.runOnUiThread { nav.navigate("position") }
        openBrowser()
        follow(OTHER)
        networkError(OTHER)
        compose.onNodeWithText("example.org Did Not Load").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("On position").assertIsDisplayed()
        assertTrue(nav.previousBackStackEntry?.destination?.route == "explore")
    }
}
