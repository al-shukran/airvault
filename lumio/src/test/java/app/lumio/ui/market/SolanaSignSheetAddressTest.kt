package app.lumio.ui.market

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.airvault.core.model.AddressGroups
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LocalReducedMotion
import app.lumio.market.BrowserVisit
import app.lumio.market.MarketApps
import app.lumio.market.provider.SiteOrigin
import app.lumio.market.provider.SiteRequest
import app.lumio.market.sign.SiteSignFlow
import app.lumio.market.sign.SolanaBlock
import app.lumio.market.sign.SolanaLine
import app.lumio.market.sign.SolanaSheet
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

/** The Solana sign sheet shows the account address and each lookup table, which the person reads before signing. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h2000dp-xhdpi")
class SolanaSignSheetAddressTest {
    @get:Rule
    val compose = createComposeRule()

    private val key = ByteArray(32) { 1 }
    private val account = Base58.encode(key)
    private val table = Base58.encode(ByteArray(32) { 9 })
    private val wallet = PairedWallet(id = "w1", name = "Demo", fingerprint = 1, createdAtMs = 0, bitcoin = emptyList(), solana = listOf(key))

    private fun shows(text: String) = compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun sheet(vararg lines: SolanaLine) = SolanaSheet(emptyList(), listOf(SolanaBlock(null, lines.toList())), "0.000005 SOL", listOf("Demo note."))

    /** One lamport from [from] to another account, in a legacy transaction with one signature. */
    private fun transfer(from: ByteArray): ByteArray {
        val data = byteArrayOf(2, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0)
        val message = byteArrayOf(1, 0, 1, 3) + from + ByteArray(32) { 7 } + ByteArray(32) + ByteArray(32) { 0x42 } +
            byteArrayOf(1, 2, 2, 0, 1, data.size.toByte()) + data
        return byteArrayOf(1) + ByteArray(64) + message
    }

    @Test
    fun aLookupLineShowsItsIndexAndItsTableAddress() {
        compose.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                ClearAirTheme { SolanaSignSheet("jup.ag", "Demo", account, sheet(SolanaLine.Lookup("Token Mint", table, 7)), {}, {}) }
            }
        }

        assertTrue(shows("Lookup table, index 7"), "The lookup line")
        assertTrue(shows(AddressGroups.group(table)), "The table address")
    }

    @Test
    fun theAccountAddressGivenIsShownUnderItsLabel() {
        compose.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                ClearAirTheme { SolanaSignSheet("jup.ag", "Demo", account, sheet(), {}, {}) }
            }
        }

        assertTrue(shows("Account Address"), "The label")
        assertTrue(shows(AddressGroups.group(account)), "The account address")
    }

    @Test
    fun theSheetOfASiteTransactionShowsTheRequestsAccountAddressNotItsName() = runBlocking<Unit> {
        val flow = SiteSignFlow { true }
        val solana = SolanaSiteSigning(flow, this, { wallet }, apps = MarketApps.ALL) { error("Nothing is sent.") }
        val visit = BrowserVisit("https://jup.ag/") { false }
        compose.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                ClearAirTheme {
                    SiteSignOverlay(flow, visit, onLock = {})
                    SolanaSignOverlay(solana, visit, onLock = {})
                }
            }
        }
        val request = SiteRequest.SignSolanaTransaction(SiteOrigin.of("https://jup.ag")!!, account, transfer(key), send = false)
        val answer = async(start = CoroutineStart.UNDISPATCHED) { solana.handOff(request, solana.read(request)) }
        compose.waitUntil(10_000) { shows("Sign a Request from jup.ag?") }

        assertTrue(shows("Account Address"), "The label")
        assertTrue(shows(AddressGroups.group(account)), "The account address of the request")
        compose.onNodeWithText("Refuse").performClick()
        answer.await()
    }
}
