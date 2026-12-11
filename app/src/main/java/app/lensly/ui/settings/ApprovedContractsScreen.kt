package app.lensly.ui.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.airvault.core.model.AddressGroups
import app.lensly.core.registry.NetworkEntry
import app.lensly.core.registry.WhitelistEntry
import app.lensly.ui.components.AddressText
import app.lensly.ui.components.BottomSlot
import app.lensly.ui.components.ChainIcon
import app.lensly.ui.components.IslandDivider
import app.lensly.ui.components.KeyboardHost
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.components.ScreenHeadline
import app.lensly.ui.components.SecureKeyboard
import app.lensly.ui.components.SettingsIsland
import app.lensly.ui.sign.groupHex
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.fullLine


/**
 * The approved contracts: every whitelist entry of the installed catalog, grouped by network. A search field narrows the list by
 * protocol, chain, function, meaning or address. Each entry shows its protocol, a short contract address, its contract in full, its
 * function and selector, its approved meaning, and a Proxy chip with the implementation it is bound to. The list only changes
 * through a signed offline update, so an empty list says so and offers Update catalog, the one way to add an entry. [entries] and
 * [networks] are the catalog as read.
 */
@Composable
fun ApprovedContractsScreen(
    entries: List<WhitelistEntry>,
    networks: List<NetworkEntry>,
    onUpdateCatalog: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var focused by rememberSaveable { mutableStateOf(false) }
    val shown = remember(entries, networks, query) { filterApprovals(entries, networks, query) }
    KeyboardHost(focused = focused, onUnfocus = { focused = false }) {
        LenslyScreen(
            title = "Approved Contracts",
            modifier = modifier,
            onBack = onBack,
            bottomAction = {
                BottomSlot(visible = focused && entries.isNotEmpty()) {
                    SecureKeyboard(
                        onKey = { query += it },
                        onBackspace = { query = query.dropLast(1) },
                        onDone = { focused = false },
                    )
                }
            },
        ) {
            CatalogIntro(
                text = "Calls on these contracts are signed although Lensly cannot decode them. Each one shows its approved " +
                    "meaning before you sign.",
            )
            if (entries.isEmpty()) {
                Spacer(Modifier.height(ClearAirSpacing.lg))
                ScreenHeadline(text = "No Approved Contracts")
                Spacer(Modifier.height(ClearAirSpacing.xs))
                Text(
                    text = "Contracts are added only through a signed offline update (Update Catalog). This prevents anyone from " +
                        "approving a contract on this phone.",
                    style = ClearAirType.small.fullLine(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(ClearAirSpacing.md))
                PillButton(
                    text = "Update Catalog",
                    onClick = onUpdateCatalog,
                    modifier = Modifier.fillMaxWidth(),
                    accent = true,
                )
                Spacer(Modifier.height(ClearAirSpacing.md))
            } else {
                Spacer(Modifier.height(ClearAirSpacing.md))
                SearchField(query = query, focused = focused, onFocus = { focused = true })
                if (shown.isEmpty()) {
                    Spacer(Modifier.height(ClearAirSpacing.lg))
                    Text(
                        text = "No approved call matches \"${query.trim()}\".",
                        style = ClearAirType.small.fullLine(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SettingsIsland("Approved Calls") {
                    shown.groupBy { it.chainId }.entries.forEachIndexed { groupIndex, (chainId, group) ->
                        if (groupIndex > 0) IslandDivider()
                        NetworkHeader(network = networks.firstOrNull { it.chainId == chainId }, chainId = chainId)
                        group.forEach { entry ->
                            IslandDivider()
                            ApprovalCard(entry)
                        }
                    }
                }
                Spacer(Modifier.height(ClearAirSpacing.md))
                PillButton(
                    text = "Update Catalog",
                    onClick = onUpdateCatalog,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(ClearAirSpacing.md))
            }
        }
    }
}

/**
 * The one search field: at least 56 dp high with 16 dp corners and a 2 dp ink edge. A tap focuses it and shows the in-app keyboard, which types the
 * query; the query shows as typed, with a caret while the field has focus. Nothing is sent anywhere, and the list narrows as the query grows.
 */
@Composable
private fun SearchField(query: String, focused: Boolean, onFocus: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(SEARCH_TAG)
            .heightIn(min = 56.dp)
            .clip(shape)
            .border(2.dp, MaterialTheme.colorScheme.onSurface, shape)
            .clickable(role = Role.Button, onClick = onFocus)
            .padding(horizontal = ClearAirSpacing.md, vertical = ClearAirSpacing.xs),
        contentAlignment = Alignment.CenterStart,
    ) {
        when {
            query.isNotEmpty() -> Text(
                text = if (focused) "${query}_" else query,
                style = ClearAirType.body.fullLine(),
                color = MaterialTheme.colorScheme.onSurface,
            )
            focused -> Text(text = "_", style = ClearAirType.body.fullLine(), color = MaterialTheme.colorScheme.onSurface)
            else -> Text(
                text = "Search protocol, chain, function or address",
                style = ClearAirType.body.fullLine(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A network's logo and name, with its chain ID. A chain that is not in the catalog is named by its ID alone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetworkHeader(network: NetworkEntry?, chainId: Long) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = ClearAirSpacing.xs, bottom = ClearAirSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        ChainIcon(network = network, size = 20.dp)
        Text(
            text = network?.name ?: "Chain $chainId",
            style = ClearAirType.rowTitle.fullLine(),
            color = MaterialTheme.colorScheme.onSurface,
        )
        CatalogTag(text = "Chain $chainId")
    }
}

/**
 * One approved call as a row of its island: its protocol and short contract address (and a Proxy tag), its function, then the contract in full, the
 * selector and the approved meaning, each under a small label, and the implementation of a proxy.
 */
@Composable
private fun ApprovalCard(entry: WhitelistEntry) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = ClearAirSpacing.sm)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = protocolOf(entry).ifEmpty { "Approved Call" },
                    style = ClearAirType.rowTitle.fullLine(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                AddressText(address = entry.contract, shown = AddressGroups.ends(entry.contract), icon = false)
            }
            if (entry.proxy != null) CatalogTag(text = "Proxy")
        }
        Text(
            text = entry.signature,
            style = ClearAirType.rowValue.fullLine(),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = ClearAirSpacing.xs),
        )
        Fact(label = "Contract") {
            AddressText(address = entry.contract, icon = true)
        }
        Fact(label = "Selector") {
            Text(
                text = entry.selector,
                style = ClearAirType.rowValue.fullLine(),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Fact(label = "Approved Meaning") {
            Text(
                text = entry.meaning,
                style = ClearAirType.body.fullLine(),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        entry.proxy?.let { proxy ->
            proxy.implementationAddress?.let { address ->
                Fact(label = "Approved Implementation") { AddressText(address = address, icon = true) }
            }
            proxy.implementationCodeHash?.let { hash ->
                Fact(label = "Approved Code Hash") {
                    Text(
                        text = groupHex(hash.removePrefix("0x")),
                        style = ClearAirType.rowValue.fullLine(),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

/** One fact of an approved call: its small label, then its value, 12 dp under the fact before. */
@Composable
private fun Fact(label: String, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = ClearAirSpacing.sm)) {
        CatalogEyebrow(label)
        content()
    }
}

/** The test tag of the search field, so a test can type into it. */
const val SEARCH_TAG = "approved-contracts-search"
