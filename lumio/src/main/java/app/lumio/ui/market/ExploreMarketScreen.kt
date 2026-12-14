package app.lumio.ui.market

import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.lumioPress
import app.lensly.ui.theme.ClearAirMotion
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.BuildConfig
import app.lumio.R
import app.lumio.market.FieldInput
import app.lumio.market.ListedOrigins
import app.lumio.market.MarketApp
import app.lumio.market.MarketCategory
import app.lumio.market.MarketChip
import app.lumio.market.RecentSite
import app.lumio.market.appsUnder
import app.lumio.market.namesLine
import app.lumio.market.positions.PositionArea
import app.lumio.market.positions.PositionFigures
import app.lumio.market.positions.Positions
import app.lumio.data.WallClock
import app.lumio.market.shownUnder
import app.lumio.ui.explore.LearnArticles
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirGlyphDisc
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.Gap
import app.lumio.ui.kit.RowStack
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Whether Explore shows the marketplace: in debug builds only, until the switch-on issue merges. */
internal fun exploreShowsMarket(debug: Boolean): Boolean = debug

/** The categories of the four task rows, in the order the page lists them. */
private val TASKS = listOf(MarketCategory.TRADE_PERPS, MarketCategory.SWAP, MarketCategory.LEND_AND_BORROW, MarketCategory.STAKE)

/** The categories whose apps can show a position. An app of one of them with no reader is counted in the note. */
internal val WITH_POSITIONS = setOf(
    MarketCategory.TRADE_PERPS,
    MarketCategory.LEND_AND_BORROW,
    MarketCategory.STAKE,
    MarketCategory.YIELD,
    MarketCategory.RESTAKING,
    MarketCategory.REAL_WORLD_ASSETS,
)

/** The area that a task row's figures are of, or null for a task with no standing position. */
private fun areaOf(category: MarketCategory): PositionArea? = when (category) {
    MarketCategory.TRADE_PERPS -> PositionArea.PERPS
    MarketCategory.LEND_AND_BORROW -> PositionArea.LEND
    MarketCategory.STAKE -> PositionArea.STAKE
    else -> null
}

/** The categories of the More row, in the order the page lists them. */
internal val MORE = listOf(
    MarketCategory.YIELD,
    MarketCategory.RESTAKING,
    MarketCategory.BRIDGE,
    MarketCategory.NFTS,
    MarketCategory.NAMES,
    MarketCategory.MULTISIG_AND_VOTING,
    MarketCategory.REAL_WORLD_ASSETS,
)

/** The glyph of each category, in its row's disc and on its empty page. */
internal fun glyphOf(category: MarketCategory): ClearAirGlyph = when (category) {
    MarketCategory.TRADE_PERPS -> ClearAirGlyph.TREND
    MarketCategory.SWAP -> ClearAirGlyph.SWAP
    MarketCategory.LEND_AND_BORROW -> ClearAirGlyph.BANK
    MarketCategory.STAKE -> ClearAirGlyph.ACCOUNTS
    MarketCategory.YIELD -> ClearAirGlyph.SPROUT
    MarketCategory.RESTAKING -> ClearAirGlyph.RESTAKE
    MarketCategory.BRIDGE -> ClearAirGlyph.BRIDGE
    MarketCategory.NFTS -> ClearAirGlyph.PICTURE
    MarketCategory.NAMES -> ClearAirGlyph.NAME_TAG
    MarketCategory.MULTISIG_AND_VOTING -> ClearAirGlyph.BALLOT
    MarketCategory.REAL_WORLD_ASSETS -> ClearAirGlyph.BUILDINGS
}

/** The sentence under every list of apps. */
internal const val APP_NOTE = "Each app is another company's website. A listing is not a safety check."

/**
 * The marketplace's Explore tab: the field, the chips, the task rows, the More row, the app note, the Network row between two hairlines, Recent with
 * Clear, and the Learn AirVault rows. A task with no app under the chip is not shown. A task row shows the figures of its apps' [positions], masked
 * while [hidden], and the note above the app note says what is being read and how many listed apps under the chip are not among [readerApps]; with [positionsRead]
 * false, as on the testnet side, no position is read and there is no such note. A task row opens its category with [onCategory] and the More row opens
 * with [onMore], both with the chosen chip, which is kept while the page is on the back stack. While the field holds text, what it asks for takes the
 * page's place ([FieldResults]); the chips do not filter it. The field starts with [initialText], and [onOpen] gets the https address that the field,
 * a result or a Recent row opens.
 */
@Composable
fun ExploreMarketScreen(
    apps: List<MarketApp>,
    recent: List<RecentSite>,
    onClear: () -> Unit,
    onNetwork: () -> Unit,
    onArticle: (String) -> Unit,
    readerApps: Set<String>,
    positions: Positions = Positions(),
    hidden: Boolean = false,
    positionsRead: Boolean = true,
    onCategory: (MarketCategory, MarketChip) -> Unit,
    onMore: (MarketChip) -> Unit,
    onOpen: (String) -> Unit = {},
    initialText: String = "",
    nowMs: Long = WallClock.nowMs(),
) {
    var typed by rememberSaveable { mutableStateOf(initialText) }
    val input = remember(typed, apps) { FieldInput.parse(typed, apps) }
    // Saved with the screen's back stack entry, so a screen pushed over this one, such as the browser, leaves the filter as it was.
    var chip by rememberSaveable { mutableStateOf(MarketChip.ALL) }
    val tasks = TASKS.map { it to appsUnder(apps, it, chip) }.filter { it.second.isNotEmpty() }
    val more = MORE.filter { appsUnder(apps, it, chip).isNotEmpty() }
    val shown = recent.shownUnder(chip)
    val scroll = rememberScrollState()
    RestoreScroll(scroll)
    RowStack(modifier = Modifier.fillMaxWidth().verticalScroll(scroll)) {
        Gap(FIELD_TOP)
        MarketField(text = typed, onTextChange = { typed = it }, onEnter = { input.address?.let(onOpen) })
        if (input != FieldInput.Empty) {
            FieldResults(input = input, onOpen = onOpen, onClear = { typed = "" })
            return@RowStack
        }
        Gap(CHIPS_TOP)
        ChipRow(selected = chip, onSelect = { chip = it })
        Gap(CHIPS_BOTTOM)
        tasks.forEachIndexed { index, (category, listed) ->
            val area = areaOf(category)
            val names = namesLine(listed.map { it.name })
            val leading: @Composable () -> Unit = { ClearAirGlyphDisc(glyphOf(category), size = TASK_GLYPH) }
            if (area == null) {
                ClearAirRow(title = category.label, description = names, leading = leading, onClick = { onCategory(category, chip) }, divider = index > 0, lineBox = true)
            } else {
                PositionTaskRow(
                    title = category.label,
                    apps = names,
                    area = area,
                    summary = PositionFigures.summary(listed.map { it.name }, positions),
                    hidden = hidden,
                    nowMs = nowMs,
                    onClick = { onCategory(category, chip) },
                    leading = leading,
                    divider = index > 0,
                    reading = positions.reading,
                    lineBox = true,
                )
            }
        }
        if (more.isNotEmpty()) {
            ClearAirRow(
                title = "More",
                description = more.joinToString(", ") { it.label },
                leading = { ClearAirGlyphDisc(ClearAirGlyph.GRID, size = TASK_GLYPH) },
                onClick = { onMore(chip) },
                divider = tasks.isNotEmpty(),
                lineBox = true,
            )
        }
        // The count is of the apps under the chip, which are the ones a category page opened from here lists.
        val unread = apps.filter { chip.holds(it.chainFamily) && it.category in WITH_POSITIONS && it.name !in readerApps }.distinctBy { it.name }.size
        val note = if (positionsRead) PositionFigures.note(positions, unread) else ""
        if (note.isNotEmpty()) {
            Gap(APP_NOTE_TOP)
            Text(
                text = note,
                style = ClearAirType.caption,
                color = LocalClearAirPalette.current.ink2,
                modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
            )
        }
        Gap(APP_NOTE_TOP)
        Text(
            text = APP_NOTE,
            style = ClearAirType.caption,
            color = LocalClearAirPalette.current.ink2,
            modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
        )
        Gap(NETWORK_TOP)
        Hairline()
        ClearAirRow(
            title = "Network",
            description = "Chains, L2s and data providers",
            leading = { ClearAirGlyphDisc(ClearAirGlyph.NETWORK, size = TASK_GLYPH) },
            onClick = onNetwork,
            lineBox = true,
        )
        Hairline()
        if (shown.isNotEmpty()) {
            GroupHead(title = "Recent", action = "Clear", onAction = onClear)
            shown.forEachIndexed { index, site ->
                val app = ListedOrigins.appOf("https://${site.origin}", apps)
                ClearAirRow(
                    title = app?.name ?: site.origin,
                    description = app?.domain ?: "Not in Lumio's list",
                    leading = { MarketLogoDisc(name = app?.name ?: site.origin, logo = app?.logo) },
                    onClick = { onOpen("https://${site.origin}") },
                    divider = index > 0,
                    chevron = true,
                    lineBox = true,
                )
            }
        }
        GroupHead(title = "Learn AirVault", action = null, onAction = {})
        LearnArticles.ALL.forEachIndexed { index, article ->
            ClearAirRow(
                title = article.title,
                description = article.readTime,
                leading = { ClearAirGlyphDisc(ClearAirGlyph.NOTEBOOK, size = LEARN_GLYPH) },
                onClick = { onArticle(article.id) },
                divider = index > 0,
                lineBox = true,
            )
        }
    }
}

/**
 * Returns [scroll] to where the page was left. The page comes back before Recent and the positions are read, so it is shorter then and the first
 * layout cuts the saved position. It is set again once the page is tall enough. A scroll by the person, or [RESTORE_MS] without that height, ends it.
 */
@Composable
private fun RestoreScroll(scroll: ScrollState) {
    // Read in the first composition, before any layout.
    val left = remember { scroll.value }
    LaunchedEffect(scroll) {
        withTimeoutOrNull(RESTORE_MS) {
            val (moved, _) = snapshotFlow { scroll.isScrollInProgress to scroll.maxValue }
                // The maximum is Int.MAX_VALUE until the first layout.
                .first { (moved, max) -> moved || (max != Int.MAX_VALUE && max >= left) }
            if (!moved) scroll.scrollTo(left)
        }
    }
}

/**
 * The chips All, Ethereum and Solana in a row. Each is a tab whose 48 dp touch target reaches past its pill without moving what is around the row.
 */
@Composable
internal fun ChipRow(selected: MarketChip, onSelect: (MarketChip) -> Unit) {
    val line = with(LocalDensity.current) { ClearAirType.label.lineHeight.toDp() }
    val height = maxOf(CHIP_HEIGHT, line + CHIP_PADDING * 2)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter).height(height),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MarketChip.entries.forEach { chip ->
            ChipButton(label = chip.label, height = height, on = chip == selected, onClick = { onSelect(chip) })
        }
    }
}

@Composable
private fun ChipButton(label: String, height: Dp, on: Boolean, onClick: () -> Unit) {
    val palette = LocalClearAirPalette.current
    val presses = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .requiredHeight(maxOf(ClearAirSpacing.touchTarget, height))
            .selectable(selected = on, interactionSource = presses, indication = null, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(height)
                .clip(CircleShape)
                .then(if (on) Modifier.background(palette.primary) else Modifier.border(1.dp, palette.hairline, CircleShape))
                .indication(presses, LocalIndication.current)
                .padding(horizontal = 13.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = label, style = ClearAirType.label, color = if (on) palette.onPrimary else palette.ink2)
        }
    }
}

/** The note at the end of a marketplace list. */
@Composable
internal fun MarketNote(text: String) {
    Text(
        text = text,
        style = ClearAirType.caption,
        color = LocalClearAirPalette.current.ink2,
        modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter, vertical = NOTE_PADDING),
    )
}

/** A group's eyebrow, with a text action on the right when it has one, pressed over a 48 dp box that takes no room of its own. */
@Composable
internal fun GroupHead(title: String, action: String?, onAction: () -> Unit) {
    val actionLine = with(LocalDensity.current) { ClearAirType.rowTitle.lineHeight.toDp() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ClearAirSpacing.gutter, top = GROUP_TOP, end = ClearAirSpacing.gutter, bottom = GROUP_BOTTOM)
            .then(if (action != null) Modifier.height(actionLine) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearAirEyebrow(text = title, modifier = Modifier.weight(1f).semantics { heading() }, top = 0.dp, bottom = 0.dp)
        if (action != null) {
            Box(
                modifier = Modifier
                    .requiredHeight(maxOf(ClearAirSpacing.touchTarget, actionLine))
                    .lumioPress(scale = ClearAirMotion.PRESS_SCALE, releaseSpring = ClearAirMotion.press, onClick = onAction)
                    .padding(start = ClearAirSpacing.gutter),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(text = action, style = ClearAirType.rowTitle, color = LocalClearAirPalette.current.ink, maxLines = 1)
            }
        }
    }
}

/** An app's logo on the raised disc of a row, or its initial when no official logo is bundled. */
@Composable
internal fun MarketLogoDisc(name: String, logo: Int?) {
    val palette = LocalClearAirPalette.current
    // The marks of Aave, Hyperliquid and Snapshot vanish on the raised disc, so each keeps the same disc in both themes.
    val disc = when (logo) {
        R.drawable.market_aave -> LIGHT_DISC
        R.drawable.market_hyperliquid, R.drawable.market_snapshot -> DARK_DISC
        else -> palette.raised
    }
    Box(
        modifier = Modifier.size(LOGO_DISC).clip(CircleShape).background(disc),
        contentAlignment = Alignment.Center,
    ) {
        if (logo != null) {
            Image(painter = painterResource(logo), contentDescription = null, modifier = Modifier.size(LOGO).clip(RoundedCornerShape(5.dp)))
        } else {
            Text(text = name.take(1).uppercase(), style = ClearAirType.rowTitle, color = palette.ink)
        }
    }
}

@Composable
private fun Hairline() {
    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter).height(1.dp).background(LocalClearAirPalette.current.hairline))
}

private const val RESTORE_MS = 2_000L
private val FIELD_TOP = 4.dp
internal val CHIPS_TOP = 10.dp
private val CHIP_HEIGHT = 32.dp
private val CHIP_PADDING = 2.dp
internal val CHIPS_BOTTOM = 2.dp
private val GROUP_TOP = 16.dp
private val GROUP_BOTTOM = 2.dp
private val APP_NOTE_TOP = 8.dp
private val NETWORK_TOP = 12.dp
private val NOTE_PADDING = 14.dp
internal val TASK_GLYPH: Dp = 20.dp
private val LEARN_GLYPH: Dp = 19.dp
private val LOGO_DISC: Dp = 36.dp
private val LOGO: Dp = 22.dp
private val LIGHT_DISC = Color(0xFFFBF6EC)
private val DARK_DISC = Color(0xFF151317)
