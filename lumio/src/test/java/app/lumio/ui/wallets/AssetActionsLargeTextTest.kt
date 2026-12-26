package app.lumio.ui.wallets

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.evm.EvmSettings
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.settings.EvmSettingsSection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** At font scale 2.0 on a 360 dp phone, the labels of the asset's actions and of Add Custom Network show whole (#4119). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssetActionsLargeTextTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun receiveKeepsOneLineBesideALongSendLabel() {
        show { AssetActions(asset = asset("WSTETH"), onSend = {}, onReceive = {}) }

        assertWhole("Send WSTETH")
        assertEquals("Receive is one word, on one line", 1, layoutOf("Receive").lineCount)
        assertWhole("Receive")
    }

    @Test
    fun aLongSendLabelWrapsInsteadOfBeingCut() {
        show { AssetActions(asset = asset(LONG_SYMBOL), onSend = {}, onReceive = {}) }

        assertWhole("Send $LONG_SYMBOL")
    }

    @Test
    fun addCustomNetworkShowsWhole() {
        show {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                EvmSettingsSection(EvmSettings(), emptyList(), emptyMap(), false, null, {}, { _, _ -> }, {}, {}, {})
            }
        }

        assertWhole("Add Custom Network")
    }

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
            ClearAirTheme { Box(Modifier.width(360.dp)) { content() } }
        }
    }

    private fun layoutOf(text: String): TextLayoutResult {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        return mutableListOf<TextLayoutResult>().also { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }.single()
    }

    private fun assertWhole(text: String) {
        val layout = layoutOf(text)
        assertEquals("$text is cut", text.length, layout.getLineEnd(layout.lineCount - 1))
    }

    private fun asset(symbol: String) = AssetRowModel(
        assetKey = symbol, symbol = symbol, name = symbol, network = "Ethereum", amountText = "1", usd = 1.0, icon = AssetIconSpec.Letter("W"),
        assetId = null, isNative = false, testnet = false, zero = false,
    )

    private companion object {
        const val LONG_SYMBOL = "WSTETHWSTETHWSTETH"
    }
}
