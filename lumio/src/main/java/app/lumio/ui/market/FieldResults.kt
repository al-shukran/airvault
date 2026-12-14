package app.lumio.ui.market

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.market.FieldInput
import app.lumio.market.MarketApp
import app.lumio.ui.kit.ClearAirDisc
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirGlyphDisc
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.ROW_DESCRIPTION

/**
 * What shows under the address field while it holds text, in the page's place: the apps that match, the site the text opens, or why it opens nothing.
 * [onOpen] gets the https address of a tapped row, and [onClear] empties the field.
 */
@Composable
internal fun FieldResults(input: FieldInput, onOpen: (String) -> Unit, onClear: () -> Unit) {
    when (input) {
        FieldInput.Empty -> Unit
        is FieldInput.Names -> if (input.apps.isEmpty()) {
            Message(
                title = "No App Named “${input.typed}”",
                body = "To open a site, type its full web address, such as app.symbiotic.fi.",
                onClear = onClear,
            )
        } else {
            AppRows(input.apps.map { it to FieldInput.addressOf(it) }, onOpen)
        }
        is FieldInput.Listed -> AppRows(listOf(input.app to FieldInput.addressOf(input.app)), onOpen)
        is FieldInput.Unlisted -> UnlistedSite(input, onOpen)
        is FieldInput.NotSecure -> Message(
            title = "Not a Secure Address",
            body = "Lumio opens secure (https) addresses only, so it does not open ${input.typed}.",
            onClear = onClear,
        )
    }
}

@Composable
private fun AppRows(apps: List<Pair<MarketApp, String>>, onOpen: (String) -> Unit) {
    Head("Apps")
    apps.forEachIndexed { index, (app, address) ->
        ClearAirRow(
            title = app.name,
            description = app.domain,
            leading = { MarketLogoDisc(name = app.name, logo = app.logo) },
            onClick = { onOpen(address) },
            divider = index > 0,
            lineBox = true,
        )
    }
}

/** The one row of a site that is not in the list, with the note under it. */
@Composable
private fun UnlistedSite(input: FieldInput.Unlisted, onOpen: (String) -> Unit) {
    val palette = LocalClearAirPalette.current
    Head("Web Address")
    ClearAirRow(
        title = "Open ${input.host}",
        descriptionLine = { Text(text = "Not in Lumio's list", style = ROW_DESCRIPTION, color = palette.sparkText) },
        leading = { ClearAirGlyphDisc(ClearAirGlyph.GLOBE, size = 20.dp) },
        onClick = { input.address?.let(onOpen) },
        lineBox = true,
    )
    Text(
        text = "Lumio opens secure (https) addresses only, and never sends what you type to a search engine.",
        style = ClearAirType.caption,
        color = palette.ink2,
        modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter, vertical = 12.dp),
    )
}

@Composable
private fun Head(title: String) {
    ClearAirEyebrow(
        text = title,
        modifier = Modifier.padding(horizontal = ClearAirSpacing.gutter).semantics { heading() },
        top = 16.dp,
        bottom = 2.dp,
    )
}

/** A centred message with its mark, in the place of a result, over the Clear Search action. */
@Composable
private fun Message(title: String, body: String, onClear: () -> Unit) {
    val palette = LocalClearAirPalette.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ClearAirSpacing.gutter + 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(28.dp))
        ClearAirDisc(size = 66.dp) { ClearAirIcon(glyph = ClearAirGlyph.SEARCH, color = palette.ink, size = 22.dp) }
        Spacer(Modifier.height(18.dp))
        Text(
            text = title,
            style = ClearAirType.titleL,
            color = palette.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = body,
            style = ClearAirType.body,
            color = palette.ink2,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
        ClearAirTextAction(text = "Clear Search", onClick = onClear)
    }
}
