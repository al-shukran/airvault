package app.lumio.ui.market

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lumio.market.MarketApp
import app.lumio.market.MarketCategory
import app.lumio.market.MarketChip
import app.lumio.market.appsUnder
import app.lumio.market.namesLine
import app.lumio.ui.kit.ClearAirGlyphDisc
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.Gap

/**
 * The body of the More page: the chips, then a row for each category of the Explore page's More row that has an app under the chosen chip, with its
 * names. [onCategory] opens one with that chip. The page opens on [initialChip] and keeps the chosen chip while it is on the back stack. The page header
 * is drawn by the route.
 */
@Composable
fun MoreScreen(apps: List<MarketApp>, initialChip: MarketChip, onCategory: (MarketCategory, MarketChip) -> Unit) {
    var chip by rememberSaveable { mutableStateOf(initialChip) }
    Gap(CHIPS_TOP)
    ChipRow(selected = chip, onSelect = { chip = it })
    Gap(CHIPS_BOTTOM)
    MORE.map { it to appsUnder(apps, it, chip) }.filter { it.second.isNotEmpty() }.forEachIndexed { index, (category, listed) ->
        ClearAirRow(
            title = category.label,
            description = namesLine(listed.map { it.name }),
            leading = { ClearAirGlyphDisc(glyphOf(category), size = TASK_GLYPH) },
            onClick = { onCategory(category, chip) },
            divider = index > 0,
            lineBox = true,
        )
    }
    MarketNote(APP_NOTE)
}
