package app.lensly.ui.sign

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressNotes
import app.lensly.app.lookalikeWarningText
import app.lensly.ui.components.AddressText
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.ClearAirGlyphs
import app.lensly.ui.components.KitIcons
import app.lensly.ui.components.LenslyCheckbox
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.home.isLargeText
import app.lensly.ui.theme.ClearAirPalette
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LocalMonoFamily
import app.lensly.ui.theme.fullLine
import app.lensly.ui.theme.lenslyClearPalette
import kotlin.math.roundToInt

// The review blocks as the approved 2026-12-11 Lensly signing frames draw them (design/approved/2026-12-11-lensly/signing/spec.md, sections 5 and 7).
// ReviewBlocks.kt calls these inside [ClearReviewTheme] only, which ReviewScreen puts around itself, and keeps its earlier look otherwise: the
// Activity record sheet draws some of the same blocks under LenslyClearTheme and keeps its own look.

/** Whether the review blocks take the approved look: true only inside [ClearReviewTheme]. */
internal val LocalClearReview = staticCompositionLocalOf { false }

/** LenslyClearTheme with the review blocks in their approved look, as ReviewScreen draws them. */
@Composable
internal fun ClearReviewTheme(content: @Composable () -> Unit) = LenslyClearTheme {
    CompositionLocalProvider(LocalClearReview provides true, content = content)
}

/** The labels of a party or a block that are set as an eyebrow in capitals. Every other label is a decoded name and keeps its case. */
private val EYEBROW_LABELS = setOf("From", "To", "Contract", "Network", "Calldata")

/** A fact value longer than this goes under its label. */
private const val FACT_STACK_LENGTH = 22

/** The wash of a banner or a note: [tone] at 16% over the page. */
private const val WASH = 0.16f

/** A 1 dp line along the bottom edge of the box. */
private fun Modifier.hairlineBelow(color: Color): Modifier = drawBehind {
    val stroke = 1.dp.toPx()
    drawLine(color, Offset(0f, size.height - stroke / 2), Offset(size.width, size.height - stroke / 2), stroke)
}

/** The header of a review: the network row, the account, the wallet and the signing address. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClearReviewHeader(
    network: String,
    testnet: Boolean,
    chainDetail: String?,
    account: String,
    wallet: String?,
    address: String,
    addressLogo: @Composable () -> Unit,
    modifier: Modifier,
    networkIcon: (@Composable () -> Unit)?,
    networkFact: ReviewFact?,
    accountLabel: String,
    nameNote: String?,
) {
    val palette = lenslyClearPalette()
    Column(modifier = modifier.fillMaxWidth().padding(top = ClearAirSpacing.xxs)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(ClearAirSpacing.xxs),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs)) {
                networkIcon?.invoke()
                Text(
                    text = network,
                    style = ClearAirType.titleL.fullLine(),
                    color = if (testnet) palette.sparkText else palette.ink,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (testnet) {
                Text(
                    text = "Testnet",
                    style = ClearAirType.caption.fullLine(),
                    color = palette.sparkText,
                    modifier = Modifier
                        .border(1.dp, palette.sparkText, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp),
                )
            }
        }
        chainDetail?.let { Text(text = it, style = ClearAirType.caption.fullLine(), color = palette.ink2) }
        Spacer(Modifier.height(ClearAirSpacing.xs))
        networkFact?.let { ReviewFactRow(label = it.label, value = it.value, mono = it.mono) }
        ReviewFactRow(label = accountLabel, value = account, mono = false)
        wallet?.let { ReviewFactRow(label = "Wallet", value = it, mono = false) }
        // Why the account or wallet name is not shown: it looks like part of an address (#3386).
        nameNote?.let { NoteText(it) }
        Text(
            text = "Address",
            style = ClearAirType.small.fullLine(),
            color = palette.ink2,
            modifier = Modifier.padding(top = 6.dp),
        )
        ClearAddressLine(address = address, logo = addressLogo)
    }
}

/**
 * The address of a review with its [logo], in a row at least 48 dp high. At large text the address takes the full width and the logo and
 * the copy button sit on a line under it, as the approved frames draw it.
 */
@Composable
internal fun ClearAddressLine(address: String, logo: (@Composable () -> Unit)?, modifier: Modifier = Modifier) {
    if (isLargeText()) {
        AddressText(address = address, icon = false, stacked = true, leading = logo, modifier = modifier.fillMaxWidth())
        return
    }
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = ClearAirSpacing.touchTarget),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
    ) {
        logo?.invoke()
        AddressText(address = address, icon = false, modifier = Modifier.weight(1f))
    }
}

/** A fact row: the label on the left and the value on the right, a hairline under it, 6 dp above and below. A long value goes under its label. */
@Composable
internal fun ClearFactRow(label: String, value: String, mono: Boolean, modifier: Modifier, valueColor: Color?) {
    val palette = lenslyClearPalette()
    val valueStyle = (if (mono) ClearAirType.rowValue else ClearAirType.small).fullLine()
    val labelStyle = ClearAirType.small.fullLine()
    val color = valueColor ?: palette.ink
    Column(modifier = modifier.fillMaxWidth().clipToRow().hairlineBelow(palette.hairline).padding(vertical = 6.dp)) {
        if (value.length > FACT_STACK_LENGTH) {
            Text(text = label, style = labelStyle, color = palette.ink2)
            Text(text = value, style = valueStyle, color = color, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth())
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(text = label, style = labelStyle, color = palette.ink2, modifier = Modifier.weight(1f).alignByBaseline())
                Text(text = value, style = valueStyle, color = color, textAlign = TextAlign.End, modifier = Modifier.alignByBaseline())
            }
        }
    }
}

/** A label of a field: the eyebrow in capitals for a party or a block, else the decoded name as written. */
@Composable
private fun ClearFieldLabel(label: String) {
    val palette = lenslyClearPalette()
    if (label in EYEBROW_LABELS) {
        // Drawn in capitals; the semantics keep the label as written, so a screen reader says the words and not letters.
        Text(
            text = label.uppercase(),
            style = ClearAirType.eyebrow.fullLine(),
            color = palette.ink2,
            modifier = Modifier.semantics { this.text = AnnotatedString(label) },
        )
    } else {
        Text(text = label, style = ClearAirType.small.fullLine(), color = palette.ink2)
    }
}

/**
 * A field of a section. An address is a party block: its label, the address with its names and notes, a hairline under it, 10 dp above and
 * below. A short value is a fact row. A long value is its label over the value in mono at weight 400, with a hairline under it.
 */
@Composable
internal fun ClearReviewField(
    label: String,
    value: String,
    logo: @Composable () -> Unit,
    notes: AddressNotes?,
    modifier: Modifier,
    onOpen: ((String) -> Unit)?,
    isAddress: Boolean,
    lines: List<String>,
) {
    val palette = lenslyClearPalette()
    if (isAddress) {
        Column(modifier = modifier.fillMaxWidth().clipToRow().hairlineBelow(palette.hairline).padding(vertical = 10.dp)) {
            ClearFieldLabel(label)
            ReviewAddress(address = value, notes = notes, logo = logo, onClick = onOpen?.let { open -> { open(value) } })
            lines.forEach { NoteText(it) }
        }
    } else if (value.length <= FACT_STACK_LENGTH && lines.isEmpty()) {
        ClearFactRow(label = label, value = value, mono = true, modifier = modifier, valueColor = null)
    } else {
        Column(modifier = modifier.fillMaxWidth().clipToRow().hairlineBelow(palette.hairline).padding(vertical = 8.dp)) {
            Text(text = label, style = ClearAirType.small.fullLine(), color = palette.ink2)
            Text(
                text = value,
                style = ClearAirType.rowValue.copy(fontWeight = FontWeight.Normal).fullLine(),
                color = palette.ink,
                modifier = Modifier.padding(top = 2.dp),
            )
            lines.forEach { NoteText(it) }
        }
    }
}

/** A message the owner reads whole: its label, then its text in mono at weight 400 on a raised block. */
@Composable
internal fun ClearMessageBlock(label: String, text: String, modifier: Modifier, lines: List<String>) {
    val palette = lenslyClearPalette()
    Column(modifier = modifier.fillMaxWidth().clipToRow().padding(vertical = ClearAirSpacing.xxs)) {
        Text(text = label, style = ClearAirType.small.fullLine(), color = palette.ink2)
        Spacer(Modifier.height(ClearAirSpacing.xxs))
        Text(
            text = text,
            style = ClearAirType.rowValue.copy(fontWeight = FontWeight.Normal).fullLine(),
            color = palette.ink,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(palette.raised)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        )
        lines.forEach { NoteText(it) }
    }
}

/** The title of a note with its 18 dp icon beside it, centred on the title's first line at every text size. */
@Composable
private fun NoteTitle(icon: ImageVector, accent: Color, title: String, titleColor: Color) {
    var firstLineCentre by remember { mutableFloatStateOf(0f) }
    val iconHalf = with(LocalDensity.current) { NOTE_ICON.toPx() / 2f }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.offset { IntOffset(0, (firstLineCentre - iconHalf).roundToInt()) }.size(NOTE_ICON),
        )
        Text(
            text = title,
            style = ClearAirType.rowTitle.fullLine(),
            color = titleColor,
            modifier = Modifier.weight(1f),
            onTextLayout = { firstLineCentre = (it.getLineTop(0) + it.getLineBottom(0)) / 2f },
        )
    }
}

private val NOTE_ICON = 18.dp

/** The wash of [accent] at 16% over the page. */
private fun ClearAirPalette.wash(accent: Color): Color = accent.copy(alpha = WASH).compositeOver(background)

/** With no warning: a quiet line in the gain colour. */
@Composable
private fun NoWarnings() {
    val palette = lenslyClearPalette()
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = ClearAirSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.xs),
    ) {
        Icon(ClearAirGlyphs.Tick, contentDescription = null, tint = palette.gain, modifier = Modifier.size(20.dp))
        Text(text = "No warnings", style = ClearAirType.small.fullLine(), color = palette.gain)
    }
}

/**
 * The one banner for every warning: a wash by the highest level (the caution amber, the danger and block rose, the information raised), 16 dp
 * corners, no edge, a title that counts the warnings, then each warning with the check it needs. A polite live region, so a warning that
 * joins it after the first frame is announced (#3600).
 */
@Composable
internal fun ClearRiskBanner(items: List<RiskItem>, modifier: Modifier) {
    if (items.isEmpty()) {
        NoWarnings()
        return
    }
    val palette = lenslyClearPalette()
    val top = items.maxOf { it.tone }
    val accent = when (top) {
        BannerTone.Error -> palette.rose
        BannerTone.Warning -> palette.sparkText
        BannerTone.Info -> palette.ink2
    }
    val wash = when (top) {
        BannerTone.Error -> palette.wash(palette.rose)
        BannerTone.Warning -> palette.wash(palette.spark)
        BannerTone.Info -> palette.raised
    }
    val count = items.size
    val title = if (count == 1) "1 Warning — Review before Signing" else "$count Warnings — Review before Signing"
    Column(modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(wash).padding(horizontal = 14.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        NoteTitle(
            icon = if (top == BannerTone.Info) KitIcons.Info else KitIcons.Warning,
            accent = accent,
            title = title,
            titleColor = if (top == BannerTone.Info) palette.ink else accent,
        )
        items.forEach { item ->
            Column(modifier = Modifier.padding(top = ClearAirSpacing.xs)) {
                Text(
                    text = sentenceText(item.text, LocalMonoFamily.current),
                    style = ClearAirType.small.fullLine(),
                    color = palette.ink,
                )
                item.check?.let { check -> AckCheckbox(label = check.label, checked = check.checked, onCheckedChange = check.onCheckedChange) }
            }
        }
    }
}

/** The acknowledgement row of the kit, with the tap haptic and the guard against a covering window that every check of a review has. */
@Composable
internal fun ClearAckCheckbox(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier) {
    val haptics = rememberKeyHaptics()
    LenslyCheckbox(
        label = label,
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier.tapHaptic(haptics).ignoreObscuredTouches(),
    )
}

/**
 * The warning of an unsaved address that looks like [saved]: a caution wash, the sentence, and the saved address to compare with. A polite
 * live region, since the warning can join the review after the first frame, once the Address Book is read (#3621).
 */
@Composable
internal fun ClearLookalike(saved: AddressBookEntry) {
    val palette = lenslyClearPalette()
    Column(
        modifier = Modifier
            .padding(top = ClearAirSpacing.xs)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.wash(palette.spark))
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        NoteTitle(icon = KitIcons.Warning, accent = palette.sparkText, title = lookalikeWarningText(saved), titleColor = palette.sparkText)
        ClearAddressLine(address = saved.address, logo = null)
    }
}
