package app.lumio.ui.market

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.lumioPress
import app.lensly.ui.theme.ClearAirMotion
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.BreakableHost
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon

/** The tag of the field's text input, for tests. */
internal const val MARKET_FIELD_TAG = "market-field"

/** The prompt of the field while it is empty, which a screen reader also names the field by. */
private const val MARKET_PROMPT = "Search or type a web address"

/**
 * The marketplace's address field. Its text wraps over as many lines as it needs and is never cut. A filled field has a clear button. Enter, typed on
 * the keyboard or on hardware keys, runs [onEnter] and adds no line.
 */
@Composable
internal fun MarketField(text: String, onTextChange: (String) -> Unit, onEnter: () -> Unit) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ClearAirSpacing.gutter)
            .defaultMinSize(minHeight = FIELD_HEIGHT)
            .clip(RoundedCornerShape(14.dp))
            .background(palette.raised)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearAirIcon(glyph = ClearAirGlyph.SEARCH, color = palette.ink2, size = GLYPH)
        Spacer(Modifier.width(GAP))
        BasicTextField(
            value = text,
            // A pasted line break becomes a space: it does not submit, and it does not join two lines into one address.
            onValueChange = { onTextChange(it.replace('\n', ' ').replace('\r', ' ')) },
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = TEXT_INSET)
                .testTag(MARKET_FIELD_TAG)
                .semantics { contentDescription = MARKET_PROMPT }
                .onPreviewKeyEvent { event ->
                    val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
                    if (enter && event.type == KeyEventType.KeyDown) onEnter()
                    enter
                },
            textStyle = ClearAirType.body.copy(color = palette.ink),
            cursorBrush = SolidColor(palette.ink),
            visualTransformation = BreakableHost,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { onEnter() }),
            decorationBox = { input ->
                Box {
                    if (text.isEmpty()) {
                        Text(text = MARKET_PROMPT, style = ClearAirType.body, color = palette.ink2)
                    }
                    input()
                }
            },
        )
        if (text.isNotEmpty()) {
            Spacer(Modifier.width(GAP))
            // The layout takes the glyph's size; the press target around it is 48 dp.
            Box(
                modifier = Modifier
                    .size(GLYPH)
                    .requiredSize(ClearAirSpacing.touchTarget)
                    .lumioPress(scale = ClearAirMotion.PRESS_SCALE, releaseSpring = ClearAirMotion.press, onClick = { onTextChange("") })
                    .semantics { contentDescription = "Clear Text" },
                contentAlignment = Alignment.Center,
            ) {
                ClearAirIcon(glyph = ClearAirGlyph.CLOSE, color = palette.ink2, size = GLYPH)
            }
        }
    }
}

private val FIELD_HEIGHT = 48.dp
private val GLYPH = 22.dp
private val GAP = 10.dp

/** The space either side of the field's text, as the approved frames draw it. */
private val TEXT_INSET = 20.dp
