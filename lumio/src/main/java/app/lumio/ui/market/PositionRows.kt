package app.lumio.ui.market

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
internal const val STACK_FONT_SCALE = 1.5f

/** What a row with a position offers besides opening its app: [onShow] opens the options sheet and [onDetails] opens Position Details. */
class RowOptions(val onShow: () -> Unit, val onDetails: () -> Unit)

/**
 * An app's row on a category with positions. [detail] is its domain and status; a row with figures leaves it out. Retry is offered for a failed
 * read, not offline. While [reading], figures are shown as earlier ones and "Reading again…" stands where Retry stood. A row with figures and
 * [options] opens its sheet on a held press, the menu key and Shift+F10, and offers a screen reader "Open {app}" and "Position Details" as actions.
 * A screen reader says [network] after the name of a row with figures.
 */
@Composable
fun PositionAppRow(
    name: String,
    detail: String,
    state: PositionState,
    hidden: Boolean,
    offline: Boolean,
    nowMs: Long,
    onOpen: (() -> Unit)?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
    leading: (@Composable () -> Unit)? = null,
    divider: Boolean = false,
    reading: Boolean = false,
    options: RowOptions? = null,
    network: String? = null,
    lineBox: Boolean = false,
) {
    val description = when (state) {
        PositionState.None -> "$detail · ${PositionFigures.nothingFound(name)}"
        PositionState.NotRead -> "$detail · Positions not read"
        is PositionState.NetworkOff -> "$detail · ${switchedOff(state.networks)}"
        else -> detail
    }
    val below: (@Composable RowScope.() -> Unit)? = when (state) {
        is PositionState.Has -> { {
            Column(Modifier.weight(1f)) {
                PositionLines(state, hidden, earlier = reading || state.readAgainFailed)
                if (state.readAgainFailed) {
                    val time = PortfolioFormat.asOf(state.atMs, nowMs, zone).replaceFirstChar { it.uppercase() }
                    Warning("Not read again. $time.")
                    if (reading) ReadingAgain() else if (!offline) Retry(onRetry)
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
                if (reading) ReadingAgain() else if (!offline) Retry(onRetry)
            }
        } }
        PositionState.None, PositionState.NotRead, is PositionState.NetworkOff -> null
    }
    val held = options?.takeIf { state is PositionState.Has && onOpen != null }
    ClearAirRow(
        title = name,
        // Said by the name, as a label on the figures would be said in their place.
        titleSpoken = network?.takeIf { state is PositionState.Has }?.let { "$name, $it" },
        modifier = if (held != null && onOpen != null) modifier.rowOptions(name, held, onOpen) else modifier,
        description = description,
        descriptionLine = below,
        leading = leading,
        onClick = onOpen,
        onLongClick = held?.onShow,
        divider = divider,
        // The row keeps its chevron while nothing opens from it.
        chevron = true,
        lineBox = lineBox,
        // A row of figures keeps its logo and chevron beside its name.
        alignTop = state is PositionState.Has,
    )
}

/**
 * The ways to a row's options besides a held press: the long click's label and the two actions a screen reader reaches without holding, and on a
 * keyboard the focus, Enter to [onOpen], and the menu key and Shift+F10 for the sheet. It comes before the row's press, so its label is the one said.
 */
@Composable
private fun Modifier.rowOptions(name: String, options: RowOptions, onOpen: () -> Unit): Modifier {
    val focus = remember { MutableInteractionSource() }
    return this
        .semantics {
            onLongClick(label = "Show options") {
                options.onShow()
                true
            }
            customActions = listOf(
                CustomAccessibilityAction("Open $name") {
                    onOpen()
                    true
                },
                CustomAccessibilityAction("Position Details") {
                    options.onDetails()
                    true
                },
            )
        }
        .onKeyEvent { event ->
            val menu = event.key == Key.Menu || event.key == Key.F10 && event.isShiftPressed
            val enter = event.key == Key.Enter || event.key == Key.NumPadEnter || event.key == Key.DirectionCenter
            // Each key acts when it is released, so a held key acts once.
            if (event.type == KeyEventType.KeyUp) {
                if (menu) options.onShow()
                if (enter) onOpen()
            }
            menu || enter
        }
        .indication(focus, LocalIndication.current)
        .focusable(interactionSource = focus)
}

/**
 * An Explore task row. With no figure to show, it says [apps], the names of the apps listed under it, and while its figures are first read it has bars
 * where they will stand. While [reading], its figures are shown as earlier ones. At a large font the figures, or the bars, sit under the text.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PositionTaskRow(
    title: String,
    apps: String,
    area: PositionArea,
    summary: AreaSummary,
    hidden: Boolean,
    nowMs: Long,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
    leading: (@Composable () -> Unit)? = null,
    divider: Boolean = false,
    reading: Boolean = false,
    lineBox: Boolean = false,
) {
    val held = summary as? AreaSummary.Held
    val figures = held?.let { PositionFigures.figures(area, it, hidden, LocalFiat.current) }
    val loading = summary == AreaSummary.Loading
    val stacked = LocalDensity.current.fontScale >= STACK_FONT_SCALE
    val values: @Composable () -> Unit = {
        if (loading) {
            LoadingFigures(if (stacked) Alignment.Start else Alignment.End)
        } else {
            figures?.let {
                val align = if (stacked) TextAlign.Start else TextAlign.End
                val palette = LocalClearAirPalette.current
                // The first figure leads. The ones after it are in the secondary colour.
                val lines: @Composable () -> Unit = {
                    it.lines.forEachIndexed { index, line ->
                        val color = if (reading || index > 0) palette.ink2 else palette.ink
                        Text(line, style = ClearAirType.rowValue, color = color, textAlign = align)
                    }
                }
                Column(horizontalAlignment = if (stacked) Alignment.Start else Alignment.End) {
                    // Stacked under the text, the figures share a line while they fit on it.
                    if (stacked) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) { lines() } else lines()
                    if (it.incomplete) ClearAirIncomplete(textAlign = align)
                }
            }
        }
    }
    val below: (@Composable RowScope.() -> Unit)? = if (summary == AreaSummary.Apps || loading && !stacked) {
        null
    } else {
        {
            Column(Modifier.weight(1f)) {
                when {
                    loading -> {
                        Detail(apps)
                        values()
                    }
                    held == null -> Warning("Positions could not be read")
                    else -> {
                        val marked = held.failed.isNotEmpty() || held.stale.isNotEmpty()
                        PositionFigures.sourceLines(held, nowMs, zone).forEach { if (marked) Warning(it) else Detail(it) }
                        if (stacked) values()
                    }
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
        trailing = if ((figures != null || loading) && !stacked) values else null,
        onClick = onClick,
        divider = divider,
        // A figure, or the bar for one, stands where the chevron would.
        chevron = figures == null && !loading,
        lineBox = lineBox,
    )
}

/** The two bars that stand for a task row's figures while they are first read. */
@Composable
private fun LoadingFigures(alignment: Alignment.Horizontal) {
    Column(
        modifier = Modifier.padding(vertical = LOADING_GAP).testTag(POSITION_LOADING_TAG),
        verticalArrangement = Arrangement.spacedBy(LOADING_GAP),
        horizontalAlignment = alignment,
    ) {
        ClearAirSkeleton(Modifier.size(width = 84.dp, height = LOADING_BAR))
        ClearAirSkeleton(Modifier.size(width = 58.dp, height = LOADING_BAR))
    }
}

private val LOADING_BAR = 11.dp
private val LOADING_GAP = 5.dp

/**
 * The address disclosure as its own line, with [onShown] called once the line is in the composition, so a read cannot start before the note is
 * on screen. Draws nothing when no reader receives addresses.
 */
@Composable
internal fun AddressDisclosure(addressReaders: List<String>, modifier: Modifier = Modifier, onShown: () -> Unit = {}) {
    val disclosure = PositionFigures.addressDisclosure(addressReaders)
    if (disclosure.isNotEmpty()) {
        SideEffect { onShown() }
        Text(disclosure, modifier, style = ROW_DESCRIPTION, color = LocalClearAirPalette.current.ink2)
    }
}

/**
 * The line above a category's list while its apps are being read and no row of them says so, and the address disclosure when a read sends every
 * Ethereum account address to the servers of [addressReaders]. [onDisclosureShown] is called once the disclosure is in the composition.
 */
@Composable
fun ReadingPositions(
    apps: List<String>,
    positions: Positions,
    modifier: Modifier = Modifier,
    addressReaders: List<String> = emptyList(),
    onDisclosureShown: () -> Unit = {},
) {
    val states = apps.map(positions::of)
    val rowSaysIt = states.any { it == PositionState.Failed || it is PositionState.Has && it.readAgainFailed }
    val reading = PositionState.Loading in states || positions.reading && !rowSaysIt
    val disclosure = PositionFigures.addressDisclosure(addressReaders)
    val line = listOfNotNull(disclosure.takeIf { it.isNotEmpty() }, "Reading positions…".takeIf { reading }).joinToString(" ")
    if (line.isNotEmpty()) {
        if (disclosure.isNotEmpty()) SideEffect { onDisclosureShown() }
        Text(line, modifier, style = ROW_DESCRIPTION, color = LocalClearAirPalette.current.ink2)
    }
}

/** Each line's label, with its figure at the end of the line, or under it when the two do not fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PositionLines(state: PositionState.Has, hidden: Boolean, earlier: Boolean) {
    val palette = LocalClearAirPalette.current
    PositionFigures.lines(state.positions, hidden, LocalFiat.current).forEach { line ->
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Detail(line.label)
            line.value?.let {
                Text(
                    it,
                    Modifier.weight(1f),
                    style = ClearAirType.rowValue,
                    color = if (earlier) palette.ink2 else palette.ink,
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

/** Its own focus stop inside a row or a page. */
@Composable
internal fun Retry(onRetry: () -> Unit) {
    Box(
        Modifier
            .defaultMinSize(minWidth = ClearAirSpacing.touchTarget, minHeight = ClearAirSpacing.touchTarget)
            .lumioPress(scale = ClearAirMotion.PRESS_SCALE, releaseSpring = ClearAirMotion.press, onClick = onRetry),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text("Retry", style = ClearAirType.rowTitle, color = LocalClearAirPalette.current.vaultBlue)
    }
}

/** Stands where [Retry] stood while the app is read again, in the same box. It takes its taps, so that a second one does not open the app. */
@Composable
internal fun ReadingAgain() {
    Box(
        Modifier
            .defaultMinSize(minWidth = ClearAirSpacing.touchTarget, minHeight = ClearAirSpacing.touchTarget)
            .pointerInput(Unit) { detectTapGestures {} }
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.CenterStart,
    ) {
        Text("Reading again…", style = ROW_DESCRIPTION, color = LocalClearAirPalette.current.ink2)
    }
}

/** "Ethereum is off", "A and B are off" or "A, B and C are off". */
internal fun switchedOff(networks: List<String>): String {
    val last = networks.last()
    return if (networks.size == 1) "$last is off" else "${networks.dropLast(1).joinToString()} and $last are off"
}
