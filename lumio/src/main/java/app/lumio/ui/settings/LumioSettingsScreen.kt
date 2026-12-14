package app.lumio.ui.settings

import app.lumio.DebugDemoData
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.data.config.FinishItem
import app.lumio.data.config.FinishSetup
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirGlyphDisc
import app.lumio.ui.kit.ClearAirRow

/** The pages of Lumio's settings. Each one is a row of the top-level list, and opens its own screen under its [title]. */
enum class SettingsPage(val title: String) {
    DISPLAY("Display"),
    TRANSACTIONS("Transactions"),
    NETWORKS("Networks"),
    PROVIDERS("Data Providers"),
    WALLETS("Wallets"),
    ADDRESS_BOOK("Address Book"),
    APPROVALS("Token Approvals"),
    CONNECTED_SITES("Connected Sites"),
    SECURITY("Security"),
    ABOUT("About Lumio"),
}

/** The glyph on the disc of a page's row. */
private val SettingsPage.glyph: ClearAirGlyph
    get() = when (this) {
        SettingsPage.DISPLAY -> ClearAirGlyph.SUN
        SettingsPage.TRANSACTIONS -> ClearAirGlyph.SEND
        SettingsPage.NETWORKS -> ClearAirGlyph.EXPLORE
        SettingsPage.PROVIDERS -> ClearAirGlyph.INFO
        SettingsPage.WALLETS -> ClearAirGlyph.SCAN
        SettingsPage.ADDRESS_BOOK -> ClearAirGlyph.ACCOUNTS
        SettingsPage.APPROVALS -> ClearAirGlyph.SHIELD
        SettingsPage.CONNECTED_SITES -> ClearAirGlyph.GLOBE
        SettingsPage.SECURITY -> ClearAirGlyph.LOCK
        SettingsPage.ABOUT -> ClearAirGlyph.INFO
    }

/** How far a settings row's title sits above, and its summary below, the line box Compose gives them, as the approved frame sets their ink. */
private val ROW_LIFT = 1.5.dp

/** The top of the page's first card: the approved frame puts it 2 dp above the 8 dp that the top bar's padding gives, at 58 dp. */
private val FIRST_CARD_TOP = 6.dp

/** The size of the glyph on a settings row's disc, a little under the 21 dp of a logo. */
private val GLYPH = 19.dp

/** One row of the top-level list: the [page] it opens, and the one-line [summary] that shows the page's state under its title. */
data class SettingsRowState(val page: SettingsPage, val summary: String)

/**
 * Lumio's Settings tab: the Finish Setting Up checklist while any of its items is open, then one row per page, in the order of [rows], each with its
 * state under its title. [finish] is what the checklist has ticked, and [onFinish] opens the page of an open item. [onOpen] opens the page of a row.
 * The last row is Reset Lumio, which asks first in a dialog and then calls [onReset]. The network side is not here: the profile panel holds it.
 * Nothing on this list is saved by a Save button, because each page applies its changes at once.
 */
@Composable
fun LumioSettingsScreen(
    rows: List<SettingsRowState>,
    finish: FinishSetup,
    onFinish: (FinishItem) -> Unit,
    onOpen: (SettingsPage) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var resetting by rememberSaveable { mutableStateOf(DebugDemoData.flag("reset")) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = FIRST_CARD_TOP, bottom = ClearAirSpacing.xs),
    ) {
        if (!finish.complete) {
            FinishSetupCard(setup = finish, onOpen = onFinish, modifier = Modifier.padding(bottom = ClearAirSpacing.xxs))
        }
        rows.forEachIndexed { index, row ->
            ClearAirRow(
                title = row.page.title,
                description = row.summary,
                leading = { ClearAirGlyphDisc(row.page.glyph, size = GLYPH) },
                onClick = { onOpen(row.page) },
                divider = index > 0,
                compact = true,
                titleLift = ROW_LIFT,
                descriptionLift = -ROW_LIFT,
            )
        }
        ClearAirRow(
            title = "Reset Lumio",
            description = "Erase pairings and settings on this phone",
            leading = { ClearAirGlyphDisc(ClearAirGlyph.ALERT, color = LocalClearAirPalette.current.rose, size = GLYPH) },
            onClick = { resetting = true },
            destructive = true,
            divider = rows.isNotEmpty(),
            compact = true,
        )
    }
    if (resetting) {
        ResetLumioDialog(onDismiss = { resetting = false }, onConfirm = { resetting = false; onReset() })
    }
}

