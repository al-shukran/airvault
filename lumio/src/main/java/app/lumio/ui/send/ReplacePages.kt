package app.lumio.ui.send

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.lensly.ui.components.pressOutset
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.transactions.EvmPendingSend
import app.lumio.transactions.EvmReplace
import app.lumio.transactions.PendingNote
import app.lumio.transactions.PendingNoteMark
import app.lumio.transactions.ReplaceView
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirStatusMark
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.ClearAirTone

/**
 * Replace Send of a pending EVM send (#2764 T3, frame redit-eth): the recipient, the amount and the fee, each prefilled from the send and each with a way
 * to change it, the nonce the replacement keeps, and the attempts already sent. [onReview] opens the review once [canReview]; Go Back leaves. A chain
 * with no fee sheet (Algorand, #2797) passes no [onChangeFee], and the fee then shows no Change.
 * [onExplorer] opens an attempt's transaction ID on the explorer, null on a chain with no explorer on file. A [notice] says why the replacement cannot be
 * prepared.
 */
@Composable
internal fun ReplaceEditPage(
    view: ReplaceView,
    onChangeRecipient: () -> Unit,
    onChangeAmount: () -> Unit,
    onChangeFee: (() -> Unit)?,
    onReview: () -> Unit,
    canReview: Boolean,
    onExplorer: ((String) -> Unit)?,
    backLabel: String,
    offline: String?,
    onBack: () -> Unit,
    onLock: () -> Unit,
    notice: String? = null,
    overlayOpen: Boolean = false,
) {
    val palette = LocalClearAirPalette.current
    SendPage(
        title = EvmReplace.TITLE,
        overlayOpen = overlayOpen,
        backLabel = backLabel,
        offline = offline,
        onBack = onBack,
        onLock = onLock,
        bottomAction = {
            ClearAirPrimaryButton(text = EvmReplace.REVIEW, onClick = onReview, enabled = canReview && offline == null)
            Box(modifier = Modifier.padding(top = 2.dp)) { ClearAirTextAction(text = GO_BACK, onClick = onBack, style = ClearAirType.button) }
        },
    ) {
        Text(text = view.heading, style = ClearAirType.titleL, color = palette.ink)
        view.intro?.let { Text(text = it, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(top = 6.dp)) }
        RecipientCard(
            eyebrow = EvmPendingSend.TO,
            recipient = view.recipient,
            recipientName = view.recipientName,
            recipientLine = view.recipientLine,
            modifier = Modifier.padding(top = 14.dp),
        )
        Box(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.CenterEnd) {
            ChangeLink(text = EvmReplace.CHANGE_RECIPIENT, onClick = onChangeRecipient, modifier = Modifier)
        }
        CancelFact(label = EvmReplace.AMOUNT, value = view.amount, detail = view.amountDetail) { ChangeLink(EvmReplace.CHANGE, onChangeAmount) }
        CancelFact(label = EvmReplace.FEE, value = view.fee, detail = view.feeDetail) {
            onChangeFee?.let { ChangeLink(EvmReplace.CHANGE, it) }
            notice?.let { ClearAirStatusMark(glyph = "!", text = it, tone = ClearAirTone.Failed, modifier = Modifier.padding(top = ClearAirSpacing.xs)) }
        }
        CancelFact(label = view.slotLabel, value = view.nonce, detail = view.nonceDetail, last = true)
        AlreadySent(view, onExplorer)
    }
}

/**
 * The review of a replacement (#2764 T3, frame rreview-eth): [heading] names what it sends and to whom; the recipient, with the address the attempt it
 * replaces goes to when that differs; the amount, the most the fee can be, the nonce and the network; the note on which one confirms; the [warnings] and
 * [confirms] the send review shows for the same send; and the attempts already sent. [onShow] goes on to Lensly once [canShow] and every confirm is ticked
 * (#3591); Go Back leaves. [next]
 * says what Lensly shows next (a Solana token replacement shows the recipient's token account, #3280).
 */
@Composable
internal fun ReplaceReviewPage(
    view: ReplaceView,
    heading: AnnotatedString,
    warnings: List<String>,
    confirms: List<SendConfirm>,
    canShow: Boolean,
    onShow: () -> Unit,
    onExplorer: ((String) -> Unit)?,
    backLabel: String,
    offline: String?,
    onBack: () -> Unit,
    onLock: () -> Unit,
    notice: String? = null,
    next: String = EvmReplace.NEXT,
) {
    val palette = LocalClearAirPalette.current
    val waitsFor = confirms.firstOrNull { !it.ticked }
    SendPage(
        title = EvmReplace.REVIEW_TITLE,
        backLabel = backLabel,
        offline = offline,
        onBack = onBack,
        onLock = onLock,
        bottomAction = {
            Text(
                text = next,
                style = ClearAirType.small,
                color = palette.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 10.dp),
            )
            ClearAirPrimaryButton(text = EvmReplace.SHOW, onClick = onShow, enabled = canShow && waitsFor == null && offline == null)
            Box(modifier = Modifier.padding(top = 2.dp)) { ClearAirTextAction(text = GO_BACK, onClick = onBack, style = ClearAirType.button) }
        },
    ) {
        Text(text = heading, style = ClearAirType.titleL, color = palette.ink)
        RecipientCard(
            eyebrow = EvmPendingSend.TO,
            recipient = view.recipient,
            recipientName = view.recipientName,
            recipientLine = view.recipientLine,
            modifier = Modifier.padding(top = 14.dp),
        ) {
            val line = view.changedLine
            val to = view.changedTo
            if (line != null && to != null) {
                Text(text = sentenceWithAddress(line, to), style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 10.dp))
            }
        }
        CancelFact(label = EvmReplace.AMOUNT, value = view.amount, detail = view.amountDetail)
        view.baseUnits?.let { CancelFact(label = EvmReplace.BASE_UNITS, value = it, detail = null) }
        view.tokenRows.forEach { CancelFact(label = it.label, value = it.value, detail = null, mono = it.mono) }
        CancelFact(label = EvmReplace.FEE, value = view.fee, detail = view.feeDetail)
        CancelFact(label = view.slotLabel, value = view.nonce, detail = view.nonceDetail)
        CancelFact(label = EvmReplace.NETWORK, value = view.network.orEmpty(), detail = null, last = true, mono = false)
        view.note?.let { OutcomeNote(note = PendingNote(PendingNoteMark.INFO, it), recipient = view.noteAddress.orEmpty()) }
        warnings.forEach { warning ->
            Spacer(Modifier.size(ClearAirSpacing.xs))
            ClearAirStatusMark(glyph = "!", text = warning, tone = ClearAirTone.Pending)
        }
        confirms.forEach { SendConfirmRow(it) }
        notice?.let {
            Spacer(Modifier.size(ClearAirSpacing.sm))
            ClearAirStatusMark(glyph = "!", text = it, tone = ClearAirTone.Failed)
        }
        AlreadySent(view, onExplorer)
    }
}

/** The attempts already sent, under their eyebrow, as Pending Send lists them. */
@Composable
private fun AlreadySent(view: ReplaceView, onExplorer: ((String) -> Unit)?) {
    ClearAirEyebrow(text = EvmReplace.eyebrow(view.attempts.size), top = 22.dp, bottom = 0.dp)
    AttemptsCard(attempts = view.attempts, onExplorer = onExplorer)
    Spacer(Modifier.size(20.dp))
}

/** An underlined text action in ink, as Change Fee on the cancel review. */
@Composable
private fun ChangeLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier.padding(top = 4.dp)) {
    Text(
        text = text,
        style = ClearAirType.button.copy(textDecoration = TextDecoration.Underline),
        color = LocalClearAirPalette.current.ink,
        modifier = modifier.pressOutset(Modifier.clickable(role = Role.Button, onClick = onClick), vertical = 16.dp),
    )
}
