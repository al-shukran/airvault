package app.lumio.ui.market

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.lumioPress
import app.lensly.ui.theme.ClearAirMotion
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.market.positions.AreaSummary
import app.lumio.market.positions.PositionArea
import app.lumio.market.positions.PositionFigures
import app.lumio.market.positions.PositionState
import app.lumio.market.positions.Positions
import app.lumio.portfolio.PortfolioFormat
import app.lumio.ui.kit.ROW_DESCRIPTION
import app.lumio.ui.kit.ClearAirIncomplete
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirSkeleton
import app.lumio.ui.kit.ClearAirStatusMark
import app.lumio.ui.kit.ClearAirTone
import app.lumio.ui.kit.LocalFiat
import java.time.ZoneId

/** The tag of the bar that stands for figures being read. */
internal const val POSITION_LOADING_TAG = "position-loading"

/** The font scale from which an Explore row's figures sit under its text. */
private const val STACK_FONT_SCALE = 1.5f

/**
 * An app's row on a category with positions. [detail] is its domain and status; a row with figures leaves it out. Retry is offered for a failed
 * read, not offline.
 */
@Composable
fun PositionAppRow(
    name: String,
    detail: String,
    state: PositionState,
    hidden: Boolean,
    offline: Boolean,
    nowMs: Long,
    onOpen: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
    leading: (@Composable () -> Unit)? = null,
    divider: Boolean = false,
) {
    val description = when (state) {
        PositionState.None -> "$detail · ${PositionFigures.nothingFound(name)}"
        PositionState.NotRead -> "$detail · Positions not read"
        else -> detail
    }
    val below: (@Composable RowScope.() -> Unit)? = when (state) {
        is PositionState.Has -> { {
            Column(Modifier.weight(1f)) {
                PositionLines(state, hidden)
                if (state.readAgainFailed) {
                    val time = PortfolioFormat.asOf(state.atMs, nowMs, zone).replaceFirstChar { it.uppercase() }
                    Warning("Not read again. $time.")
                    if (!offline) Retry(onRetry)
                }
            }
        } }
        PositionState.Loading -> { {
            Column(Modifier.weight(1f)) {
                Detail(description)
                ClearAirSkeleton(Modifier.padding(top = ClearAirSpacing.xxs).width(96.dp).height(12.dp).testTag(POSITION_LOADING_TAG))
            }
        } }
        PositionState.Failed -> { {
            Column(Modifier.weight(1f)) {
                Detail(description)
                Warning("Positions could not be read.")
                if (!offline) Retry(onRetry)
            }
        } }
        PositionState.None, PositionState.NotRead -> null
    }
    ClearAirRow(
        title = name,
        modifier = modifier,
        description = description,
        descriptionLine = below,
        leading = leading,
        onClick = onOpen,
        divider = divider,
    )
}

/** An Explore task row. With no figure to show, it says [apps], the names of the apps listed under it. */
@Composable
fun PositionTaskRow(
    title: String,
    apps: String,
    area: PositionArea,
    summary: AreaSummary,
    hidden: Boolean,
    nowMs: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
    leading: (@Composable () -> Unit)? = null,
    divider: Boolean = false,
) {
    val held = summary as? AreaSummary.Held
    val figures = held?.let { PositionFigures.figures(area, it, hidden, LocalFiat.current) }
    val stacked = LocalDensity.current.fontScale >= STACK_FONT_SCALE
    val values: @Composable () -> Unit = {
        figures?.let {
            Column(horizontalAlignment = if (stacked) Alignment.Start else Alignment.End) {
                val align = if (stacked) TextAlign.Start else TextAlign.End
                it.lines.forEach { line -> Text(line, style = ClearAirType.rowValue, color = LocalClearAirPalette.current.ink, textAlign = align) }
                if (it.incomplete) ClearAirIncomplete(textAlign = align)
            }
        }
    }
    val below: (@Composable RowScope.() -> Unit)? = if (summary == AreaSummary.Apps) {
        null
    } else {
        {
            Column(Modifier.weight(1f)) {
                if (held == null) {
                    Warning("Positions could not be read")
                } else {
                    val marked = held.failed.isNotEmpty() || held.stale.isNotEmpty()
                    PositionFigures.sourceLines(held, nowMs, zone).forEach { if (marked) Warning(it) else Detail(it) }
                    if (stacked) values()
                }
            }
        }
    }
    ClearAirRow(
        title = title,
        modifier = modifier,
        description = apps,
        descriptionLine = below,
        leading = leading,
        trailing = if (figures != null && !stacked) values else null,
        onClick = onClick,
        divider = divider,
    )
}

/** The line above a category's list while any of its apps is being read. */
@Composable
fun ReadingPositions(apps: List<String>, positions: Positions, modifier: Modifier = Modifier) {
    if (apps.any { positions.of(it) == PositionState.Loading }) {
        Text("Reading positions…", modifier, style = ROW_DESCRIPTION, color = LocalClearAirPalette.current.ink2)
    }
}

/** Each line's label, with its figure at the end of the line, or under it when the two do not fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PositionLines(state: PositionState.Has, hidden: Boolean) {
    val palette = LocalClearAirPalette.current
    PositionFigures.lines(state.positions, hidden, LocalFiat.current).forEach { line ->
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Detail(line.label)
            line.value?.let {
                Text(
                    it,
                    Modifier.weight(1f),
                    style = ClearAirType.rowValue,
                    color = if (state.readAgainFailed) palette.ink2 else palette.ink,
                    textAlign = TextAlign.End,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun Detail(text: String) {
    Text(text, style = ROW_DESCRIPTION, color = LocalClearAirPalette.current.ink2)
}

@Composable
private fun Warning(text: String) {
    ClearAirStatusMark(glyph = "◆", text = text, tone = ClearAirTone.Pending)
}

/** Its own focus stop inside the row. */
@Composable
private fun Retry(onRetry: () -> Unit) {
    Box(
        Modifier
            .defaultMinSize(minWidth = ClearAirSpacing.touchTarget, minHeight = ClearAirSpacing.touchTarget)
            .lumioPress(scale = ClearAirMotion.PRESS_SCALE, releaseSpring = ClearAirMotion.press, onClick = onRetry),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text("Retry", style = ClearAirType.rowTitle, color = LocalClearAirPalette.current.vaultBlue)
    }
}
