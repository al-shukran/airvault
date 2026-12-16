package app.lumio.ui.kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import kotlin.math.roundToInt

/** The thumb's radius, which is also how far the track and its stops sit in from each edge. */
private val THUMB_RADIUS = 11.dp

/**
 * A discrete slider with one stop per entry of [labels], such as Slow, Normal and Fast. The track has a faint dot at each stop, ink fills it up to
 * [selected], and the ink thumb sits on it. A tap or a drag moves the thumb to the nearest stop, and [onSelect] gets its index. The labels sit under
 * the track, and the selected one is in full ink, so the choice reads in words as well as position. [showStops] draws the dots; a track of many stops, such
 * as one per fifty cents, draws none. A [surface] colour gives the thumb the mock's 4 dp ring of the surface under the slider, which parts it from the fill.
 */
@Composable
fun ClearAirStopSlider(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    showStops: Boolean = true,
    surface: Color? = null,
    labelLift: Dp = 0.dp,
    labelStyle: TextStyle = ClearAirType.label,
    spoken: List<String> = labels,
) {
    val palette = LocalClearAirPalette.current
    val last = (labels.size - 1).coerceAtLeast(1)
    var width by remember { mutableFloatStateOf(0f) }
    val inset = with(LocalDensity.current) { THUMB_RADIUS.toPx() }
    fun stopAt(x: Float): Int = if (width <= 2 * inset) selected else (((x - inset) / (width - 2 * inset)).coerceIn(0f, 1f) * last).roundToInt()
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(ClearAirSpacing.touchTarget)
                .semantics {
                    // TalkBack adjusts the slider one stop at a time, and reads the stop's name rather than a number.
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        selected.toFloat(),
                        0f..last.toFloat(),
                        (labels.size - 2).coerceAtLeast(0),
                    )
                    stateDescription = spoken.getOrElse(selected) { "" }
                    setProgress { target ->
                        onSelect(target.roundToInt().coerceIn(0, last))
                        true
                    }
                }
                .onSizeChanged { width = it.width.toFloat() }
                .pointerInput(labels.size) { detectTapGestures { onSelect(stopAt(it.x)) } }
                .pointerInput(labels.size) {
                    detectHorizontalDragGestures(
                        onDragStart = { onSelect(stopAt(it.x)) },
                        onHorizontalDrag = { change, _ -> onSelect(stopAt(change.position.x)) },
                    )
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val y = size.height / 2
                val span = size.width - 2 * inset
                fun stopX(index: Int) = inset + span * index / last
                val thumb = Offset(stopX(selected), y)
                drawLine(palette.hairline, Offset(inset, y), Offset(inset + span, y), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
                drawLine(palette.ink, Offset(inset, y), thumb, strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
                if (showStops) labels.indices.forEach { index ->
                    if (index != selected) drawCircle(color = palette.ink3, radius = 3.dp.toPx(), center = Offset(stopX(index), y))
                }
                surface?.let { drawCircle(color = it, radius = inset + 4.dp.toPx(), center = thumb) }
                drawCircle(color = palette.ink, radius = inset, center = thumb)
            }
        }
        Row(modifier = Modifier.fillMaxWidth().offset(y = -labelLift), horizontalArrangement = Arrangement.SpaceBetween) {
            labels.forEachIndexed { index, label ->
                Text(
                    text = label,
                    style = labelStyle,
                    color = if (index == selected) palette.ink else palette.ink2,
                )
            }
        }
    }
}
