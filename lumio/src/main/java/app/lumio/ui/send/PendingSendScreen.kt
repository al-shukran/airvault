package app.lumio.ui.send

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.evm.NonceUsed
import app.lumio.transactions.EvmPendingSend
import app.lumio.transactions.PendingAttemptRow
import app.lumio.transactions.PendingNoteMark
import app.lumio.transactions.PendingSendView
import app.lumio.ui.kit.ClearAirAddressGrid
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.NoteCard
import app.lumio.ui.transactions.Monogram
import app.lumio.ui.transactions.monogramOf

/** The test tag of an attempt's transaction ID, which opens the attempt on the explorer. */
const val PENDING_ATTEMPT_TXID_TAG = "pending-attempt-txid"

/**
 * Pending Send (#2764; frames pend-eth, pend-usdc, cancelling-eth): the send that is not confirmed, where it goes, a note, and every attempt of it,
 * oldest first. While no cancel is out the primary action is Cancel This Send ([onCancel]; null when the chain has no cancel), with View on Explorer
 * and Close under it; once a cancel is out Close is the primary action. [onExplorer] opens the explorer page of a transaction ID, and null hides every
 * explorer link, on a chain with no explorer on file.
 */
@Composable
internal fun PendingSendPage(
    view: PendingSendView,
    onCancel: (() -> Unit)?,
    onExplorer: ((String) -> Unit)?,
    onClose: () -> Unit,
    backLabel: String,
    onBack: () -> Unit,
    onLock: () -> Unit,
) {
    val sendTxid = view.attempts.first().txid
    SendPage(
        title = EvmPendingSend.TITLE,
        backLabel = backLabel,
        offline = null,
        onBack = onBack,
        onLock = onLock,
        bottomAction = {
            val cancel = onCancel?.takeIf { !view.cancelling }
            if (cancel != null) {
                ClearAirPrimaryButton(text = EvmPendingSend.CANCEL, onClick = cancel)
            } else {
                ClearAirPrimaryButton(text = EvmPendingSend.CLOSE, onClick = onClose)
            }
            if (onExplorer != null) {
                Box(modifier = Modifier.padding(top = 2.dp)) {
                    ClearAirTextAction(text = EvmPendingSend.EXPLORER, onClick = { onExplorer(sendTxid) }, style = ClearAirType.button)
                }
            }
            if (cancel != null) ClearAirTextAction(text = EvmPendingSend.CLOSE, onClick = onClose, style = ClearAirType.button)
        },
    ) {
        Hero(heading = view.heading, status = view.status)
        ToCard(view)
        view.note?.let { note ->
            NoteCard(
                glyph = if (note.mark == PendingNoteMark.CLOCK) ClearAirGlyph.CLOCK else ClearAirGlyph.INFO,
                text = note.text,
                modifier = Modifier.padding(top = 14.dp),
                textStyle = ClearAirType.body,
                vertical = 13.dp,
            )
        }
        ClearAirEyebrow(text = EvmPendingSend.eyebrow(view.attempts.size), top = 22.dp, bottom = 0.dp)
        AttemptsCard(attempts = view.attempts, onExplorer = onExplorer)
        Spacer(Modifier.size(20.dp))
    }
}

/**
 * Pending Send once a confirmed transaction already uses the send's nonce, before the history holds which one (#2764 T1): the send is no longer
 * pending, so the page shows no attempt as pending and offers no cancel. [nonce] is the send's nonce. Close leaves.
 */
@Composable
internal fun PendingNonceUsedPage(nonce: Long, onClose: () -> Unit, backLabel: String, onLock: () -> Unit) {
    SendOutcomePage(
        heading = EvmCancelCopy.USED_HEADING,
        body = EvmPendingSend.USED_BODY,
        notes = listOf("What Happened" to NonceUsed(nonce).message.orEmpty(), "What You Can Do" to EvmCancelCopy.USED_NEXT),
        detail = null,
        primary = EvmPendingSend.CLOSE,
        onPrimary = onClose,
        secondary = null,
        onSecondary = null,
        backLabel = backLabel,
        onBack = onClose,
        onLock = onLock,
    )
}

/** The hero: the send glyph in a sunk disc with the pending diamond at its corner, the heading, and the status line led by the diamond. */
@Composable
private fun Hero(heading: String, status: String) {
    val palette = LocalClearAirPalette.current
    Row(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(56.dp)) {
            Box(modifier = Modifier.size(56.dp).clip(CircleShape).background(palette.raised), contentAlignment = Alignment.Center) {
                ClearAirIcon(glyph = ClearAirGlyph.SEND, color = palette.ink, size = 22.dp)
            }
            Box(
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 1.dp, y = 2.dp).size(18.dp).rotate(45f).background(palette.background),
                contentAlignment = Alignment.Center,
            ) {
                Box(modifier = Modifier.size(10.dp).background(palette.spark))
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = heading, style = ClearAirType.titleL, color = palette.ink)
            Row(modifier = Modifier.padding(top = 2.dp), verticalAlignment = Alignment.Top) {
                Box(modifier = Modifier.padding(start = 2.dp, top = 8.dp, end = 7.dp).size(7.dp).rotate(45f).background(palette.spark))
                Text(text = status, style = ClearAirType.body, color = palette.ink2)
            }
        }
    }
}

/** The To card: an ink outline around its eyebrow, the recipient's monogram and name, the line under the name, and the full address in groups. */
@Composable
private fun ToCard(view: PendingSendView) {
    val palette = LocalClearAirPalette.current
    val shape = RoundedCornerShape(20.dp)
    val name = view.recipientName ?: EvmPendingSend.NOT_IN_BOOK
    Column(
        modifier = Modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(palette.sheet)
            .border(1.5.dp, palette.ink, shape)
            .padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 16.dp),
    ) {
        ClearAirEyebrow(text = "To", top = 0.dp, bottom = 0.dp)
        Row(modifier = Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Monogram(
                // The frames draw the first letter of "Not in address book", and the initials of a name.
                text = if (view.recipientName == null) name.take(1) else monogramOf(name, named = true),
                size = 36.dp,
                textStyle = ClearAirType.label.copy(fontFamily = ClearAirType.rowTitle.fontFamily, fontWeight = FontWeight.Bold),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = name, style = ClearAirType.rowTitle, color = palette.ink)
                view.recipientLine?.let { Text(text = it, style = ClearAirType.caption, color = palette.ink2) }
            }
        }
        ClearAirAddressGrid(address = view.recipient, modifier = Modifier.padding(top = 10.dp))
    }
}

/**
 * The attempts on a card, oldest first, each with the pending diamond, joined by a hairline: its number and kind, its fee, the time it was sent and its
 * transaction ID with the explorer arrow, the line that says what it waits for, and its status at its right.
 */
@Composable
private fun AttemptsCard(attempts: List<PendingAttemptRow>, onExplorer: ((String) -> Unit)?) {
    val palette = LocalClearAirPalette.current
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .padding(top = 8.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(palette.sheet)
            .border(1.dp, palette.hairline, shape)
            .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 6.dp),
    ) {
        attempts.forEachIndexed { index, attempt ->
            val last = index == attempts.lastIndex
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 61.dp)
                    .drawBehind {
                        if (!last) {
                            val x = 10.25.dp.toPx() + 0.75.dp.toPx()
                            drawLine(palette.hairline, Offset(x, 38.dp.toPx()), Offset(x, size.height + 10.dp.toPx()), strokeWidth = 1.5.dp.toPx())
                        }
                    }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(modifier = Modifier.padding(top = 2.dp).size(22.dp), contentAlignment = Alignment.Center) {
                    Box(modifier = Modifier.size(20.dp).rotate(45f).background(palette.spark.copy(alpha = 0.22f)))
                    Box(modifier = Modifier.size(10.dp).rotate(45f).background(palette.spark))
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f).padding(top = 2.5.dp)) {
                    Text(
                        text = buildAnnotatedString {
                            append(attempt.title)
                            attempt.kind?.let { withStyle(SpanStyle(color = palette.ink2)) { append(" · $it") } }
                        },
                        style = ClearAirType.rowTitle,
                        color = palette.ink,
                    )
                    Column(modifier = Modifier.padding(top = 3.5.dp)) {
                        Text(text = attempt.fee, style = ClearAirType.caption, color = palette.ink2)
                        // The transaction ID and its arrow stay together: they move under "Sent" when the line has no room for them, as the frames set them.
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(text = "Sent ${attempt.sent} ·", style = ClearAirType.caption, color = palette.ink2)
                            Row(
                                modifier = if (onExplorer != null) {
                                    Modifier.clickable(role = Role.Button) { onExplorer(attempt.txid) }
                                } else {
                                    Modifier
                                },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = attempt.shortTxid,
                                    style = ClearAirType.caption.copy(fontFamily = ClearAirType.time.fontFamily, fontWeight = FontWeight.Normal),
                                    color = palette.ink2,
                                    maxLines = 1,
                                )
                                if (onExplorer != null) {
                                    ClearAirIcon(glyph = ClearAirGlyph.SEND, color = palette.ink2, size = 13.dp, modifier = Modifier.padding(start = 4.dp))
                                }
                            }
                        }
                        Text(text = attempt.line, style = ClearAirType.caption, color = palette.ink)
                    }
                }
                Text(
                    text = attempt.tag,
                    style = ClearAirType.time,
                    color = palette.sparkText,
                    modifier = Modifier.padding(start = 14.dp, top = 3.dp),
                )
            }
        }
    }
}
