package app.lumio.ui.market

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.market.BrowserVisit
import app.lumio.market.MarketChainFamily
import app.lumio.market.sign.SolanaBlock
import app.lumio.market.sign.SolanaLine
import app.lumio.market.sign.SolanaSheet
import app.lumio.send.SubmitState
import app.lumio.ui.kit.ClearAirDisc
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.breakableHost
import app.lumio.ui.kit.saysWhole

private val SHEET_TOP = 64.dp
private val SHEET_TOP_LARGE_TEXT = 40.dp
private const val LARGE_TEXT = 1.5f

/**
 * The refusal sheet and the send pages of the site in [visit]. A refusal is closed when the person opens a held link or the view shows another site.
 * The send pages stay until the person leaves them: they say what became of a transaction, wherever the view is.
 */
@Composable
internal fun SolanaSignOverlay(solana: SolanaSiteSigning, visit: BrowserVisit, onLock: () -> Unit) {
    val refused = solana.refused
    val host = refused?.origin?.shown
    LaunchedEffect(host, visit.host) {
        if (host != null && host != visit.host) solana.closeRefusal()
    }
    LaunchedEffect(visit.opened) {
        if (visit.opened > 0) solana.closeRefusal()
    }
    if (refused != null && host != null) {
        val key = refused.key
        if (key != null) {
            TradingKeyRefusedSheet(key, onBack = solana::closeRefusal, visible = visit.leaving == null)
        } else {
            RefusedSheet(visit.leaving == null, host, refused.refusal.reason, refused.refusal.note, onBack = solana::closeRefusal)
        }
    }
    val sending = solana.sending ?: return
    val state by sending.machine.state.collectAsState()
    Cover {
        when (val now = state) {
            is SubmitState.Failed -> SiteSendFailedPage(
                host = sending.host,
                network = "Solana",
                unknown = now.unknown,
                words = now.message,
                onTryAgain = solana::tryAgain.takeIf { now.retryable },
                onDone = solana::leaveSend,
                onLock = onLock,
            )
            else -> SiteSendingPage("Solana", onClose = solana::closeSending, onLock = onLock)
        }
    }
}

/** The sign sheet of a Solana transaction of the site on [host], for [account] at [accountAddress]. Closing it refuses. */
@Composable
internal fun SolanaSignSheet(host: String, account: String, accountAddress: String, sheet: SolanaSheet, onShow: () -> Unit, onRefuse: () -> Unit) {
    val large = LocalDensity.current.fontScale >= LARGE_TEXT
    val palette = LocalClearAirPalette.current
    ClearAirSheet(visible = true, onClose = onRefuse, top = if (large) SHEET_TOP_LARGE_TEXT else SHEET_TOP) {
        Column {
            Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = ClearAirSpacing.gutter)) {
                val mark = remember(host) { markOf(host, MarketChainFamily.SOLANA) }
                val title = "Sign a Request from $host?"
                SheetHead(title, drawn = title.breakableHost(), mark = mark)
                sheet.warnings.forEach { Warning(it) }
                KeyValue("Account", account)
                Hairline()
                Text(text = "Account Address", style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(top = 9.dp))
                GroupedAddress(accountAddress, Modifier.padding(top = 4.dp, bottom = 8.dp))
                Hairline()
                KeyValue("Network", "Solana")
                Hairline()
                sheet.blocks.forEach {
                    Block(it)
                    Hairline()
                }
                SolanaFeeRows(sheet)
                val inBody = if (large) sheet.notes else sheet.notes.dropLast(1)
                inBody.forEach { Note(it) }
                Spacer(Modifier.height(8.dp))
            }
            Footer {
                if (!large) {
                    Text(
                        text = sheet.notes.last(),
                        style = ClearAirType.caption,
                        color = palette.ink2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 9.dp),
                    )
                }
                ClearAirPrimaryButton(text = "Show to Lensly", onClick = onShow)
                ClearAirTextAction(text = "Refuse", onClick = onRefuse)
            }
        }
    }
}

/** Who pays the fee and who else signs, when it is not only this account, then the network fee. The trading key sheet shows them too. */
@Composable
internal fun SolanaFeeRows(sheet: SolanaSheet) {
    sheet.payers?.let {
        Block(it)
        Hairline()
    }
    KeyValue("Network Fee", sheet.fee, mono = true)
    Hairline()
}

@Composable
private fun SheetHead(title: String, drawn: String, mark: (@Composable () -> Unit)?) {
    val palette = LocalClearAirPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 12.dp)) {
        ClearAirDisc { if (mark != null) mark() else Text(text = "!", style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.clearAndSetSemantics {}) }
        Spacer(Modifier.width(12.dp))
        Text(text = drawn, style = ClearAirType.titleL, color = palette.ink, modifier = Modifier.semantics { heading() }.saysWhole(title))
    }
}

/** The test tag of a sign sheet warning text; the tests read the warnings of a sheet by it, since the "!" mark is cleared from semantics. */
internal const val SIGN_WARNING_TAG = "sign-warning"

@Composable
private fun Warning(text: String) {
    val palette = LocalClearAirPalette.current
    Row(modifier = Modifier.padding(bottom = 2.dp)) {
        Text(text = "!", style = ClearAirType.label, color = palette.sparkText, modifier = Modifier.width(16.dp).clearAndSetSemantics {}, textAlign = TextAlign.Center)
        Spacer(Modifier.width(ClearAirSpacing.xs))
        Text(text = text, style = ClearAirType.label, color = palette.sparkText, modifier = Modifier.testTag(SIGN_WARNING_TAG))
    }
}

/** A key with its value at the end of the row. At large text the value goes under the key when the two do not fit on one line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyValue(key: String, value: String, mono: Boolean = false) {
    val palette = LocalClearAirPalette.current
    val style = if (mono) ClearAirType.rowValue else ClearAirType.rowTitle
    if (LocalDensity.current.fontScale >= LARGE_TEXT) {
        FlowRow(modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text = key, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.align(Alignment.CenterVertically))
            Text(text = value, style = style, color = palette.ink, modifier = Modifier.weight(1f).align(Alignment.CenterVertically).width(IntrinsicSize.Max), textAlign = TextAlign.End)
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp)) {
            Text(text = key, style = ClearAirType.small, color = palette.ink2)
            Text(text = value, style = style, color = palette.ink, modifier = Modifier.weight(1f).padding(start = 12.dp), textAlign = TextAlign.End)
        }
    }
}

@Composable
private fun Block(block: SolanaBlock) {
    val palette = LocalClearAirPalette.current
    Column(modifier = Modifier.padding(vertical = 2.dp)) {
        block.title?.let { Text(text = it, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(top = 9.dp)) }
        block.lines.forEach { line ->
            when (line) {
                is SolanaLine.Value -> KeyValue(line.key, line.value, mono = true)
                is SolanaLine.Address -> {
                    line.key?.let { Text(text = it, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(top = 9.dp)) }
                    GroupedAddress(line.address, Modifier.padding(top = 4.dp, bottom = 8.dp))
                }
                is SolanaLine.Lookup -> {
                    Text(text = line.key, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(top = 9.dp))
                    Text(text = "Lookup table, index ${line.index}", style = ClearAirType.small, color = palette.ink, modifier = Modifier.padding(top = 4.dp))
                    GroupedAddress(line.tableAddress, Modifier.padding(top = 4.dp, bottom = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) =
    Text(text = text, style = ClearAirType.small, color = LocalClearAirPalette.current.ink2, modifier = Modifier.padding(top = 10.dp))

@Composable
private fun Hairline() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(LocalClearAirPalette.current.hairline))

@Composable
private fun Footer(content: @Composable ColumnScope.() -> Unit) = Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 8.dp, end = 18.dp, bottom = 12.dp),
    content = content,
)
