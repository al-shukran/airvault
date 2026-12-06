package app.lumio.ui.kit

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.web3j.crypto.Keys

/** The address grid of a card, such as the Tx Detail To card, shows an EVM address in its EIP-55 case, as the rows and headers do (#1799). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClearAirAddressGridTest {
    @get:Rule
    val compose = createComposeRule()

    private val lower = "0xf278cf59f5d0e2a6d0c3c2f4a9d2a3d9f25c1cdb"
    private val checksum = Keys.toChecksumAddress(lower)

    @Test
    fun aLowerCaseStoredEvmAddressIsShownInChecksumCase() {
        compose.setContent { ClearAirTheme { ClearAirAddressGrid(address = lower) } }

        compose.onNodeWithText(groupAddress(checksum)).assertExists()
    }
}
