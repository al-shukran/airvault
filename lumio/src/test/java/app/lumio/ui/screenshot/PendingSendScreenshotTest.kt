package app.lumio.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lumio.transactions.BtcPendingFrames
import app.lumio.transactions.PendingSendFrames
import app.lumio.transactions.PendingSendView
import app.lumio.transactions.SolanaPendingFrames
import app.lumio.ui.send.PendingSendPage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goldens of Pending Send (#2764 T1), with the approved frames' sample data, at 411 dp and 100 % and at 360 dp and 130 %, in the dark theme and
 * the light one: an ETH send (pend-eth), a USDC send (pend-usdc), and an ETH send with its cancel out (cancelling-eth, #2805 T6), and the outcomes (#2764 T2): the cancel confirmed
 * (cancelled-eth) and the send confirmed before it (late-eth); and a Bitcoin send (#2764 T4): pending (pend-btc), its cancel confirmed after a replacement
 * (history-btc), and the send confirmed before its cancel (late-btc); and a Solana send (#2764 T5): pending (pend-sol), its cancel landed (cancelled-sol),
 * and the send landed before its cancel (late-sol). Recorded with `record-goldens.yml`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LUMIO_DARK_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PendingSendScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    /** The frames' 360 dp phone, at 130 % font. */
    private val small = DpSize(360.dp, 800.dp)

    @Composable
    private fun Page(view: PendingSendView) = PendingSendPage(
        view = view,
        onCancel = {},
        onExplorer = {},
        onClose = {},
        backLabel = "",
        onBack = {},
        onLock = {},
        onReplace = {},
    )

    @Test
    fun pendEth() = compose.lumioSnapshot("pend_eth") { Page(PendingSendFrames.pendEth()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pendEthLight() = compose.lumioSnapshot("pend_eth_light") { Page(PendingSendFrames.pendEth()) }

    @Test
    fun pendEthLargeFont() = compose.lumioSnapshot("pend_eth_font_1_3", frame = small, fontScale = 1.3f) { Page(PendingSendFrames.pendEth()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pendEthLargeFontLight() = compose.lumioSnapshot("pend_eth_font_1_3_light", frame = small, fontScale = 1.3f) { Page(PendingSendFrames.pendEth()) }

    @Test
    fun pendUsdc() = compose.lumioSnapshot("pend_usdc") { Page(PendingSendFrames.pendUsdc()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pendUsdcLight() = compose.lumioSnapshot("pend_usdc_light") { Page(PendingSendFrames.pendUsdc()) }

    @Test
    fun pendUsdcLargeFont() = compose.lumioSnapshot("pend_usdc_font_1_3", frame = small, fontScale = 1.3f) { Page(PendingSendFrames.pendUsdc()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pendUsdcLargeFontLight() = compose.lumioSnapshot("pend_usdc_font_1_3_light", frame = small, fontScale = 1.3f) { Page(PendingSendFrames.pendUsdc()) }

    @Test
    fun cancellingEth() = compose.lumioSnapshot("cancelling_eth") { Page(PendingSendFrames.cancellingEth()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancellingEthLight() = compose.lumioSnapshot("cancelling_eth_light") { Page(PendingSendFrames.cancellingEth()) }

    @Test
    fun cancellingEthLargeFont() = compose.lumioSnapshot("cancelling_eth_font_1_3", frame = small, fontScale = 1.3f) { Page(PendingSendFrames.cancellingEth()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancellingEthLargeFontLight() =
        compose.lumioSnapshot("cancelling_eth_font_1_3_light", frame = small, fontScale = 1.3f) { Page(PendingSendFrames.cancellingEth()) }

    @Test
    fun cancelledEth() = compose.lumioSnapshot("cancelled_eth") { Page(PendingSendFrames.cancelledEth()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelledEthLight() = compose.lumioSnapshot("cancelled_eth_light") { Page(PendingSendFrames.cancelledEth()) }

    @Test
    fun cancelledEthLargeFont() = compose.lumioSnapshot("cancelled_eth_font_1_3", frame = small, fontScale = 1.3f) { Page(PendingSendFrames.cancelledEth()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelledEthLargeFontLight() = compose.lumioSnapshot("cancelled_eth_font_1_3_light", frame = small, fontScale = 1.3f) { Page(PendingSendFrames.cancelledEth()) }

    @Test
    fun lateEth() = compose.lumioSnapshot("late_eth") { Page(PendingSendFrames.lateEth()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun lateEthLight() = compose.lumioSnapshot("late_eth_light") { Page(PendingSendFrames.lateEth()) }

    @Test
    fun lateEthLargeFont() = compose.lumioSnapshot("late_eth_font_1_3", frame = small, fontScale = 1.3f) { Page(PendingSendFrames.lateEth()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun lateEthLargeFontLight() = compose.lumioSnapshot("late_eth_font_1_3_light", frame = small, fontScale = 1.3f) { Page(PendingSendFrames.lateEth()) }

    @Test
    fun pendBtc() = compose.lumioSnapshot("pend_btc") { Page(BtcPendingFrames.pendBtc()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pendBtcLight() = compose.lumioSnapshot("pend_btc_light") { Page(BtcPendingFrames.pendBtc()) }

    @Test
    fun pendBtcLargeFont() = compose.lumioSnapshot("pend_btc_font_1_3", frame = small, fontScale = 1.3f) { Page(BtcPendingFrames.pendBtc()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pendBtcLargeFontLight() = compose.lumioSnapshot("pend_btc_font_1_3_light", frame = small, fontScale = 1.3f) { Page(BtcPendingFrames.pendBtc()) }

    @Test
    fun historyBtc() = compose.lumioSnapshot("history_btc") { Page(BtcPendingFrames.historyBtc()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun historyBtcLight() = compose.lumioSnapshot("history_btc_light") { Page(BtcPendingFrames.historyBtc()) }

    @Test
    fun historyBtcLargeFont() = compose.lumioSnapshot("history_btc_font_1_3", frame = small, fontScale = 1.3f) { Page(BtcPendingFrames.historyBtc()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun historyBtcLargeFontLight() = compose.lumioSnapshot("history_btc_font_1_3_light", frame = small, fontScale = 1.3f) { Page(BtcPendingFrames.historyBtc()) }

    @Test
    fun lateBtc() = compose.lumioSnapshot("late_btc") { Page(BtcPendingFrames.lateBtc()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun lateBtcLight() = compose.lumioSnapshot("late_btc_light") { Page(BtcPendingFrames.lateBtc()) }

    @Test
    fun lateBtcLargeFont() = compose.lumioSnapshot("late_btc_font_1_3", frame = small, fontScale = 1.3f) { Page(BtcPendingFrames.lateBtc()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun lateBtcLargeFontLight() = compose.lumioSnapshot("late_btc_font_1_3_light", frame = small, fontScale = 1.3f) { Page(BtcPendingFrames.lateBtc()) }

    @Test
    fun pendSol() = compose.lumioSnapshot("pend_sol") { Page(SolanaPendingFrames.pendSol()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pendSolLight() = compose.lumioSnapshot("pend_sol_light") { Page(SolanaPendingFrames.pendSol()) }

    @Test
    fun pendSolLargeFont() = compose.lumioSnapshot("pend_sol_font_1_3", frame = small, fontScale = 1.3f) { Page(SolanaPendingFrames.pendSol()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun pendSolLargeFontLight() = compose.lumioSnapshot("pend_sol_font_1_3_light", frame = small, fontScale = 1.3f) { Page(SolanaPendingFrames.pendSol()) }

    @Test
    fun cancelledSol() = compose.lumioSnapshot("cancelled_sol") { Page(SolanaPendingFrames.cancelledSol()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelledSolLight() = compose.lumioSnapshot("cancelled_sol_light") { Page(SolanaPendingFrames.cancelledSol()) }

    @Test
    fun cancelledSolLargeFont() = compose.lumioSnapshot("cancelled_sol_font_1_3", frame = small, fontScale = 1.3f) { Page(SolanaPendingFrames.cancelledSol()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun cancelledSolLargeFontLight() = compose.lumioSnapshot("cancelled_sol_font_1_3_light", frame = small, fontScale = 1.3f) { Page(SolanaPendingFrames.cancelledSol()) }

    @Test
    fun lateSol() = compose.lumioSnapshot("late_sol") { Page(SolanaPendingFrames.lateSol()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun lateSolLight() = compose.lumioSnapshot("late_sol_light") { Page(SolanaPendingFrames.lateSol()) }

    @Test
    fun lateSolLargeFont() = compose.lumioSnapshot("late_sol_font_1_3", frame = small, fontScale = 1.3f) { Page(SolanaPendingFrames.lateSol()) }

    @Test
    @Config(qualifiers = LUMIO_LIGHT_QUALIFIERS)
    fun lateSolLargeFontLight() = compose.lumioSnapshot("late_sol_font_1_3_light", frame = small, fontScale = 1.3f) { Page(SolanaPendingFrames.lateSol()) }
}
