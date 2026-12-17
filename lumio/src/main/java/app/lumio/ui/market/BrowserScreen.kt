package app.lumio.ui.market

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.lumioPress
import app.lensly.ui.theme.ClearAirCapsule
import app.lensly.ui.theme.ClearAirMotion
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.market.BrowserVisit
import app.lumio.ui.home.AssetIcon
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirIconButton
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.LocalOpenSheets
import app.lumio.ui.kit.breakableHost
import app.lumio.ui.kit.hiddenFromAccessibilityWhen
import app.lumio.ui.kit.saysWhole

/** The sheet's offset from the top, and the one it has at a large font, where the sheet needs the room. */
private val SHEET_TOP = 64.dp
private val SHEET_TOP_LARGE = 40.dp
private const val LARGE_FONT = 1.5f

private const val CHAIN_MARK = "chain"
private const val EXCLAMATION = "M12 6v8M12 18h.01"
private const val EXTERNAL = "M14 5h5v5M19 5l-8 8M19 14v5H5V5h5"
private const val OFFLINE = "M3 3l18 18M8.5 8.7C6.7 9.3 5.1 10.3 4 11.5M2 8.6a15 15 0 0 1 3.6-2.4M11 5.1a14.5 14.5 0 0 1 11 3.5" +
    "M16.8 12.4c1.2.5 2.3 1.2 3.2 2.1M8.5 15.5a5 5 0 0 1 5.4-1M12 19h.01"

/**
 * The frame of the in-app browser: the bar with the site's host, the strip of a site that is not in Lumio's list, the site's own page in [web], and
 * the Leave sheet. There is no tab bar. [account] is null while the site is not connected. [signed] says that the site was given a signature, until
 * [onDismissSigned]. [sentTo] names the network that accepted a transaction the site asked Lumio to send, until [onDismissSent].
 */
@Composable
internal fun BrowserScreen(
    visit: BrowserVisit,
    network: String,
    networkIcon: AssetIconSpec,
    onClose: () -> Unit,
    onLock: () -> Unit,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    account: String? = null,
    signed: Boolean = false,
    onDismissSigned: () -> Unit = {},
    sentTo: String? = null,
    onDismissSent: () -> Unit = {},
    sheet: @Composable () -> Unit = {},
    web: @Composable (Modifier) -> Unit,
) {
    val openSheets = remember { mutableIntStateOf(0) }
    Box(modifier = modifier.fillMaxSize()) {
        // The page and the footer of a page that did not load end above the navigation bar.
        Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).hiddenFromAccessibilityWhen(openSheets.intValue > 0)) {
            BrowserBar(visit.host, visit.unlisted, network, networkIcon, account, onClose, onLock)
            if (visit.unlisted) UnlistedStrip()
            // The line states no result of a signature, which only the site knows.
            if (signed) DoneStrip("Signature Given to ${visit.host}", "Check the result on the site.", onDismissSigned)
            sentTo?.let { DoneStrip("Sent to $it", "The network accepted it. It can still fail to confirm.", onDismissSent) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                web(Modifier.fillMaxSize())
                if (visit.failed != null) DidNotLoad(visit.host, onTryAgain = { visit.retry()?.let(onOpenLink) }, onClose = onClose)
            }
        }
        CompositionLocalProvider(LocalOpenSheets provides openSheets) {
            LeaveSheet(visit, onOpenLink)
            sheet()
        }
    }
}

@Composable
private fun BrowserBar(
    host: String,
    unlisted: Boolean,
    network: String,
    networkIcon: AssetIconSpec,
    account: String?,
    onClose: () -> Unit,
    onLock: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearAirIconButton(glyph = ClearAirGlyph.CLOSE, label = "Close", onClick = onClose)
        Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp, vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // The host is never cut: it wraps over as many lines as it needs.
            Text(
                text = host.breakableHost(),
                modifier = Modifier.saysWhole(host)
                    .then(if (unlisted) Modifier.semantics { contentDescription = "$host, not in Lumio's list" } else Modifier),
                style = ClearAirType.rowTitle.copy(textDirection = TextDirection.Ltr),
                color = palette.ink,
                textAlign = TextAlign.Center,
            )
            // The chain mark is part of the line, so it stays beside the first word when the line wraps.
            val mark = with(LocalDensity.current) { Placeholder(18.dp.toSp(), 14.dp.toSp(), PlaceholderVerticalAlign.Center) }
            Text(
                text = buildAnnotatedString {
                    appendInlineContent(CHAIN_MARK, " ")
                    append("$network · ${account ?: "Not Connected"}")
                },
                inlineContent = mapOf(CHAIN_MARK to InlineTextContent(mark) { AssetIcon(spec = networkIcon, size = 14.dp) }),
                style = ClearAirType.caption,
                color = palette.ink2,
                textAlign = TextAlign.Center,
            )
        }
        ClearAirIconButton(glyph = ClearAirGlyph.LOCK, label = "Lock", onClick = onLock)
    }
    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(palette.hairline))
}

@Composable
private fun UnlistedStrip() {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().background(palette.raised).padding(horizontal = 20.dp, vertical = 10.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Glyph(EXCLAMATION, palette.sparkText, size = 16.dp, width = 2.6f)
        Column {
            Text(text = "Not in Lumio's List", style = ClearAirType.rowTitle, color = palette.ink)
            Text(text = "Lumio does not know this site.", style = ClearAirType.caption, color = palette.ink2)
        }
    }
}

/** The line under the bar after a request: what Lumio did. */
@Composable
private fun DoneStrip(title: String, line: String, onDismiss: () -> Unit) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().background(palette.raised).padding(start = 20.dp, top = 4.dp, end = 7.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ClearAirIcon(glyph = ClearAirGlyph.CHECK, color = palette.vaultBlue, modifier = Modifier.padding(top = 7.dp), size = 18.dp)
        Column(modifier = Modifier.weight(1f).padding(vertical = 6.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(text = title, style = ClearAirType.rowTitle, color = palette.ink)
            Text(text = line, style = ClearAirType.caption, color = palette.ink2)
        }
        ClearAirIconButton(glyph = ClearAirGlyph.CLOSE, label = "Dismiss", onClick = onDismiss)
    }
}

/** What stands over the web view when the page did not load. The host wraps and is never cut. */
@Composable
private fun DidNotLoad(host: String, onTryAgain: () -> Unit, onClose: () -> Unit) {
    NoticePage(OFFLINE, "$host Did Not Load", "Check your connection, then try again.") {
        SheetButton("Try Again", filled = true, onClick = onTryAgain)
        SheetButton("Close", filled = false, onClick = onClose)
    }
}

/**
 * The page that stands in for the browser while Lumio is on its Testnet side. Sites sign and send on the main side only, so no web view is made,
 * no provider is given and no request is read. [onBack] leaves it.
 */
@Composable
internal fun SitesOnMainOnly(onBack: () -> Unit) {
    // The browser screen keeps its footer above the navigation bar; this page stands on its own, so it does the same.
    Box(modifier = Modifier.fillMaxSize().background(LocalClearAirPalette.current.background).windowInsetsPadding(WindowInsets.navigationBars)) {
        NoticePage(EXCLAMATION, "Sites open on the main side only", "Switch Lumio to the main side to open apps.") {
            SheetButton("Back", filled = true, onClick = onBack)
        }
    }
}

/** A full page with a glyph, a heading, a line under it and the buttons of [buttons] at the foot. */
@Composable
private fun NoticePage(glyph: String, title: String, body: String, buttons: @Composable ColumnScope.() -> Unit) {
    val palette = LocalClearAirPalette.current
    Column(modifier = Modifier.fillMaxSize().background(palette.background)) {
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(modifier = Modifier.size(66.dp).clip(CircleShape).background(palette.raised), contentAlignment = Alignment.Center) {
                Glyph(glyph, palette.ink, size = 22.dp, width = 1.7f)
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                style = ClearAirType.titleL,
                color = palette.ink,
                textAlign = TextAlign.Center,
            )
            Text(
                text = body,
                modifier = Modifier.padding(top = 8.dp),
                style = ClearAirType.body,
                color = palette.ink2,
                textAlign = TextAlign.Center,
            )
        }
        Column(modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 12.dp), content = buttons)
    }
}

/** A link to another site that is not in Lumio's list, held until the person decides. */
@Composable
private fun LeaveSheet(visit: BrowserVisit, onOpenLink: (String) -> Unit) {
    val palette = LocalClearAirPalette.current
    val large = LocalDensity.current.fontScale >= LARGE_FONT
    // The last held link is kept, so the sheet keeps its words while it slides away.
    val last = remember { arrayOfNulls<Pair<String, String>>(1) }
    visit.leaving?.let { last[0] = visit.host to it.host }
    ClearAirSheet(visible = visit.leaving != null, onClose = visit::stay, top = if (large) SHEET_TOP_LARGE else SHEET_TOP) {
        val (from, to) = last[0] ?: return@ClearAirSheet
        Column {
            Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                Row(modifier = Modifier.padding(top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(36.dp).clip(CircleShape).background(palette.raised), contentAlignment = Alignment.Center) {
                        Glyph(EXTERNAL, palette.ink, size = 20.dp, width = 1.7f)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(text = "Leave $from?", modifier = Modifier.semantics { heading() }, style = ClearAirType.titleL, color = palette.ink)
                }
                Text(
                    text = buildAnnotatedString {
                        append("This link goes to ")
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(to) }
                        append(", another site that is not in Lumio's list.")
                    },
                    modifier = Modifier.padding(vertical = 4.dp),
                    style = ClearAirType.body,
                    color = palette.ink,
                )
                Text(
                    text = "$to is not connected. It has to ask before it can see your account.",
                    modifier = Modifier.padding(vertical = 6.dp),
                    style = ClearAirType.small,
                    color = palette.ink2,
                )
            }
            Column(modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 12.dp)) {
                SheetButton("Open $to", filled = true) { visit.open()?.let(onOpenLink) }
                SheetButton("Stay on $from", filled = false, onClick = visit::stay)
            }
        }
    }
}

/** A button of a browser sheet and of the failed page. Its label wraps, because it can hold a host or a network's name, which is never cut. */
@Composable
internal fun SheetButton(text: String, filled: Boolean, onClick: () -> Unit) {
    val palette = LocalClearAirPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .lumioPress(scale = ClearAirMotion.PRESS_SCALE, shape = ClearAirCapsule, releaseSpring = ClearAirMotion.press, onClick = onClick)
            .background(if (filled) palette.primary else Color.Transparent)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = ClearAirType.rowTitle, color = if (filled) palette.onPrimary else palette.ink, textAlign = TextAlign.Center)
    }
}

/** A stroke glyph of the browser's frames, drawn on their 24 unit grid. */
@Composable
private fun Glyph(data: String, color: Color, size: Dp, width: Float) {
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    Canvas(modifier = Modifier.size(size)) {
        scale(this.size.width / 24f, pivot = Offset.Zero) {
            drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
