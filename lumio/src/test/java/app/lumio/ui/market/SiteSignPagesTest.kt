package app.lumio.ui.market

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.core.solana.SolanaNonce
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.market.BrowserVisit
import app.lumio.market.provider.SiteAnswer
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.sign.LenslyRequest
import app.lumio.market.sign.NORMAL_TRANSACTION_BYTES
import app.lumio.market.sign.SiteSignFlow
import app.lumio.market.sign.SiteSignJob
import app.lumio.market.sign.timingMessage
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.serialization.json.JsonNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The pages of a site's request over the browser: the buttons, Back, and what drops the request. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xhdpi")
class SiteSignPagesTest {

    @get:Rule
    val compose = createComposeRule()

    private val visit = BrowserVisit("https://jup.ag/") { it == "jup.ag" }
    private val flow = SiteSignFlow { true }
    private var browsing by mutableStateOf(true)
    private lateinit var scope: CoroutineScope

    private val key = ByteArray(32) { 1 }

    private fun ask(message: ByteArray = timingMessage(key, NORMAL_TRANSACTION_BYTES)): Deferred<SiteAnswer> {
        compose.setContent {
            scope = rememberCoroutineScope()
            LumenTheme { ClearAirTheme { if (browsing) SiteSignOverlay(flow, visit, onLock = {}) } }
        }
        val job = SiteSignJob(
            origin = SiteOrigin.of("https://jup.ag")!!,
            request = LenslyRequest.Solana(0, key, 1L, message, "jup.ag"),
            answer = { SiteAnswer.Signed(JsonNull) },
            sheet = { show, refuse ->
                Column {
                    Text("Show to Lensly", modifier = Modifier.clickable(onClick = show))
                    Text("Refuse", modifier = Modifier.clickable(onClick = refuse))
                }
            },
        )
        return compose.runOnIdle { scope.async { flow.handOff(job) } }
    }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun rejected(answer: Deferred<SiteAnswer>) {
        compose.waitUntil(5_000) { answer.isCompleted }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        assertEquals(SiteAnswer.Rejected, answer.getCompleted())
        assertNull(flow.open)
    }

    @Test
    fun theCodeAndTheScanFollowTheSheetAndCancelRequestEndsIt() {
        val answer = ask()

        compose.onNodeWithText("Show to Lensly").performClick()
        compose.onNodeWithText("Show This to Lensly").assertExists()
        compose.onNodeWithText("Solana: scan back within about a minute.").assertExists()
        compose.onNodeWithText("Next: Scan Lensly's Reply").performClick()
        compose.onNodeWithText("Point at Lensly's Reply").assertExists()
        compose.onNodeWithText("Go Back").performClick()
        compose.onNodeWithText("Cancel Request").performClick()

        rejected(answer)
        assertEquals(false, shows("Show This to Lensly"))
    }

    @Test
    fun aDurableNonceTransactionShowsNoTimeLimit() {
        ask(SolanaNonce.cancelMessage(key, ByteArray(32) { 9 }))

        compose.onNodeWithText("Show to Lensly").performClick()

        compose.onNodeWithText("Show This to Lensly").assertExists()
        assertEquals(false, shows("Solana: scan back"))
    }

    @Test
    fun openingAHeldLinkDropsTheRequest() {
        val answer = ask()
        compose.onNodeWithText("Show to Lensly").performClick()

        // The new page has not begun to load, so only the opening of the link can drop the request.
        compose.runOnIdle {
            visit.link("https://beefy.finance/")
            visit.open()
        }

        rejected(answer)
    }

    @Test
    fun anotherSiteInTheViewDropsTheRequest() {
        val answer = ask()
        compose.waitForIdle()

        compose.waitForIdle()

        compose.runOnIdle {
            visit.back("https://beefy.finance/")
            visit.committed("https://beefy.finance/")
        }
        compose.waitForIdle()

        rejected(answer)
    }

    @Test
    fun leavingTheScreenAsTheLockDoesDropsTheRequest() {
        val answer = ask()
        compose.onNodeWithText("Show to Lensly").performClick()

        compose.runOnIdle { browsing = false }

        rejected(answer)
    }

    @Test
    fun theExpiredPageClosesBackToTheSite() {
        compose.setContent { ClearAirTheme { RequestExpiredPage("jup.ag", onDone = { browsing = false }, onLock = {}) } }

        compose.onNodeWithText("This Request Expired").assertExists()
        compose.onNodeWithText("Back to jup.ag").performClick()

        assertEquals(false, browsing)
    }
}
