package app.lensly.ui.wallet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LocalMonoFamily
import app.lensly.ui.theme.lenslyClearPalette

/** Words per row of the grid. The grid reads left to right, then down. */
private const val GRID_COLUMNS = 2

/** From this font scale the words take one column, so no word is cut. */
private const val ONE_COLUMN_FROM_FONT_SCALE = 1.5f

/**
 * Shows the recovery words in a numbered two-column list, read left to right and then down, in lowercase. Anyone
 * with these words can spend from the wallet, so the screen warns against photographs. The list scrolls on short screens.
 * It takes the Lensly look approved on 2026-12-11.
 */
@Composable
fun MnemonicDisplayScreen(
    words: List<String>,
    onWrittenDown: () -> Unit,
    modifier: Modifier = Modifier,
) = LenslyClearTheme {
    LenslyScreen(
        title = "Recovery Phrase",
        modifier = modifier,
        bottomAction = {
            PillButton(
                text = "I Wrote It Down",
                onClick = onWrittenDown,
                modifier = Modifier.fillMaxWidth(),
                accent = true,
            )
        },
    ) {
        FlowEyebrow("${words.size} words, in order")
        Spacer(Modifier.height(4.dp))
        FlowTitle("Write Down")
        Spacer(Modifier.height(16.dp))
        InlineBanner(
            title = "Never Photograph",
            message = "Anyone with these words can spend from this wallet. Write them down by hand.",
            tone = BannerTone.Warning,
        )
        Spacer(Modifier.height(12.dp))
        WordGrid(words = words)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun WordGrid(words: List<String>) {
    val columns = if (LocalDensity.current.fontScale >= ONE_COLUMN_FROM_FONT_SCALE) 1 else GRID_COLUMNS
    Column {
        words.chunked(columns).forEachIndexed { rowIndex, row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(COLUMN_GAP),
            ) {
                row.forEachIndexed { column, word ->
                    val number = rowIndex * columns + column + 1
                    WordCell(
                        number = number,
                        word = word,
                        modifier = Modifier.weight(1f).hiddenFromAccessibility("Word $number of ${words.size}"),
                    )
                }
                // A short last row keeps its cells the width of the rows above.
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * One word on its own line, closed by a hairline. The number sits in a fixed-width column, so the words start at the same x in every row of
 * a column.
 */
@Composable
private fun WordCell(
    number: Int,
    word: String,
    modifier: Modifier = Modifier,
) {
    val palette = lenslyClearPalette()
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = CELL_HEIGHT).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "%02d".format(number),
                modifier = Modifier.widthIn(min = NUMBER_WIDTH),
                style = ClearAirType.caption.copy(fontFamily = LocalMonoFamily.current),
                color = palette.ink2,
            )
            Text(
                text = word,
                style = ClearAirType.address.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp, letterSpacing = 0.sp),
                color = palette.ink,
                maxLines = 1,
            )
        }
        HorizontalDivider(color = palette.hairline)
    }
}

private val CELL_HEIGHT = 40.dp
private val COLUMN_GAP = 16.dp
private val NUMBER_WIDTH = 18.dp
