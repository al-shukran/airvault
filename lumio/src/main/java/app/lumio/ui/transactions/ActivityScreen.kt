package app.lumio.ui.transactions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredHeightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.portfolio.ChainFamily
import app.lumio.portfolio.SentencePicker
import app.lumio.transactions.ActivityFilter
import app.lumio.transactions.ActivitySort
import app.lumio.transactions.ActivityText
import app.lumio.transactions.TxFeedItem
import app.lumio.transactions.sentence
import app.lumio.ui.kit.ChoiceGroup
import app.lumio.ui.kit.ChoiceRow
import app.lumio.ui.kit.ClearAirChoiceSheet
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirFilterSentence
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.hiddenFromAccessibilityWhen
import java.time.ZoneId

/** The height of the spam line, which says what is hidden and offers Show. A larger system font makes it grow to fit its text. */
private val SPAM_ROW_HEIGHT = 36.dp

/** The spam line's place under the filter sentence, and its type: 13 on 18, with Show at 13.5, as the frame sets them. */
private val SPAM_TOP = 17.dp
private val SPAM_STYLE = ClearAirType.small
private val SHOW_STYLE = ClearAirType.rowTitle.copy(fontSize = 13.5.sp, lineHeight = 21.sp)

/** The filter sentence sits this far under the top bar. */
private val SENTENCE_TOP = 2.dp

/** A day heading's space above and below, and above the first heading when it follows the spam line, as the frame sets them. */
private val SECTION_TOP = 19.dp
private val SECTION_BOTTOM = 5.dp
private val SECTION_TOP_AFTER_SPAM = 7.dp

/** The tag of the spam row, so its height can be measured. */
internal const val SPAM_ROW_TAG = "spam-row"

/**
 * The activity of every account on one side, newest or largest first. The filter sentence says what it shows, and spam is left out and counted until
 * the owner shows it. [items] is null until the first page is read. The rows are grouped under their day when the order is by date.
 */
@Composable
fun ActivityList(
    items: List<TxFeedItem>?,
    filter: ActivityFilter,
    onFilter: (ActivityFilter) -> Unit,
    families: List<ChainFamily>,
    names: Map<String, String>,
    spamHidden: Int,
    showingSpam: Boolean,
    onShowSpam: () -> Unit,
    showBalance: Boolean,
    zone: ZoneId,
    nowMs: Long,
    onOpen: (TxFeedItem) -> Unit,
    addressLike: Set<String> = emptySet(),
) {
    val palette = LocalClearAirPalette.current
    var picker by remember { mutableStateOf<SentencePicker?>(null) }
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = ClearAirSpacing.xxl).hiddenFromAccessibilityWhen(picker != null)) {
        ClearAirFilterSentence(
            parts = filter.sentence(),
            onPick = { picker = it },
            modifier = Modifier.padding(top = SENTENCE_TOP),
        )
        val spamLine = spamHidden > 0 && !showingSpam
        if (spamLine) {
            // At the normal font the row is exactly 36 dp, as its frame. Only a larger font grows it, so its text is never clipped.
            val grows = LocalDensity.current.fontScale > 1f
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = SPAM_TOP).padding(horizontal = ClearAirSpacing.gutter).testTag(SPAM_ROW_TAG)
                    .then(if (grows) Modifier.heightIn(min = SPAM_ROW_HEIGHT) else Modifier.height(SPAM_ROW_HEIGHT)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val noun = if (spamHidden == 1) "spam transaction" else "spam transactions"
                Text(text = "$spamHidden $noun hidden", style = SPAM_STYLE, color = palette.ink2, modifier = Modifier.weight(1f))
                ClearAirTextAction(text = "Show", onClick = onShowSpam, style = SHOW_STYLE, modifier = Modifier.requiredHeightIn(min = 48.dp))
            }
        }
        when {
            items == null -> Unit
            items.isEmpty() -> Text(
                text = "No activity yet. Your first receive will appear here.",
                style = ClearAirType.body,
                color = palette.ink2,
                modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter, vertical = ClearAirSpacing.lg),
            )
            filter.sort == ActivitySort.NEWEST -> ActivityRowsColumn(items, names, zone, showBalance, frame = true, nowMs = nowMs, dayHeaders = true, addressLike = addressLike) { stacked ->
                var section: String? = null
                for (item in items) {
                    val day = ActivityText.section(item.tx.timestampMs, nowMs, zone)
                    val first = day != section
                    if (first) {
                        ClearAirEyebrow(
                            text = day,
                            modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter),
                            top = if (section == null && spamLine) SECTION_TOP_AFTER_SPAM else SECTION_TOP,
                            bottom = SECTION_BOTTOM,
                        )
                        section = day
                    }
                    ActivityRowItem(item = item, names = names, zone = zone, shown = showBalance, onClick = { onOpen(item) }, frame = true, nowMs = nowMs, dayHeaders = true, divider = !first, stacked = stacked, addressLike = addressLike)
                }
            }
            else -> ActivityRowsColumn(items, names, zone, showBalance, frame = true, nowMs = nowMs, addressLike = addressLike) { stacked ->
                items.forEachIndexed { index, item ->
                    ActivityRowItem(item = item, names = names, zone = zone, shown = showBalance, onClick = { onOpen(item) }, frame = true, nowMs = nowMs, divider = index > 0, stacked = stacked, addressLike = addressLike)
                }
            }
        }
    }
    ClearAirSheet(visible = picker == SentencePicker.CHAIN, onClose = { picker = null }) {
        ClearAirChoiceSheet(
            title = "Chains",
            groups = listOf(ChoiceGroup(null, chainChoices(families, filter) { picker = null; onFilter(it) })),
        )
    }
    ClearAirSheet(visible = picker == SentencePicker.SORT, onClose = { picker = null }) {
        ClearAirChoiceSheet(
            title = "Sort Activity",
            groups = listOf(ChoiceGroup(null, sortChoices(filter) { picker = null; onFilter(it) })),
        )
    }
}

/** The chain choices of the activity: all chains, then each family that has history on this side. */
private fun chainChoices(families: List<ChainFamily>, filter: ActivityFilter, pick: (ActivityFilter) -> Unit): List<ChoiceRow> =
    listOf(ChoiceRow(title = "All Chains", selected = filter.chain == null, onPick = { pick(filter.copy(chain = null)) })) +
        families.map { family ->
            ChoiceRow(title = family.label, selected = filter.chain == family, onPick = { pick(filter.copy(chain = family)) })
        }

/** The order choices of the activity: newest first, or largest first. */
private fun sortChoices(filter: ActivityFilter, pick: (ActivityFilter) -> Unit): List<ChoiceRow> = listOf(
    ChoiceRow(
        title = "Newest First",
        detail = "By date",
        selected = filter.sort == ActivitySort.NEWEST,
        onPick = { pick(filter.copy(sort = ActivitySort.NEWEST)) },
    ),
    ChoiceRow(
        title = "Largest First",
        detail = "By amount",
        selected = filter.sort == ActivitySort.LARGEST,
        onPick = { pick(filter.copy(sort = ActivitySort.LARGEST)) },
    ),
)
