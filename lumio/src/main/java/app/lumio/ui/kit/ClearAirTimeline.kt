package app.lumio.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirPalette
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette

/** Where a [ClearAirTimelineStep] stands: done, the one happening now, still to come, or off (an attempt that did not happen, drawn as a ring and a cross). */
enum class ClearAirStepState { Done, Now, Todo, Off }

/** The outcome a step's mark shows: [Wanted] is an outcome the user wanted, [Unwanted] the opposite. [Neutral] keeps the ink colours of a progress step. */
enum class ClearAirStepTone { Neutral, Wanted, Unwanted }

/**
 * One step of a [ClearAirTimeline]: its [title], a [detail] under it, its [state], the clock [time] at its right when it has one, and its [tone].
 */
class ClearAirTimelineStep(
    val title: AnnotatedString,
    val detail: String,
    val state: ClearAirStepState,
    val time: String? = null,
    val tone: ClearAirStepTone = ClearAirStepTone.Neutral,
) {
    constructor(title: String, detail: String, state: ClearAirStepState, time: String? = null, tone: ClearAirStepTone = ClearAirStepTone.Neutral) :
        this(AnnotatedString(title), detail, state, time, tone)
}

/** The colour of a step's mark: the disc of a step done, or the ring and cross of a step off. [ClearAirStepTone.Neutral] keeps the ink colours. */
internal fun ClearAirPalette.timelineMarkColor(state: ClearAirStepState, tone: ClearAirStepTone): Color = when (tone) {
    ClearAirStepTone.Neutral -> if (state == ClearAirStepState.Off) ink3 else ink
    ClearAirStepTone.Wanted -> gain
    ClearAirStepTone.Unwanted -> rose
}

private val MARK = 22.dp
private val LINE_WIDTH = 1.5.dp

/**
 * The steps of a transfer on a card, top to bottom, as the mock draws them: an ink disc with a check for a step done, an amber diamond with a soft halo
 * for the step now, and an ink3 ring for the steps still to come, joined by a line that is ink below a step done. Each step says its state in its mark
 * and its words, so the marks alone never carry it. A step off is an ink3 ring with a cross, drawn in its tone. A step's [ClearAirTimelineStep.time] sits at its right, in the amber text colour for the step now.
 */
@Composable
fun ClearAirTimeline(steps: List<ClearAirTimelineStep>, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.sheet)
            .border(1.dp, palette.hairline, RoundedCornerShape(20.dp))
            .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 6.dp),
    ) {
        steps.forEachIndexed { index, step ->
            val last = index == steps.lastIndex
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 61.dp)
                    .drawBehind {
                        if (!last) {
                            val x = 10.5.dp.toPx()
                            drawLine(
                                color = if (step.state == ClearAirStepState.Done) palette.ink else palette.hairline,
                                start = Offset(x + LINE_WIDTH.toPx() / 2, 38.dp.toPx()),
                                end = Offset(x + LINE_WIDTH.toPx() / 2, size.height + 10.dp.toPx()),
                                strokeWidth = LINE_WIDTH.toPx(),
                            )
                        }
                    }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                val mark = Modifier.padding(top = 2.dp).size(MARK)
                val colour = palette.timelineMarkColor(step.state, step.tone)
                Box(
                    modifier = when (step.state) {
                        ClearAirStepState.Done -> mark.clip(CircleShape).background(colour)
                        ClearAirStepState.Now -> mark
                        ClearAirStepState.Todo -> mark.border(1.5.dp, palette.ink3, CircleShape)
                        ClearAirStepState.Off -> mark.border(1.5.dp, colour, CircleShape)
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    if (step.state == ClearAirStepState.Done) {
                        ClearAirIcon(glyph = ClearAirGlyph.CHECK, color = palette.background, size = 13.dp, stroke = 2.6f)
                    }
                    if (step.state == ClearAirStepState.Off) {
                        ClearAirIcon(glyph = ClearAirGlyph.CLOSE, color = colour, size = 11.dp, stroke = 2.4f)
                    }
                    if (step.state == ClearAirStepState.Now) {
                        Box(modifier = Modifier.size(20.dp).rotate(45f).background(palette.spark.copy(alpha = 0.22f)))
                        Box(modifier = Modifier.size(10.dp).rotate(45f).background(palette.spark))
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f).padding(top = 2.5.dp)) {
                    Text(
                        text = step.title,
                        style = ClearAirType.rowTitle,
                        color = if (step.state == ClearAirStepState.Todo) palette.ink2 else palette.ink,
                    )
                    Text(text = step.detail, style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 3.5.dp))
                }
                step.time?.let { time ->
                    Text(
                        text = time,
                        style = ClearAirType.time,
                        color = if (step.state == ClearAirStepState.Now) palette.sparkText else palette.ink2,
                        modifier = Modifier.padding(start = 14.dp, top = 3.dp),
                    )
                }
            }
        }
    }
}
