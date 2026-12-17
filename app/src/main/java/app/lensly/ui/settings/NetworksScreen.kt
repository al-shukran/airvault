package app.lensly.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.lensly.core.registry.FeeModel
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.TokenEntry
import app.lensly.ui.components.ChainIcon
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.LenslySegmentedControl
import app.lensly.ui.components.ListRow
import app.lensly.ui.components.RowArrow
import app.lensly.ui.components.settingsIslandItems
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.fullLine


/** The filters of the Networks screen: every network, the mainnets, or the testnets. */
internal enum class NetworkFilter(val label: String) {
    ALL("All"),
    MAINNETS("Mainnets"),
    TESTNETS("Testnets");

    /** True when [network] is listed under this filter. */
    fun keeps(network: NetworkEntry): Boolean = when (this) {
        ALL -> true
        MAINNETS -> !network.testnet
        TESTNETS -> network.testnet
    }
}

/** The logo on a network row. */
private val NETWORK_ICON_SIZE = 40.dp

/** The first rows fade in one after another, [WAVE_STEP_MS] apart. Later rows fade in at once, so scrolling is not held up. */
private const val WAVE_ROWS = 8
private const val WAVE_STEP_MS = 60
private const val REVEAL_MS = 250

/**
 * The networks Lensly can sign for, one island of rows. A filter picks all of them, the mainnets or the testnets. A row shows the
 * network's logo, name, chain ID, native symbol and a Testnet chip, and a tap on it opens the fee model and the number of tokens the
 * network supports. The rows fade in as the screen first shows. [networks] and [tokens] are the catalog as read.
 */
@Composable
fun NetworksScreen(
    networks: List<NetworkEntry>,
    tokens: List<TokenEntry>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var filter by remember { mutableStateOf(NetworkFilter.ALL) }
    var expanded by remember { mutableStateOf(emptySet<Long>()) }
    val tokenCounts = remember(tokens) { tokens.groupingBy { it.chainId }.eachCount() }
    val shown = networks.filter(filter::keeps)

    LenslyScreen(title = "Networks", modifier = modifier, onBack = onBack, scrollable = false) {
        CatalogIntro(
            text = "Lensly can sign for these networks offline. Others are signed with a warning.",
        )
        LenslySegmentedControl(
            options = NetworkFilter.entries,
            selected = filter,
            label = { it.label },
            onSelect = { filter = it },
            modifier = Modifier.padding(top = ClearAirSpacing.md),
        )
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
            settingsIslandItems(title = "Networks", rows = shown, key = { it.chainId }) { index, network ->
                StaggeredReveal(index) {
                    NetworkRow(
                        network = network,
                        first = index == 0,
                        tokenCount = tokenCounts[network.chainId] ?: 0,
                        expanded = network.chainId in expanded,
                        onToggle = { expanded = expanded.toggled(network.chainId) },
                    )
                }
            }
            item { Spacer(Modifier.height(ClearAirSpacing.md)) }
        }
    }
}

/**
 * One network as a row: its logo, name, chain ID and native symbol, a Testnet tag, and an arrow. A tap toggles the part that shows the fee model
 * and the token count. A hairline above every row but the first starts under the logo.
 */
@Composable
private fun NetworkRow(
    network: NetworkEntry,
    first: Boolean,
    tokenCount: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().testTag("network-card-${network.chainId}")) {
        if (!first) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = TEXT_INSET))
        ListRow(
            onClick = onToggle,
            modifier = Modifier.heightIn(min = 62.dp).semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
            contentPadding = PaddingValues(vertical = 10.dp),
        ) {
            ChainIcon(network = network, size = NETWORK_ICON_SIZE)
            Spacer(Modifier.width(ClearAirSpacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = network.name,
                    style = ClearAirType.rowTitle.fullLine(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Chain ID ${network.chainId} · ${network.nativeSymbol}",
                    style = ClearAirType.caption.fullLine(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (network.testnet) {
                    Spacer(Modifier.height(ClearAirSpacing.xxs))
                    CatalogTag(text = "Testnet", testnet = true)
                }
            }
            Spacer(Modifier.width(ClearAirSpacing.sm))
            RowArrow()
        }
        // Under reduced motion the opened part appears and closes at once.
        val reduced = LocalReducedMotion.current
        AnimatedVisibility(
            visible = expanded,
            enter = if (reduced) EnterTransition.None else fadeIn() + expandVertically(),
            exit = if (reduced) ExitTransition.None else fadeOut() + shrinkVertically(),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(start = TEXT_INSET, bottom = ClearAirSpacing.sm)) {
                CatalogEyebrow("Fee Model")
                Text(
                    text = network.feeModel.plainName(),
                    style = ClearAirType.small.fullLine(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(ClearAirSpacing.xs))
                CatalogEyebrow("Supported Tokens")
                Text(
                    text = "$tokenCount ${if (tokenCount == 1) "token" else "tokens"}",
                    style = ClearAirType.small.fullLine(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** Where a network's text starts, and so where its hairline and its opened part start: the logo and the gap after it. */
private val TEXT_INSET = NETWORK_ICON_SIZE + ClearAirSpacing.sm

/**
 * Fades [content] in when it first shows. The first rows start one after another, so the list arrives in a short wave.
 */
@Composable
private fun StaggeredReveal(index: Int, content: @Composable () -> Unit) {
    // Under reduced motion the rows are shown at once, as the opened part is (#4231).
    val reduced = LocalReducedMotion.current
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    val delay = if (index < WAVE_ROWS) index * WAVE_STEP_MS else 0
    AnimatedVisibility(
        visibleState = state,
        enter = if (reduced) EnterTransition.None else fadeIn(animationSpec = tween(durationMillis = REVEAL_MS, delayMillis = delay)),
    ) {
        content()
    }
}

/** The fee model in plain words. */
private fun FeeModel.plainName(): String = when (this) {
    FeeModel.L1 -> "Ethereum-style: a base fee and a priority fee, paid in the native coin"
    FeeModel.L2_ROLLUP -> "Rollup: an execution fee, and a fee for posting the data to Ethereum"
}

/** This set with [chainId] added when it is absent, and removed when it is present. */
private fun Set<Long>.toggled(chainId: Long): Set<Long> = if (chainId in this) this - chainId else this + chainId
