package app.lumio.ui.send

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LumenTheme
import app.lumio.approvals.RevokeCopy
import app.lumio.approvals.SpenderSource
import app.lumio.transactions.PendingSendFrames
import app.lumio.transactions.PendingSendView
import app.lumio.ui.approvals.RevokeDroppedPage
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The sending account's address is in the address face in the notes of Pending Send and of a revoke that did not confirm. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h1600dp-port-420dpi")
class AccountAddressFaceTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(content: @Composable () -> Unit) = compose.setContent { LumenTheme { ClearAirTheme { content() } } }

    /** The address face holds every group of [address] in the text that says [words]. */
    private fun assertInAddressFace(words: String, address: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val text = layouts.single().layoutInput.text
        val run = groupAddress(address)
        val start = text.text.indexOf(run)
        assertEquals(
            ClearAirType.address.fontFamily,
            text.spanStyles.lastOrNull { start >= 0 && it.start <= start && it.end >= start + run.length }?.item?.fontFamily,
            "The account's address is not in the address face: ${text.text}",
        )
    }

    @Test
    fun theNotesOfASendWithACancelOutAndOfAConfirmedCancelSetTheAddress() {
        var view: PendingSendView by mutableStateOf(PendingSendFrames.cancellingEth())
        show { PendingSendPage(view = view, onCancel = null, onExplorer = null, onClose = {}, backLabel = "Back", onBack = {}, onLock = {}, onReplace = null) }
        assertInAddressFace("stays in", PendingSendFrames.ME)

        view = PendingSendFrames.cancelledEth()
        assertInAddressFace("is still in", PendingSendFrames.ME)
    }

    @Test
    fun theNoteOfARevokeThatDidNotConfirmSetsTheAddress() {
        val copy = RevokeCopy(
            symbol = "USDT", tokenName = "Tether USD", decimals = 6, network = "Ethereum", chainId = 1L, coin = "ETH", coinDecimals = 18,
            spender = "Unknown Spender", source = SpenderSource.UNKNOWN, spenderAddress = "0x9c2B7a41E0d83F5a61c7D4b0e2A9F13c58E6d70B",
            account = "PulsarNova", index = 5, walletName = "Air 1", owner = PendingSendFrames.ME,
        )
        show { RevokeDroppedPage(copy = copy, nonce = 41, explorerLabel = null, onExplorer = {}, onBack = {}, backLabel = "Back", onLock = {}) }
        assertInAddressFace("used nonce 41", PendingSendFrames.ME)
    }
}
