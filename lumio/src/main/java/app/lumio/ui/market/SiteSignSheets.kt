package app.lumio.ui.market

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.market.sign.message.MessageSheet
import app.lumio.market.sign.message.SignField
import app.lumio.market.sign.message.SignRefusal
import app.lumio.market.sign.message.SignSheet
import app.lumio.market.sign.message.TypedDataSheet
import app.lumio.market.sign.tradingkey.TradingKeyRefusal
import app.lumio.market.sign.tradingkey.TradingKeyWarning
import app.lumio.ui.kit.ClearAirDisc
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.breakableHost
import app.lumio.ui.kit.decorativeMark
import app.lumio.ui.kit.saysWhole

/** The gap above a sheet of a site's request, so the site's address stays in view above it. */
private val SHEET_TOP = 64.dp
private val SHEET_TOP_LARGE_TEXT = 40.dp
private const val LARGE_TEXT = 1.5f

/**
 * The sheet of a message or typed data request: its warnings first, then the account called [account] at [accountAddress], what is signed, and the two answers. Closing
 * the sheet refuses. [mark] is the listed app's logo.
 */
@Composable
fun SiteSignSheet(sheet: SignSheet, account: String, accountAddress: String, onShow: () -> Unit, onRefuse: () -> Unit, mark: (@Composable () -> Unit)? = null) {
    RequestSheet(onClose = onRefuse) {
        val palette = LocalClearAirPalette.current
        // At large text the footer note scrolls with the body, so the buttons leave room for what is signed.
        val large = LocalDensity.current.fontScale >= LARGE_TEXT
        SheetBody {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp)) {
                ClearAirDisc { if (mark != null) mark() else Text(text = "!", style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.decorativeMark()) }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = sheet.title.breakableHost(),
                    style = ClearAirType.titleL,
                    color = palette.ink,
                    modifier = Modifier.semantics { heading() }.saysWhole(sheet.title),
                )
            }
            sheet.warnings.forEachIndexed { index, warning -> Warning(warning, first = index == 0) }
            Fact("Account", account, ClearAirType.rowTitle)
            Block("Account Address") { GroupedAddress(accountAddress, Modifier) }
            when (sheet) {
                is MessageSheet -> Message(sheet)
                is TypedDataSheet -> TypedData(sheet)
            }
            Text(text = sheet.notes.first(), style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
            if (large) FooterNote(sheet.notes.last())
        }
        SheetFooter {
            if (!large) FooterNote(sheet.notes.last())
            ClearAirPrimaryButton(text = "Show to Lensly", onClick = onShow)
            ClearAirTextAction(text = "Refuse", onClick = onRefuse)
        }
    }
}

/**
 * "Allow Trading Without Lensly?": the warning ahead of a request that lets a key trade, on a listed site that may have one. Closing the sheet
 * refuses. [mark] is the listed app's logo. [more] holds the request's own review warnings, shown after the trading-key warning. A transaction
 * can also give [rows], what its bytes give, shown after the key.
 */
@Composable
fun TradingKeySheet(
    warning: TradingKeyWarning,
    accountAddress: String,
    onShow: () -> Unit,
    onRefuse: () -> Unit,
    mark: (@Composable () -> Unit)? = null,
    more: List<String> = emptyList(),
    rows: @Composable ColumnScope.() -> Unit = {},
) {
    RequestSheet(onClose = onRefuse) {
        val palette = LocalClearAirPalette.current
        val large = LocalDensity.current.fontScale >= LARGE_TEXT
        val footnote = warning.notes.last()
        SheetBody {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp)) {
                ClearAirDisc { if (mark != null) mark() else Text(text = "!", style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.decorativeMark()) }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(text = warning.title, style = ClearAirType.titleL, color = palette.ink, modifier = Modifier.semantics { heading() })
                    Origin(warning.requestedBy)
                }
            }
            Warning(warning.warning, first = true)
            more.forEach { Warning(it, first = false) }
            Fact(warning.accountLabel, warning.accountName, ClearAirType.rowTitle)
            Block("Account Address") { GroupedAddress(accountAddress, Modifier) }
            Block(warning.keyLabel) { GroupedAddress(warning.key, Modifier) }
            rows()
            Text(text = warning.notes.first(), style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
            if (large) FooterNote(footnote)
        }
        SheetFooter {
            if (!large) FooterNote(footnote)
            ClearAirPrimaryButton(text = "Show to Lensly", onClick = onShow)
            ClearAirTextAction(text = "Refuse", onClick = onRefuse)
        }
    }
}

/** "Trading Key Refused": the request did not reach Lensly. [onBack] closes the sheet, and the site gets an error. */
@Composable
fun TradingKeyRefusedSheet(refusal: TradingKeyRefusal, onBack: () -> Unit, visible: Boolean = true) {
    RequestSheet(onClose = onBack, visible = visible) {
        val palette = LocalClearAirPalette.current
        SheetBody {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp)) {
                ClearAirDisc { Text(text = "!", style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.decorativeMark()) }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(text = refusal.title, style = ClearAirType.titleL, color = palette.ink, modifier = Modifier.semantics { heading() })
                    Origin(refusal.from)
                }
            }
            Text(
                text = refusal.body.breakableHost(),
                style = ClearAirType.body,
                color = palette.ink,
                modifier = Modifier.padding(vertical = 4.dp).saysWhole(refusal.body),
            )
        }
        SheetFooter { SheetButton("Back to the Site", filled = true, onClick = onBack) }
    }
}

/** The line under a title that names the site: a long address breaks at its dots and is read whole. */
@Composable
private fun Origin(text: String) = Text(
    text = text.breakableHost(),
    style = ClearAirType.caption,
    color = LocalClearAirPalette.current.ink2,
    modifier = Modifier.saysWhole(text),
)

/** "Request Refused" of a message or typed data request. */
@Composable
fun RefusedSheet(host: String, refusal: SignRefusal, onBack: () -> Unit) = RefusedSheet(true, host, refusal.reason, refusal.note, onBack)

/** "Request Refused": the request did not reach Lensly. [onBack], the only way out, closes the sheet, and the site gets an error. */
@Composable
internal fun RefusedSheet(visible: Boolean, host: String, reason: String, note: String?, onBack: () -> Unit) {
    RequestSheet(onClose = onBack, visible = visible) {
        val palette = LocalClearAirPalette.current
        SheetBody {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 16.dp)) {
                ClearAirDisc { Text(text = "!", style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.decorativeMark()) }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(text = "Request Refused", style = ClearAirType.titleL, color = palette.ink, modifier = Modifier.semantics { heading() })
                    Text(text = "From $host".breakableHost(), style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.saysWhole("From $host"))
                }
            }
            Text(text = reason.breakableHost(), style = ClearAirType.body, color = palette.ink, modifier = Modifier.saysWhole(reason))
            note?.let { Text(text = it, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(top = 10.dp)) }
            Spacer(Modifier.height(8.dp))
        }
        SheetFooter { SheetButton("Back to ${host.breakableHost()}", filled = true, onClick = onBack) }
    }
}

@Composable
private fun RequestSheet(onClose: () -> Unit, visible: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val top = if (LocalDensity.current.fontScale >= LARGE_TEXT) SHEET_TOP_LARGE_TEXT else SHEET_TOP
    ClearAirSheet(visible = visible, onClose = onClose, top = top) { Column(content = content) }
}

/** The part of a sheet that scrolls, above its pinned buttons. */
@Composable
private fun ColumnScope.SheetBody(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = ClearAirSpacing.gutter),
        content = content,
    )
}

@Composable
private fun SheetFooter(content: @Composable ColumnScope.() -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 8.dp, end = 18.dp, bottom = 12.dp),
        content = content,
    )
}

@Composable
private fun FooterNote(text: String) = Text(
    text = text,
    style = ClearAirType.caption,
    color = LocalClearAirPalette.current.ink2,
    textAlign = TextAlign.Center,
    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 9.dp),
)

@Composable
private fun Warning(text: String, first: Boolean) {
    val color = LocalClearAirPalette.current.sparkText
    Row(modifier = Modifier.padding(top = if (first) 0.dp else 2.dp, bottom = 4.dp).semantics(mergeDescendants = true) {}) {
        Text(text = "!", style = ClearAirType.label, color = color, modifier = Modifier.width(16.dp).decorativeMark(), textAlign = TextAlign.Center)
        Spacer(Modifier.width(ClearAirSpacing.xs))
        Text(text = text, style = ClearAirType.label, color = color, modifier = Modifier.testTag(SIGN_WARNING_TAG))
    }
}

@Composable
private fun Message(sheet: MessageSheet) {
    val palette = LocalClearAirPalette.current
    if (sheet.isHex) {
        Block(sheet.label) { Text(text = sheet.message, style = ClearAirType.address, color = palette.ink2) }
    } else {
        Column(modifier = Modifier.padding(top = 11.dp)) {
            Name(sheet.label)
            Text(
                text = sheet.message,
                style = ClearAirType.small,
                color = palette.ink,
                modifier = Modifier.padding(top = 6.dp, bottom = 11.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(palette.raised).padding(horizontal = 14.dp, vertical = 12.dp),
            )
        }
        Rule()
    }
}

@Composable
private fun TypedData(sheet: TypedDataSheet) {
    Fact("Network", sheet.network, ClearAirType.rowTitle)
    sheet.signingFor?.let { Field("Signing for", it, ClearAirType.rowTitle) }
    sheet.domain.forEach { Field(it.name, it) }
    sheet.verifyingContract?.let { Block("Verifying contract") { GroupedAddress(it, Modifier) } }
    ClearAirEyebrow(text = sheet.primaryType, top = 16.dp, modifier = Modifier.semantics { heading() })
    sheet.fields.forEach { Field(it.name, it) }
}

/** One signed value: an address in groups and bytes on their own lines, everything else beside its name. */
@Composable
private fun Field(name: String, field: SignField, style: TextStyle = ClearAirType.rowValue) {
    val palette = LocalClearAirPalette.current
    val value = field.value.ifEmpty { "(empty)" }
    when {
        field.kind == SignField.Kind.ADDRESS -> Block(name) { GroupedAddress(value, Modifier) }
        field.kind == SignField.Kind.BYTES -> Block(name) {
            Text(text = value, style = ClearAirType.address, color = palette.ink2)
            field.note?.let { Text(text = it, style = ClearAirType.caption, color = palette.ink2) }
        }
        else -> Fact(name, value, style)
    }
}

/** A value beside its name, or under it when the two do not fit on one line. They are read together. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Fact(name: String, value: String, style: TextStyle) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(text = name, style = ClearAirType.small, color = LocalClearAirPalette.current.ink2, modifier = Modifier.alignByBaseline())
        Text(text = value, style = style, color = LocalClearAirPalette.current.ink, textAlign = TextAlign.End, modifier = Modifier.weight(1f).alignByBaseline().width(IntrinsicSize.Max))
    }
    Rule()
}

/** A value on the lines under its name. */
@Composable
private fun Block(name: String, value: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp).semantics(mergeDescendants = true) {}) {
        Name(name)
        Spacer(Modifier.height(4.dp))
        value()
    }
    Rule()
}

@Composable
private fun Name(text: String) = Text(text = text, style = ClearAirType.small, color = LocalClearAirPalette.current.ink2)

@Composable
private fun Rule() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(LocalClearAirPalette.current.hairline))
