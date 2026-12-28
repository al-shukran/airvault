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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.pressOutset
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.evm.NonceUsed
import app.lumio.home.Masking
import app.lumio.transactions.AttemptMark
import app.lumio.transactions.EvmPendingSend
import app.lumio.transactions.PendingAttemptRow
import app.lumio.transactions.PendingNote
import app.lumio.transactions.PendingNoteMark
import app.lumio.transactions.PendingOutcome
import app.lumio.transactions.PendingSendView
import app.lumio.ui.kit.ClearAirAddressGrid
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.LocalFiat
import app.lumio.ui.kit.NoteCard
import app.lumio.ui.kit.rememberCopyAction
import app.lumio.ui.transactions.Monogram
import app.lumio.ui.transactions.monogramOf

/** The test tag of an attempt's transaction ID, which opens the attempt on the explorer. */
const val PENDING_ATTEMPT_TXID_TAG = "pending-attempt-txid"

/**
 * Pending Send (#2764; frames pend-eth, pend-usdc, cancelling-eth): the send that is not confirmed, where it goes, a note, and every attempt of it,
 * oldest first. While no cancel is out the primary action is Cancel This Send ([onCancel]; null when the chain has no cancel), with View on Explorer
 * and Close under it; once a cancel is out Close is the primary action. [onExplorer] opens the explorer page of a transaction ID, and null hides every
 * explorer link, on a chain with no explorer on file.
 *
 * Once an attempt is in a block (#2764 T2), the page shows the [PendingSendView.outcome]: a confirmed cancel leads with Close and offers the explorer
 * (frame cancelled-eth); a send that confirmed before its cancel leads with Copy Transaction ID, with View on Explorer and Close side by side (late-eth).
 * The explorer and the copy then take the attempt in the block. [shown] is false while the wallet hides its amounts, which masks the dollar value.
 *
 * While no provider sees the send ([PendingSendView.gone], #3379), Send Again ([onSendAgain]; null when the send's bytes are not held) leads, and
 * Cancel This Send stays offered with a cancel out, since a new cancel pays above every attempt at the nonce.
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
    shown: Boolean = true,
    onReplace: (() -> Unit)? = null,
    onSendAgain: (() -> Unit)? = null,
) {
    val sendTxid = view.outcomeTxid ?: view.sendTxid
    val copy = rememberCopyAction(value = sendTxid, label = "Transaction ID")
    val fiat = view.usd?.let { Masking.amount(LocalFiat.current.amount(it), hidden = !shown) }
    SendPage(
        title = view.title,
        backLabel = backLabel,
        offline = null,
        onBack = onBack,
        onLock = onLock,
        bottomAction = {
            if (view.outcome == PendingOutcome.LATE) {
                ClearAirPrimaryButton(
                    text = if (copy.copied) "Copied ✓" else EvmPendingSend.COPY_TXID,
                    onClick = copy.copy,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Row(modifier = Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally)) {
                    if (onExplorer != null) ClearAirTextAction(text = EvmPendingSend.EXPLORER, onClick = { onExplorer(sendTxid) }, style = ClearAirType.button)
                    ClearAirTextAction(text = EvmPendingSend.CLOSE, onClick = onClose, style = ClearAirType.button)
                }
            } else {
                val cancel = onCancel?.takeIf { (!view.cancelling || view.gone) && view.outcome == null }
                val replace = onReplace?.takeIf { view.outcome == null }
                val again = onSendAgain?.takeIf { view.gone && view.outcome == null }
                when {
                    again != null -> ClearAirPrimaryButton(text = EvmPendingSend.SEND_AGAIN, onClick = again)
                    cancel != null -> ClearAirPrimaryButton(text = EvmPendingSend.CANCEL, onClick = cancel)
                    else -> ClearAirPrimaryButton(text = EvmPendingSend.CLOSE, onClick = onClose)
                }
                // The frames set the text actions on one row that wraps, 18 dp apart, each padded 14 dp on either side of its label, across the whole
                // width of the screen, past the footer's gutters (pend-eth, cancelling-eth).
                FlowRow(
                    modifier = Modifier.padding(top = 2.dp).acrossGutters(ClearAirSpacing.gutter),
                    horizontalArrangement = Arrangement.spacedBy(46.dp, Alignment.CenterHorizontally),
                ) {
                    if (again != null && cancel != null) ClearAirTextAction(text = EvmPendingSend.CANCEL, onClick = cancel, style = ClearAirType.button)
                    if (replace != null) ClearAirTextAction(text = EvmPendingSend.REPLACE, onClick = replace, style = ClearAirType.button)
                    if (onExplorer != null) ClearAirTextAction(text = EvmPendingSend.EXPLORER, onClick = { onExplorer(sendTxid) }, style = ClearAirType.button)
                    if (again != null || cancel != null) ClearAirTextAction(text = EvmPendingSend.CLOSE, onClick = onClose, style = ClearAirType.button)
                }
            }
        },
    ) {
        Hero(heading = view.heading, status = listOfNotNull(view.status, fiat).joinToString(" · "), outcome = view.outcome)
        ToCard(view)
        view.note?.let { note ->
            NoteCard(
                glyph = if (note.mark == PendingNoteMark.CLOCK) ClearAirGlyph.CLOCK else ClearAirGlyph.INFO,
                text = note.text,
                shown = sentenceWithAddress(note.text, note.ownAddress.orEmpty()),
                modifier = Modifier.padding(top = 14.dp),
                textStyle = ClearAirType.body,
                vertical = 13.dp,
            )
        }
        view.notes.forEach { OutcomeNote(note = it, recipient = view.recipient) }
        ClearAirEyebrow(text = EvmPendingSend.eyebrow(view.attempts.size), top = 22.dp, bottom = 0.dp)
        AttemptsCard(attempts = view.attempts, onExplorer = onExplorer)
        Spacer(Modifier.size(20.dp))
    }
}

/** This element measured [gutter] wider on either side than its slot, and centred on it, so it spans the screen's width inside a padded footer. */
private fun Modifier.acrossGutters(gutter: Dp): Modifier = layout { measurable, constraints ->
    val extra = (gutter * 2).roundToPx()
    val width = constraints.maxWidth + extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

/**
 * Pending Send once a confirmed transaction already uses the send's nonce, before the history holds which one (#2764 T1): the send is no longer
 * pending, so the page shows no attempt as pending and offers no cancel. [nonce] is the send's nonce. Close leaves.
 */
@Composable
internal fun PendingNonceUsedPage(nonce: Long, onClose: () -> Unit, backLabel: String, onLock: () -> Unit) =
    PendingNoLongerPage(whatHappened = NonceUsed(nonce).message.orEmpty(), onClose = onClose, backLabel = backLabel, onLock = onLock)

/**
 * Pending Send once an attempt of the send is known to have confirmed, before the history holds which one: the send is no longer pending, so the page
 * shows no attempt as pending and offers no cancel. [whatHappened] says how Lumio knows. Close leaves. An Algorand send whose last valid round has passed
 * with no attempt known to have confirmed passes its own [body] and [whatYouCanDo] (#2764 T6).
 */
@Composable
internal fun PendingNoLongerPage(
    whatHappened: String,
    onClose: () -> Unit,
    backLabel: String,
    onLock: () -> Unit,
    body: String = EvmPendingSend.USED_BODY,
    whatYouCanDo: String = EvmCancelCopy.USED_NEXT,
) {
    SendOutcomePage(
        heading = EvmCancelCopy.USED_HEADING,
        body = body,
        notes = listOf("What Happened" to whatHappened, "What You Can Do" to whatYouCanDo),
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
private fun Hero(heading: String, status: String, outcome: PendingOutcome?) {
    val palette = LocalClearAirPalette.current
    Row(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (outcome != null) {
            // An outcome's check takes the outcome's colour: gain for a cancel that confirmed, rose for a send that confirmed first (frames cancelled-eth, late-eth).
            Box(modifier = Modifier.size(56.dp).clip(CircleShape).background(palette.raised), contentAlignment = Alignment.Center) {
                ClearAirIcon(glyph = ClearAirGlyph.CHECK, color = if (outcome == PendingOutcome.CANCELLED) palette.gain else palette.rose, size = 22.dp)
            }
        } else Box(modifier = Modifier.size(56.dp)) {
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
                if (outcome == null) Box(modifier = Modifier.padding(start = 2.dp, top = 8.dp, end = 7.dp).size(7.dp).rotate(45f).background(palette.spark))
                Text(text = status, style = ClearAirType.body, color = palette.ink2)
            }
        }
    }
}

/** The To card: an ink outline around its eyebrow, the recipient's monogram and name, the line under the name, and the full address in groups. */
@Composable
private fun ToCard(view: PendingSendView) = RecipientCard(
    eyebrow = if (view.outcome == PendingOutcome.CANCELLED) EvmPendingSend.WAS_GOING_TO else EvmPendingSend.TO,
    recipient = view.recipient,
    recipientName = view.recipientName,
    recipientLine = view.recipientLine,
)

/**
 * The card of a send's [recipient] under [eyebrow]: its monogram, its [recipientName] (else "Not in address book") with [recipientLine] under it, and the
 * address in groups; [below] adds lines under the address (Pending Send, Replace Send).
 */
@Composable
internal fun RecipientCard(
    eyebrow: String,
    recipient: String,
    recipientName: String?,
    recipientLine: String?,
    modifier: Modifier = Modifier.padding(top = 10.dp),
    below: @Composable () -> Unit = {},
) {
    val palette = LocalClearAirPalette.current
    val shape = RoundedCornerShape(20.dp)
    val name = recipientName ?: EvmPendingSend.NOT_IN_BOOK
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.sheet)
            .border(1.5.dp, palette.ink, shape)
            .padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 16.dp),
    ) {
        ClearAirEyebrow(text = eyebrow, top = 0.dp, bottom = 0.dp)
        Row(modifier = Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Monogram(
                // The frames draw the first letter of "Not in address book", and the initials of a name.
                text = if (recipientName == null) name.take(1) else monogramOf(name, named = true),
                size = 36.dp,
                textStyle = ClearAirType.label.copy(fontFamily = ClearAirType.rowTitle.fontFamily, fontWeight = FontWeight.Bold),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = name, style = ClearAirType.rowTitle, color = palette.ink)
                recipientLine?.let { Text(text = it, style = ClearAirType.caption, color = palette.ink2) }
            }
        }
        ClearAirAddressGrid(address = recipient, modifier = Modifier.padding(top = 10.dp))
        below()
    }
}

/**
 * The attempts on a card, oldest first, each with the pending diamond, joined by a hairline: its number and kind, its fee, the time it was sent and its
 * transaction ID with the explorer arrow, the line that says what it waits for, and its status at its right.
 */
@Composable
internal fun AttemptsCard(attempts: List<PendingAttemptRow>, onExplorer: ((String) -> Unit)?) {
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
                            val won = attempt.mark == AttemptMark.WON_WANTED || attempt.mark == AttemptMark.WON_UNWANTED
                            drawLine(if (won) palette.ink else palette.hairline, Offset(x, 38.dp.toPx()), Offset(x, size.height + 10.dp.toPx()), strokeWidth = 1.5.dp.toPx())
                        }
                    }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                AttemptMarkOf(attempt.mark)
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
                                    Modifier.pressOutset(Modifier.clickable(role = Role.Button) { onExplorer(attempt.txid) }, vertical = 16.dp)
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
                        val ended = attempt.mark == AttemptMark.ENDED || attempt.mark == AttemptMark.ENDED_UNWANTED
                        Text(text = attempt.line, style = ClearAirType.caption, color = if (ended) palette.ink2 else palette.ink)
                    }
                }
                Text(
                    text = attempt.tag,
                    style = ClearAirType.time,
                    color = when (attempt.mark) {
                        AttemptMark.PENDING -> palette.sparkText
                        AttemptMark.WON_WANTED -> palette.gain
                        AttemptMark.WON_UNWANTED, AttemptMark.ENDED_UNWANTED -> palette.rose
                        AttemptMark.ENDED -> palette.ink3
                    },
                    modifier = Modifier.padding(start = 14.dp, top = 3.dp),
                )
            }
        }
    }
}

/**
 * The mark of an attempt: the pending diamond; a filled disc with a check for the attempt in a block, gain when it is the outcome the user wanted and
 * rose when not; a ring with a cross for one that can no longer confirm, quiet ink3, or rose when it is the outcome the user did not want.
 */
@Composable
private fun AttemptMarkOf(mark: AttemptMark) {
    val palette = LocalClearAirPalette.current
    val box = Modifier.padding(top = 2.dp).size(22.dp)
    when (mark) {
        AttemptMark.PENDING -> Box(modifier = box, contentAlignment = Alignment.Center) {
            Box(modifier = Modifier.size(20.dp).rotate(45f).background(palette.spark.copy(alpha = 0.22f)))
            Box(modifier = Modifier.size(10.dp).rotate(45f).background(palette.spark))
        }
        AttemptMark.WON_WANTED, AttemptMark.WON_UNWANTED -> Box(
            modifier = box.clip(CircleShape).background(if (mark == AttemptMark.WON_WANTED) palette.gain else palette.rose),
            contentAlignment = Alignment.Center,
        ) {
            ClearAirIcon(glyph = ClearAirGlyph.CHECK, color = palette.background, size = 13.dp, stroke = 2.6f)
        }
        AttemptMark.ENDED, AttemptMark.ENDED_UNWANTED -> {
            val color = if (mark == AttemptMark.ENDED) palette.ink3 else palette.rose
            Box(modifier = box.border(1.5.dp, color, CircleShape), contentAlignment = Alignment.Center) {
                ClearAirIcon(glyph = ClearAirGlyph.CLOSE, color = color, size = 11.dp, stroke = 2.4f)
            }
        }
    }
}

/**
 * A note of an outcome (frames cancelled-eth, late-eth): its mark in the outcome's colour, its title when it has one, and its text, with the
 * [recipient]'s address set in the mono face where the text names it.
 */
@Composable
internal fun OutcomeNote(note: PendingNote, recipient: String) {
    val palette = LocalClearAirPalette.current
    val (glyph, color) = when (note.mark) {
        PendingNoteMark.CONFIRMED -> ClearAirGlyph.CHECK to palette.gain
        PendingNoteMark.TOO_LATE -> ClearAirGlyph.INFO to palette.rose
        PendingNoteMark.HAND -> ClearAirGlyph.HAND to palette.ink2
        PendingNoteMark.CLOCK -> ClearAirGlyph.CLOCK to palette.ink2
        PendingNoteMark.INFO -> ClearAirGlyph.INFO to palette.ink2
    }
    Row(
        modifier = Modifier
            .padding(top = 14.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.raised)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.Top,
    ) {
        ClearAirIcon(glyph = glyph, color = color, size = 18.dp, modifier = Modifier.padding(top = 1.dp))
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            note.title?.let { Text(text = it, style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.padding(bottom = 3.dp)) }
            Text(text = sentenceWithAddress(note.text, recipient, note.ownAddress.orEmpty()), style = ClearAirType.body, color = palette.ink)
        }
    }
}
