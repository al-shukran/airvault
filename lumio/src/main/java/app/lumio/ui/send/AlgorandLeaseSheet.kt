package app.lumio.ui.send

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirRadio
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.NoteCard

/**
 * A pending Algorand send whose lease a new send can take (#2797), as the Lease sheet shows it. [sendId] names the send. [line] is its amount, recipient
 * and the time it was sent, such as "250 ALGO to Lena Park · sent 14:02". [lease] is the start of its lease ("K7f2 Qm9x …"), [rounds] its valid rounds
 * ("47,811,340 – 47,812,340"), and [note] the sentence on the round it can confirm until ([leaseNote]).
 */
data class PendingLeaseRow(val sendId: String, val line: String, val lease: String, val rounds: String, val note: String)

/**
 * The Lease sheet of an Algorand send (approved frame us-sheet-algo, #2797): New Lease, the default, which replaces nothing, or the lease of one of the
 * [pending] sends, whose lease and valid rounds the new send then takes unchanged. [chosen] is the send ID of the lease chosen now, null for New Lease.
 * Nothing is saved while the sheet is open: when it closes, the choice is passed to [onApply], and the send is planned again with it.
 */
@Composable
fun AlgorandLeaseSheet(visible: Boolean, pending: List<PendingLeaseRow>, chosen: String?, onApply: (String?) -> Unit, onClose: () -> Unit) {
    val palette = LocalClearAirPalette.current
    var pick by remember(visible, chosen) { mutableStateOf(chosen) }
    ClearAirSheet(
        visible = visible,
        onClose = {
            onApply(pick)
            onClose()
        },
        // As the approved frame us-sheet-algo draws it: the sheet starts 112 dp below the screen's top and runs to the bottom.
        top = SHEET_TOP,
        fill = true,
    ) {
        val gutter = Modifier.padding(horizontal = ClearAirSpacing.gutter)
        // The content scrolls when it is taller than the sheet (a short screen or large text). The title sits 6 dp under the handle's 6 dp band, as drawn.
        Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = TITLE_TOP, bottom = ClearAirSpacing.lg)) {
            Text(text = "Lease", style = ClearAirType.titleL, color = palette.ink, modifier = gutter)
            Text(text = LEASE_LINE, style = ClearAirType.small, color = palette.ink2, modifier = gutter.padding(top = ClearAirSpacing.xxs))
            LeaseChoice(title = "New Lease", line = "Does not replace anything", selected = pick == null, onPick = { pick = null })
            for (row in pending) {
                LeaseChoice(title = "Lease of Your Pending Send", line = row.line, selected = pick == row.sendId, onPick = { pick = row.sendId })
            }
            pending.firstOrNull { it.sendId == pick }?.let { row ->
                LeaseFact(label = "Lease", value = row.lease, hairline = true)
                LeaseFact(label = "Valid Rounds", value = row.rounds, hairline = false)
                NoteCard(
                    glyph = ClearAirGlyph.CLOCK,
                    text = row.note,
                    modifier = gutter.padding(top = 14.dp),
                    textStyle = ClearAirType.body,
                    vertical = 13.dp,
                )
            }
            Text(
                text = "Changes apply when you close this sheet.",
                style = ClearAirType.body,
                color = palette.ink2,
                modifier = gutter.padding(top = ClearAirSpacing.md),
            )
        }
    }
}

/** One choice of the sheet: a radio, its [title] and the [line] under it, in a card edged in ink when [selected] and by a hairline otherwise. */
@Composable
private fun LeaseChoice(title: String, line: String, selected: Boolean, onPick: () -> Unit) {
    val palette = LocalClearAirPalette.current
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier
            .padding(start = ClearAirSpacing.gutter, top = ClearAirSpacing.xs, end = ClearAirSpacing.gutter)
            .fillMaxWidth()
            .clip(shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) palette.ink else palette.hairline, shape)
            .background(palette.sheet)
            .clickable(role = Role.RadioButton, onClick = onPick)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .padding(horizontal = ClearAirSpacing.md, vertical = 14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        ClearAirRadio(selected = selected)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = ClearAirType.rowTitle, color = palette.ink)
            Text(text = line, style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** A fact of the chosen lease: its [label], its [value] and, under it, that it is the pending send's. */
@Composable
private fun LeaseFact(label: String, value: String, hairline: Boolean) {
    val palette = LocalClearAirPalette.current
    Column(modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = ClearAirSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(text = label, style = ClearAirType.body, color = palette.ink2)
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text(text = value, style = ClearAirType.rowValue, color = palette.ink, textAlign = TextAlign.End)
                Text(text = SAME_AS_PENDING, style = ClearAirType.caption, color = palette.ink2, textAlign = TextAlign.End, modifier = Modifier.padding(top = 1.dp))
            }
        }
        if (hairline) Box(Modifier.fillMaxWidth().height(1.dp).background(palette.hairline))
    }
}

/**
 * The sentence under the chosen lease, as the approved frame us-sheet-algo words it: [round] is the pending send's last valid round, grouped
 * ("47,812,340"), and [minutes] about how long until it.
 */
internal fun leaseNote(round: String, minutes: Long): String =
    "This send takes your pending send's place: only one of the two can confirm. It can confirm only until round $round, about $minutes min from now, " +
        "like the send it replaces."

/** The line under the sheet's title. */
internal const val LEASE_LINE = "A lease lets only one transaction with it confirm, until its last round."

/** The line under each fact of the chosen lease. */
internal const val SAME_AS_PENDING = "Same as your pending send"

/** The gap between the screen's top and the sheet's, and between the handle's band and the title, in the approved frame us-sheet-algo. */
private val SHEET_TOP = 112.dp
private val TITLE_TOP = 12.dp
