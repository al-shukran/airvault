package app.lumio.ui.market

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.market.BrowserVisit
import app.lumio.market.provider.SiteNetwork
import app.lumio.market.provider.SiteRequest
import app.lumio.ui.home.AssetIcon
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.ClearAirDisc
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.decorativeMark
import app.lumio.ui.kit.breakableHost

private val SHEET_TOP = 64.dp
private val SHEET_TOP_LARGE_TEXT = 40.dp
private const val LARGE_TEXT = 1.5f

/**
 * The sheets of [session]'s open network request. As the Connect sheet does, it is declined when the person opens a held link or the view shows
 * another site than the one that asked, and it waits behind the Leave sheet. [iconOf] draws a network's logo.
 */
@Composable
internal fun SiteNetworkSheet(session: SiteSession, visit: BrowserVisit, iconOf: (SiteNetwork) -> AssetIconSpec) {
    val requests = session.requests.networks
    val pending = requests.pending
    val host = pending?.origin?.shown
    // The last request is kept, so the sheet keeps its words while it slides away.
    val last = remember { arrayOfNulls<SiteRequest>(1) }
    if (pending != null) last[0] = pending
    LaunchedEffect(host, visit.host) {
        if (host != null && host != visit.host) requests.stay()
    }
    LaunchedEffect(visit.opened) {
        if (visit.opened > 0) requests.stay()
    }
    NetworkSheet(
        visible = host == visit.host && visit.leaving == null,
        request = last[0],
        iconOf = iconOf,
        onSwitch = requests::switch,
        onDecline = requests::stay,
    )
}

/** "Switch to {network}?" for a [SiteRequest.SwitchNetwork], and "Network Not in Lumio" for a [SiteRequest.UnknownNetwork]. */
@Composable
fun NetworkSheet(
    visible: Boolean,
    request: SiteRequest?,
    iconOf: (SiteNetwork) -> AssetIconSpec,
    onSwitch: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val top = if (LocalDensity.current.fontScale >= LARGE_TEXT) SHEET_TOP_LARGE_TEXT else SHEET_TOP
    ClearAirSheet(visible = visible, onClose = onDecline, modifier = modifier, top = top) {
        when (request) {
            is SiteRequest.SwitchNetwork -> SwitchContent(request, iconOf(request.to), onSwitch, onDecline)
            is SiteRequest.UnknownNetwork -> UnknownContent(request, onDecline)
            else -> Unit
        }
    }
}

@Composable
private fun SwitchContent(request: SiteRequest.SwitchNetwork, icon: AssetIconSpec, onSwitch: () -> Unit, onStay: () -> Unit) {
    val palette = LocalClearAirPalette.current
    Column {
        Body {
            Head(title = "Switch to ${request.to.name}?", line = "Requested by ${request.origin.shown}") { AssetIcon(spec = icon, size = 22.dp) }
            Fact("From", request.from.name)
            Fact("To", request.to.name)
            Fact("Account", request.account.name)
            GroupedAddress(request.account.address, Modifier.padding(vertical = 10.dp))
            Rule()
            Text(
                text = "Your address is the same on both networks. Switching moves no funds.",
                style = ClearAirType.small,
                color = palette.ink2,
                modifier = Modifier.padding(top = 10.dp, bottom = 8.dp),
            )
        }
        Footer {
            SheetButton("Switch to ${request.to.name}", filled = true, onClick = onSwitch)
            SheetButton("Stay on ${request.from.name}", filled = false, onClick = onStay)
        }
    }
}

@Composable
private fun UnknownContent(request: SiteRequest.UnknownNetwork, onBack: () -> Unit) {
    val palette = LocalClearAirPalette.current
    val host = request.origin.shown
    Column {
        Body {
            Head(title = "Network Not in Lumio", line = "From $host") { Text(text = "!", style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.decorativeMark()) }
            Text(
                text = "$host asked to use a network with chain ID ${request.chainId}, which Lumio does not have. Lumio does not add a network that a site describes.",
                style = ClearAirType.body,
                color = palette.ink,
            )
            Text(
                text = "If you trust it, add it yourself in Settings, Networks.",
                style = ClearAirType.small,
                color = palette.ink2,
                modifier = Modifier.padding(top = 10.dp, bottom = 8.dp),
            )
        }
        Footer { SheetButton("Back to ${host.breakableHost()}", filled = true, onClick = onBack) }
    }
}

/** The part of a sheet that scrolls, above its pinned buttons. */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.Body(content: @Composable () -> Unit) {
    Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = ClearAirSpacing.gutter)) { content() }
}

@Composable
private fun Footer(content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 8.dp, end = 18.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        content()
    }
}

@Composable
private fun Head(title: String, line: String, mark: @Composable () -> Unit) {
    val palette = LocalClearAirPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 16.dp)) {
        ClearAirDisc { mark() }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(text = title, style = ClearAirType.titleL, color = palette.ink, modifier = Modifier.semantics { heading() })
            Text(text = line, style = ClearAirType.caption, color = palette.ink2)
        }
    }
}

/** One named value of the request, with the hairline under it. The name and the value are read together. */
@Composable
private fun Fact(name: String, value: String) {
    val palette = LocalClearAirPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = ClearAirSpacing.touchTarget).semantics(mergeDescendants = true) {},
    ) {
        Text(text = name, style = ClearAirType.small, color = palette.ink2)
        Text(text = value, style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.weight(1f).padding(start = 12.dp), textAlign = TextAlign.End)
    }
    Rule()
}

@Composable
private fun Rule() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(LocalClearAirPalette.current.hairline))
