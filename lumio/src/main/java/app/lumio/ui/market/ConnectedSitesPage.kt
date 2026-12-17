package app.lumio.ui.market

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.saysWhole
import app.lumio.ui.kit.breakableHost
import app.lumio.market.ConnectedSite
import app.lumio.market.provider.SiteOrigin
import app.lumio.ui.kit.ClearAirDisc
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.settings.SettingsPage
import app.lumio.ui.settings.SettingsPageScreen

private val SHEET_TOP = 64.dp
private val SHEET_TOP_LARGE_TEXT = 40.dp
private const val LARGE_TEXT = 1.5f

/**
 * The Connected Sites page: every site with a permission in the current wallet, newest first, and the Disconnect sheet of the one tapped. [sites] is
 * null until they are read. [onDisconnect] removes a site's permission.
 */
@Composable
fun ConnectedSitesPage(sites: List<ConnectedSite>?, offline: String?, onBack: () -> Unit, onLock: () -> Unit, onDisconnect: (SiteOrigin) -> Unit) {
    var asking by remember { mutableStateOf<ConnectedSite?>(null) }
    // The last site asked about is kept, so the sheet keeps its words while it slides away.
    val last = remember { arrayOfNulls<ConnectedSite>(1) }
    asking?.let { last[0] = it }
    val sheet = @Composable {
        val top = if (LocalDensity.current.fontScale >= LARGE_TEXT) SHEET_TOP_LARGE_TEXT else SHEET_TOP
        ClearAirSheet(visible = asking != null, onClose = { asking = null }, top = top) {
            last[0]?.let { site ->
                DisconnectContent(
                    site = site,
                    onDisconnect = {
                        asking = null
                        onDisconnect(site.origin)
                    },
                    onKeep = { asking = null },
                )
            }
        }
    }
    SettingsPageScreen(page = SettingsPage.CONNECTED_SITES, offline = offline, onBack = onBack, onLock = onLock, sheet = sheet) {
        when {
            sites == null -> Unit
            sites.isEmpty() -> NoSites()
            else -> Sites(sites) { asking = it }
        }
    }
}

@Composable
private fun Sites(sites: List<ConnectedSite>, onOpen: (ConnectedSite) -> Unit) {
    val palette = LocalClearAirPalette.current
    Column(modifier = Modifier.padding(top = ClearAirSpacing.xs)) {
        sites.forEachIndexed { index, site ->
            ClearAirRow(
                title = site.origin.shown,
                titleShown = site.origin.shown.breakableHost(),
                descriptionLine = {
                    Text(
                        text = buildAnnotatedString {
                            val app = site.app
                            if (app != null) append(app) else withStyle(SpanStyle(color = palette.sparkText)) { append("Not in Lumio's list") }
                            append(" · ${site.network} · ${site.account}")
                        },
                        style = ClearAirType.caption,
                        color = palette.ink2,
                    )
                },
                leading = { SiteDisc(site) },
                onClick = { onOpen(site) },
                divider = index > 0,
            )
        }
        Text(
            text = "A connected site can see an address and can ask you to sign. Connecting alone cannot move funds.",
            style = ClearAirType.caption,
            color = palette.ink2,
            modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter, vertical = 12.dp),
        )
    }
}

/** The listed app's logo, or the site's initial. */
@Composable
private fun SiteDisc(site: ConnectedSite) {
    val mark = if (site.app != null) markOf(site.origin.shown, site.family) else null
    ClearAirDisc {
        if (mark != null) mark() else Text(text = site.origin.host.take(1).uppercase(), style = ClearAirType.rowTitle, color = LocalClearAirPalette.current.ink, modifier = Modifier.clearAndSetSemantics {})
    }
}

@Composable
private fun NoSites() {
    val palette = LocalClearAirPalette.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 34.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ClearAirDisc(size = 66.dp) { ClearAirIcon(glyph = ClearAirGlyph.GLOBE, color = palette.ink, size = 26.dp) }
        Text(
            text = "No Connected Sites",
            style = ClearAirType.titleL,
            color = palette.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 16.dp).semantics { heading() },
        )
        Text(
            text = "A site shows here after you connect to it.",
            style = ClearAirType.body,
            color = palette.ink2,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun DisconnectContent(site: ConnectedSite, onDisconnect: () -> Unit, onKeep: () -> Unit) {
    val palette = LocalClearAirPalette.current
    val host = site.origin.shown
    Column {
        Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = ClearAirSpacing.gutter)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 16.dp)) {
                SiteDisc(site)
                Spacer(Modifier.width(12.dp))
                val question = "Disconnect $host?"
                Text(text = question.breakableHost(), style = ClearAirType.titleL, color = palette.ink, modifier = Modifier.semantics { heading() }.saysWhole(question))
            }
            Text(text = "$host has to ask again before Lumio gives it this address.", style = ClearAirType.body, color = palette.ink)
            Text(
                text = "It has seen the address and can still look it up. Disconnecting does not revoke token approvals or trading keys that you signed.",
                style = ClearAirType.small,
                color = palette.ink2,
                modifier = Modifier.padding(top = 10.dp, bottom = 8.dp),
            )
        }
        Column(modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 8.dp, end = 18.dp, bottom = 12.dp)) {
            SheetButton("Disconnect", filled = true, onClick = onDisconnect)
            SheetButton("Keep Connected", filled = false, onClick = onKeep)
        }
    }
}
