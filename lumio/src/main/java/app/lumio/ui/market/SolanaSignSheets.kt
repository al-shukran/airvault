package app.lumio.ui.market

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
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
import app.lumio.market.sign.message.SignRefusal
import app.lumio.send.SubmitState
import app.lumio.ui.kit.ClearAirDisc
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirSheet
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.breakableHost
import app.lumio.ui.kit.saysWhole
import app.lumio.ui.send.SendHeading
import app.lumio.ui.send.SendPage
import app.lumio.ui.send.TransferMark

private val SHEET_TOP = 64.dp
private val SHEET_TOP_LARGE_TEXT = 40.dp
private const val LARGE_TEXT = 1.5f

/** A longer host does not fit a title line, so it breaks after its dots. A shorter one takes the next line whole. */
private const val LONGEST_WHOLE_HOST = 16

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
    if (refused != null && host != null && visit.leaving == null) SignRefusedSheet(host, refused.refusal, solana::closeRefusal)
    val sending = solana.sending ?: return
    val state by sending.machine.state.collectAsState()
    Surface(modifier = Modifier.fillMaxSize(), color = LocalClearAirPalette.current.background) {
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
            else -> SiteSendingPage("Solana", onLock)
        }
    }
}

/** The sign sheet of a Solana transaction of the site on [host], for [account]. Closing it refuses. */
@Composable
internal fun SolanaSignSheet(host: String, account: String, sheet: SolanaSheet, onShow: () -> Unit, onRefuse: () -> Unit) {
    val large = LocalDensity.current.fontScale >= LARGE_TEXT
    val palette = LocalClearAirPalette.current
    ClearAirSheet(visible = true, onClose = onRefuse, top = if (large) SHEET_TOP_LARGE_TEXT else SHEET_TOP) {
        Column {
            Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = ClearAirSpacing.gutter)) {
                val mark = remember(host) { markOf(host, MarketChainFamily.SOLANA) }
                val title = "Sign a Request from $host?"
                SheetHead(title, drawn = if (host.length > LONGEST_WHOLE_HOST) title.breakableHost() else title, mark = mark)
                sheet.warnings.forEach { Warning(it) }
                KeyValue("Account", account)
                Hairline()
                KeyValue("Network", "Solana")
                Hairline()
                sheet.blocks.forEach {
                    Block(it)
                    Hairline()
                }
                KeyValue("Network Fee", sheet.fee, mono = true)
                Hairline()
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

/** A request of the site on [host] that did not reach Lensly, with why. */
@Composable
internal fun SignRefusedSheet(host: String, refusal: SignRefusal, onDone: () -> Unit) {
    val large = LocalDensity.current.fontScale >= LARGE_TEXT
    val palette = LocalClearAirPalette.current
    ClearAirSheet(visible = true, onClose = onDone, top = if (large) SHEET_TOP_LARGE_TEXT else SHEET_TOP) {
        Column {
            Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = ClearAirSpacing.gutter)) {
                SheetHead("Request Refused", line = "From $host")
                Text(text = refusal.reason, style = ClearAirType.body, color = palette.ink)
                Text(text = refusal.note, style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            }
            Footer { ClearAirPrimaryButton(text = "Back to $host", onClick = onDone, wraps = true) }
        }
    }
}

/** The signed transaction is on its way to [network]. */
@Composable
internal fun SiteSendingPage(network: String, onLock: () -> Unit) {
    // Back does nothing while the outcome is not known.
    BackHandler {}
    SendPage(title = "", backLabel = "Close", offline = null, close = true, onBack = {}, onLock = onLock) {
        TransferMark(arrived = false, size = 66.dp, modifier = Modifier.padding(top = ClearAirSpacing.xs).align(Alignment.CenterHorizontally))
        SendHeading(text = "Sending to $network", top = 18.dp, bottom = 0.dp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    }
}

/**
 * The send that [network] did not take, or, when [unknown], one that it may have taken. [onTryAgain] sends the same signed bytes and is null when
 * they can never be accepted. [words] say what the node answered, and are empty when it gave no answer.
 */
@Composable
internal fun SiteSendFailedPage(
    host: String,
    network: String,
    unknown: Boolean,
    words: String,
    onTryAgain: (() -> Unit)?,
    onDone: () -> Unit,
    onLock: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    BackHandler(onBack = onDone)
    val back = "Back to $host"
    SendPage(
        title = "",
        backLabel = "Close",
        offline = null,
        close = true,
        onBack = onDone,
        onLock = onLock,
        bottomAction = {
            if (onTryAgain != null) {
                ClearAirPrimaryButton(text = "Try Again", onClick = onTryAgain)
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ClearAirTextAction(text = back, onClick = onDone) }
            } else {
                ClearAirPrimaryButton(text = back, onClick = onDone, wraps = true)
            }
        },
    ) {
        TransferMark(arrived = false, glyph = ClearAirGlyph.ALERT, size = 66.dp, modifier = Modifier.padding(top = ClearAirSpacing.xs).align(Alignment.CenterHorizontally))
        SendHeading(
            text = if (unknown) "We Couldn't Confirm It Was Sent" else "Nothing Left Your Account",
            top = 18.dp,
            bottom = 0.dp,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
        Centred(
            if (unknown) {
                "The transaction may have reached $network. Check the account's activity before you try again."
            } else {
                "$network did not take the transaction, and $host was told that it failed."
            },
        )
        if (unknown) {
            if (onTryAgain != null) Centred("Try Again sends the same signed transaction. Lensly does not need to sign it again.", strong = true)
        } else if (words.isNotEmpty()) {
            Text(
                text = "What the network said",
                style = ClearAirType.caption,
                color = palette.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            )
            Text(text = words, style = ClearAirType.body, color = palette.ink, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ColumnScope.Centred(text: String, strong: Boolean = false) {
    val palette = LocalClearAirPalette.current
    Text(
        text = text,
        style = ClearAirType.body,
        color = if (strong) palette.ink else palette.ink2,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
    )
}

@Composable
private fun SheetHead(title: String, line: String? = null, drawn: String = title, mark: (@Composable () -> Unit)? = null) {
    val palette = LocalClearAirPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 12.dp)) {
        ClearAirDisc { if (mark != null) mark() else Text(text = "!", style = ClearAirType.rowTitle, color = palette.ink) }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = drawn,
                style = ClearAirType.titleL,
                color = palette.ink,
                modifier = Modifier.semantics { heading() }.saysWhole(title),
            )
            if (line != null) Text(text = line, style = ClearAirType.caption, color = palette.ink2)
        }
    }
}

@Composable
private fun Warning(text: String) {
    val palette = LocalClearAirPalette.current
    Row(modifier = Modifier.padding(bottom = 2.dp)) {
        Text(text = "!", style = ClearAirType.label, color = palette.sparkText, modifier = Modifier.width(16.dp), textAlign = TextAlign.Center)
        Spacer(Modifier.width(ClearAirSpacing.xs))
        Text(text = text, style = ClearAirType.label, color = palette.sparkText)
    }
}

/** A key with its value at the end of the row. At large text the value takes its own line, so neither is broken beside the other. */
@Composable
private fun KeyValue(key: String, value: String, mono: Boolean = false) {
    val palette = LocalClearAirPalette.current
    val style = if (mono) ClearAirType.rowValue else ClearAirType.rowTitle
    if (LocalDensity.current.fontScale >= LARGE_TEXT) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            Text(text = key, style = ClearAirType.small, color = palette.ink2)
            Text(text = value, style = style, color = palette.ink)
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
