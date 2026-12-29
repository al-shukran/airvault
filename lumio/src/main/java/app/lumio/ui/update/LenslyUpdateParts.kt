package app.lumio.ui.update

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.lumioPress
import app.lensly.ui.theme.ClearAirMotion
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lensly.ui.theme.fullLine
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirTextAction

internal val UPDATE_CORNER = RoundedCornerShape(18.dp)
private val PANEL_CORNER = RoundedCornerShape(12.dp)
private val ROW_HEIGHT = 56.dp
private val ROW_BAND = 8.dp
private val BANNER_HEIGHT = 64.dp
private val BANNER_BAND = 10.dp

private val VERSION_NUMBER = ClearAirType.time.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold).fullLine()
private val CARD_TITLE = ClearAirType.titleXL.copy(fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = 0.sp).fullLine()
private val CARD_BODY = ClearAirType.body.copy(fontSize = 14.sp, lineHeight = 21.sp).fullLine()
private val ROW_TITLE = ClearAirType.rowTitle.fullLine()
private val SMALL = ClearAirType.small.fullLine()

/**
 * [start] and [end] at the two ends of one line, at least [gap] apart. When they do not fit on one line, [end] goes under [start], at the end edge with
 * [endUnderAtEnd] and at the start edge without.
 */
@Composable
private fun Ends(gap: Dp, endUnderAtEnd: Boolean, modifier: Modifier = Modifier, start: @Composable () -> Unit, end: @Composable () -> Unit) {
    Layout(contents = listOf(start, end), modifier = modifier) { (starts, ends), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val first = starts.single().measure(loose)
        val second = ends.single().measure(loose)
        val width = constraints.maxWidth
        val oneLine = first.width + gap.roundToPx() + second.width <= width
        val content = if (oneLine) maxOf(first.height, second.height) else first.height + second.height
        val height = maxOf(content, constraints.minHeight)
        layout(width, height) {
            if (oneLine) {
                first.placeRelative(0, (height - first.height) / 2)
                second.placeRelative(width - second.width, (height - second.height) / 2)
            } else {
                val top = (height - content) / 2
                first.placeRelative(0, top)
                second.placeRelative(if (endUnderAtEnd) width - second.width else 0, top + first.height)
            }
        }
    }
}

/**
 * The versions that the pairing codes carried, one row for each of [paired] (its label, and its version or null for a pairing without one), against the
 * [safe] version of the signed file. [fill] is the panel's ground.
 */
@Composable
internal fun LenslyVersionPanel(paired: List<Pair<String, String?>>, safe: String, fill: Color, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    Column(modifier = modifier.fillMaxWidth().clip(PANEL_CORNER).background(fill).padding(horizontal = 14.dp)) {
        paired.forEach { (label, version) ->
            VersionRow(
                label = label,
                line = if (version == null) "May lack a security fix" else "Missing a security fix",
                version = version ?: "Unknown",
                lineColor = palette.rose,
                versionColor = palette.rose,
            )
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(palette.hairline))
        }
        VersionRow(label = "Safe version", line = "This or newer", version = safe, lineColor = palette.ink2, versionColor = palette.ink)
    }
}

@Composable
private fun VersionRow(label: String, line: String, version: String, lineColor: Color, versionColor: Color) {
    Ends(
        gap = ClearAirSpacing.sm,
        endUnderAtEnd = true,
        // The number is read right after its label, as it is seen.
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$label, $version, $line" }
            .padding(vertical = ROW_BAND).heightIn(min = ROW_HEIGHT - ROW_BAND * 2),
        start = {
            Column {
                Text(text = label, style = ROW_TITLE, color = LocalClearAirPalette.current.ink)
                Text(text = line, style = SMALL, color = lineColor)
            }
        },
        end = { Text(text = version, style = VERSION_NUMBER, color = versionColor) },
    )
}

/**
 * The warning at [level] 1 or 2, a card in Home's own flow, so the wallet stays usable. The card is read out as it appears when [announced], which its
 * caller sets once per visit.
 */
@Composable
internal fun LenslyUpdateCard(
    level: Int,
    body: String,
    paired: List<Pair<String, String?>>,
    safe: String,
    onHowTo: () -> Unit,
    onPairAgain: () -> Unit,
    onDismiss: () -> Unit,
    announced: Boolean = false,
) {
    val palette = LocalClearAirPalette.current
    Column(
        modifier = Modifier
            .padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = 6.dp)
            .fillMaxWidth()
            .clip(UPDATE_CORNER)
            .background(palette.raised)
            .then(if (level == 2) Modifier.border(2.dp, palette.rose, UPDATE_CORNER).padding(2.dp) else Modifier)
            .semantics { if (announced) liveRegion = LiveRegionMode.Polite },
    ) {
        Column(modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() }) {
            Row(
                modifier = Modifier.fillMaxWidth().background(palette.rose).heightIn(min = 36.dp).padding(horizontal = ClearAirSpacing.md, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ClearAirIcon(glyph = ClearAirGlyph.ALERT, color = palette.background, size = 18.dp)
                Spacer(Modifier.width(ClearAirSpacing.xs))
                ClearAirEyebrow(text = "Urgent · Warning $level of 3", top = 0.dp, bottom = 0.dp, color = palette.background)
            }
            Text(
                text = if (level == 2) "Update Lensly Now" else "Update Your Lensly",
                modifier = Modifier.padding(start = ClearAirSpacing.md, end = ClearAirSpacing.md, top = ClearAirSpacing.sm),
                style = CARD_TITLE,
                color = palette.ink,
            )
        }
        Column(modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.md, end = ClearAirSpacing.md, top = 6.dp, bottom = 4.dp)) {
            Text(text = body, style = CARD_BODY, color = palette.ink)
            Spacer(Modifier.height(ClearAirSpacing.sm))
            LenslyVersionPanel(paired = paired, safe = safe, fill = palette.background)
            Spacer(Modifier.height(ClearAirSpacing.sm))
            ClearAirPrimaryButton(text = HOW_TO_UPDATE, onClick = onHowTo, labelStyle = ClearAirType.button)
            Spacer(Modifier.height(4.dp))
            Ends(
                gap = ClearAirSpacing.gutter,
                endUnderAtEnd = false,
                modifier = Modifier.fillMaxWidth(),
                start = { ClearAirTextAction(text = PAIR_AGAIN, onClick = onPairAgain) },
                end = { ClearAirTextAction(text = "Dismiss", onClick = onDismiss, modifier = Modifier.semantics { contentDescription = "Dismiss warning" }) },
            )
        }
    }
}

/** The banner that stays on Home after KEEP, in place of the card. All of it opens the guide. */
@Composable
internal fun LenslyUpdateBanner(title: String, line: String, onOpen: () -> Unit) {
    val palette = LocalClearAirPalette.current
    RoseNote(
        title = title,
        line = line,
        modifier = Modifier.padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = 6.dp)
            .lumioPress(scale = ClearAirMotion.PRESS_SCALE, shape = UPDATE_CORNER, releaseSpring = ClearAirMotion.press, onClick = onOpen),
    ) {
        Spacer(Modifier.width(ClearAirSpacing.sm))
        ClearAirIcon(glyph = ClearAirGlyph.CHEVRON, color = palette.background, size = 16.dp)
    }
}

/** The line of the pairing review for a code whose Lensly still lacks a counted fix. It is only read, so it has no chevron and no tap. */
@Composable
internal fun OutdatedLenslyNote(line: String) = RoseNote(title = "This Lensly still lacks a security fix.", line = line, modifier = Modifier.semantics(mergeDescendants = true) {})

@Composable
private fun RoseNote(title: String, line: String, modifier: Modifier, end: @Composable () -> Unit = {}) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(UPDATE_CORNER)
            .background(palette.rose)
            .heightIn(min = BANNER_HEIGHT)
            .padding(horizontal = ClearAirSpacing.md, vertical = BANNER_BAND),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        ClearAirIcon(glyph = ClearAirGlyph.ALERT, color = palette.background, size = 24.dp)
        Spacer(Modifier.width(ClearAirSpacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = ROW_TITLE.copy(lineBreak = LineBreak.Heading), color = palette.background)
            Text(text = line, style = SMALL, color = palette.background)
        }
        end()
    }
}
