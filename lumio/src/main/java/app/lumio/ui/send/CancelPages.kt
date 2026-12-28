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
import app.airvault.core.model.AddressGroups
import app.lensly.app.isolated
import app.lensly.app.withAddressLikeReason
import app.lensly.ui.components.groupAddress
import app.lensly.ui.components.pressOutset
import app.lensly.ui.theme.ClearAirSpacing
import app.lensly.ui.theme.ClearAirType
import app.lensly.ui.theme.LocalClearAirPalette
import app.lumio.ui.kit.spokenMint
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
import app.lumio.ui.kit.addressLineText

/** The steps of the cancel's bar (frames cancel-qr and cancel-scan): Lumio, Lensly signs, Lensly. The code and the scan are the middle one. */
internal const val CANCEL_STEPS = 3
internal const val CANCEL_STEP_SIGN = 1

/** The way out of every page of the cancel flow, so "Cancel" never means "leave this screen" (#2805). */
internal const val GO_BACK = "Go Back"

/** The words of the cancel's scan page (frame cancel-scan): the cancel is sent the moment the whole reply is read. */
internal const val CANCEL_SCAN_BODY = "Lumio sends the cancel the moment it reads the whole reply. There is nothing else to tap."

/**
 * What the review, the code and the sent page of a cancel say, as text, whatever its chain: the send it cancels, the cancel's slot row ([slotLabel],
 * [slotValue], [slotDetail]), its fee and the line on which one can confirm ([fact]).
 */
/** The fee line of a cancel Lensly signed with the send at [signedAt] (frames presign-cancel and presign-low, #2806). */
internal fun presignedFeeDetail(signedAt: String?): String = "Set at ${signedAt}, when Lensly signed it"

/** The line above the review's primary action: a new cancel when the stored one's fee is [low], else the cancel Lensly signed at [signedAt], if any. */
internal fun presignedNext(signedAt: String?, low: Boolean): String = when {
    low -> EvmCancelCopy.LOW_NEXT
    signedAt != null -> "Lensly signed this cancel with your send at ${signedAt}. Lumio sends it the moment you tap."
    else -> EvmCancelCopy.NEXT
}

/**
 * The line of a cancel review that names the send's [recipient]: "To <address in groups> · <name>", with "Not in address book" when nothing names it.
 * When a name before [recipientName] looks like part of an address ([nameDropped], [app.lumio.nameDropped]), the line's first line says why (#3437); with
 * no name left, the address stands alone, as the dropped name can be an Address Book entry's.
 */
internal fun cancelSendTo(recipient: String, recipientName: String?, nameDropped: Boolean): String {
    val name = recipientName?.let(::isolated) ?: "Not in address book".takeUnless { nameDropped }
    return withAddressLikeReason(listOfNotNull("To ${groupAddress(recipient)}", name).joinToString(" · "), nameDropped)
}

internal interface CancelCopy {
    val amount: String
    val recipient: String
    val ownName: String

    /** The sending account's address, where the review's lines name it after [ownName]; null on Bitcoin, where an account has many addresses. */
    val ownAddress: String? get() = null
    val cancelFee: String
    val network: String
    val heading: String
    val intro: String
    val eyebrow: String
    val sendFee: String
    val sendTo: String
    val cancelValue: String
    val cancelTo: String
    val slotLabel: String
    val slotValue: String
    val slotDetail: String
    val feeDetail: String
    val cancelWins: String
    val sendWins: String
    val fact: String
    val lenslyShows: String
    val sentSummary: String
    val staysTitle: String

    /** The cancel Lensly signed with the send, which Lumio sends the moment the owner taps (#2806): its fee is fixed, so there is no Change Fee. */
    val presigned: Boolean get() = false

    /** The stored cancel's fee is low now: the review offers a new cancel signed on Lensly first (frame presign-low). */
    val low: Boolean get() = false

    /** The line above the review's primary action: what happens when it is tapped. */
    val next: String get() = EvmCancelCopy.NEXT

    /** The review's primary action. */
    val primary: String get() = EvmCancelCopy.PRIMARY

    /** The note of a stored cancel whose fee is low now; shown only when [low]. */
    val lowBody: String get() = ""

    /**
     * The send has more attempts than the one the review shows that are not cancels. Every attempt holds the cancel's slot (the nonce, the lease and
     * rounds, the durable nonce, or the coins), so the cancel stops them too (#3382, #3405).
     */
    val othersStopped: Boolean get() = false

    /**
     * The number of transactions already sent in the cancel's slot: the send's attempts, earlier cancels included, and on EVM every transaction of the
     * account at the nonce. Above 1, or with [othersStopped], the cancel is one of more than two (#3389, #3416).
     */
    val pending: Int get() = 1

    /** More than two transactions compete for the cancel's slot: the lines on which one can confirm speak of the attempts, as Replace Send does. */
    val many: Boolean get() = pending > 1 || othersStopped

    /** The line under [intro] when the cancel also stops other attempts of the send ([othersStopped]), else null. */
    val alsoStops: String? get() = if (othersStopped) EvmCancelCopy.ALSO_STOPS else null

    /** The review's two outcome titles and the sent page's lines on which one can confirm. Solana's say "land" (frames cancel-sol, csent-sol). */
    val cancelFirst: String get() = EvmCancelCopy.CANCEL_FIRST
    val sendFirst: String get() = EvmCancelCopy.SEND_FIRST
    val confirming: String get() = if (many) EvmCancelCopy.ONE_OF_THE_ATTEMPTS else EvmCancelCopy.CONFIRMING
    val staysDetail: String get() = EvmCancelCopy.STAYS_DETAIL
}

/**
 * What the review, the code and the sent page of an EVM cancel say (frames cancel-eth, cancel-usdc, cancel-qr, csent-eth), as text. [amount] is the send's
 * amount with its symbol, and [token] the symbol of the token it moves, null for the native coin [native]. [attempt] is the number of the send's attempt
 * shown, with its [sendMaxFee] and its fee cap per gas [sendGwei]. [recipient] is the send's recipient and [recipientName] its name, null when nothing
 * names it; [nameDropped] says its only name looks like part of an address (#3437). [ownName] names the sending account and [ownLine] adds its place; [ownAddress] is its address, the cancel's recipient. [cancelFee] and
 * [cancelGwei] are the cancel's, and [above] says its fee
 * cap per gas is above the send's. [signedAt] is the clock time at which Lensly signed the cancel with the send (#2806, frames presign-cancel and
 * presign-low), null for a cancel Lensly signs now; [blocksGwei] is what blocks take per gas now, set only when that is above the stored cancel's fee cap.
 * [pending] is the number of transactions already sent at the nonce (the send's attempts, an earlier cancel, another send placed there): above 1, the
 * lines on which one can confirm speak of the attempts, as Replace Send does, since the cancel is then one of more than two (#3389). [othersStopped] says
 * the send has more attempts than the one shown that are not cancels: they share its nonce, so the cancel stops them too (#3405).
 */
internal class EvmCancelCopy(
    override val amount: String,
    val token: String?,
    val native: String,
    val attempt: Int,
    val sendMaxFee: String,
    val sendGwei: String,
    override val recipient: String,
    val recipientName: String?,
    val nonce: Long,
    override val ownName: String,
    val ownLine: String,
    override val ownAddress: String,
    override val cancelFee: String,
    val cancelGwei: String,
    val above: Boolean,
    override val network: String,
    val signedAt: String? = null,
    val blocksGwei: String? = null,
    override val pending: Int = 1,
    override val othersStopped: Boolean = false,
    val nameDropped: Boolean = false,
) : CancelCopy {
    override val presigned: Boolean get() = signedAt != null

    override val low: Boolean get() = presigned && blocksGwei != null

    override val heading: String get() = "Cancel Your ${amount} Send?"
    /** The review's first line. It says the fee is higher only while the cancel's fee cap is above the send's, as [feeDetail] does. */
    override val intro: String
        get() = "Lumio sends 0 ${native} to your own address with your send's nonce, ${nonce}" + (if (above) ", and a higher fee" else "") +
            (if (many) ". $ONE_OF_THE_ATTEMPTS" else ". Only one of the two can confirm.")
    override val eyebrow: String get() = "Your Send · Attempt ${attempt} · Pending"
    override val sendFee: String get() = "Max fee ${sendMaxFee} · ${sendGwei} gwei"
    override val sendTo: String get() = cancelSendTo(recipient, recipientName, nameDropped)
    override val cancelValue: String get() = "0 ${native}"
    override val cancelTo: String get() = "To ${namedWithAddress(ownLine, ownAddress)}, your own address" + token?.let { ". No ${it} moves." }.orEmpty()
    val nonceValue: String get() = "Nonce ${nonce}"
    override val slotLabel: String get() = SAME_NONCE
    override val slotValue: String get() = nonceValue
    override val slotDetail: String get() = NONCE_DETAIL
    override val fact: String get() = FACT

    /** The fee's line. It names the send's fee as lower only while the cancel's fee cap is above it, so the line is true for every fee the sheet applies. */
    override val feeDetail: String
        get() = if (presigned) presignedFeeDetail(signedAt) else "At most · ${cancelGwei} gwei" + if (above) ", above your send's ${sendGwei} gwei" else ""

    override val next: String get() = presignedNext(signedAt, low)
    override val primary: String get() = if (low) SIGN_NEW else PRIMARY
    override val lowBody: String
        get() = "Fees rose since ${signedAt}. Blocks take about ${blocksGwei} gwei now, above this cancel's ${cancelGwei} gwei, so it can wait too. " +
            "A new cancel signed on Lensly can pay more."
    override val cancelWins: String get() = "Your ${amount} stays in ${namedWithAddress(ownName, ownAddress)}. You pay only the cancel's fee, at most ${cancelFee}."
    override val sendWins: String get() = "The cancel is refused and costs nothing. The ${amount} reaches ${groupAddress(recipient)}."
    /**
     * It names the account by [ownAddress], which Lensly's review shows in its To row, and by no name: a name the pairing carries can be renamed on
     * Lensly after the pairing (#3277), so no name is known to be the one Lensly shows.
     */
    override val lenslyShows: String
        get() = "Lensly shows: send 0 ${native} back to this account (${addressLineText(ownAddress)}), nonce ${nonce}, max fee ${cancelFee}."
    override val sentSummary: String get() = "If it confirms first, your ${amount} send to ${groupAddress(recipient)} can no longer confirm."
    override val staysTitle: String get() = "${amount} Stays With You"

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
        const val ONE_OF_THE_ATTEMPTS = "Only one of the attempts can confirm."

        /** The line under the review's first line when the send has other attempts than the one shown (Decision 2026-12-10, #3382, #3405). */
        const val ALSO_STOPS = "This cancel also stops the other attempts of this send."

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
 * What the review, the code and the sent page of an Algorand cancel say (frames cancel-algo, csent-algo), as text (#2797). [amount] is the send's
 * amount with its symbol, and [token] the symbol of the asset it moves, null for ALGO. [attempt] is the number of the send's attempt shown, with its
 * [sendFeeText]. [recipient] is the send's recipient and [recipientName] its name, null when nothing names it; [nameDropped] says its only name looks like part of an address (#3437). [ownName] names the sending account on
 * Lumio's own lines (`SendAccountName.label`, #3159), and [ownAddress] is its address, the cancel's recipient. [leaseStart] is the start of the send's lease in base64, as the frame groups it ("K7f2 Qm9x"), and [lastValid] its last valid round. [cancelFee] is the cancel's fee, and [above] says it is above the
 * send's. [signedAt] is the time Lensly signed the cancel with the send (#2806), null for a cancel signed on Lensly now. [othersStopped] says the send
 * has more attempts than the one shown that are not cancels: they share its lease and rounds, so the cancel stops them too (#3382). [pending] is the
 * number of transactions already sent in the lease, earlier cancels included (#3416).
 */
internal class AlgorandCancelCopy(
    override val amount: String,
    val token: String?,
    val attempt: Int,
    val sendFeeText: String,
    override val recipient: String,
    val recipientName: String?,
    override val ownName: String,
    override val ownAddress: String,
    val leaseStart: String,
    val lastValid: Long,
    override val cancelFee: String,
    val above: Boolean,
    override val network: String,
    val signedAt: String? = null,
    override val othersStopped: Boolean = false,
    override val pending: Int = 1,
    val nameDropped: Boolean = false,
) : CancelCopy {
    /** The cancel Lensly signed with the send (#2806). Algorand makes no claim about the higher fee (design decision 5.4), so its fee is never low. */
    override val presigned: Boolean get() = signedAt != null
    override val next: String get() = presignedNext(signedAt, low = false)
    private val round: String get() = "%,d".format(java.util.Locale.US, lastValid)
    override val heading: String get() = "Cancel Your ${amount} Send?"

    /** The review's first line. It says the fee is higher only while the cancel's fee is above the send's, as [feeDetail] does. */
    override val intro: String
        get() = "Lumio sends 0 ALGO to your own address with your send's lease and rounds" + (if (above) ", and a higher fee" else "") +
            (if (many) ". ${EvmCancelCopy.ONE_OF_THE_ATTEMPTS}" else ". Only one of the two can confirm.")
    override val eyebrow: String get() = "Your Send · Attempt ${attempt} · Pending"
    override val sendFee: String get() = "Fee ${sendFeeText}"
    override val sendTo: String get() = cancelSendTo(recipient, recipientName, nameDropped)
    override val cancelValue: String get() = "0 ALGO"
    override val cancelTo: String get() = "To ${namedWithAddress(ownName, ownAddress)}, your own address" + token?.let { ". No ${it} moves." }.orEmpty()
    override val slotLabel: String get() = "Same Lease"

    /** The lease as the frame writes it: its start, then an ellipsis. */
    override val slotValue: String get() = "${leaseStart} …"
    override val slotDetail: String get() = "Your send's lease, until round ${round}"
    override val feeDetail: String get() = if (presigned) presignedFeeDetail(signedAt) else if (above) "Above your send's ${sendFeeText}" else ""
    override val cancelWins: String get() = "The ${amount} stays in ${namedWithAddress(ownName, ownAddress)}. You pay only the cancel's fee, ${cancelFee}."
    override val sendWins: String get() = "The cancel is refused and costs nothing. The ${amount} reaches ${groupAddress(recipient)}."

    /** Algorand makes no claim about the higher fee (design decision 5.4): only that one can confirm, until the last valid round. */
    override val fact: String get() = "Only one can confirm, until round ${round}."
    /**
     * It names no account: Lumio's [ownName] may be an Auto-Name where Lensly's review shows a Display Name, and a name the pairing carries can be
     * renamed on Lensly after the pairing (#3155), so no name is known to be the one Lensly shows.
     */
    override val lenslyShows: String get() = "Lensly shows: send 0 ALGO, fee ${cancelFee}."
    override val sentSummary: String get() = "If it confirms first, your ${amount} send to ${groupAddress(recipient)} can no longer confirm."
    override val staysTitle: String get() = "${amount} Stays With You"

    companion object {
        /**
         * The failure page's heading and line when the network did not take the Algorand cancel. The send may have confirmed while the cancel was
         * signed, so they never say that nothing left the account or that the send is unchanged (Decision 2026-12-10, #3153).
         */
        const val NOT_SENT_HEADING = "The Cancel Was Not Sent"
        const val NOT_SENT = "The network's answer does not show whether your send is still pending. Check the account's activity before you try again."
    }
}

/**
 * What the review, the code and the sent page of a Bitcoin cancel say (frames cancel-btc, csent-btc), as text (#2805 T4). [amount] is the send's amount
 * with its symbol, and [attempt] the number of the send's attempt shown, with its fee [sendFeeText] at [sendRate] sat/vB. [recipient] is the send's
 * recipient and [recipientName] its name, null when nothing names it; [nameDropped] says its only name looks like part of an address (#3437). [ownName] names the sending account on Lumio's own lines. The cancel spends the
 * send's [coins] and pays [cancelAmount] back to the account, to its change address [backTo], at [cancelFee], [cancelRate] sat/vB; [above] says its
 * fee is above every attempt's. [lenslyAmount] and [lenslyFee] are the cancel's amount and fee as Lensly's review prints them. [coinsRow] is the send
 * review's Coins row value for the held coins among them, null when it spends none. [othersStopped] says the send has more attempts than the one
 * shown that are not cancels: each spends a coin the cancel spends, so the cancel stops them too (#3405). [pending] is the number of transactions
 * already sent that spend the send's coins, earlier cancels included.
 */
internal class BtcCancelCopy(
    override val amount: String,
    val attempt: Int,
    val sendFeeText: String,
    val sendRate: String,
    override val recipient: String,
    val recipientName: String?,
    override val ownName: String,
    val backTo: String,
    val coins: Int,
    val cancelAmount: String,
    override val cancelFee: String,
    val cancelRate: String,
    val above: Boolean,
    val lenslyAmount: String,
    val lenslyFee: String,
    override val network: String,
    val coinsRow: String? = null,
    val signedAt: String? = null,
    val blocksRate: String? = null,
    override val othersStopped: Boolean = false,
    override val pending: Int = 1,
    val nameDropped: Boolean = false,
) : CancelCopy {
    override val presigned: Boolean get() = signedAt != null
    override val low: Boolean get() = presigned && blocksRate != null
    override val next: String get() = presignedNext(signedAt, low)
    override val primary: String get() = if (low) EvmCancelCopy.SIGN_NEW else EvmCancelCopy.PRIMARY

    /** The note of frame presign-low in sat/vB (Decision 2026-12-07, #2806). */
    override val lowBody: String
        get() = "Fees rose since ${signedAt}. Blocks take about ${blocksRate} sat/vB now, above this cancel's ${cancelRate} sat/vB, so it can wait too. " +
            "A new cancel signed on Lensly can pay more."

    /** The coins as a count: "1 coin" or "2 coins". */
    private val coinCount: String get() = if (coins == 1) "1 coin" else "${coins} coins"

    /** The coins as a whole, as the frame's "Both coins" writes two: "The coin", "Both coins" or "All 3 coins". */
    private val allCoins: String
        get() = when (coins) {
            1 -> "The coin"
            2 -> "Both coins"
            else -> "All ${coins} coins"
        }

    override val heading: String get() = "Cancel Your ${amount} Send?"

    /** The review's first line. It says the fee is higher only while the cancel's fee is above the send's, as [feeDetail] does. */
    override val intro: String
        get() = "Lumio spends the same ${coinCount} as your send, back to your own address" + (if (above) ", with a higher fee" else "") +
            (if (many) ". ${EvmCancelCopy.ONE_OF_THE_ATTEMPTS}" else ". Only one of the two can confirm.")
    override val eyebrow: String get() = "Your Send · Attempt ${attempt} · Pending"
    override val sendFee: String get() = "Fee ${sendFeeText} · ${sendRate} sat/vB"
    override val sendTo: String get() = cancelSendTo(recipient, recipientName, nameDropped)
    override val cancelValue: String get() = cancelAmount
    override val cancelTo: String get() = "${allCoins}, less the fee, to ${isolated(ownName)}, your own address"
    override val slotLabel: String get() = "Same Coins"
    override val slotValue: String get() = if (coins == 1) "1 Coin" else "${coins} Coins"
    override val slotDetail: String get() = if (coins == 1) "The coin your send spends" else "The coins your send spends"
    override val feeDetail: String
        get() = if (presigned) presignedFeeDetail(signedAt) else "${cancelRate} sat/vB" + if (above) ", above your send's ${sendRate} sat/vB" else ""
    override val cancelWins: String
        get() = "The ${amount} stays with you: ${cancelAmount} comes back to ${isolated(ownName)}, ${allCoins.lowercase()} less the cancel's fee."
    override val sendWins: String get() = "The cancel is refused and costs nothing. The ${amount} reaches ${groupAddress(recipient)}."
    override val fact: String get() = FACT

    /**
     * The amount and fee as Lensly prints them (Decision 2026-12-10, #2805 OPEN-1). It names the account by [backTo], the address Lensly's review shows
     * for the one output, and by no name: a name the pairing carries can be renamed on Lensly after the pairing (#3277), so no name is known to be the
     * one Lensly shows.
     */
    override val lenslyShows: String get() = "Lensly shows: send ${lenslyAmount} back to this account (${addressLineText(backTo)}), fee ${lenslyFee}."
    override val sentSummary: String get() = "If it confirms first, your ${amount} send to ${groupAddress(recipient)} can no longer confirm."
    override val staysTitle: String get() = "${amount} Stays With You"

    companion object {
        const val FACT = "The higher fee most likely wins, but if a block already holds your send, the cancel is refused."
    }
}

/**
 * What the review, the code and the sent page of a Solana cancel say (frames cancel-sol, csent-sol), as text (#2805 T3). [amount] is the send's amount with
 * its symbol, and [token] the symbol of the token it moves, null for SOL. [attempt] is the number of the send's attempt shown, with its fee [sendFeeText].
 * [recipient] is the send's recipient and [recipientName] its name, null when nothing names it; [nameDropped] says its only name looks like part of an address (#3437). [ownName] names the sending account on Lumio's own lines,
 * and [ownAddress] is its address, the cancel's recipient. [nonceAccount] is the account's nonce account, whose
 * nonce value the send and the cancel both name. [cancelFee] is the cancel's whole fee and [priorityFee] its priority fee, null when the Priority Fee
 * switch is off. [lenslyMaxFee] is the cancel's max fee as Lensly's review prints it ("up to 5900 lamports"). [signedAt] is the time Lensly signed the
 * cancel with the send (#2806), null for a cancel signed on Lensly now. [othersStopped] says the send has more attempts than the one shown that are
 * not cancels: they name the same nonce value, so the cancel stops them too (#3405). [pending] is the number of transactions already sent with that
 * nonce value, earlier cancels included.
 */
internal class SolanaCancelCopy(
    override val amount: String,
    val token: String?,
    val attempt: Int,
    val sendFeeText: String,
    override val recipient: String,
    val recipientName: String?,
    override val ownName: String,
    override val ownAddress: String,
    val nonceAccount: String,
    override val cancelFee: String,
    val priorityFee: String?,
    val lenslyMaxFee: String,
    override val network: String,
    val signedAt: String? = null,
    override val othersStopped: Boolean = false,
    override val pending: Int = 1,
    val nameDropped: Boolean = false,
) : CancelCopy {
    /** The cancel Lensly signed with the send (#2806). Solana has no replacement minimum, so its fee is never low for the leader's order. */
    override val presigned: Boolean get() = signedAt != null
    override val next: String get() = presignedNext(signedAt, low = false)
    override val heading: String get() = "Cancel Your ${amount} Send?"
    override val intro: String
        get() = "Lumio sends 0 SOL to your own address with the same nonce as your send. " + if (many) ONE_OF_THE_ATTEMPTS_LANDS else "Only one of the two can land."
    override val eyebrow: String get() = "Your Send · Attempt ${attempt} · Pending"
    override val sendFee: String get() = "Fee ${sendFeeText}"
    override val sendTo: String get() = cancelSendTo(recipient, recipientName, nameDropped)
    override val cancelValue: String get() = "0 SOL"
    override val cancelTo: String get() = "To ${namedWithAddress(ownName, ownAddress)}, your own address" + token?.let { ". No ${it} moves." }.orEmpty()
    override val slotLabel: String get() = EvmCancelCopy.SAME_NONCE

    /** The nonce account in groups of 4, cut to its two ends, as the frame and Lensly's review write it. */
    override val slotValue: String get() = AddressGroups.ends(nonceAccount)
    override val slotDetail: String get() = "Your nonce account, as your send uses it"
    override val feeDetail: String get() = if (presigned) presignedFeeDetail(signedAt) else priorityFee?.let { "Priority fee ${it}" }.orEmpty()
    override val cancelWins: String get() = "The ${amount} stays in ${namedWithAddress(ownName, ownAddress)}. You pay only the cancel's fee, ${cancelFee}."
    override val sendWins: String get() = "The cancel is refused and costs nothing. The ${amount} reaches ${groupAddress(recipient)}."

    /** Solana has no replacement by fee (Decision 2026-12-07): the leader's order decides. */
    override val fact: String
        get() = "The one a leader processes first lands, not the one with the higher fee. A higher priority fee can get it processed sooner."

    /**
     * The nonce account and max fee as Lensly prints them (#2805 OPEN-1). It names the account by [ownAddress], which Lensly's review shows in the
     * transfer's To row, and by no name: a name the pairing carries can be renamed on Lensly after the pairing (#3277), so no name is known to be the
     * one Lensly shows.
     */
    override val lenslyShows: String
        get() = "Lensly shows: send 0 SOL back to this account (${addressLineText(ownAddress)}), nonce account ${slotValue}, max fee ${lenslyMaxFee}."
    override val sentSummary: String get() = "If it lands first, your ${amount} send to ${groupAddress(recipient)} can no longer land."
    override val staysTitle: String get() = "${amount} Stays With You"
    override val cancelFirst: String get() = "If the Cancel Lands First"
    override val sendFirst: String get() = "If Your Send Lands First"
    override val confirming: String get() = if (many) ONE_OF_THE_ATTEMPTS_LANDS else "Only one can land: your send or this cancel."
    override val staysDetail: String get() = "If the cancel lands first"

    companion object {
        /** [EvmCancelCopy.ONE_OF_THE_ATTEMPTS] in Solana's words, which say "land" (frames cancel-sol, csent-sol). */
        const val ONE_OF_THE_ATTEMPTS_LANDS = "Only one of the attempts can land."
    }
}

/**
 * The cancel review of a pending send (frames cancel-eth, cancel-usdc, cancel-algo): what the cancel sends, in which slot, at what fee, and what happens if
 * either one confirms first. Every field is filled; only the fee changes, through [onChangeFee], which a chain with no fee sheet leaves null, and then no
 * Change Fee shows. [onCancel] goes on to Lensly, and Go Back leaves. A [refusal] shows under the fee and keeps Cancel This Send off (#3049).
 *
 * For the EVM cancel Lensly signed with the send (frames presign-cancel and presign-low, #2806) the fee is fixed, so there is no Change Fee, and [onCancel]
 * sends it. When its fee is low now, a note says so, [onCancel] signs a new cancel on Lensly, and [onSendSigned] sends the stored one. [busy] keeps
 * every action off while it is being sent.
 */
@Composable
internal fun CancelReviewPage(
    copy: CancelCopy,
    onCancel: () -> Unit,
    onChangeFee: (() -> Unit)?,
    backLabel: String,
    offline: String?,
    onBack: () -> Unit,
    onLock: () -> Unit,
    refusal: String? = null,
    onSendSigned: () -> Unit = {},
    busy: Boolean = false,
    overlayOpen: Boolean = false,
) {
    val palette = LocalClearAirPalette.current
    SendPage(
        title = EvmCancelCopy.TITLE,
        overlayOpen = overlayOpen,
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
        copy.alsoStops?.let { Text(text = it, style = ClearAirType.small, color = palette.ink2, modifier = Modifier.padding(top = 6.dp)) }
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
        CancelFact(label = EvmCancelCopy.CANCEL_SENDS, value = copy.cancelValue, detail = copy.cancelTo, address = copy.ownAddress)
        CancelFact(label = copy.slotLabel, value = copy.slotValue, detail = copy.slotDetail)
        // The held coins the send spent, which the owner confirmed for it: the send review's Coins row, with no tick (Decision 2026-12-10).
        (copy as? BtcCancelCopy)?.coinsRow?.let { CancelFact(label = "Coins", value = it, detail = null, mono = false) }
        CancelFact(label = EvmCancelCopy.FEE, value = copy.cancelFee, detail = copy.feeDetail) {
            if (copy.presigned) return@CancelFact
            onChangeFee?.let { change ->
                Text(
                    text = EvmCancelCopy.CHANGE_FEE,
                    style = ClearAirType.button.copy(textDecoration = TextDecoration.Underline),
                    color = palette.ink,
                    modifier = Modifier.padding(top = 4.dp).pressOutset(Modifier.clickable(role = Role.Button, onClick = change), vertical = 16.dp),
                )
            }
            refusal?.let { ClearAirStatusMark(glyph = "!", text = it, tone = ClearAirTone.Failed, modifier = Modifier.padding(top = ClearAirSpacing.xs)) }
        }
        CancelFact(label = EvmCancelCopy.NETWORK, value = copy.network, detail = null, last = true, mono = false)
        CancelOutcomes(copy = copy, sendWins = sentenceWithAddress(copy.sendWins, copy.recipient))
        Spacer(Modifier.height(20.dp))
    }
}

/**
 * The page of a cancel that can no longer be sent when the send can no longer be pending either: [body] says why, [whatHappened] and [whatYouCanDo]
 * fill the notes, and [detail] is the failure's detail. It offers no Try Again: nothing is left to cancel. [fromName] names the sending account.
 */
@Composable
internal fun CancelNoLongerPendingPage(
    body: String,
    whatHappened: String,
    whatYouCanDo: String,
    detail: String?,
    fromName: String,
    onDone: () -> Unit,
    backLabel: String,
    onLock: () -> Unit,
) {
    SendOutcomePage(
        heading = EvmCancelCopy.USED_HEADING,
        body = body,
        notes = listOf("What Happened" to whatHappened, "What You Can Do" to whatYouCanDo),
        detail = detail,
        primary = "Back to ${isolated(fromName)}",
        onPrimary = onDone,
        secondary = null,
        onSecondary = null,
        backLabel = backLabel,
        onBack = onDone,
        onLock = onLock,
    )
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
internal fun CancelFact(label: String, value: String, detail: String?, last: Boolean = false, mono: Boolean = true, address: String? = null, extra: @Composable () -> Unit = {}) {
    val palette = LocalClearAirPalette.current
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(text = label, style = ClearAirType.body, color = palette.ink2)
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text(text = value, style = if (mono) ClearAirType.rowValue else ClearAirType.rowTitle, color = palette.ink, textAlign = TextAlign.End, modifier = Modifier.spokenMint(value))
                detail?.let {
                    Text(text = sentenceWithAddress(it, address.orEmpty()), style = ClearAirType.caption, color = palette.ink2, textAlign = TextAlign.End, modifier = Modifier.padding(top = 1.dp))
                }
                extra()
            }
        }
        if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(palette.hairline))
    }
}

/** The two outcomes of [copy], each with its mark, the send's with [sendWins], and its fact line on which one can confirm. */
@Composable
private fun CancelOutcomes(copy: CancelCopy, sendWins: AnnotatedString) {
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
        CancelOutcome(title = copy.cancelFirst, body = sentenceWithAddress(copy.cancelWins, copy.ownAddress.orEmpty()), wanted = true)
        Box(Modifier.fillMaxWidth().height(1.dp).background(palette.hairline))
        CancelOutcome(title = copy.sendFirst, body = sendWins, wanted = false)
        Text(
            text = copy.fact,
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
 * Your Cancel Is on Its Way (frames csent-eth, csent-algo): the cancel's steps, with the send still able to confirm first, and the Pending Send row, which
 * opens Pending Send ([onPendingSend], #2764); null leaves it with no action, on a chain whose Pending Send is not built. [signedAtMs] and [sentAtMs]
 * are the clock times of the first two steps. Done leaves; the explorer link is offered when the chain has one.
 */
@Composable
internal fun CancelSentPage(
    copy: CancelCopy,
    signedAtMs: Long,
    sentAtMs: Long,
    explorerLabel: String?,
    onExplorer: () -> Unit,
    onDone: () -> Unit,
    backLabel: String,
    onLock: () -> Unit,
    onPendingSend: (() -> Unit)? = null,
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
                ClearAirTimelineStep("Confirming", copy.confirming, ClearAirStepState.Now, time = "now"),
                ClearAirTimelineStep(copy.staysTitle, copy.staysDetail, ClearAirStepState.Todo),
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
                .then(if (onPendingSend != null) Modifier.clickable(role = Role.Button, onClick = onPendingSend) else Modifier)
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
