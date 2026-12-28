package app.lumio.ui.approvals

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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.airvault.chains.evm.signer.ContractCall
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.approvals.RevokeCopy
import app.lumio.approvals.RevokeReview
import app.lumio.approvals.RevokeState
import app.lumio.approvals.SpenderSource
import app.lumio.evm.PreparedSend
import app.lumio.send.SubmitState
import app.lumio.ui.kit.ClearAirDisc
import app.lumio.ui.kit.ClearAirGlyph
import app.lumio.ui.kit.ClearAirIcon
import app.lumio.ui.kit.ClearAirPrimaryButton
import app.lumio.ui.kit.ClearAirStatusMark
import app.lumio.ui.kit.ClearAirStepState
import app.lumio.ui.kit.ClearAirStepTone
import app.lumio.ui.kit.ClearAirTextAction
import app.lumio.ui.kit.ClearAirTimeline
import app.lumio.ui.kit.ClearAirTimelineStep
import app.lumio.ui.kit.ClearAirTone
import app.lumio.ui.kit.addressLineText
import app.lumio.ui.send.AddressGrid
import app.lumio.EVM_SENT_TIMING
import app.lumio.ui.send.SendConfirm
import app.lumio.ui.send.SendConfirmRow
import app.lumio.ui.send.SendHeading
import app.lumio.ui.send.SendOutcomePage
import app.lumio.ui.send.SendPage
import app.lumio.ui.send.TransferMark
import app.lumio.ui.send.clockOf
import app.lumio.ui.send.monoStyle
import app.lumio.ui.send.sentenceWithAddress
import androidx.compose.ui.unit.TextUnit
import java.math.BigInteger

/**
 * The review of a revoke (frame t-revoke) and the states in which it was not built (rv-readfail, rv-estimate, rv-nofunds): a note that says why on
 * top, the spender card, and the Token, Network, From, Allowance and Max Fee rows. Only a built revoke whose fee the account holds offers Show to Lensly
 * ([onShow]); every other state offers Try Again ([onTryAgain]), which reads the network again. [notice] says a sign request could not be made.
 */
@Composable
internal fun RevokeReviewPage(
    copy: RevokeCopy,
    review: RevokeReview,
    onShow: () -> Unit,
    onTryAgain: () -> Unit,
    onCancel: () -> Unit,
    backLabel: String,
    offline: String?,
    onLock: () -> Unit,
    overlayOpen: Boolean = false,
    notice: String? = null,
    /** The send with the owner's fee and nonce edits, shown in Max Fee; null when the review is not Ready. */
    current: PreparedSend? = null,
    /** Opens the fee sheet from the Max Fee row. */
    onFee: () -> Unit = {},
    /** The warning and tick rows above Show to Lensly: the own pending check and the large fee. */
    confirms: List<SendConfirm> = emptyList(),
    /** False until the ticks the confirms ask for are given. */
    canShow: Boolean = true,
    /** The warnings of the fee sheet for [current]: a nonce of a pending transaction, a nonce above the pending count, a far higher fee. */
    warnings: List<String> = emptyList(),
) {
    val palette = LocalClearAirPalette.current
    val ready = review as? RevokeReview.Ready
    val send = ready?.send ?: (review as? RevokeReview.NoFunds)?.send
    val allowance = when (review) {
        is RevokeReview.Ready -> review.allowance
        is RevokeReview.NoFunds -> review.allowance
        is RevokeReview.NoEstimate -> review.allowance
        is RevokeReview.ReadFailed -> review.allowance
        RevokeReview.Zero -> BigInteger.ZERO
    }
    SendPage(
        title = RevokeCopy.TITLE,
        backLabel = backLabel,
        offline = offline,
        onBack = onCancel,
        onLock = onLock,
        overlayOpen = overlayOpen,
        bottomAction = {
            if (ready != null) {
                Text(
                    text = copy.next,
                    style = ClearAirType.small,
                    color = palette.ink2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 10.dp),
                )
                ClearAirPrimaryButton(text = RevokeCopy.SHOW, onClick = onShow, enabled = offline == null && canShow)
                // The hint of the first unticked box, under Show to Lensly, as on a send's review.
                confirms.firstOrNull { !it.ticked }?.let { waits ->
                    Text(
                        text = waits.hint,
                        style = ClearAirType.small,
                        color = palette.ink2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = ClearAirSpacing.xs),
                    )
                }
            } else {
                ClearAirPrimaryButton(text = RevokeCopy.TRY_AGAIN, onClick = onTryAgain)
            }
            ClearAirTextAction(text = RevokeCopy.CANCEL, onClick = onCancel)
        },
    ) {
        when (review) {
            is RevokeReview.Ready, RevokeReview.Zero -> Text(text = copy.heading, style = ClearAirType.titleL, color = palette.ink, modifier = Modifier.padding(top = 2.dp))
            is RevokeReview.ReadFailed -> ApprovalsNote(RevokeCopy.READ_FAILED_TITLE, copy.readFailedBody, action = null, inset = 0.dp)
            is RevokeReview.NoEstimate -> ApprovalsNote(RevokeCopy.NO_ESTIMATE_TITLE, copy.noEstimateBody(review.words), action = null, inset = 0.dp)
            is RevokeReview.NoFunds -> ApprovalsNote(copy.noFundsTitle, copy.noFundsBody(review.send), action = null, inset = 0.dp)
        }
        SpenderCard(copy, modifier = Modifier.padding(top = if (ready != null) 14.dp else 0.dp))
        RevokeFact(RevokeCopy.TOKEN, copy.tokenValue, copy.tokenName, mono = true)
        copy.contractValue?.let { RevokeFact(RevokeCopy.CONTRACT, it, null, mono = true) }
        RevokeFact(RevokeCopy.NETWORK, copy.networkValue, null)
        RevokeFact(RevokeCopy.FROM, copy.fromTitle, copy.fromDetail, detailAddress = copy.owner)
        allowance?.let {
            val before = copy.allowanceValue(it)
            RevokeFact(
                copy.allowanceLabel,
                "$before → ${copy.allowanceAfter}",
                null,
                mono = true,
                last = send == null,
                rose = before.length.takeIf { _ -> ContractCall.isUnlimited(it) } ?: 0,
            )
        }
        (current ?: send)?.let { RevokeFact(RevokeCopy.MAX_FEE, copy.maxFee(it), null, mono = true, last = true, onClick = onFee.takeIf { ready != null }) }
        warnings.forEach { warning ->
            Spacer(Modifier.height(ClearAirSpacing.xs))
            ClearAirStatusMark(glyph = "!", text = warning, tone = ClearAirTone.Pending)
        }
        confirms.forEach { SendConfirmRow(it) }
        if (ready != null) {
            Row(
                modifier = Modifier
                    .padding(top = 18.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.raised)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ClearAirIcon(glyph = ClearAirGlyph.INFO, color = palette.ink2, size = 18.dp, modifier = Modifier.padding(top = 1.dp))
                Text(text = RevokeCopy.NOTE, style = ClearAirType.body, color = palette.ink, modifier = Modifier.weight(1f))
            }
        }
        notice?.let { ClearAirStatusMark(glyph = "!", text = it, tone = ClearAirTone.Failed, modifier = Modifier.padding(top = ClearAirSpacing.sm)) }
        Spacer(Modifier.height(20.dp))
    }
}

/** The spender card of the review (t-revoke): its name with a mark that says whether Lumio names it, where the name comes from, and its full address. */
@Composable
private fun SpenderCard(copy: RevokeCopy, modifier: Modifier = Modifier) {
    val palette = LocalClearAirPalette.current
    val unknown = copy.source == SpenderSource.UNKNOWN
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(palette.sheet)
            .border(1.5.dp, palette.ink, RoundedCornerShape(18.dp))
            .padding(start = 14.dp, top = 14.dp, end = 14.dp, bottom = 18.dp),
    ) {
        Text(text = RevokeCopy.SPENDER.uppercase(), style = ClearAirType.eyebrow.copy(letterSpacing = 0.09.em), color = palette.ink2)
        Row(modifier = Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(ClearAirSpacing.sm), verticalAlignment = Alignment.CenterVertically) {
            ClearAirDisc(size = 36.dp) {
                ClearAirIcon(glyph = if (unknown) ClearAirGlyph.ALERT else ClearAirGlyph.SHIELD, color = if (unknown) palette.sparkText else palette.ink, size = 18.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(text = copy.spender, style = ClearAirType.titleL.copy(fontSize = ClearAirType.rowTitle.fontSize * 16 / 15, lineHeight = ClearAirType.rowTitle.lineHeight), color = palette.ink)
                Text(text = copy.spenderDetail, style = ClearAirType.caption, color = palette.ink2, modifier = Modifier.padding(top = 2.dp))
            }
        }
        AddressGrid(address = copy.spenderAddress, modifier = Modifier.padding(top = 13.dp))
    }
}

/**
 * One row of the review: its [label] at the start, its [value] at the end with a [detail] under it, then a hairline unless it is [last]. The first
 * [rose] characters of the value are in rose, as an unlimited allowance is ("Unlimited → 0 USDT"); [detailAddress] sets the short form of that
 * address in the detail in the mono face.
 */
@Composable
private fun RevokeFact(label: String, value: String, detail: String?, mono: Boolean = false, last: Boolean = false, detailAddress: String? = null, rose: Int = 0, onClick: (() -> Unit)? = null) {
    val palette = LocalClearAirPalette.current
    val shown = buildAnnotatedString {
        withStyle(SpanStyle(color = palette.rose)) { append(value.take(rose)) }
        append(value.drop(rose))
    }
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).let { m -> if (onClick != null) m.clickable(onClick = onClick) else m },
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(text = label, style = ClearAirType.body, color = palette.ink2)
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text(text = shown, style = if (mono) ClearAirType.rowValue else ClearAirType.rowTitle, color = palette.ink, textAlign = TextAlign.End)
                detail?.let {
                    Text(
                        text = detailAddress?.let { address -> compactMono(it, address) } ?: AnnotatedString(it),
                        style = ClearAirType.caption,
                        color = palette.ink2,
                        textAlign = TextAlign.End,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
            }
        }
        if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(palette.hairline))
    }
}

/** [text] with the row form of [address] ([addressLineText]) set in the mono face, as the From row writes the account's address. */
private fun compactMono(text: String, address: String): AnnotatedString {
    val short = addressLineText(address)
    val start = text.lastIndexOf(short)
    if (start < 0) return AnnotatedString(text)
    return AnnotatedString(text, listOf(AnnotatedString.Range(monoStyle(TextUnit.Unspecified), start, start + short.length)))
}

/** Nothing to Revoke (rv-zero): the allowance already reads 0, so there is nothing to sign and no fee to pay. */
@Composable
internal fun RevokeZeroPage(copy: RevokeCopy, onBack: () -> Unit, backLabel: String, onLock: () -> Unit) {
    val palette = LocalClearAirPalette.current
    SendPage(
        title = RevokeCopy.TITLE,
        backLabel = backLabel,
        offline = null,
        onBack = onBack,
        onLock = onLock,
        bottomAction = {
            ClearAirPrimaryButton(text = RevokeCopy.BACK, onClick = onBack)
            Spacer(Modifier.height(18.dp))
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(top = 34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ClearAirDisc(size = 64.dp) { ClearAirIcon(glyph = ClearAirGlyph.SHIELD, color = palette.gain, size = 28.dp) }
            Text(text = RevokeCopy.ZERO_TITLE, style = ClearAirType.titleL, color = palette.ink, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp))
            Text(
                text = sentenceWithAddress(copy.zeroBody, copy.spenderAddress),
                style = ClearAirType.body,
                color = palette.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/**
 * The sent revoke (frames t-revoke-sent, rs-done, rs-unread, rs-notzero), as [state] says: on its way until its receipt, then "Revoked" only once an
 * allowance read after it is 0. A read that failed says the allowance is not checked yet, and one above 0 says the approval is still open and offers
 * Revoke Again ([onRevokeAgain]) first. [signedAtMs] and [sentAtMs] are the clock times of the first two steps.
 */
@Composable
internal fun RevokeSentPage(
    copy: RevokeCopy,
    state: RevokeState,
    signedAtMs: Long,
    sentAtMs: Long,
    explorerLabel: String?,
    onExplorer: () -> Unit,
    onDone: () -> Unit,
    onRevokeAgain: () -> Unit,
    backLabel: String,
    onLock: () -> Unit,
) {
    val palette = LocalClearAirPalette.current
    val stillOpen = state as? RevokeState.StillOpen
    val confirmed = state is RevokeState.Revoked || state == RevokeState.Unread || stillOpen != null
    SendPage(
        title = "",
        backLabel = backLabel,
        offline = null,
        close = true,
        onBack = onDone,
        onLock = onLock,
        bottomAction = {
            if (stillOpen != null) {
                ClearAirPrimaryButton(text = RevokeCopy.REVOKE_AGAIN, onClick = onRevokeAgain)
                FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(46.dp, Alignment.CenterHorizontally)) {
                    ClearAirTextAction(text = "Done", onClick = onDone)
                    explorerLabel?.let { ClearAirTextAction(text = it, onClick = onExplorer) }
                }
            } else {
                ClearAirPrimaryButton(text = "Done", onClick = onDone)
                explorerLabel?.let { ClearAirTextAction(text = it, onClick = onExplorer) }
            }
        },
    ) {
        val mark = Modifier.padding(top = ClearAirSpacing.xs).align(Alignment.CenterHorizontally)
        when {
            stillOpen != null -> Box(mark.size(76.dp).border(2.dp, palette.rose, CircleShape), contentAlignment = Alignment.Center) {
                ClearAirIcon(glyph = ClearAirGlyph.ALERT, color = palette.rose, size = 30.dp)
            }
            state is RevokeState.Revoked -> TransferMark(arrived = true, modifier = mark)
            else -> TransferMark(arrived = false, glyph = ClearAirGlyph.SHIELD, modifier = mark)
        }
        val heading = when {
            stillOpen != null -> RevokeCopy.STILL_OPEN_HEADING
            state is RevokeState.Revoked -> copy.revokedHeading
            state == RevokeState.Unread -> RevokeCopy.UNREAD_HEADING
            else -> RevokeCopy.SENT_HEADING
        }
        SendHeading(text = heading, top = 18.dp, bottom = 0.dp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Text(
            text = sentenceWithAddress(copy.summary, copy.spenderAddress),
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
                if (confirmed) {
                    ClearAirTimelineStep("Confirming", "Confirmed by the network", ClearAirStepState.Done)
                } else {
                    ClearAirTimelineStep("Confirming", EVM_SENT_TIMING, ClearAirStepState.Now, time = "now")
                },
                when {
                    stillOpen != null ->
                        ClearAirTimelineStep(RevokeCopy.IS_NOT_ZERO, copy.stillOpenDetail(stillOpen.allowance), ClearAirStepState.Off, tone = ClearAirStepTone.Unwanted)
                    state is RevokeState.Revoked -> ClearAirTimelineStep(RevokeCopy.IS_ZERO, copy.allowanceZero, ClearAirStepState.Done, tone = ClearAirStepTone.Wanted)
                    state == RevokeState.Unread -> ClearAirTimelineStep(RevokeCopy.CHECKING, RevokeCopy.UNREAD_DETAIL, ClearAirStepState.Now, time = "now")
                    else -> ClearAirTimelineStep(RevokeCopy.BECOMES_ZERO, copy.allowanceZero, ClearAirStepState.Todo)
                },
            ),
        )
        val line = when {
            stillOpen != null -> RevokeCopy.NEW_REVOKE
            state is RevokeState.Revoked -> null
            state == RevokeState.Unread -> RevokeCopy.UNREAD_LINE
            else -> RevokeCopy.CLOSE_LINE
        }
        line?.let {
            Text(
                text = it,
                style = ClearAirType.small,
                color = palette.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 14.dp, end = 4.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
    }
}

/** It Did Not Go Through (rs-reverted): the revoke ran and failed, so it changed nothing, and its fee was paid. */
@Composable
internal fun RevokeRevertedPage(copy: RevokeCopy, explorerLabel: String?, onExplorer: () -> Unit, onBack: () -> Unit, backLabel: String, onLock: () -> Unit) {
    SendOutcomePage(
        heading = RevokeCopy.REVERTED_HEADING,
        body = copy.revertedBody,
        bodyAddress = copy.spenderAddress,
        notes = listOf("What Happened" to RevokeCopy.REVERTED_HAPPENED, "What You Can Do" to RevokeCopy.REVERTED_NEXT),
        detail = null,
        primary = RevokeCopy.BACK,
        onPrimary = onBack,
        secondary = explorerLabel,
        onSecondary = onExplorer.takeIf { explorerLabel != null },
        backLabel = backLabel,
        onBack = onBack,
        onLock = onLock,
    )
}

/** Your Revoke Did Not Confirm (rs-dropped): another confirmed transaction used its [nonce], so it can no longer confirm and cost no fee. */
@Composable
internal fun RevokeDroppedPage(copy: RevokeCopy, nonce: Long, explorerLabel: String?, onExplorer: () -> Unit, onBack: () -> Unit, backLabel: String, onLock: () -> Unit) {
    SendOutcomePage(
        heading = RevokeCopy.DROPPED_HEADING,
        body = copy.droppedBody,
        bodyAddress = copy.spenderAddress,
        notes = listOf("What Happened" to copy.droppedHappened(nonce), "What You Can Do" to RevokeCopy.DROPPED_NEXT),
        noteAddress = copy.owner,
        detail = null,
        primary = RevokeCopy.BACK,
        onPrimary = onBack,
        secondary = explorerLabel,
        onSecondary = onExplorer.takeIf { explorerLabel != null },
        backLabel = backLabel,
        onBack = onBack,
        onLock = onLock,
    )
}

/**
 * The revoke's broadcast failed ([failed]): Nothing Was Sent when the network did not take it (rs-nottaken), We Couldn't Confirm It Was Sent when it
 * may have (rs-unknown). Try Again ([onTryAgain]) sends the same signed bytes while the failure is retryable; otherwise the page's one action goes back.
 */
@Composable
internal fun RevokeFailedPage(failed: SubmitState.Failed, copy: RevokeCopy, onTryAgain: () -> Unit, onBack: () -> Unit, backLabel: String, onLock: () -> Unit) {
    SendOutcomePage(
        heading = if (failed.unknown) RevokeCopy.UNKNOWN_HEADING else RevokeCopy.NOT_TAKEN_HEADING,
        body = if (failed.unknown) copy.unknownBody else copy.notTakenBody,
        bodyAddress = copy.spenderAddress,
        notes = listOf(
            "What Happened" to failed.message,
            "What You Can Do" to when {
                !failed.retryable -> RevokeCopy.NEW_REVOKE
                failed.unknown -> RevokeCopy.UNKNOWN_NEXT
                else -> RevokeCopy.NOT_TAKEN_NEXT
            },
        ),
        detail = failed.detail,
        primary = if (failed.retryable) RevokeCopy.TRY_AGAIN else RevokeCopy.BACK,
        onPrimary = if (failed.retryable) onTryAgain else onBack,
        secondary = RevokeCopy.BACK.takeIf { failed.retryable },
        onSecondary = onBack.takeIf { failed.retryable },
        backLabel = backLabel,
        onBack = onBack,
        onLock = onLock,
    )
}

/** The signature Lumio read answers another request: nothing was sent, and Scan Again ([onScanAgain]) reads Lensly's reply again. */
@Composable
internal fun RevokeMismatchPage(copy: RevokeCopy, onScanAgain: () -> Unit, onCancel: () -> Unit, onBack: () -> Unit, backLabel: String, onLock: () -> Unit) {
    SendOutcomePage(
        heading = RevokeCopy.MISMATCH_HEADING,
        body = RevokeCopy.MISMATCH_BODY,
        notes = listOf(
            "What Happened" to "Lensly's reply doesn't match this send. Lumio never sends a signature that doesn't match.",
            "What You Can Do" to copy.mismatchNext,
        ),
        detail = null,
        primary = "Scan Again",
        primaryIcon = ClearAirGlyph.SCAN,
        onPrimary = onScanAgain,
        secondary = RevokeCopy.CANCEL_REVOKE,
        onSecondary = onCancel,
        backLabel = backLabel,
        onBack = onBack,
        onLock = onLock,
    )
}
