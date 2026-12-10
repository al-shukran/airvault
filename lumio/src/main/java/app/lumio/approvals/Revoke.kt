package app.lumio.approvals

import app.lumio.data.net.NetworkId
import app.lumio.data.provider.EvmReceipt
import app.lumio.data.sched.Priority
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmReads
import app.lumio.evm.EvmRevoke
import app.lumio.evm.PreparedSend
import app.lumio.evm.SendKind
import app.lumio.send.Landing
import app.lumio.send.SendArrivals
import app.lumio.tokens.Erc20
import app.lumio.tokens.Permit2
import java.math.BigInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Where a revoke stands once Lensly signed it (#2762 T6). Only an allowance read of 0 at or after the block of its receipt makes it [Revoked]: a
 * receipt alone says the transaction ran, not what the spender may still take.
 */
sealed interface RevokeState {
    /** Sent, and no receipt yet. */
    data object Pending : RevokeState

    /** Its receipt says it failed: it ran and changed nothing, and its fee was paid. */
    data object Reverted : RevokeState

    /** No receipt, and another confirmed transaction used its nonce: it can no longer confirm, and no fee was paid for it. */
    data object Dropped : RevokeState

    /** The network did not take it: nothing was sent. */
    data object NotTaken : RevokeState

    /** The broadcast's outcome is unknown: the network may have taken it, and nothing follows it. Its row says the revoke is not confirmed. */
    data object Unknown : RevokeState

    /** Confirmed, and the allowance after it could not be read yet. It may still be above 0, and the watch reads it again. */
    data object Unread : RevokeState

    /** Confirmed, and the allowance read at or after its block is 0, at the clock time [atMs] of that read. */
    data class Revoked(val atMs: Long) : RevokeState

    /** Confirmed, and the allowance read at or after its block is still [allowance], above 0. */
    data class StillOpen(val allowance: BigInteger) : RevokeState
}

/** The chain reads that follow a sent revoke. Any failure throws. */
interface RevokeReads {
    /** The count of [owner]'s confirmed transactions on [chain]. */
    suspend fun confirmedNonce(chain: EvmChain, owner: String): Long

    /** The receipt of the transaction [hash], or null while there is none. */
    suspend fun receipt(chain: EvmChain, hash: String): EvmReceipt?

    /** The newest block an endpoint holds on [chain]. */
    suspend fun head(chain: EvmChain): Long

    /** What [spender] may still take of [owner]'s [token], from an endpoint that holds block [minBlock]: one behind it answers from older state (#3179). */
    suspend fun allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): BigInteger

    /** What [spender] may still move of [owner]'s [token] through Permit2 (#3341), and until when, from an endpoint that holds block [minBlock]. */
    suspend fun permit2Allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): Permit2.Allowance

    /** The time of block [height], in seconds, from an endpoint that holds it. */
    suspend fun blockTime(chain: EvmChain, height: Long): Long
}

/**
 * What [spender] can move of [owner]'s [token] by the approval a revoke sets to 0, read from an endpoint that holds block [at]: the token's own
 * allowance, or for a [permit2] revoke the allowance Permit2 holds (#3341). Permit2 lets no one move an allowance once the block time is past its
 * expiration, so one that expired before block [at]'s time reads 0, as the approvals scan leaves it off the list. The review and the watch both read it.
 */
suspend fun RevokeReads.openAllowance(chain: EvmChain, token: String, owner: String, spender: String, permit2: Boolean, at: Long): BigInteger {
    if (!permit2) return allowance(chain, token, owner, spender, at)
    val held = permit2Allowance(chain, token, owner, spender, at)
    return if (held.amount.signum() == 0 || held.expiration < blockTime(chain, at)) BigInteger.ZERO else held.amount
}

/** [RevokeReads] through the app's EVM reads, in the background, as a send's watch reads. */
class EvmRevokeReads(private val reads: EvmReads) : RevokeReads {
    override suspend fun confirmedNonce(chain: EvmChain, owner: String): Long = reads.nonce(chain, owner, pending = false, Priority.BACKGROUND)

    override suspend fun receipt(chain: EvmChain, hash: String): EvmReceipt? = reads.receipt(chain, hash)

    override suspend fun head(chain: EvmChain): Long = reads.head(chain, Priority.BACKGROUND)

    override suspend fun allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): BigInteger =
        Erc20.allowanceOf(reads.heldCall(chain, token, Erc20.allowance(owner, spender), minBlock))

    override suspend fun permit2Allowance(chain: EvmChain, token: String, owner: String, spender: String, minBlock: Long): Permit2.Allowance =
        Permit2.allowanceOf(reads.heldCall(chain, Permit2.ADDRESS, Permit2.allowance(owner, token, spender), minBlock))

    override suspend fun blockTime(chain: EvmChain, height: Long): Long = reads.blockTime(chain, height)
}

/**
 * Where the sent revoke [send] stands, read on each poll of its watch ([SendArrivals]); each new state goes to [report]. A failed receipt is
 * [RevokeState.Reverted]. With no receipt, the account's confirmed nonce past the revoke's drops it, on the second poll in a row that sees it and after
 * one more receipt read, as a send's watch does (EvmSendLanding). A successful receipt is followed by an allowance read from an endpoint that holds its
 * block, or the head when the receipt names no block (Decision 2026-12-10): 0 is [RevokeState.Revoked], above 0 [RevokeState.StillOpen], and both end the watch. A failed allowance read is [RevokeState.Unread] and keeps
 * the watch reading it, with no new timer: the watch's own backoff reads it again. The receipt is not read again once it has a block.
 */
class RevokeLanding(
    private val reads: RevokeReads,
    private val send: PreparedSend,
    private val report: (RevokeState) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val token = checkNotNull(send.token) { "A revoke names its token." }
    private var noticed = false
    private var block: Long? = null

    init {
        require(send.kind == SendKind.REVOKE || send.kind == SendKind.PERMIT2_REVOKE) { "Only a revoke is watched as one." }
    }

    suspend fun landing(hash: String): Landing {
        block?.let { return allowanceAfter(it) }
        val nonceUsed = reads.confirmedNonce(send.chain, send.from) > send.nonce
        val receipt = reads.receipt(send.chain, hash)
        if (receipt != null || !nonceUsed) {
            noticed = false
            return receipt?.let { confirmed(it) } ?: Landing.PENDING
        }
        if (!noticed) {
            noticed = true
            return Landing.PENDING
        }
        val last = reads.receipt(send.chain, hash)
        if (last != null) return confirmed(last)
        report(RevokeState.Dropped)
        return Landing.DROPPED
    }

    private suspend fun confirmed(receipt: EvmReceipt): Landing {
        if (!receipt.success) {
            report(RevokeState.Reverted)
            return Landing.REFUSED
        }
        // A mined receipt with no block gains none by being read again: the allowance is read at the head (Decision 2026-12-10).
        val at = receipt.blockNumber ?: try {
            reads.head(send.chain)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report(RevokeState.Unread)
            return Landing.PENDING
        }
        block = at
        return allowanceAfter(at)
    }

    private suspend fun allowanceAfter(at: Long): Landing {
        val allowance = try {
            // A Permit2 revoke sets the amount Permit2 holds to 0; the token's own allowance is another approval.
            reads.openAllowance(send.chain, token.contract, send.from, send.to, permit2 = send.kind == SendKind.PERMIT2_REVOKE, at)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report(RevokeState.Unread)
            return Landing.PENDING
        }
        report(if (allowance.signum() == 0) RevokeState.Revoked(clock()) else RevokeState.StillOpen(allowance))
        return Landing.LANDED
    }
}

/**
 * The revokes the open vault follows, by the approval each one revokes: the state of the last one sent for it. They live as long as the watches of
 * [arrivals]: the vault drops them when it locks ([clear]), and nothing is stored. After a lock, a new check reads the real allowance.
 */
class RevokeWatches(private val arrivals: SendArrivals) {
    private val current = MutableStateFlow<Map<ApprovalKey, RevokeState>>(emptyMap())
    private val txids = HashMap<ApprovalKey, String>()

    /** The state of each followed revoke. */
    val states: StateFlow<Map<ApprovalKey, RevokeState>> = current.asStateFlow()

    /**
     * Follows the revoke [send] of [key], sent as [txid] on [network], with a watch that reads [reads] and posts the arrival notice. A later revoke of
     * the same approval takes its place; the same transaction asked for again starts nothing.
     */
    fun watch(key: ApprovalKey, network: NetworkId, txid: String, reads: RevokeReads, send: PreparedSend) {
        synchronized(this) {
            if (txids[key] == txid) return
            txids[key] = txid
            set(key, RevokeState.Pending)
        }
        val landing = RevokeLanding(reads, send, report = { state -> synchronized(this) { if (txids[key] == txid) set(key, state) } })
        arrivals.watch(network, txid, notify = true) { landing.landing(txid) }
    }

    /** The network did not take the revoke of [key]: nothing was sent, so the approval is as it was. */
    @Synchronized
    fun notTaken(key: ApprovalKey) {
        txids.remove(key)
        set(key, RevokeState.NotTaken)
    }

    /** The broadcast of the revoke of [key] had an unknown outcome: it may be on its way, so the approval's row says the revoke is not confirmed. */
    @Synchronized
    fun unknown(key: ApprovalKey) {
        txids.remove(key)
        set(key, RevokeState.Unknown)
    }

    /** Forgets every revoke. The vault calls it when it locks. */
    @Synchronized
    fun clear() {
        txids.clear()
        current.value = emptyMap()
    }

    private fun set(key: ApprovalKey, state: RevokeState) {
        current.value = current.value + (key to state)
    }
}

/** The line a list row shows under its value while its revoke is followed (frame list-failed), or [CONFIRMING] in place of the value. */
enum class RevokeMark(val words: String?) {
    CONFIRMING(null),
    FAILED("Revoke failed"),
    NOT_CHECKED("Not checked"),
    STILL_OPEN("Still open"),
    NOT_CONFIRMED("Revoke not confirmed"),
}

/** The row's mark for this state; null for a revoke whose allowance read 0, whose row leaves the list. */
fun RevokeState.mark(): RevokeMark? = when (this) {
    RevokeState.Pending -> RevokeMark.CONFIRMING
    RevokeState.Reverted, RevokeState.Dropped, RevokeState.NotTaken -> RevokeMark.FAILED
    RevokeState.Unread -> RevokeMark.NOT_CHECKED
    RevokeState.Unknown -> RevokeMark.NOT_CONFIRMED
    is RevokeState.StillOpen -> RevokeMark.STILL_OPEN
    is RevokeState.Revoked -> null
}

/**
 * [checks] without the rows of approvals whose revoke read 0 ([RevokeState.Revoked]) after their network's check started ([startedAt], clock time by
 * chain ID). A check that started after that read and still shows the row read it above 0 again, so the row stays.
 */
fun withoutRevoked(checks: Map<Long, ApprovalCheck>, states: Map<ApprovalKey, RevokeState>, startedAt: Map<Long, Long>): Map<Long, ApprovalCheck> {
    val gone = states.filter { (key, state) -> state is RevokeState.Revoked && (startedAt[key.chainId] ?: Long.MIN_VALUE) < state.atMs }.keys
    if (gone.isEmpty()) return checks
    fun List<ApprovalRow>.kept() = filter { it.key() !in gone }
    return checks.mapValues { (_, check) ->
        when (check) {
            is ApprovalCheck.Done -> ApprovalCheck.Done(check.rows.kept())
            is ApprovalCheck.Checking -> ApprovalCheck.Checking(check.found.kept())
            else -> check
        }
    }
}

/** What the review of a revoke can show, from the reads it needs ([reviewOf]). [allowance] is the allowance read now, when it was read. */
sealed interface RevokeReview {
    /** The revoke is built and the account holds its fee: Show to Lensly. */
    data class Ready(val send: PreparedSend, val allowance: BigInteger) : RevokeReview

    /** The revoke is built, and the account holds less than it can cost: the review says so and offers no Show to Lensly. */
    data class NoFunds(val send: PreparedSend, val allowance: BigInteger) : RevokeReview

    /** The allowance reads 0 now: there is nothing to revoke and no fee to pay. */
    data object Zero : RevokeReview

    /** A read the revoke needs failed (the allowance, balance, nonce or fees), so nothing was built. */
    data class ReadFailed(val allowance: BigInteger?) : RevokeReview

    /** The endpoint gave no usable gas estimate, so the revoke was refused (Decision 2026-12-10, D5(a)); [words] are the reason when it has one. */
    data class NoEstimate(val words: String?, val allowance: BigInteger) : RevokeReview
}

/**
 * The review of a revoke: the allowance read now ([allowance]), then, above 0, the revoke built from the chain's reads ([prepare]). Every failure is
 * caught and named, and no failure builds a revoke.
 */
suspend fun reviewOf(allowance: suspend () -> BigInteger, prepare: suspend () -> PreparedSend): RevokeReview {
    val now = try {
        allowance()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return RevokeReview.ReadFailed(null)
    }
    if (now.signum() == 0) return RevokeReview.Zero
    val send = try {
        prepare()
    } catch (e: CancellationException) {
        throw e
    } catch (e: EvmRevoke.NoEstimate) {
        return RevokeReview.NoEstimate(e.words, now)
    } catch (e: Exception) {
        return RevokeReview.ReadFailed(now)
    }
    return if (send.balanceWei < send.maxCostWei) RevokeReview.NoFunds(send, now) else RevokeReview.Ready(send, now)
}
