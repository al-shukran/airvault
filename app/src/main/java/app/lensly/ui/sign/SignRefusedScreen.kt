package app.lensly.ui.sign

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.airvault.core.model.DisplayValue
import app.airvault.core.model.ReviewRow
import app.airvault.core.model.text
import app.airvault.core.signer.UNKNOWN_REQUEST
import app.lensly.core.registry.NetworkEntry
import app.lensly.ui.components.AddressText
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.PillButton
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.lenslyClearPalette

/** The most height a block of rows takes. Past it, the block scrolls on its own, so every row stays reachable. */
private val BLOCK_MAX_HEIGHT = 320.dp

/**
 * Shown when the vault refuses to sign a request, for example on a chain mismatch or a malformed payload. [reason] says
 * why, in plain words. The rose "Refused" headline and the refusal note make the outcome clear at a glance, and Back to
 * Wallet leaves the flow. It is drawn in [LenslyClearTheme], the 2026-12-11 look, whatever theme surrounds it.
 *
 * A refusal that passes [rows] shows all of them, in order, so nothing is cut short: the whole call of a contract call Lensly
 * cannot decode. [networks] give each address row the logo of the network it is on.
 */
@Composable
fun SignRefusedScreen(
    reason: String,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    rows: List<ReviewRow> = emptyList(),
    networks: List<NetworkEntry> = emptyList(),
) = LenslyClearTheme {
    val palette = lenslyClearPalette()
    LenslyScreen(
        title = "Sign Request",
        modifier = modifier,
        bottomAction = {
            PillButton(
                text = "Back to Wallet",
                onClick = onDone,
                accent = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        Spacer(Modifier.height(ClearAirSpacing.gutter))
        Text(
            text = "Refused",
            modifier = Modifier.semantics { heading() },
            style = ClearAirType.titleXL.fullLine(),
            color = palette.rose,
        )
        Spacer(Modifier.height(ClearAirSpacing.md))
        InlineBanner(message = reason, tone = BannerTone.Error, large = true)
        Spacer(Modifier.height(ClearAirSpacing.sm))
        if (rows.isNotEmpty()) {
            Text(
                text = "Lensly cannot decode this call, so it will not sign it. The details below are the whole call.",
                style = ClearAirType.body.fullLine(),
                color = palette.ink,
            )
            RefusedRows(rows, networks)
            Spacer(Modifier.height(ClearAirSpacing.sm))
        }
        Text(
            text = if (reason == UNKNOWN_REQUEST) {
                "Update Lumio's request to a format this Lensly knows, then start SIGN again."
            } else {
                "Check the request on your online wallet, then start SIGN again."
            },
            style = ClearAirType.body.fullLine(),
            color = palette.ink2,
        )
        Spacer(Modifier.height(ClearAirSpacing.md))
    }
}

/**
 * The rows of a refusal, in order. A row with a value is a fact: its eyebrow label over its value. A row with no value heads the rows indented
 * under it, which form one block, drawn on a raised box that scrolls within [BLOCK_MAX_HEIGHT].
 */
@Composable
private fun RefusedRows(rows: List<ReviewRow>, networks: List<NetworkEntry>) {
    var next = 0
    while (next < rows.size) {
        val row = rows[next++]
        if (row.value != null) {
            RefusedFact(label = row.label) { RowValue(row, networks) }
            continue
        }
        val start = next
        while (next < rows.size && rows[next].depth > 0) next++
        val block = rows.subList(start, next)
        RefusedFact(label = row.label) { RefusedBlock(block, networks) }
    }
}

/** One fact: an eyebrow label above its value, 10 dp above and below, with a hairline underneath. */
@Composable
private fun RefusedFact(label: String, content: @Composable ColumnScope.() -> Unit) {
    val palette = lenslyClearPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawLine(palette.hairline, Offset(0f, size.height - stroke / 2), Offset(size.width, size.height - stroke / 2), stroke)
            }
            .padding(vertical = 10.dp),
    ) {
        Eyebrow(label)
        content()
    }
}

@Composable
private fun Eyebrow(text: String) {
    // Drawn in capitals; the semantics keep the label as written, so a screen reader says the words and not letters.
    Text(
        text = text.uppercase(),
        style = ClearAirType.eyebrow.fullLine(),
        color = lenslyClearPalette().ink2,
        modifier = Modifier.semantics { this.text = AnnotatedString(text) },
    )
}

/** The rows of one block: each one's eyebrow above its value. The block scrolls within its own height. */
@Composable
private fun RefusedBlock(rows: List<ReviewRow>, networks: List<NetworkEntry>) {
    Column(
        modifier = Modifier
            .padding(top = ClearAirSpacing.xxs)
            .fillMaxWidth()
            .heightIn(max = BLOCK_MAX_HEIGHT)
            .clip(RoundedCornerShape(16.dp))
            .background(lenslyClearPalette().raised)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        rows.forEach { row ->
            Eyebrow(row.label)
            RowValue(row, networks, weight = FontWeight.Normal)
        }
    }
}

/**
 * The value of a row, then its notes under it. An address is shown in full, with the logo of the network it is on, in groups of four and
 * mono, and any other value in mono unless it is text.
 */
@Composable
private fun RowValue(row: ReviewRow, networks: List<NetworkEntry>, weight: FontWeight? = null) {
    val palette = lenslyClearPalette()
    when (val value = row.value) {
        is DisplayValue.Address -> Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = ClearAirSpacing.touchTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChainNetworkLogo(
                chain = value.chain,
                networkName = networkOf(value.chain, networks)?.name,
                networks = networks,
                size = 16.dp,
            )
            Spacer(Modifier.width(ClearAirSpacing.xs))
            AddressText(address = value.address, icon = false, modifier = Modifier.weight(1f))
        }
        is DisplayValue.Text -> if (value.mono) {
            MonoValue(value.text, weight)
        } else {
            Text(text = value.text, style = ClearAirType.body.fullLine(), color = palette.ink)
        }
        else -> MonoValue(value.text(), weight)
    }
    row.notes.forEach { Text(text = it, style = ClearAirType.caption.fullLine(), color = palette.ink2) }
}

/** A value in the row-value style, JetBrains Mono, which wraps and is never cut short. [weight] overrides the medium weight. */
@Composable
private fun MonoValue(text: String, weight: FontWeight?) {
    val style = ClearAirType.rowValue.fullLine()
    Text(text = text, style = if (weight != null) style.copy(fontWeight = weight) else style, color = lenslyClearPalette().ink)
}
