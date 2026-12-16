package app.lensly.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lensly.app.sign.ReviewKind
import app.lensly.app.sign.ReviewOutcome
import app.lensly.app.sign.ReviewRecord
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.segmentTrack
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.ClearAirCapsule
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.LenslyProfileBlue
import app.lensly.ui.theme.LocalLumenPalette
import app.lensly.ui.theme.lenslyClearPalette
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale


/** The span of the chart: the last seven days or the last thirty, today included. */
internal enum class ChartWindow(val days: Int, val label: String) {
    WEEK(7, "7 days"),
    MONTH(30, "30 days"),
}

/** What the chart's bars are stacked by: the outcome of each record, or whether it is a Bitcoin record. */
internal enum class ChartBreakdown(val label: String) {
    STATUS("Status"),
    APP("App"),
}

/** The key of the Other segment. */
private const val OTHER_KEY = "other"

/** The key of the Bitcoin segment. */
private const val BITCOIN_KEY = "bitcoin"

/** The most networks the App breakdown names. Every other network, and a record that names none, counts as Other. */
internal const val CHART_NETWORK_LIMIT = 3

/** The key of the segment of the network named [name]. The prefix keeps a network name from matching the Bitcoin or Other key. */
private fun networkKey(name: String): String = "network:$name"

/** One stacked segment: its key, its legend label, and how many records it counts over the window. */
internal data class ChartSegment(val key: String, val label: String, val count: Int)

/** One day of the chart: its date, and how many records of each segment fell on it, in the order of the chart's segments. */
internal data class ChartDay(val date: LocalDate, val counts: List<Int>)

/** The chart over a window: its days oldest first, and its segments in legend order. */
internal data class ActivityChart(val days: List<ChartDay>, val segments: List<ChartSegment>) {
    /** The number of records the window holds. */
    val total: Int get() = segments.sumOf { it.count }
}

/**
 * Buckets [records] for the chart: one day per date of [window], ending with the day of [nowMs] in [zone], each record counted under its
 * segment for [breakdown]. A record outside the window, or after today, is left out.
 *
 * Status has a segment for each outcome, in the order signed, refused, cancelled, and each is listed even at zero. App names the
 * [CHART_NETWORK_LIMIT] networks with the most records, then has a Bitcoin segment for the Bitcoin records, and counts every other record as
 * Other, which is listed only when it holds a record.
 */
internal fun activityChart(
    records: List<ReviewRecord>,
    nowMs: Long,
    window: ChartWindow,
    breakdown: ChartBreakdown,
    zone: ZoneId,
): ActivityChart {
    val today = dayOf(nowMs, zone)
    val first = today.minusDays(window.days - 1L)
    val inWindow = records.filter { record ->
        val day = dayOf(record.atMs, zone)
        !day.isBefore(first) && !day.isAfter(today)
    }
    val segments = when (breakdown) {
        ChartBreakdown.STATUS -> ReviewOutcome.entries.map { outcome ->
            ChartSegment(key = outcome.name, label = outcomeLabel(outcome), count = inWindow.count { it.outcome == outcome })
        }
        ChartBreakdown.APP -> appSegments(inWindow)
    }
    val column = segments.withIndex().associate { (index, segment) -> segment.key to index }
    val counts = Array(window.days) { IntArray(segments.size) }
    inWindow.forEach { record ->
        val key = when (breakdown) {
            ChartBreakdown.STATUS -> record.outcome.name
            ChartBreakdown.APP -> when {
                record.kind == ReviewKind.BITCOIN_TRANSACTION -> BITCOIN_KEY
                record.networkName != null -> networkKey(record.networkName)
                else -> OTHER_KEY
            }
        }
        // A record outside the named networks counts as Other. Other is listed whenever such a record exists, so the lookup always finds it.
        val index = column[key] ?: column.getValue(OTHER_KEY)
        counts[ChronoUnit.DAYS.between(first, dayOf(record.atMs, zone)).toInt()][index]++
    }
    val days = counts.mapIndexed { offset, row ->
        ChartDay(date = first.plusDays(offset.toLong()), counts = row.toList())
    }
    return ActivityChart(days = days, segments = segments)
}

/**
 * The App segments of [records]: the networks with the most records, the most first and ties by name, then Bitcoin for the Bitcoin records, then
 * Other when any record is left for it.
 */
private fun appSegments(records: List<ReviewRecord>): List<ChartSegment> {
    val named = records
        .filter { it.kind != ReviewKind.BITCOIN_TRANSACTION }
        .mapNotNull { it.networkName }
        .groupingBy { it }
        .eachCount()
        .map { (name, count) -> ChartSegment(key = networkKey(name), label = name, count = count) }
        .sortedWith(compareByDescending<ChartSegment> { it.count }.thenBy { it.label })
        .take(CHART_NETWORK_LIMIT)
    val bitcoinCount = records.count { it.kind == ReviewKind.BITCOIN_TRANSACTION }
    val withBitcoin = if (bitcoinCount > 0) named + ChartSegment(BITCOIN_KEY, "Bitcoin", bitcoinCount) else named
    val otherCount = records.size - withBitcoin.sumOf { it.count }
    return if (otherCount > 0) withBitcoin + ChartSegment(OTHER_KEY, "Other", otherCount) else withBitcoin
}

/** The day of [atMs] in [zone]. */
private fun dayOf(atMs: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(atMs).atZone(zone).toLocalDate()

/** The test tag of the chart's tappable area, so a test can find it. */
internal const val HOME_CHART_TAG = "home-chart"

/** The test tag of the bars, so a test can measure their height. */
internal const val HOME_CHART_BARS_TAG = "home-chart-bars"

/** The height of the bars. */
private val CHART_HEIGHT = 116.dp

/** The least height of the empty chart, which is the dashed line and its words between two hairlines. */
private val EMPTY_CHART_HEIGHT = 96.dp

/** The share of a day's slot a bar fills. The rest is the gap between two bars. */
private const val BAR_FILL = 0.62f

/** The colour of a status segment: signed, refused, or cancelled. */
@Composable
private fun statusColour(key: String): Color = when (key) {
    ReviewOutcome.SIGNED.name -> LocalLumenPalette.current.positive
    ReviewOutcome.REFUSED.name -> MaterialTheme.colorScheme.error
    else -> lenslyClearPalette().ink3
}

/** The colour of an App segment: the first three in turn, and Other in grey. */
@Composable
private fun networkColours(): List<Color> = listOf(LocalLumenPalette.current.positive, LenslyProfileBlue, LocalLumenPalette.current.warning)

@Composable
private fun segmentColour(breakdown: ChartBreakdown, index: Int, key: String): Color = when (breakdown) {
    ChartBreakdown.STATUS -> statusColour(key)
    ChartBreakdown.APP -> if (key == OTHER_KEY) MaterialTheme.colorScheme.onSurfaceVariant else networkColours().let { it[index % it.size] }
}

/**
 * SIGNING ACTIVITY: the records of the last [ChartWindow] as stacked bars, one per day, drawn on the canvas. The heading carries the
 * window toggle. Under the bars sit the legend, with each segment's count, and the breakdown toggle. A tap on the bars and the legend
 * opens the Activity screen through [onOpen]. The chart has no card: it sits on the page between the gutters.
 *
 * [records] is null until the read finishes, and then the heading alone shows. With no record at all, a calm line says that the
 * activity will appear here.
 */
@Composable
internal fun ActivityChartSection(
    records: List<ReviewRecord>?,
    nowMs: Long,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var window by rememberSaveable { mutableStateOf(ChartWindow.MONTH) }
    var breakdown by rememberSaveable { mutableStateOf(ChartBreakdown.STATUS) }
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(title = "Signing Activity") {
            if (!records.isNullOrEmpty()) {
                SegmentedToggle(options = ChartWindow.entries, selected = window, label = { it.label }, onSelect = { window = it })
            }
        }
        if (records != null) {
            Column(modifier = Modifier.fillMaxWidth().padding(start = ClearAirSpacing.gutter, end = ClearAirSpacing.gutter, top = ClearAirSpacing.xs)) {
                if (records.isEmpty()) {
                    ChartPlaceholder()
                } else {
                    val chart = remember(records, nowMs, window, breakdown) {
                        activityChart(records, nowMs, window, breakdown, ZoneId.systemDefault())
                    }
                    ChartBody(
                        chart = chart,
                        window = window,
                        breakdown = breakdown,
                        onOpen = onOpen,
                        onBreakdown = { breakdown = it },
                    )
                }
            }
        }
    }
}

/** The chart on the page: the tappable bars, dates and legend, then the breakdown toggle. */
@Composable
private fun ChartBody(
    chart: ActivityChart,
    window: ChartWindow,
    breakdown: ChartBreakdown,
    onOpen: () -> Unit,
    onBreakdown: (ChartBreakdown) -> Unit,
) {
    val haptics = rememberKeyHaptics()
    val ink2 = lenslyClearPalette().ink2
    val summary = chartSummary(chart, window, breakdown)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(HOME_CHART_TAG)
            .semantics(mergeDescendants = true) { contentDescription = summary }
            .tapHaptic(haptics)
            .clickable(role = Role.Button, onClickLabel = "Open Activity", onClick = onOpen),
    ) {
        ChartBars(chart = chart, breakdown = breakdown)
        Row(modifier = Modifier.fillMaxWidth().padding(top = ClearAirSpacing.xs)) {
            Text(text = dayLabel(chart.days.first().date), style = HomeType.caption, color = ink2)
            Spacer(Modifier.weight(1f))
            Text(text = "Today", style = HomeType.caption, color = ink2)
        }
        ChartLegend(segments = chart.segments, breakdown = breakdown, modifier = Modifier.padding(top = ClearAirSpacing.xs))
    }
    SegmentedToggle(
        options = ChartBreakdown.entries,
        selected = breakdown,
        label = { it.label },
        onSelect = onBreakdown,
        modifier = Modifier.padding(top = ClearAirSpacing.sm),
    )
}

/** The bars, one per day, each stacked from the bottom in the order of the segments, over a baseline. */
@Composable
private fun ChartBars(chart: ActivityChart, breakdown: ChartBreakdown) {
    val colors = MaterialTheme.colorScheme
    val segmentColours = chart.segments.mapIndexed { index, segment -> segmentColour(breakdown, index, segment.key) }
    Canvas(modifier = Modifier.fillMaxWidth().height(CHART_HEIGHT).testTag(HOME_CHART_BARS_TAG)) {
        val peak = chart.days.maxOf { day -> day.counts.sum() }.coerceAtLeast(1)
        val slot = size.width / chart.days.size
        val barWidth = slot * BAR_FILL
        val unit = size.height / peak
        val corner = CornerRadius(barWidth / 4f)
        chart.days.forEachIndexed { dayIndex, day ->
            var top = size.height
            day.counts.forEachIndexed { segmentIndex, count ->
                if (count > 0) {
                    val height = count * unit
                    top -= height
                    drawRoundRect(
                        color = segmentColours[segmentIndex],
                        topLeft = Offset(dayIndex * slot + (slot - barWidth) / 2f, top),
                        size = Size(barWidth, height),
                        cornerRadius = corner,
                    )
                }
            }
        }
        drawLine(
            color = colors.outlineVariant,
            start = Offset(0f, size.height),
            end = Offset(size.width, size.height),
            strokeWidth = 1.dp.toPx(),
        )
    }
}

/** How many legend items share a row. Two columns keep a long network name whole, where four across would cut it short. */
private const val LEGEND_COLUMNS = 2

/** The legend: a dot, the name and the count of each segment, in the order of the segments, [LEGEND_COLUMNS] to a row. */
@Composable
private fun ChartLegend(segments: List<ChartSegment>, breakdown: ChartBreakdown, modifier: Modifier = Modifier) {
    val palette = lenslyClearPalette()
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(ClearAirSpacing.xxs)) {
        segments.withIndex().toList().chunked(LEGEND_COLUMNS).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth()) {
                row.forEach { (index, segment) ->
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(segmentColour(breakdown, index, segment.key)),
                        )
                        Row(modifier = Modifier.weight(1f)) {
                            Text(
                                text = segment.label,
                                modifier = Modifier.weight(1f, fill = false),
                                style = HomeType.small,
                                color = palette.ink2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = " ${segment.count}",
                                style = HomeType.small.copy(fontWeight = FontWeight.Bold),
                                color = palette.ink,
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (row.size < LEGEND_COLUMNS) Spacer(Modifier.weight((LEGEND_COLUMNS - row.size).toFloat()))
            }
        }
    }
}

/**
 * The line that stands in for the chart before any record: a dashed line above, a hairline below, and the words that say the activity will appear
 * here between them.
 */
@Composable
private fun ChartPlaceholder() {
    val palette = lenslyClearPalette()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = EMPTY_CHART_HEIGHT)
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawLine(
                    color = palette.hairline,
                    start = Offset(0f, stroke / 2f),
                    end = Offset(size.width, stroke / 2f),
                    strokeWidth = stroke,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
                )
                drawRect(color = palette.hairline, topLeft = Offset(0f, size.height - stroke), size = Size(size.width, stroke))
            }
            .padding(ClearAirSpacing.sm),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "No signatures yet — your activity chart appears here",
            style = HomeType.small,
            color = palette.ink2,
            textAlign = TextAlign.Center,
        )
    }
}

/** A segmented control: the options on a raised track, the chosen one on the sheet fill. Each option is a tab with its own haptic tap. */
@Composable
private fun <T> SegmentedToggle(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberKeyHaptics()
    val palette = lenslyClearPalette()
    Row(
        modifier = modifier
            .segmentTrack(fill = palette.raised, outset = 4.dp)
            .padding(horizontal = 2.dp),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            // The segment is 48 dp to touch. Its face is 36 dp and centred in it: a Text given a minimum height would hang at the top of its segment.
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .semantics { this.selected = isSelected }
                    .tapHaptic(haptics)
                    .clickable(role = Role.Tab, onClick = { onSelect(option) }),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .padding(vertical = 6.dp)
                        .heightIn(min = 36.dp)
                        .clip(ClearAirCapsule)
                        .background(if (isSelected) palette.sheet else Color.Transparent)
                        .border(1.dp, if (isSelected) palette.ink3 else Color.Transparent, ClearAirCapsule)
                        .padding(horizontal = ClearAirSpacing.sm),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label(option),
                        style = HomeType.label,
                        color = if (isSelected) palette.ink else palette.ink2,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/**
 * What a screen reader hears of the chart: the window, the breakdown, and each segment's count. The tap that opens Activity is named
 * on the chart itself.
 */
private fun chartSummary(chart: ActivityChart, window: ChartWindow, breakdown: ChartBreakdown): String {
    val by = if (breakdown == ChartBreakdown.APP) "by network" else "by status"
    val counts = chart.segments.joinToString(", ") { "${it.label} ${it.count}" }
    return "Signing activity, last ${window.days} days, $by: $counts."
}

/** The date label under the first bar, such as "OCT 14", in the device's language. */
private fun dayLabel(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))
