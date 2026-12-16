package app.lumio.ui.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.market.BrowserVisit
import app.lumio.market.sign.SolanaReading
import app.lumio.market.sign.SolanaSheet
import app.lumio.market.sign.message.SignRefusal
import app.lumio.market.sign.readSolanaTransaction
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.market.BrowserScreen
import app.lumio.ui.market.RefusedSheet
import app.lumio.ui.market.SiteSendFailedPage
import app.lumio.ui.market.SiteSendingPage
import app.lumio.ui.market.SolanaSignSheet
import fr.acinq.bitcoin.Base58
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val HOST = "jup.ag"
private const val SOLANA_ACCOUNT = "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk"

private val OWNER = Base58.decode("4BZp4ci5rhNYqbayj1uppeTas1osK2Q4b74x7UENC5Hd")
private val OTHER = Base58.decode("7xKXtg2CW87d97TXJSDpbD5jBkheTqA83TZRuJosgAsU")
private val PROGRAM = Base58.decode("JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4")

/** The sheet of the transaction of one instruction of [program], read from its bytes. */
private fun sheetOf(program: ByteArray, data: ByteArray): SolanaSheet {
    val message = byteArrayOf(1, 0, 1, 3) + OWNER + OTHER + program + ByteArray(32) { 7 } + byteArrayOf(1, 2, 2, 0, 1, data.size.toByte()) + data
    val reading = readSolanaTransaction(HOST, byteArrayOf(1) + ByteArray(64) + message, listOf(OWNER), 0, 1L)
    return (reading as SolanaReading.Ready).sheet
}

private val swap = sheetOf(PROGRAM, byteArrayOf(9))

/** A System transfer of 0.002 SOL. */
private val send = sheetOf(ByteArray(32), byteArrayOf(2, 0, 0, 0, 0x80.toByte(), 0x84.toByte(), 0x1e, 0, 0, 0, 0, 0))

private val LOOKUP_REFUSAL = SignRefusal(
    "This transaction moves funds or control using an account from an address lookup table. Lensly cannot check that account offline and refuses it, " +
        "so Lumio did not pass it to Lensly.",
)

/** A Solana transaction of a site at 100% and 200% font: its sheets, its refusal, the send and the line after it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SolanaSignScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun swapSheet() = compose.sheetFrame("site_solana_sheet", swap)

    @Test fun swapSheetLarge() = compose.sheetFrame("site_solana_sheet_large", swap, large = true)

    @Test fun sendSheet() = compose.sheetFrame("site_solana_sheet_send", send)

    @Test fun sendSheetLarge() = compose.sheetFrame("site_solana_sheet_send_large", send, large = true)

    @Test fun refused() = compose.refusedFrame("site_solana_refused")

    @Test fun refusedLarge() = compose.refusedFrame("site_solana_refused_large", large = true)

    @Test fun sending() = compose.sendingFrame("site_solana_sending")

    @Test fun sendingLarge() = compose.sendingFrame("site_solana_sending_large", large = true)

    @Test fun notTaken() = compose.failedFrame("site_solana_not_taken", unknown = false)

    @Test fun notTakenLarge() = compose.failedFrame("site_solana_not_taken_large", unknown = false, large = true)

    @Test fun unknown() = compose.failedFrame("site_solana_unknown", unknown = true)

    @Test fun unknownLarge() = compose.failedFrame("site_solana_unknown_large", unknown = true, large = true)

    @Test fun sent() = compose.sentFrame("site_solana_sent")

    @Test fun sentLarge() = compose.sentFrame("site_solana_sent_large", large = true)
}

/** The frames of [SolanaSignScreenshotTest] on the light page. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SolanaSignLightScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun swapSheet() = compose.sheetFrame("site_solana_sheet_light", swap)

    @Test fun swapSheetLarge() = compose.sheetFrame("site_solana_sheet_large_light", swap, large = true)

    @Test fun sendSheet() = compose.sheetFrame("site_solana_sheet_send_light", send)

    @Test fun sendSheetLarge() = compose.sheetFrame("site_solana_sheet_send_large_light", send, large = true)

    @Test fun refused() = compose.refusedFrame("site_solana_refused_light")

    @Test fun refusedLarge() = compose.refusedFrame("site_solana_refused_large_light", large = true)

    @Test fun sending() = compose.sendingFrame("site_solana_sending_light")

    @Test fun sendingLarge() = compose.sendingFrame("site_solana_sending_large_light", large = true)

    @Test fun notTaken() = compose.failedFrame("site_solana_not_taken_light", unknown = false)

    @Test fun notTakenLarge() = compose.failedFrame("site_solana_not_taken_large_light", unknown = false, large = true)

    @Test fun unknown() = compose.failedFrame("site_solana_unknown_light", unknown = true)

    @Test fun unknownLarge() = compose.failedFrame("site_solana_unknown_large_light", unknown = true, large = true)

    @Test fun sent() = compose.sentFrame("site_solana_sent_light")

    @Test fun sentLarge() = compose.sentFrame("site_solana_sent_large_light", large = true)
}

private fun ComposeContentTestRule.frame(name: String, large: Boolean, content: @Composable () -> Unit) =
    lumioSnapshot(
        name = name,
        frame = if (large) DpSize(360.dp, 600.dp) else DpSize(360.dp, 740.dp),
        fontScale = if (large) 2f else 1f,
        content = content,
    )

@Composable
private fun Browser(sentTo: String? = null, sheet: @Composable () -> Unit = {}) {
    BrowserScreen(
        visit = BrowserVisit("https://$HOST/") { it == HOST },
        network = "Solana",
        networkIcon = AssetIconSpec.Solana,
        onClose = {},
        onLock = {},
        onOpenLink = {},
        account = "Demo 0",
        sentTo = sentTo,
        sheet = sheet,
    ) { Box(it) }
}

private fun ComposeContentTestRule.sheetFrame(name: String, sheet: SolanaSheet, large: Boolean = false) =
    frame(name, large) { Browser { SolanaSignSheet(HOST, "Demo 0", SOLANA_ACCOUNT, sheet, onShow = {}, onRefuse = {}) } }

private fun ComposeContentTestRule.refusedFrame(name: String, large: Boolean = false) =
    frame(name, large) { Browser { RefusedSheet(true, HOST, LOOKUP_REFUSAL.reason, LOOKUP_REFUSAL.note, onBack = {}) } }

private fun ComposeContentTestRule.sendingFrame(name: String, large: Boolean = false) =
    frame(name, large) { SiteSendingPage("Solana", onClose = {}, onLock = {}) }

private fun ComposeContentTestRule.failedFrame(name: String, unknown: Boolean, large: Boolean = false) =
    frame(name, large) {
        SiteSendFailedPage(
            host = HOST,
            network = "Solana",
            unknown = unknown,
            words = "The network refused the transaction: the account does not hold enough for the amount and the fee.",
            onTryAgain = {},
            onDone = {},
            onLock = {},
        )
    }

private fun ComposeContentTestRule.sentFrame(name: String, large: Boolean = false) = frame(name, large) { Browser(sentTo = "Solana") }
