package app.lumio.ui.send

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.ClearAirStepState
import app.lumio.ui.kit.ClearAirTimeline
import app.lumio.ui.kit.ClearAirTimelineStep

/**
 * The card on the review of a send that takes a pending send's slot (approved frame us-review-algo, #3320): the [eyebrow], the pending send as [title],
 * the [line] of its attempt, and the [sentence] that says which of the two can confirm.
 */
class SlotCard(val eyebrow: String, val title: String, val line: String, val sentence: String)

/**
 * One attempt already sent in the slot, as the review lists it: its [number], the [kind] of transaction it is, its [lines], and [until], the line on the
 * round it can confirm until, shown with the "Pending" mark only while the read finds it [pending].
 */
class SlotAttempt(val number: Int, val kind: String, val lines: List<String>, val pending: Boolean, val until: String?)

/** The attempts already sent in the slot under their [eyebrow], oldest first. */
class SlotAttempts(val eyebrow: String, val attempts: List<SlotAttempt>)

/** The "Replaces Your Pending Send" card: edged in the spark at 1.5 dp, filled with 8 % spark over the sheet, as spec-round4.md sets it. */
@Composable
internal fun SlotReplacesCard(card: SlotCard, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.spark.copy(alpha = 0.08f).compositeOver(palette.sheet))
            .border(1.5.dp, palette.spark, shape)
            .padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 16.dp),
    ) {
        Text(text = card.eyebrow, style = ClearAirType.eyebrow, color = palette.sparkText)
        Text(text = card.title, style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.padding(top = 8.dp))
        Text(text = card.line, style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 2.dp))
        Text(text = card.sentence, style = ClearAirType.small, color = palette.ink, modifier = Modifier.padding(top = 10.dp))
    }
}

/** The list of the attempts already sent in the slot: its eyebrow, then each attempt on the timeline card, "Pending" at its right while it is. */
@Composable
internal fun SlotAttemptsList(list: SlotAttempts, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    // The page ends 20 dp under the list, as the frame's end render draws it.
    Column(modifier = modifier.fillMaxWidth().testTag(SLOT_ATTEMPTS_TAG).padding(bottom = 20.dp)) {
        Text(text = list.eyebrow, style = ClearAirType.eyebrow, color = palette.ink2)
        ClearAirTimeline(
            steps = list.attempts.map { attempt ->
                ClearAirTimelineStep(
                    title = buildAnnotatedString {
                        append("Attempt ${attempt.number}")
                        withStyle(SpanStyle(color = palette.ink2)) { append(" · ${attempt.kind}") }
                    },
                    detail = (attempt.lines + listOfNotNull(attempt.until)).joinToString("\n"),
                    state = if (attempt.pending) ClearAirStepState.Now else ClearAirStepState.Off,
                    time = if (attempt.pending) SLOT_PENDING else null,
                )
            },
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/** The tag of the attempts list, so a test can scroll the whole list into view. */
internal const val SLOT_ATTEMPTS_TAG = "slot-attempts"

/** The mark at the right of an attempt the read finds pending. */
internal const val SLOT_PENDING = "Pending"
