package app.lumio.ui.market

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LocalReducedMotion
import app.lumio.market.BrowserVisit
import app.lumio.market.MarketApps
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.SiteSignFlow
import app.lumio.pair.PairedWallet
import fr.acinq.bitcoin.Base58
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The trading-key refusal of a Solana transaction gives way to the Leave sheet, like the other refusal sheets of the browser. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h2000dp-xhdpi")
class SolanaKeyRefusalSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val key = ByteArray(32) { 1 }
    private val wallet = PairedWallet(id = "w1", name = "Demo", fingerprint = 1, createdAtMs = 0, bitcoin = emptyList(), solana = listOf(key))
    private val drift = Base58.decode("dRiftyHA39MWEi3m9aunc5MzRF1JYuBsbn6VPcn33UH")
    private val grant = byteArrayOf(0x8b.toByte(), 0xcd.toByte(), 0x8d.toByte(), 0x8d.toByte(), 0x71, 0x24, 0x5e, 0xbb.toByte(), 0, 0) + ByteArray(32) { 7 }

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aHeldLinkHidesTheKeyRefusalUntilThePersonStays() = runBlocking<Unit> {
        val solana = SolanaSiteSigning(SiteSignFlow { true }, this, { wallet }, apps = MarketApps.ALL) { error("Nothing is sent.") }
        val visit = BrowserVisit("https://beefy.finance/") { false }
        compose.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) { ClearAirTheme { SolanaSignOverlay(solana, visit, onLock = {}) } }
        }
        val message = byteArrayOf(1, 0, 1, 3) + key + ByteArray(32) { 7 } + drift + ByteArray(32) { 0x42 } + byteArrayOf(1, 2, 2, 1, 0, grant.size.toByte()) + grant
        val request = SiteRequest.SignSolanaTransaction(SiteOrigin.of("https://beefy.finance")!!, Base58.encode(key), byteArrayOf(1) + ByteArray(64) + message, send = false)
        val call = async(start = CoroutineStart.UNDISPATCHED) { runCatching { solana.read(request) } }
        compose.waitUntil(10_000) { shows("Trading Key Refused") }

        compose.runOnIdle {
            visit.link("https://other.example/")
            Snapshot.sendApplyNotifications()
        }

        compose.waitUntil(10_000) { !shows("Trading Key Refused") }
        assertTrue(visit.leaving != null)
        solana.closeRefusal()
        call.await()
    }
}
