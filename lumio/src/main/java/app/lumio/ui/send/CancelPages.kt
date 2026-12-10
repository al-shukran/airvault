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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.lensly.app.isolated
import app.lensly.ui.components.groupAddress
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.ClearAirEyebrow
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirStatusMark
import app.lumio.ui.kit.ClearAirStepState
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.ClearAirTimeline
import app.lumio.ui.kit.ClearAirTimelineStep
import app.lumio.ui.kit.ClearAirTone

/** The steps of the cancel's bar (frames cancel-qr and cancel-scan): Lumio, Lensly signs, Lensly. The code and the scan are the middle one. */
internal const val CANCEL_STEPS = 3
internal const val CANCEL_STEP_SIGN = 1

/** The way out of every page of the cancel flow, so "Cancel" never means "leave this screen" (#2805). */
internal const val GO_BACK = "Go Back"

/** The words of the cancel's scan page (frame cancel-scan): the cancel is sent the moment the whole reply is read. */
internal const val CANCEL_SCAN_BODY = "Lumio sends the cancel the moment it reads the whole reply. There is nothing else to tap."

/**
 * What the review, the code and the sent page of an EVM cancel say (frames cancel-eth, cancel-usdc, cancel-qr, csent-eth), as text. [amount] is the send's
 * amount with its symbol, and [token] the symbol of the token it moves, null for the native coin [native]. [attempt] is the number of the send's attempt
 * shown, with its [sendMaxFee] and its fee cap per gas [sendGwei]. [recipient] is the send's recipient and [recipientName] its name, null when nothing
 * names it. [ownName] names the sending account and [ownLine] adds its place. [cancelFee] and [cancelGwei] are the cancel's, and [above] says its fee
 * cap per gas is above the send's. [signedAt] is the clock time at which Lensly signed the cancel with the send (#2806, frames presign-cancel and
 * presign-low), null for a cancel Lensly signs now; [blocksGwei] is what blocks take per gas now, set only when that is above the stored cancel's fee cap.
 */
internal class EvmCancelCopy(
    val amount: String,
    val token: String?,
    val native: String,
    val attempt: Int,
    val sendMaxFee: String,
    val sendGwei: String,
    val recipient: String,
    val recipientName: String?,
    val nonce: Long,
    val ownName: String,
    val ownLine: String,
    val cancelFee: String,
    val cancelGwei: String,
    val above: Boolean,
    val network: String,
    val signedAt: String? = null,
    val blocksGwei: String? = null,
) {
    /** The cancel Lensly signed with the send, which Lumio sends the moment the owner taps (#2806). */
    val presigned: Boolean get() = signedAt != null

    /** The stored cancel's fee is low now: the review offers a new cancel signed on Lensly first (frame presign-low). */
    val low: Boolean get() = presigned && blocksGwei != null

    val heading: String get() = "Cancel Your ${amount} Send?"
    /** The review's first line. It says the fee is higher only while the cancel's fee cap is above the send's, as [feeDetail] does. */
    val intro: String
        get() = "Lumio sends 0 ${native} to your own address with your send's nonce, ${nonce}" + (if (above) ", and a higher fee" else "") +
            ". Only one of the two can confirm."
    val eyebrow: String get() = "Your Send · Attempt ${attempt} · Pending"
    val sendFee: String get() = "Max fee ${sendMaxFee} · ${sendGwei} gwei"
    val sendTo: String get() = "To ${groupAddress(recipient)} · " + (recipientName?.let(::isolated) ?: "Not in address book")
    val cancelValue: String get() = "0 ${native}"
    val cancelTo: String get() = "To ${isolated(ownLine)}, your own address" + token?.let { ". No ${it} moves." }.orEmpty()
    val nonceValue: String get() = "Nonce ${nonce}"

    /** The fee's line. It names the send's fee as lower only while the cancel's fee cap is above it, so the line is true for every fee the sheet applies. */
    val feeDetail: String
        get() = if (presigned) "Set at ${signedAt}, when Lensly signed it" else "At most · ${cancelGwei} gwei" + if (above) ", above your send's ${sendGwei} gwei" else ""

    /** The line above the review's primary action: what happens when it is tapped. */
    val next: String
        get() = when {
            low -> LOW_NEXT
            presigned -> "Lensly signed this cancel with your send at ${signedAt}. Lumio sends it the moment you tap."
            else -> NEXT
        }
    val primary: String get() = if (low) SIGN_NEW else PRIMARY
    val lowBody: String
        get() = "Fees rose since ${signedAt}. Blocks take about ${blocksGwei} gwei now, above this cancel's ${cancelGwei} gwei, so it can wait too. " +
            "A new cancel signed on Lensly can pay more."
    val cancelWins: String get() = "Your ${amount} stays in ${isolated(ownName)}. You pay only the cancel's fee, at most ${cancelFee}."
    val sendWins: String get() = "The cancel is refused and costs nothing. The ${amount} reaches ${groupAddress(recipient)}."
    val lenslyShows: String get() = "Lensly shows: send 0 ${native} to ${isolated(ownName)}, nonce ${nonce}, max fee ${cancelFee}."
    val sentSummary: String get() = "If it confirms first, your ${amount} send to ${groupAddress(recipient)} can no longer confirm."
    val staysTitle: String get() = "${amount} Stays With You"

    companion object {
        const val TITLE = "Cancel Send"
        const val CANCEL_SENDS = "Cancel Sends"
        const val SAME_NONCE = "Same Nonce"
        const val NONCE_DETAIL = "The nonce of your send"
        const val FEE = "Fee"
        const val CHANGE_FEE = "Change Fee"
        const val NETWORK = "Network"
        const val CANCEL_FIRST = "If the Cancel Confirms First"
        const val SEND_FIRST = "If Your Send Confirms First"
        const val FACT = "The higher fee most likely wins, but your send can still confirm first."
        const val NEXT = "Lensly signs the cancel next. Lumio sends it the moment it reads Lensly's reply."
        const val PRIMARY = "Cancel This Send"
        const val LOW_TITLE = "This Cancel's Fee Is Low Now"
        const val LOW_NEXT = "Lensly signs a new cancel at today's fee."
        const val SIGN_NEW = "Sign a New Cancel on Lensly"
        const val SEND_SIGNED = "Send the Signed Cancel Now"
        const val USED_HEADING = "Your Send Is No Longer Pending"
        const val USED_BODY = "The cancel was not sent. Your send, or another transaction in its place, already confirmed, so nothing is left to cancel."
        const val USED_NEXT = "Check the account's activity to see which one confirmed before you send again."
        const val START_NEW = "Try Again opens a new cancel for Lensly to sign."
        const val QR_HEADING = "Show This Cancel to Lensly"
        const val SENT_HEADING = "Your Cancel Is on Its Way"
        const val CONFIRMING = "Only one can confirm: your send or this cancel."
        const val STAYS_DETAIL = "If the cancel confirms first"
        const val CLOSE_LINE = "You can close this screen. Lumio keeps watching and will tell you which one confirmed."
        const val PENDING_DETAIL = "Your send and the cancel, and which one confirms"

        /**
         * The failure page's heading and line when the network did not take the cancel (#2805, #3175): the send's "still in" line would name 0, and
         * the send itself may have confirmed meanwhile, so neither says that nothing left the account or that the send is still pending.
         */
        const val NOT_SENT_HEADING = "Your Cancel Was Not Sent"
        const val NOT_SENT = "The cancel changed nothing about your send."
    }
}

/**
 * The cancel review of a pending EVM send (frames cancel-eth, cancel-usdc): what the cancel sends, in which nonce, at what fee, and what happens if either
 * one confirms first. Every field is filled; only the fee changes, through [onChangeFee]. [onCancel] goes on to Lensly, and Go Back leaves. A [refusal]
 * shows under Change Fee and keeps Cancel This Send off (#3049).
 *
 * For the cancel Lensly signed with the send (frames presign-cancel and presign-low, #2806) the fee is fixed, so there is no Change Fee, and [onCancel]
 * sends it. When its fee is low now, a note says so, [onCancel] signs a new cancel on Lensly, and [onSendSigned] sends the stored one. [busy] keeps
 * every action off while it is being sent.
 */
@Composable
internal fun CancelReviewPage(
    copy: EvmCancelCopy,
    onCancel: () -> Unit,
    onChangeFee: () -> Unit,
    backLabel: String,
    offline: String?,
    onBack: () -> Unit,
    onLock: () -> Unit,
    refusal: String? = null,
    onSendSigned: () -> Unit = {},
    busy: Boolean = false,
) {
    val palette = LocalClearAirPalette.current
    SendPage(
        title = EvmCancelCopy.TITLE,
        backLabel = backLabel,
        offline = offline,
        onBack = onBack,
        onLock = onLock,
        bottomAction = {
            Text(
                text = copy.next,
                style = ClearAirType.small,
                color = palette.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 10.dp),
            )
            ClearAirPrimaryButton(text = copy.primary, onClick = onCancel, enabled = offline == null && refusal == null && !busy)
            if (copy.low) {
                // The frame sets 18 dp between the two actions, each padded 14 dp on either side of its label.
                FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(46.dp, Alignment.CenterHorizontally)) {
                    ClearAirTextAction(text = EvmCancelCopy.SEND_SIGNED, onClick = onSendSigned, enabled = offline == null && !busy)
                    ClearAirTextAction(text = GO_BACK, onClick = onBack, enabled = !busy)
                }
            } else {
                ClearAirTextAction(text = GO_BACK, onClick = onBack, enabled = !busy)
            }
        },
    ) {
        Text(text = copy.heading, style = ClearAirType.titleL, color = palette.ink)
        Text(text = copy.intro, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(top = 6.dp))
        Column(
            modifier = Modifier
                .padding(top = 14.dp)
                .fillMaxWidth()
                .clip(CARD)
                .background(palette.sheet)
                .border(1.dp, palette.hairline, CARD)
                .padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 16.dp),
        ) {
            ClearAirEyebrow(text = copy.eyebrow, top = 0.dp, bottom = 0.dp)
            Text(text = copy.amount, style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.padding(top = 8.dp))
            Text(text = copy.sendFee, style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 2.dp))
            Text(
                text = sentenceWithAddress(copy.sendTo, copy.recipient),
                style = ClearAirType.small,
                color = palette.ink2,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (copy.low) LowFeeNote(body = copy.lowBody)
        CancelFact(label = EvmCancelCopy.CANCEL_SENDS, value = copy.cancelValue, detail = copy.cancelTo)
        CancelFact(label = EvmCancelCopy.SAME_NONCE, value = copy.nonceValue, detail = EvmCancelCopy.NONCE_DETAIL)
        CancelFact(label = EvmCancelCopy.FEE, value = copy.cancelFee, detail = copy.feeDetail) {
            if (copy.presigned) return@CancelFact
            Text(
                text = EvmCancelCopy.CHANGE_FEE,
                style = ClearAirType.button.copy(textDecoration = TextDecoration.Underline),
                color = palette.ink,
                modifier = Modifier.padding(top = 4.dp).clickable(role = Role.Button, onClick = onChangeFee),
            )
            refusal?.let { ClearAirStatusMark(glyph = "!", text = it, tone = ClearAirTone.Failed, modifier = Modifier.padding(top = ClearAirSpacing.xs)) }
        }
        CancelFact(label = EvmCancelCopy.NETWORK, value = copy.network, detail = null, last = true, mono = false)
        CancelOutcomes(cancelWins = copy.cancelWins, sendWins = sentenceWithAddress(copy.sendWins, copy.recipient))
        Spacer(Modifier.height(20.dp))
    }
}

/**
 * The page of a cancel when a confirmed transaction already uses the send's nonce: nothing was sent, the send is no longer
 * pending, and nothing is left to cancel, so it offers no new cancel. [words] say what happened, and [fromName] names the sending account.
 */
@Composable
internal fun CancelNonceUsedPage(words: String, fromName: String, onDone: () -> Unit, backLabel: String, onLock: () -> Unit) {
    SendOutcomePage(
        heading = EvmCancelCopy.USED_HEADING,
        body = EvmCancelCopy.USED_BODY,
        notes = listOf("What Happened" to words, "What You Can Do" to EvmCancelCopy.USED_NEXT),
        detail = null,
        primary = "Back to ${isolated(fromName)}",
        onPrimary = onDone,
        secondary = null,
        onSecondary = null,
        backLabel = backLabel,
        onBack = onDone,
        onLock = onLock,
    )
}

/** The note of a stored cancel whose fee is low now (frame presign-low): a clock in the spark colour, its title, and [body]. */
@Composable
private fun LowFeeNote(body: String) {
    val palette = LocalClearAirPalette.current
    Row(
        modifier = Modifier
            .padding(top = 14.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.raised)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ClearAirIcon(glyph = ClearAirGlyph.CLOCK, color = palette.spark, size = 18.dp, modifier = Modifier.padding(top = 1.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = EvmCancelCopy.LOW_TITLE, style = ClearAirType.rowTitle, color = palette.ink, modifier = Modifier.padding(bottom = 3.dp))
            Text(text = body, style = ClearAirType.body, color = palette.ink)
        }
    }
}

/** One fact of the cancel review: its [label] at the start, and its [value] with a [detail] under it at the end, then a hairline unless it is [last]. */
@Composable
private fun CancelFact(label: String, value: String, detail: String?, last: Boolean = false, mono: Boolean = true, extra: @Composable () -> Unit = {}) {
    val palette = LocalClearAirPalette.current
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(text = label, style = ClearAirType.body, color = palette.ink2)
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text(text = value, style = if (mono) ClearAirType.rowValue else ClearAirType.rowTitle, color = palette.ink, textAlign = TextAlign.End)
                detail?.let {
                    Text(text = it, style = ClearAirType.caption, color = palette.ink2, textAlign = TextAlign.End, modifier = Modifier.padding(top = 1.dp))
                }
                extra()
            }
        }
        if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(palette.hairline))
    }
}

/** The two outcomes of a cancel, each with its mark, and the fact line on which one most likely wins. */
@Composable
private fun CancelOutcomes(cancelWins: String, sendWins: AnnotatedString) {
    val palette = LocalClearAirPalette.current
    Column(
        modifier = Modifier
            .padding(top = 16.dp)
            .fillMaxWidth()
            .clip(CARD)
            .background(palette.sheet)
            .border(1.dp, palette.hairline, CARD)
            .padding(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 14.dp),
    ) {
        CancelOutcome(title = EvmCancelCopy.CANCEL_FIRST, body = AnnotatedString(cancelWins), wanted = true)
        Box(Modifier.fillMaxWidth().height(1.dp).background(palette.hairline))
        CancelOutcome(title = EvmCancelCopy.SEND_FIRST, body = sendWins, wanted = false)
        Text(
            text = EvmCancelCopy.FACT,
            style = ClearAirType.small,
            color = palette.ink,
            modifier = Modifier
                .padding(top = 4.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(palette.raised)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

/** One outcome: a gain disc with a check when [wanted], else a rose ring with a cross, as the timeline marks a wanted and an unwanted outcome. */
@Composable
private fun CancelOutcome(title: String, body: AnnotatedString, wanted: Boolean) {
    val palette = LocalClearAirPalette.current
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val mark = Modifier.padding(top = 1.dp).size(22.dp)
        Box(
            modifier = if (wanted) mark.clip(CircleShape).background(palette.gain) else mark.border(1.5.dp, palette.rose, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (wanted) {
                ClearAirIcon(glyph = ClearAirGlyph.CHECK, color = palette.background, size = 13.dp, stroke = 2.6f)
            } else {
                ClearAirIcon(glyph = ClearAirGlyph.CLOSE, color = palette.rose, size = 11.dp, stroke = 2.4f)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = ClearAirType.rowTitle, color = palette.ink)
            Text(text = body, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/**
 * Your Cancel Is on Its Way (frame csent-eth): the cancel's steps, with the send still able to confirm first, and the Pending Send row, which takes no
 * action until the Pending Send screen is built (#2764). [signedAtMs] and [sentAtMs] are the clock times of the first two steps. Done leaves; the
 * explorer link is offered when the chain has one.
 */
@Composable
internal fun CancelSentPage(
    copy: EvmCancelCopy,
    signedAtMs: Long,
    sentAtMs: Long,
    explorerLabel: String?,
    onExplorer: () -> Unit,
    onDone: () -> Unit,
    backLabel: String,
    onLock: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    SendPage(
        title = "",
        backLabel = backLabel,
        offline = null,
        close = true,
        onBack = onDone,
        onLock = onLock,
        bottomAction = {
            ClearAirPrimaryButton(text = "Done", onClick = onDone)
            explorerLabel?.let { ClearAirTextAction(text = it, onClick = onExplorer) }
        },
    ) {
        TransferMark(arrived = false, glyph = ClearAirGlyph.CLOSE, size = 66.dp, modifier = Modifier.padding(top = ClearAirSpacing.xs).align(Alignment.CenterHorizontally))
        SendHeading(text = EvmCancelCopy.SENT_HEADING, top = 18.dp, bottom = 0.dp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Text(
            text = sentenceWithAddress(copy.sentSummary, copy.recipient),
            style = ClearAirType.small,
            color = palette.ink2,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 7.dp, end = 4.dp),
        )
        Spacer(Modifier.height(18.dp))
        ClearAirTimeline(
            steps = listOf(
                ClearAirTimelineStep("Signed on Lensly", "Your keys never left it", ClearAirStepState.Done, clockOf(signedAtMs)),
                ClearAirTimelineStep("Sent to ${copy.network}", "The network accepted it", ClearAirStepState.Done, clockOf(sentAtMs)),
                ClearAirTimelineStep("Confirming", EvmCancelCopy.CONFIRMING, ClearAirStepState.Now, time = "now"),
                ClearAirTimelineStep(copy.staysTitle, EvmCancelCopy.STAYS_DETAIL, ClearAirStepState.Todo),
            ),
        )
        Text(
            text = EvmCancelCopy.CLOSE_LINE,
            style = ClearAirType.small,
            color = palette.ink2,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 14.dp, end = 4.dp),
        )
        Row(
            modifier = Modifier
                .padding(top = 16.dp)
                .fillMaxWidth()
                .clip(CARD)
                .background(palette.raised)
                .padding(start = 18.dp, top = 14.dp, end = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "Pending Send", style = ClearAirType.rowTitle, color = palette.ink)
                Text(text = EvmCancelCopy.PENDING_DETAIL, style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 2.dp))
            }
            ClearAirIcon(glyph = ClearAirGlyph.CHEVRON, color = palette.ink2, size = 16.dp)
        }
        Spacer(Modifier.height(20.dp))
    }
}

private val CARD = RoundedCornerShape(20.dp)
