package app.lensly.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.TokenEntry
import app.lensly.ui.components.AddressText
import app.lensly.ui.components.ChainIcon
import app.lensly.ui.components.ClearSectionLabel
import app.lensly.ui.components.FilterChips
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.TokenIcon
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.fullLine

/** One line of the Tokens island: a network's header, or one token under it. [key] names the line for the list. */
private sealed interface TokenLine {
    val key: String

    data class Header(val chainId: Long, val network: NetworkEntry?, val count: Int) : TokenLine {
        override val key: String = "chain-$chainId"
    }

    data class Token(val token: TokenEntry, val network: NetworkEntry?) : TokenLine {
        override val key: String = "${token.chainId}-${token.contract}"
    }
}

/**
 * The tokens Lensly can sign for, in one island, grouped under their network. A row of chain logos above the island picks one network,
 * or all of them. Each group opens with a header line: the network's logo, its name and its token count. Each token shows its logo,
 * symbol, name, decimals and full contract address. The island is a lazy list, so only the tokens on screen are composed.
 * [networks] and [tokens] are the catalog as read.
 */
@Composable
fun TokensScreen(
    networks: List<NetworkEntry>,
    tokens: List<TokenEntry>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var chainFilter by remember { mutableStateOf<Long?>(null) }
    val networkById = remember(networks) { networks.associateBy { it.chainId } }
    val groups = remember(tokens) { tokens.groupBy { it.chainId } }
    val chains = networks.filter { it.chainId in groups }
    val lines = remember(groups, chainFilter, networkById) {
        groups.entries
            .filter { chainFilter == null || it.key == chainFilter }
            .flatMap { (chainId, group) ->
                val network = networkById[chainId]
                listOf<TokenLine>(TokenLine.Header(chainId, network, group.size)) + group.map { TokenLine.Token(it, network) }
            }
    }

    // The page has no gutter of its own: the hairlines of the groups and of the tokens run from edge to edge, and each line sets its own 20 dp.
    LenslyScreen(title = "Tokens", modifier = modifier, onBack = onBack, scrollable = false, gutter = 0.dp) {
        CatalogIntro(
            text = "Lensly can sign for these tokens offline. Others are signed with a warning.",
            modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
        )
        FilterChips(
            count = 1 + chains.size,
            selected = chainFilter?.let { id -> 1 + chains.indexOfFirst { it.chainId == id } } ?: 0,
            onSelect = { index -> chainFilter = if (index == 0) null else chains[index - 1].chainId },
            modifier = Modifier.padding(top = 10.dp),
        ) { index, chosen ->
            if (index == 0) {
                Text(
                    text = "All",
                    style = ClearAirType.label.fullLine(),
                    color = if (chosen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
            } else {
                ChainChip(network = chains[index - 1], chosen = chosen)
            }
        }
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
            item(key = "island-title-Tokens") { ClearSectionLabel("Tokens", horizontal = ClearAirSpacing.gutter) }
            items(lines, key = { it.key }) { line ->
                when (line) {
                    is TokenLine.Header -> GroupHeader(chainId = line.chainId, network = line.network, count = line.count)
                    is TokenLine.Token -> TokenRow(token = line.token, network = line.network)
                }
            }
        }
    }
}

/**
 * The chip of one network: its logo, which names the network for a screen reader. The chosen chip is filled with the primary colour, and a logo on
 * it sits on a 24 dp disc of the sheet colour, so a dark or red logo stays readable.
 */
@Composable
private fun ChainChip(network: NetworkEntry, chosen: Boolean) {
    val logo = @Composable { ChainIcon(network = network, size = CHIP_ICON_SIZE, modifier = Modifier.semantics { contentDescription = network.name }) }
    if (chosen) {
        Box(
            modifier = Modifier.size(CHIP_DISC_SIZE).clip(CircleShape).background(CHIP_DISC_COLOR),
            contentAlignment = Alignment.Center,
        ) { logo() }
    } else {
        logo()
    }
}

/** The font scale from which a token row stacks its address and copy button. */
private const val LARGE_TEXT_SCALE = 1.5f

/** The icon of a chain in the filter row. */
private val CHIP_ICON_SIZE = 20.dp

/** The disc behind the icon of the chosen chip, and its colour: the sheet colour of the light theme, in both themes. */
private val CHIP_DISC_SIZE = 24.dp
private val CHIP_DISC_COLOR = Color(0xFFFFFDF8)

/** The logo at the start of a network's group header. */
private val HEADER_ICON_SIZE = 24.dp

/** The logo at the start of a token row. */
private val ROW_ICON_SIZE = 40.dp

/** The header of one network's group: the network's logo, its name and its token count, with a hairline under it. */
@Composable
private fun GroupHeader(chainId: Long, network: NetworkEntry?, count: Int) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChainIcon(network = network, size = HEADER_ICON_SIZE)
            Spacer(Modifier.width(ClearAirSpacing.sm))
            Text(
                text = network?.name ?: "Chain $chainId",
                style = ClearAirType.rowTitle.fullLine(),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (count == 1) "1 token" else "$count tokens",
                style = ClearAirType.label.fullLine(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** One token: its logo, symbol, name and decimals, then the full contract address in groups of four, with a hairline under it. */
@Composable
private fun TokenRow(token: TokenEntry, network: NetworkEntry?) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TokenIcon(token = token, size = ROW_ICON_SIZE, chain = network)
                Spacer(Modifier.width(ClearAirSpacing.sm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = token.symbol,
                        style = ClearAirType.rowTitle.fullLine(),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = token.name,
                        style = ClearAirType.small.fullLine(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${token.decimals} decimals",
                        style = ClearAirType.caption.fullLine(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            AddressText(
                address = token.contract,
                icon = false,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = ClearAirSpacing.xxs),
                // At large text the address takes the whole width and the copy button sits under it, as the approved frame draws it.
                stacked = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}
