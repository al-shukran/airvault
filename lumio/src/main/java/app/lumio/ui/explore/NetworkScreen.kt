package app.lumio.ui.explore

import androidx.compose.runtime.Composable
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.settings.ProviderRow

/**
 * The body of the Network page: the chains group and the data providers group of the Explore tab, with the same rows and destinations. [onChains] opens the
 * Networks page, [onProviders] the Data providers page and [onProvider] a provider's page. The page header is drawn by the route. [onTiming] is set in
 * debug builds only, and adds the row that opens the Solana scan timing.
 */
@Composable
fun NetworkScreen(
    chains: List<ChainRow>,
    networks: Int,
    providers: List<ProviderRow>,
    providerCount: Int,
    onChains: () -> Unit,
    onProviders: () -> Unit,
    onProvider: (String) -> Unit,
    onTiming: (() -> Unit)? = null,
) {
    ExploreChainsGroup(chains = chains, networks = networks, onChains = onChains)
    ExploreProvidersGroup(providers = providers, providerCount = providerCount, onProviders = onProviders, onProvider = onProvider)
    onTiming?.let { ClearAirRow(title = "Solana Scan Timing", onClick = it) }
}
