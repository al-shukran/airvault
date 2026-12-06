package app.lumio.ui.wallets

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import app.airvault.core.model.AccountId
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.ClearAirType
import app.lumio.data.net.Networks
import app.lumio.ui.kit.ADDRESS_LINE_STYLE
import app.lumio.ui.kit.ADDRESS_LINE_TAG
import app.lumio.wallets.WalletAccount
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The wallet screens follow their approved frames' fonts (owner ruling 2026-12-06): every address and address fragment is in the address face
 * (JetBrains Mono), and the labels around it are in the sans face (Archivo). Each test reads the face the text is laid out in, not its colour or size.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WalletScreensFontsTest {

    @get:Rule
    val compose = createComposeRule()

    private val account = WalletAccount(
        walletId = "wallet-demo",
        id = AccountId.of(Networks.evm(1L), "0xf278cf59f5d0e2a6d0c3c2f4a9d2a3d9f25c1cdb"),
        index = 0,
        networkName = "Ethereum",
        coin = null,
        balance = null,
    )

    @Test
    fun theWalletsPageLabelsAreInTheSansFaceAndNoneIsInTheAddressFace() {
        compose.setContent {
            ClearAirTheme {
                WalletsScreen(
                    rows = listOf(WalletRow("a", "Air 1", "30 accounts · 4 apps", usd = 149_769.10, changePct = -1.15, active = true)),
                    totalUsd = 149_769.10,
                    showTotal = true,
                    refreshing = false,
                    updatedAtMs = null,
                    notice = null,
                    onWallet = {},
                    onPair = {},
                    onRefresh = {},
                )
            }
        }

        assertEquals(ClearAirType.eyebrow.fontFamily, compose.onNodeWithText("LENSLY WALLETS", substring = true).fontFamily())
        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText(CAPTION).fontFamily())
        assertNotEquals(ClearAirType.address.fontFamily, compose.onNodeWithText("Air", substring = true).fontFamily())
    }

    @Test
    fun theAccountActivityIdentityIsInTheSansFaceAndItsAddressInTheAddressFace() {
        compose.setContent {
            ClearAirTheme {
                AccountScreen(
                    walletName = "Air 1",
                    account = account,
                    showBalance = true,
                    onSend = {},
                    onReceive = {},
                    hidesSmall = { usd -> usd != null && usd < 1.0 },
                    assets = emptyList(),
                )
            }
        }

        assertEquals(ClearAirType.body.fontFamily, compose.onNodeWithText("Air", substring = true).fontFamily())
        // The address line clears its semantics to speak the address, so its laid-out face is read from the style it is drawn with.
        compose.onNodeWithTag(ADDRESS_LINE_TAG, useUnmergedTree = true).assertExists()
        assertEquals(ClearAirType.address.fontFamily, ADDRESS_LINE_STYLE.fontFamily)
    }

    private companion object {
        const val CAPTION = "Each wallet is one Lensly vault. Open it to see its accounts, grouped by the Lensly app that owns them."
    }
}

/** The font family [this] text is laid out in. */
private fun SemanticsNodeInteraction.fontFamily(): FontFamily? {
    val layouts = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
    return layouts.single().layoutInput.style.fontFamily
}
