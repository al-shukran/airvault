package app.lumio.ui.market

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.core.registry.Registry
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.market.MarketApp
import app.lumio.market.MarketCategory
import app.lumio.market.MarketChainFamily
import app.lumio.market.MarketChip
import app.lumio.market.appsUnder
import app.lumio.ui.home.AssetIcon
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.Gap

/** The categories whose apps are listed under a head for each chain family. Every other category is one list, and its logos carry their chain's mark under All. */
private val GROUPED = setOf(
    MarketCategory.SWAP,
    MarketCategory.BRIDGE,
    MarketCategory.NFTS,
    MarketCategory.NAMES,
    MarketCategory.MULTISIG_AND_VOTING,
)

/**
 * The body of a category page: the chips, then every app of [category] that shows under the chosen chip, once, in the order of [apps]. The page opens on
 * [initialChip] and keeps the chosen chip while it is on the back stack. A chain with no listed app says so and offers Show All Chains. A row opens
 * nothing yet, so it takes no tap, but it draws its chevron. On a category with positions, an app that is not among [readerApps] says that its
 * positions are not read, as the note on Explore says of it; with no [readerApps], no row says so. The page header is drawn by the route.
 */
@Composable
fun CategoryScreen(
    apps: List<MarketApp>,
    category: MarketCategory,
    initialChip: MarketChip,
    registry: Registry,
    readerApps: Set<String>? = null,
) {
    var chip by rememberSaveable { mutableStateOf(initialChip) }
    val listed = appsUnder(apps, category, chip)
    Gap(CHIPS_TOP)
    ChipRow(selected = chip, onSelect = { chip = it })
    Gap(CHIPS_BOTTOM)
    if (listed.isEmpty() && chip != MarketChip.ALL) {
        NoApp(category = category, chain = chip.label, onShowAll = { chip = MarketChip.ALL })
        return
    }
    if (category in GROUPED) {
        MarketChainFamily.entries.forEach { family ->
            val members = listed.filter { it.chainFamily == family }
            if (members.isNotEmpty()) {
                ChainHead(family = family, registry = registry)
                members.forEachIndexed { index, app -> AppRow(app = app, divider = index > 0, mark = null) }
            }
        }
    } else {
        Gap(LIST_TOP)
        listed.forEachIndexed { index, app ->
            val notRead = readerApps != null && category in WITH_POSITIONS && app.name !in readerApps
            AppRow(app = app, divider = index > 0, mark = if (chip == MarketChip.ALL) chainMark(registry, app.network) else null, notRead = notRead)
        }
    }
    MarketNote(
        if (category == MarketCategory.TRADE_PERPS) "Trading can need a scan for every order. $APP_NOTE" else APP_NOTE,
    )
}

/** One app: its logo, its name, and its domain with its note and, off Ethereum and Solana, its network, then that its positions are [notRead]. A [mark] is its chain's, on the logo. */
@Composable
private fun AppRow(app: MarketApp, divider: Boolean, mark: AssetIconSpec?, notRead: Boolean = false) {
    ClearAirRow(
        title = app.name,
        description = listOfNotNull(
            app.domain,
            app.note,
            app.network.takeUnless { it == "Ethereum" || it == "Solana" },
            "Positions not read".takeIf { notRead },
        ).joinToString(" · "),
        leading = {
            Box {
                MarketLogoDisc(name = app.name, logo = app.logo)
                if (mark != null) ChainMark(mark = mark, network = app.network, modifier = Modifier.align(Alignment.BottomEnd))
            }
        },
        divider = divider,
        chevron = true,
        lineBox = true,
    )
}

/** A chain's mark on a disc of the page's colour, past the lower right of a logo disc. A screen reader says the [network]. */
@Composable
private fun ChainMark(mark: AssetIconSpec, network: String, modifier: Modifier) {
    Box(
        modifier = modifier
            .offset(x = MARK_OFFSET, y = MARK_OFFSET)
            .size(MARK_DISC)
            .clip(CircleShape)
            .background(LocalClearAirPalette.current.background)
            .semantics { contentDescription = network },
        contentAlignment = Alignment.Center,
    ) {
        AssetIcon(spec = mark, size = MARK)
    }
}

/** The head of a chain family's apps: its mark and its name. */
@Composable
private fun ChainHead(family: MarketChainFamily, registry: Registry) {
    val (title, network) = when (family) {
        MarketChainFamily.ETHEREUM -> "Ethereum and EVM chains" to "Ethereum"
        MarketChainFamily.SOLANA -> "Solana" to "Solana"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ClearAirSpacing.gutter, top = HEAD_TOP, end = ClearAirSpacing.gutter, bottom = HEAD_BOTTOM),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AssetIcon(spec = chainMark(registry, network), size = HEAD_MARK)
        Spacer(Modifier.width(HEAD_GAP))
        ClearAirEyebrow(text = title, modifier = Modifier.semantics { heading() }, top = 0.dp, bottom = 0.dp)
    }
}

/** What a chip shows when the category lists no app of its [chain]. */
@Composable
private fun NoApp(category: MarketCategory, chain: String, onShowAll: () -> Unit) {
    val palette = LocalClearAirPalette.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = EMPTY_SIDE, top = EMPTY_TOP, end = EMPTY_SIDE),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(modifier = Modifier.size(EMPTY_DISC).clip(CircleShape).background(palette.raised), contentAlignment = Alignment.Center) {
            ClearAirIcon(glyph = glyphOf(category), color = palette.ink, size = EMPTY_GLYPH)
        }
        Spacer(Modifier.height(EMPTY_TITLE_TOP))
        Text(
            text = "No $chain App",
            style = ClearAirType.titleL,
            color = palette.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(EMPTY_TEXT_TOP))
        Text(
            text = "Lumio lists no $chain app for ${category.label}. To open a site, type its web address on Explore.",
            style = ClearAirType.body,
            color = palette.ink2,
            textAlign = TextAlign.Center,
        )
    }
    ClearAirTextAction(
        text = "Show All Chains",
        onClick = onShowAll,
        style = ClearAirType.button,
        modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter),
    )
}

/** The mark of [network], a name of [MarketApp.network]. */
private fun chainMark(registry: Registry, network: String): AssetIconSpec = when (network) {
    "Solana" -> AssetIconSpec.Solana
    "Polygon" -> AssetIconSpec.Chain(registry.network(POLYGON))
    "Avalanche" -> AssetIconSpec.Chain(registry.network(AVALANCHE))
    else -> AssetIconSpec.Chain(registry.network(ETHEREUM))
}

private const val ETHEREUM = 1L
private const val POLYGON = 137L
private const val AVALANCHE = 43114L

private val LIST_TOP = 6.dp
private val HEAD_TOP = 16.dp
private val HEAD_BOTTOM = 2.dp
private val HEAD_MARK = 14.dp
private val HEAD_GAP = 8.dp
private val MARK_DISC = 17.dp
private val MARK = 11.dp
private val MARK_OFFSET = 3.dp
private val EMPTY_SIDE = 28.dp
private val EMPTY_TOP = 36.dp
private val EMPTY_DISC = 66.dp
private val EMPTY_GLYPH = 26.dp
private val EMPTY_TITLE_TOP = 18.dp
private val EMPTY_TEXT_TOP = 8.dp
