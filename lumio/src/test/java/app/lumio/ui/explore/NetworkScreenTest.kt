package app.lumio.ui.explore

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.RowStack
import app.lumio.ui.settings.ProviderRow
import app.lumio.ui.settings.ProviderStatus
import app.lumio.ui.settings.providerName
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Network page shows the chains group and the data providers group of the Explore tab, with the same rows and destinations. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NetworkScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val chains = listOf(
        ChainRow("Ethereum", "Layer 1 · 4 of your accounts", AssetIconSpec.Bitcoin),
        ChainRow("Base", "L2 on Ethereum · ID 8453", AssetIconSpec.Solana),
    )
    private val providers = listOf(ProviderRow("blockscout", true, true, null, ProviderStatus.Ready))

    @Composable
    private fun Page(onChains: () -> Unit = {}, onProviders: () -> Unit = {}, onProvider: (String) -> Unit = {}) {
        ClearAirTheme {
            RowStack(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                NetworkScreen(
                    chains = chains,
                    networks = 2,
                    providers = providers,
                    providerCount = 1,
                    onChains = onChains,
                    onProviders = onProviders,
                    onProvider = onProvider,
                )
            }
        }
    }

    @Test
    fun theChainsGroupAndTheDataProvidersGroupDrawTheirRowsAndCounts() {
        compose.setContent { Page() }

        compose.onNodeWithText("Chains and L2s", ignoreCase = true).assertIsDisplayed()
        compose.onNodeWithText("All 2").assertIsDisplayed()
        compose.onNodeWithText("Ethereum").assertIsDisplayed()
        compose.onNodeWithText("Layer 1 · 4 of your accounts").assertIsDisplayed()
        compose.onNodeWithText("Base").assertIsDisplayed()
        compose.onNodeWithText("L2 on Ethereum · ID 8453").assertIsDisplayed()
        compose.onNodeWithText("Data Providers", ignoreCase = true).assertIsDisplayed()
        compose.onNodeWithText("All 1").assertIsDisplayed()
        compose.onNodeWithText(providerName("blockscout")).assertIsDisplayed()
    }

    @Test
    fun theRowsAndTheirActionsOpenTheSameDestinationsAsTheExploreTab() {
        val opened = mutableListOf<String>()
        compose.setContent {
            Page(
                onChains = { opened += "chains" },
                onProviders = { opened += "providers" },
                onProvider = { opened += "provider:$it" },
            )
        }

        compose.onNodeWithText("Base").performClick()
        compose.onNodeWithText("All 2").performClick()
        compose.onNodeWithText(providerName("blockscout")).performClick()
        compose.onNodeWithText("All 1").performClick()

        assertEquals(listOf("chains", "chains", "provider:blockscout", "providers"), opened)
    }
}
