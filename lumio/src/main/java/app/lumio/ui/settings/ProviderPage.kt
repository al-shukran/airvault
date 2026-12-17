package app.lumio.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lensly.ui.components.pressOutset
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.data.provider.ProviderInfo
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.ChainDots
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirField
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirIconButton
import app.lumio.ui.kit.ClearAirRow
import app.lumio.ui.kit.ClearAirSwitchRow
import app.lumio.ui.kit.ClearAirTextAction

/** The tag of the Website row, for tests. */
internal const val PROVIDER_WEBSITE_TAG = "provider-website"

/** The tag of the provider's logo disc at the head of the page, for tests that read where it sits. */
internal const val PROVIDER_DISC_TAG = "provider-disc"

/** The tag of a provider's tag chip, such as Anonymous. */
internal const val PROVIDER_CHIP_TAG = "provider-chip"

/** How many networks show their logo before the names: the four the summary names. */
private const val DOTS_SHOWN = 4

/** Frame p2-39: the disc of the head is 48 dp with a 26 dp node glyph, and the name starts 14 dp after it. */
private val DISC = 48.dp
private val DISC_GLYPH = 26.dp
private val DISC_GAP = 14.dp

/** Frame p2-39: a fact row (Website, Used For, Limits) is 40 dp tall, with a 1 dp hairline under every row but the last. */
private val FACT_ROW = 40.dp

/** Frame p2-39: the check of "Works without an API Key" is 15 dp, 8 dp before its words. */
private val CHECK = 15.dp
private val CHECK_GAP = 8.dp

/**
 * The Provider page (B5) of one provider, as frame p2-39 draws it: a head with its logo disc, its name, its status word and the kind of service it is;
 * "Works without an API Key" when it needs none, and its other factual tags as chips; its Website, which opens in the browser, and what Lumio uses it
 * for; the networks it serves; and its API key. The released switch that turns it on or off follows the frame's last element.
 *
 * [status] gives the status word and, for a provider that is Off for want of a key, the line that says why. [info] holds the kind, the website and the
 * use; null leaves them out. [keyed] is whether the provider takes a key, and [keyRequired] whether it cannot work without one. [savedTail] is the last
 * four characters of the saved key, or null when none is saved, so the key itself never shows again. [keyError] is the message for a key whose save
 * failed. [networks] are the names of the networks it serves, in catalogue order, and [networkIcons] their logos in the same order; the page words them
 * with [networkSummary]. A typed or pasted key is saved when the owner leaves its field or presses Done; [onSaveKey] receives it. Its
 * Remove action passes "". [onOpenWebsite] receives the address of the Website row. [backLabel] names the screen the back arrow returns to.
 */
@Composable
fun ProviderPage(
    name: String,
    status: ProviderStatus,
    enabled: Boolean,
    onEnabled: (Boolean) -> Unit,
    info: ProviderInfo?,
    tags: List<String>,
    networks: List<String>,
    keyed: Boolean,
    keyRequired: Boolean,
    savedTail: String?,
    offline: String?,
    onSaveKey: (String) -> Unit,
    onBack: () -> Unit,
    onLock: () -> Unit,
    networkIcons: List<AssetIconSpec> = emptyList(),
    keyError: String? = null,
    onOpenWebsite: (String) -> Unit = {},
    backLabel: String = SETTINGS_BACK,
) {
    val palette = LocalClearAirPalette.current
    val gutter = Modifier.padding(horizontal = ClearAirSpacing.gutter)
    SettingsFrame(title = name, offline = offline, onBack = onBack, onLock = onLock, backLabel = backLabel) {
        ProviderHead(name = name, status = status, kind = info?.kind?.word, modifier = gutter.padding(top = 2.dp))
        val (checks, chips) = tags.partition { it == WORKS_WITHOUT_KEY }
        checks.forEach { CheckLine(text = it, modifier = gutter.padding(top = 20.dp)) }
        if (chips.isNotEmpty()) {
            Row(modifier = gutter.padding(top = 14.dp)) {
                chips.forEach { TagChip(text = it, modifier = Modifier.padding(end = ClearAirSpacing.xs)) }
            }
        }
        val facts = buildList {
            if (info != null) {
                val url = info.websiteUrl
                if (url != null) add(Fact("Website", info.website.orEmpty()) { onOpenWebsite(url) })
                add(Fact("Used For", info.usedFor))
            }
            // A saved key lifts the limit: the row is left out then, as "Shared public limit" would not be true.
            if (savedTail == null) add(Fact("Limits", if (keyRequired) "Needs an API key" else "Shared public limit"))
        }
        if (facts.isNotEmpty()) {
            Column(modifier = gutter.padding(top = 13.dp)) {
                facts.forEachIndexed { index, fact -> FactRow(fact = fact, divider = index < facts.lastIndex) }
            }
        }
        if (networks.isNotEmpty()) {
            ClearAirEyebrow(text = "Supported Networks · ${networks.size}", modifier = gutter, top = 16.dp, bottom = 0.dp)
            Row(modifier = gutter.padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                if (networkIcons.isNotEmpty()) {
                    ChainDots(networkIcons.take(DOTS_SHOWN))
                    Spacer(Modifier.width(10.dp))
                }
                Text(text = networkSummary(networks), style = ClearAirType.small, color = palette.ink)
            }
        }
        if (keyed) {
            ClearAirEyebrow(text = "Configure API Key", modifier = gutter, top = 21.dp, bottom = 0.dp)
            if (savedTail != null) {
                ClearAirRow(
                    title = "API Key",
                    description = "Saved · ends in $savedTail",
                    trailing = { ClearAirTextAction(text = "Remove", onClick = { onSaveKey("") }) },
                )
            } else {
                Box(modifier = gutter.padding(top = 6.dp)) { ApiKeyEntry(required = keyRequired, error = keyError, onSave = onSaveKey) }
            }
            Text(
                text = "Stored in the vault on this phone. Lumio sends it only to $name.",
                modifier = gutter.padding(start = 2.dp, top = 6.dp),
                style = ClearAirType.caption,
                color = palette.ink2,
            )
        }
        ClearAirSwitchRow(
            title = "Use $name",
            description = "A provider that is off is skipped",
            checked = enabled,
            onCheckedChange = onEnabled,
            modifier = Modifier.padding(top = ClearAirSpacing.lg).testTag("provider-enabled"),
        )
    }
}

/** One fact row of the page: its [label], its [value], and, for a row that opens something, what a tap does. */
private class Fact(val label: String, val value: String, val onClick: (() -> Unit)? = null)

/** The head of the page: the logo disc, the name, and the status line "✓ Working · explorer", the status word in its colour. */
@Composable
private fun ProviderHead(name: String, status: ProviderStatus, kind: String?, modifier: Modifier) {
    val palette = LocalClearAirPalette.current
    Row(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier.size(DISC).background(palette.raised, CircleShape).testTag(PROVIDER_DISC_TAG),
            contentAlignment = Alignment.Center,
        ) {
            ClearAirIcon(glyph = ClearAirGlyph.NODE, color = palette.ink, size = DISC_GLYPH)
        }
        Spacer(Modifier.width(DISC_GAP))
        Column(modifier = Modifier.padding(top = 3.5.dp)) {
            Text(text = name, style = ClearAirType.titleL, color = palette.ink, maxLines = 1)
            val line = buildAnnotatedString {
                withStyle(STATUS_WORD.copy(color = statusColor(status))) { append(providerStatusWord(status)) }
                withStyle(SpanStyle(color = palette.ink2)) {
                    listOfNotNull(providerStatusNote(status), kind).forEach { append(" · $it") }
                }
            }
            // The check of "✓ Working" comes from a fallback face whose line is taller than Archivo's, so the line starts 2 dp under the name and its
            // ink sits where the frame draws it.
            Text(text = line, modifier = Modifier.padding(top = 2.dp), style = ClearAirType.small, color = palette.ink2)
        }
    }
}

/** The status word of the head: the heading face, semibold, as the frame sets "Working". */
private val STATUS_WORD = SpanStyle(fontFamily = ClearAirType.rowTitle.fontFamily, fontWeight = FontWeight.SemiBold)

/** The colour of a status word, as the frames set it: Working in the vault blue, Rate-Limited in the spark, Off in the second ink. */
@Composable
private fun statusColor(status: ProviderStatus): Color {
    val palette = LocalClearAirPalette.current
    return when (providerStatusName(status)) {
        "Working" -> palette.vaultBlue
        "Rate-Limited" -> palette.spark
        else -> palette.ink2
    }
}

/** A line of fact with a check before it, such as "Works without an API Key". */
@Composable
private fun CheckLine(text: String, modifier: Modifier) {
    val palette = LocalClearAirPalette.current
    Row(modifier = modifier) {
        ClearAirIcon(glyph = ClearAirGlyph.CHECK, color = palette.vaultBlue, size = CHECK)
        Spacer(Modifier.width(CHECK_GAP))
        Text(text = text, style = BODY_14, color = palette.ink)
    }
}

/** A factual tag such as Anonymous: the body face, semibold, in a hairline chip of the third ink. */
@Composable
private fun TagChip(text: String, modifier: Modifier) {
    val palette = LocalClearAirPalette.current
    Text(
        text = text,
        modifier = modifier
            .testTag(PROVIDER_CHIP_TAG)
            .border(1.dp, palette.ink3, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
        style = ClearAirType.label.copy(fontSize = 10.5.sp, lineHeight = 16.sp, letterSpacing = 0.04.em, lineHeightStyle = FULL_LINE),
        color = palette.ink2,
        maxLines = 1,
    )
}

/** A line set in the middle of its whole line box, as the frame's chip sets its word. */
private val FULL_LINE = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

/** A fact row: the label in the second ink and the value at the end in the heading face. A row with [Fact.onClick] opens on a tap. */
@Composable
private fun FactRow(fact: Fact, divider: Boolean) {
    val palette = LocalClearAirPalette.current
    val tap = fact.onClick?.let {
        // The row keeps its 40 dp frame; the tap area is 4 dp taller on each side, so it is 48 dp.
        Modifier.testTag(PROVIDER_WEBSITE_TAG).pressOutset(Modifier.clickable(onClickLabel = "Open in browser", role = Role.Button, onClick = it), vertical = 4.dp)
    } ?: Modifier
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(FACT_ROW)
            .then(tap)
            .drawBehind {
                if (divider) drawRect(palette.hairline, topLeft = Offset(0f, size.height - 1.dp.toPx()), size = Size(size.width, 1.dp.toPx()))
            }
            // The frame's words sit 1 dp above the middle of the row.
            .padding(bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = fact.label, style = BODY_14, color = palette.ink2)
        Text(
            text = fact.value,
            modifier = Modifier.weight(1f).padding(start = ClearAirSpacing.md),
            style = FACT_VALUE,
            color = palette.ink,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
        if (fact.onClick != null) {
            Spacer(Modifier.width(OUT_GAP))
            OutArrow(color = palette.ink)
        }
    }
}

/** Frame p2-39: the arrow after a website is 12.5 dp square with a 1 dp stroke, 5.5 dp after the address, and its head arms are 4.5 dp. */
private val OUT_ARROW = 12.5.dp
private val OUT_GAP = 5.5.dp
private val OUT_HEAD = 4.5.dp

/** The arrow ↗ after a website, which says the row opens outside Lumio. */
@Composable
private fun OutArrow(color: Color) {
    Canvas(Modifier.size(OUT_ARROW)) {
        val stroke = 1.dp.toPx()
        val inset = stroke / 2
        val top = Offset(size.width - inset, inset)
        drawLine(color, start = Offset(inset, size.height - inset), end = top, strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, start = Offset(top.x - OUT_HEAD.toPx(), top.y), end = top, strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, start = Offset(top.x, top.y + OUT_HEAD.toPx()), end = top, strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

/** The body face at 14 on 21, as the frame sets the fact labels and the check line. */
private val BODY_14 = ClearAirType.body.copy(fontSize = 14.sp, lineHeight = 21.sp)

/** A fact's value: the heading face, semibold, at 14 on 21. */
private val FACT_VALUE = ClearAirType.rowTitle.copy(fontSize = 14.sp, lineHeight = 21.sp)

/**
 * The key field, empty until a key is typed. A typed or pasted key is saved when the owner leaves the field or presses Done, and a pasted one shows
 * its characters until then. The field keeps the key until the page replaces the field with the saved key, so a save that fails leaves
 * the key in place with [error] under it.
 */
@Composable
internal fun ApiKeyEntry(required: Boolean, error: String?, onSave: (String) -> Unit) {
    var draft by remember { mutableStateOf("") }
    // A pasted key shows its characters, so that it can be checked before it is saved.
    var pasted by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val clipboard = LocalClipboardManager.current
    ClearAirField(
        modifier = Modifier.focusRequester(field),
        label = if (required) "API Key (Required)" else "API Key (Optional)",
        value = draft,
        onValueChange = {
            // A key typed over the whole field starts again from one character, so it is masked again.
            pasted = pasted && it.length > 1
            draft = it
        },
        onPaste = {
            pasted = it.length > 1
            draft = it
        },
        placeholder = "Paste a key for higher limits",
        keyboard = KeyboardType.Password,
        masked = !pasted,
        error = error,
        inputTag = "api-key",
        onCommit = {
            val key = draft.trim()
            if (key.isNotEmpty()) onSave(key)
        },
        trailing = {
            ClearAirIconButton(
                glyph = ClearAirGlyph.PASTE,
                label = "Paste",
                onClick = {
                    clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let { key ->
                        draft = key
                        pasted = true
                        field.requestFocus()
                    }
                },
                modifier = Modifier.testTag("api-key-paste"),
            )
        },
    )
}
