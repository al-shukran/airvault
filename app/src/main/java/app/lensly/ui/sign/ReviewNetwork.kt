package app.lensly.ui.sign

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import app.airvault.core.model.ChainId
import app.lensly.app.ALGORAND_FAMILY
import app.lensly.app.BITCOIN_FAMILY
import app.lensly.app.EVM_FAMILY
import app.lensly.app.SOLANA_FAMILY
import app.lensly.core.registry.NetworkEntry
import app.lensly.ui.components.AlgorandIcon
import app.lensly.ui.components.ChainIcon
import app.lensly.ui.components.BitcoinIcon
import app.lensly.ui.components.NetworkLogo
import app.lensly.ui.components.SolanaIcon

/** The name of a chain ID that the registry does not hold. */
internal fun unknownNetworkName(chainId: Long): String = "Unknown network (chain id $chainId)"

/** Ethereum mainnet, which every review knows, and its registry name. */
private val ETHEREUM_MAINNET = ChainId("${EVM_FAMILY.namespace}:1")
private const val ETHEREUM_NAME = "Ethereum"

/** The registry network of an EVM [chain], by its chain id, or null when the chain is not EVM or the registry does not list it. */
internal fun networkOf(chain: ChainId, networks: List<NetworkEntry>): NetworkEntry? =
    networks.firstOrNull { ChainId("${EVM_FAMILY.namespace}:${it.chainId}") == chain }

/**
 * The logo of the network a request or a record is on, shared by the reviews and the history. A chain of Bitcoin, Solana or Algorand shows
 * its own logo. Any other chain shows the registry's logo of the network named [networkName], looked up by its name. A network with no logo,
 * and a name the registry does not list, show a letter of the name, never the Ethereum logo. Ethereum mainnet is the exception: it always shows
 * the Ethereum logo, even before the registry has loaded (#2075). A history record names only its address's chain family, so the name must match too.
 */
@Composable
internal fun ChainNetworkLogo(chain: ChainId?, networkName: String?, networks: List<NetworkEntry>, size: Dp) {
    if (chain == ETHEREUM_MAINNET && networkName == ETHEREUM_NAME) {
        ChainIcon(network = null, size = size)
        return
    }
    when (chain?.namespace) {
        BITCOIN_FAMILY.namespace -> BitcoinIcon(size = size)
        SOLANA_FAMILY.namespace -> SolanaIcon(size = size)
        ALGORAND_FAMILY.namespace -> AlgorandIcon(size = size)
        else -> NetworkLogo(name = networkName, networks = networks, size = size)
    }
}
