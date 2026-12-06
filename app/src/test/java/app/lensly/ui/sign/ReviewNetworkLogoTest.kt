package app.lensly.ui.sign

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.airvault.core.model.ChainId
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The network mark of an Ethereum mainnet address row is the Ethereum logo, even before the registry has loaded: a review reads the
 * registry asynchronously, and the initials disc of its name ("E") must never show for a chain that is always known (#2075).
 */
@RunWith(RobolectricTestRunner::class)
class ReviewNetworkLogoTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun anEthereumMainnetRowNeverShowsTheInitialsDiscWhileTheRegistryIsEmpty() {
        compose.setContent {
            LumenTheme {
                ChainNetworkLogo(chain = ChainId("eip155:1"), networkName = "Ethereum", networks = emptyList(), size = 16.dp)
            }
        }

        compose.onNodeWithText("E").assertDoesNotExist()
    }

    @Test
    fun aNetworkNamedOtherThanEthereumNeverShowsTheEthereumLogo() {
        // A history record's chain is only its address's family, so chain 1 is not proof of Ethereum mainnet (#2075).
        compose.setContent {
            LumenTheme {
                ChainNetworkLogo(chain = ChainId("eip155:1"), networkName = "Monad Testnet", networks = emptyList(), size = 16.dp)
            }
        }

        compose.onNodeWithText("M").assertExists()
    }
}
