package app.lumio.ui.send

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import app.lensly.app.isolated
import app.lensly.app.withAddressLikeReason
import app.lumio.data.net.NetworkId
import app.lumio.send.ArrivalWatch
import app.lumio.send.Landing
import app.lumio.send.NO_LONGER_SENDABLE
import app.lumio.send.SubmitMachine
import app.lumio.send.SubmitState
import app.lumio.ui.kit.LumioHaptics
import app.lumio.ui.kit.rememberLumioHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private const val COUNT_STEP_MS = 1_000L

/**
 * The pages of a signed transaction, shared by every chain, in the order its state moves: Last Chance while it waits and then sends, On Its Way once
 * the network has it, and the failure page if the network refused it. The countdown runs only while the transaction is still idle, and "Send Now"
 * skips the wait. [lastChanceSeconds] is the length of that countdown, from the Transactions settings. At zero there is no countdown: the page waits, and only "Send Now"
 * sends.
 * [headline] and [timing] say what the network is doing, and [onSent] is told the id the network reported. [summary] is the line under the heading of On Its Way.
 * [nameDropped] says the recipient's name looks like part of an address and is not shown: Last Chance and On Its Way then say why (#3423).
 * [arrival] watches the sent transaction until it lands, and then the page says so, or until the network refuses it, and then the page says that instead.
 * Null watches nothing, and the page stays on its way.
 * [onStop] ends the send before anything is sent, [onDone] leaves the sent or failed transaction, and [onReview] is where a failure that cannot be
 * retried goes, so the owner can start the send again. [onCancel] opens the cancel of the send from its Pending Send card; null, for a transfer with
 * nothing to cancel such as the Solana one-time setup, leaves the card with no Cancel This Send row (#2805). [onPendingSend] opens Pending Send from
 * the card; null leaves its first row with no action (#2764). [droppedWords] names what the page of a dropped transaction calls it: a send, the setup
 * or an opt-in. [fromAddress] names the sender's full address on the failed page (#3766); a Bitcoin send has no single sending address and gives none.
 */
@Composable
internal fun SignedSendSteps(
    machine: SubmitMachine<*, String>,
    headline: String,
    amount: String,
    recipient: String,
    address: String,
    network: String,
    timing: String,
    fromName: String,
    fromAddress: String? = null,
    arrival: ArrivalWatch?,
    explorerUrl: (String) -> String?,
    onExplorer: (String) -> Unit,
    onSent: (String) -> Unit,
    onStop: () -> Unit,
    onDone: () -> Unit,
    onReview: () -> Unit,
    backLabel: String,
    lastChanceSeconds: Int,
    offline: String?,
    onLock: () -> Unit,
    summary: String = "$amount to $recipient",
    nameDropped: Boolean = false,
    onCancel: (() -> Unit)?,
    onPendingSend: (() -> Unit)? = null,
    droppedWords: DroppedSend = DroppedSend.SEND,
) {
    val state by machine.state.collectAsState()
    val scope = rememberCoroutineScope()
    val haptics = rememberLumioHaptics()
    when (val now = state) {
        SubmitState.Idle, SubmitState.Submitting -> {
            var remaining by remember { mutableIntStateOf(lastChanceSeconds) }
            LaunchedEffect(Unit) {
                // At zero, Lumio never sends on its own: only Send Now sends.
                if (lastChanceSeconds <= 0) return@LaunchedEffect
                while (remaining > 0 && machine.state.value is SubmitState.Idle) {
                    delay(COUNT_STEP_MS)
                    if (machine.state.value is SubmitState.Idle) remaining -= 1
                }
                if (machine.state.value is SubmitState.Idle) machine.submit()
            }
            SendLastChancePage(
                recipient = recipient,
                address = address,
                amount = amount,
                remaining = remaining,
                total = lastChanceSeconds,
                sending = now is SubmitState.Submitting,
                onSendNow = { scope.launch { machine.submit() } },
                onStop = onStop,
                backLabel = backLabel,
                offline = offline,
                onBack = onStop,
                onLock = onLock,
                nameDropped = nameDropped,
            )
        }
        is SubmitState.Sent -> {
            LaunchedEffect(now.id) {
                haptics.success()
                onSent(now.id)
            }
            val landing by remember(now.id) { arrival?.landingOf(now.id) ?: MutableStateFlow(Landing.PENDING) }.collectAsState()
            ArrivalHaptic(arrived = landing == Landing.LANDED, id = now.id, haptics = haptics)
            if (landing.failed) {
                LaunchedEffect(now.id) { haptics.failure() }
                val taken = landing == Landing.TAKEN
                val dropped = taken || landing == Landing.DROPPED
                SendOutcomePage(
                    heading = if (taken) DroppedSend.TAKEN_HEADING else if (dropped) droppedWords.heading else "It Did Not Go Through",
                    body = if (dropped) droppedWords.body else "The network did not complete this transaction, so the amount did not arrive.",
                    notes = if (dropped) {
                        val happened = if (taken) droppedWords.taken else droppedWords.happened(arrival?.network)
                        listOf("What Happened" to happened, "What You Can Do" to droppedWords.next)
                    } else {
                        listOf(
                            "What Happened" to "The network took the transaction, then did not complete it.",
                            "What You Can Do" to "The explorer shows the reason. A new send shows every detail again before Lensly signs it.",
                        )
                    },
                    detail = null,
                    primary = "Back to ${isolated(fromName)}",
                    onPrimary = onDone,
                    secondary = explorerUrl(now.id)?.let { "View on Explorer" },
                    onSecondary = { onExplorer(now.id) },
                    backLabel = backLabel,
                    onBack = onDone,
                    onLock = onLock,
                )
            } else {
                SendOnItsWayPage(
                    headline = arrival?.arrivedHeadline?.takeIf { landing == Landing.LANDED } ?: headline,
                    summary = withAddressLikeReason(summary, nameDropped),
                    network = network,
                    timing = timing,
                    recipient = recipient,
                    signedAtMs = machine.signedAtMs,
                    sentAtMs = now.sentAtMs,
                    arrived = landing == Landing.LANDED,
                    explorerLabel = explorerUrl(now.id)?.let { "View on Explorer" },
                    onExplorer = { onExplorer(now.id) },
                    onDone = onDone,
                    onCancel = onCancel,
                    backLabel = backLabel,
                    onBack = onDone,
                    onLock = onLock,
                    onPendingSend = onPendingSend,
                )
            }
        }
        is SubmitState.Failed -> {
            LaunchedEffect(Unit) { haptics.failure() }
            SendFailedPage(
                failed = now,
                amount = amount,
                fromName = fromName,
                fromAddress = fromAddress,
                onTryAgain = { if (now.retryable) scope.launch { machine.submit() } else onReview() },
                onDone = onDone,
                backLabel = backLabel,
                onLock = onLock,
            )
        }
    }
}

/**
 * The words of the page of a sent transaction that was dropped (#3321): no block holds it, so no explorer shows a reason and it paid no fee. A send
 * that replaced it (a cancel, or another send in its nonce or lease) may have moved the amount, so the page says nothing about where the amount is.
 * Each kind of transaction names its own subject: a send, the Solana one-time setup, or an Algorand opt-in (Decision 2026-12-10).
 */
internal enum class DroppedSend(val heading: String, private val noun: String, val next: String) {
    SEND(
        "Your Send Did Not Confirm",
        "send",
        "Check the account's activity before you send again. A new send shows every detail again before Lensly signs it.",
    ),
    SETUP("This Setup Did Not Confirm", "setup", "Start the setup again from the send. A new setup shows every detail again before Lensly signs it."),
    OPT_IN(
        "This Opt-In Did Not Confirm",
        "opt-in",
        "Check the account's activity before you opt in again. A new opt-in shows every detail again before Lensly signs it.",
    ),
    ;

    val body: String get() = "The network did not complete this $noun."

    /**
     * What happened once the chain shows that another transaction, one Lumio did not store, used the nonce (#3359). It makes no claim about the fee
     * (Decision 2026-12-10).
     */
    val taken: String get() = "Another transaction used this $noun's nonce, so this $noun can no longer confirm."

    /** What happened to the transaction on [network]: EVM drops one once another transaction used its nonce, Solana once its blockhash or nonce passed. */
    fun happened(network: NetworkId?): String = when {
        network?.isEvm == true -> "A confirmed transaction from this account used its nonce, so this $noun can no longer confirm. You paid no fee for it."
        network?.isSol == true -> "The network can no longer include this $noun, so it will not confirm. You paid no fee for it."
        else -> "No block included this $noun, so you paid no fee for it."
    }

    companion object {
        /** The heading once another transaction took the nonce (Decision 2026-12-10). */
        const val TAKEN_HEADING = "Your Send Is No Longer Pending"
    }
}

/**
 * The page of a signed transaction the network did not take, or may not have taken: where the [amount] is, what happened as [failed] says, and what
 * the owner can do. Try Again calls [onTryAgain], which sends the same signed bytes again when the failure is retryable and otherwise starts over; a
 * null [onTryAgain] leaves Try Again out, and the page's one action goes back to the account.
 * [notTaken] replaces the line that says where the [amount] is when the network did not take the transaction, and [notTakenHeading] the heading
 * that says nothing left the account, as a cancel's page does: a send that confirmed while its cancel was signed has left the account (#3153).
 * [startAgain] is the words after [NO_LONGER_SENDABLE] that say how to start over. [fromAddress] names the sender's full address after its name, in the
 * address face, when it is given (#3766).
 */
@Composable
internal fun SendFailedPage(
    failed: SubmitState.Failed,
    amount: String,
    fromName: String,
    fromAddress: String? = null,
    onTryAgain: (() -> Unit)?,
    onDone: () -> Unit,
    backLabel: String,
    onLock: () -> Unit,
    notTaken: String? = null,
    notTakenHeading: String? = null,
    startAgain: String = "Start the send again, and Lensly signs it afresh.",
) {
    SendOutcomePage(
        heading = if (failed.unknown) "We Couldn't Confirm It Was Sent" else notTakenHeading ?: "Nothing Left Your Account",
        body = if (failed.unknown) {
            "Your $amount may have left ${namedWithAddress(fromName, fromAddress)}. Check its activity before you try again."
        } else {
            notTaken ?: "Your $amount is still in ${namedWithAddress(fromName, fromAddress)}. The network did not take this send."
        },
        notes = listOf(
            "What Happened" to failed.message,
            "What You Can Do" to if (failed.retryable) {
                if (failed.unknown) {
                    "The network may have taken the transaction. Check the account's activity before you try again. " +
                        "Try again sends the same signed transaction, and the network may answer that it already has it."
                } else {
                    "Try Again sends the same signed transaction. Lensly does not need to sign it again."
                }
            } else if (failed.unknown) {
                "The network may have taken the transaction. Check the account's activity before you try again. " +
                    "$NO_LONGER_SENDABLE $startAgain"
            } else {
                "$NO_LONGER_SENDABLE $startAgain"
            },
        ),
        detail = failed.detail,
        bodyAddress = fromAddress,
        bodyMinHeight = 62.dp,
        noteMinHeights = listOf(104.dp, 96.dp),
        primary = if (onTryAgain != null) "Try Again" else "Back to ${isolated(fromName)}",
        onPrimary = onTryAgain ?: onDone,
        secondary = if (onTryAgain != null) "Back to ${isolated(fromName)}" else null,
        onSecondary = if (onTryAgain != null) onDone else null,
        backLabel = backLabel,
        onBack = onDone,
        onLock = onLock,
    )
}

/**
 * The confirm haptic, once, when the send lands while the page is open. A page opened after the send had landed stays quiet: the owner already knows.
 */
@Composable
internal fun ArrivalHaptic(arrived: Boolean, id: String, haptics: LumioHaptics) {
    val landedOnOpen = remember(id) { arrived }
    LaunchedEffect(arrived) {
        if (arrived && !landedOnOpen) haptics.success()
    }
}
