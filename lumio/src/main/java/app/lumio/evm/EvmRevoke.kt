package app.lumio.evm

import app.lumio.DebugEvmFunds
import app.lumio.data.sched.Priority
import app.lumio.tokens.Token
import java.math.BigInteger
import java.util.Locale

/**
 * The revoke of an ERC-20 approval (#2762): a [PreparedSend] of [SendKind.REVOKE] from the owner's account to the token contract, of 0 in the native
 * coin, with approve(spender, 0) as its only data. It moves no coin and no token; it sets what the spender may still take from the account to 0.
 * Lensly reads it as "Approves <spender> to spend 0 <symbol>." with no warning. The revoke of an allowance held inside Permit2 (#3341) is a
 * [SendKind.PERMIT2_REVOKE] instead: it calls Permit2 with approve(token, spender, 0, 0).
 */
object EvmRevoke {
    private val ADDRESS = Regex("0x[0-9a-fA-F]{40}")
    private val ZERO_ADDRESS = "0x" + "0".repeat(40)
    private val TWO = BigInteger.valueOf(2)
    private val MAX_ESTIMATE = BigInteger.valueOf(EvmSend.MAX_TRANSFER_ESTIMATE)

    /** The words of the refusal when the endpoint estimates the revoke above [EvmSend.MAX_TRANSFER_ESTIMATE], as a cancel's (#3069). */
    internal val ESTIMATE_TOO_HIGH = "The endpoint estimated more than %,d gas for this revoke, far more than an approval costs. Lumio did not build the revoke."
        .format(Locale.US, EvmSend.MAX_TRANSFER_ESTIMATE)

    /**
     * Throws IllegalArgumentException unless [token]'s contract and [spender] are each 0x and 40 hex digits whose capitals, if mixed, match the EIP-55
     * checksum, and neither is the zero address: no token lives there and no approval names it.
     */
    internal fun requireRevocable(token: Token, spender: String) {
        require(ADDRESS.matches(token.contract) && !SendInput.checksumMismatch(token.contract)) { "The token contract is not an EVM address." }
        require(ADDRESS.matches(spender) && !SendInput.checksumMismatch(spender)) { "The spender is not an EVM address." }
        require(!spender.equals(ZERO_ADDRESS, ignoreCase = true)) { "The zero address is no spender." }
        require(!token.contract.equals(ZERO_ADDRESS, ignoreCase = true)) { "The zero address is no token." }
    }

    /**
     * Reads what the revoke of [spender]'s allowance on [token] from [from], the account [index] of its wallet, needs on [chain] and builds it, of the
     * allowance held inside Permit2 when [permit2] is true: the
     * balance, the pending nonce, the fees as a send takes them (twice the next base fee plus the priority fee) and the gas of the approve call
     * itself, times 1.5 ([EvmSend.gasLimitOf]). Throws IllegalArgumentException before any read for a [token] of another chain or an address
     * [requireRevocable] refuses. An estimate the endpoint refuses (an error or an answer that does not read, as [EvmSend] takes it), or one above
     * [EvmSend.MAX_TRANSFER_ESTIMATE], builds no revoke: it throws [NoEstimate] (Decision 2026-12-10, #2762 D5(a): a revoke whose gas estimate fails
     * is refused). Any other failed estimate, such as a rate limit or no answer, and a failed read of the balance, the nonce or the fees throw
     * [RpcFailure] (Decision 2026-12-10). It reads through the RPC scheduler, so the caller runs it off the main thread.
     */
    suspend fun prepare(reads: EvmReads, chain: EvmChain, from: String, index: Int, token: Token, spender: String, permit2: Boolean = false): PreparedSend {
        require(token.chainId == chain.chainId) { "This token is on another network." }
        requireRevocable(token, spender)
        // Debug builds only: a funded balance, as the send has. Release builds read the network.
        val balance = DebugEvmFunds.balance() ?: reads.balance(chain, from, Priority.FOREGROUND)
        val counts = reads.pendingNonce(chain, from, Priority.FOREGROUND)
        val fees = reads.fees(chain, Priority.FOREGROUND)
        val draft = PreparedSend(
            chain, index, from, spender, BigInteger.ZERO, counts.pending, BigInteger.valueOf(EvmSend.TRANSFER_GAS),
            fees.baseFee * TWO + fees.priorityFee, fees.priorityFee, balance, token, confirmedNonce = counts.confirmed,
            kind = if (permit2) SendKind.PERMIT2_REVOKE else SendKind.REVOKE,
        )
        // The estimate is of the very call the revoke signs.
        val tx = draft.tx
        val estimate = try {
            reads.estimateGas(chain, from, checkNotNull(tx.to), tx.value, tx.data, Priority.FOREGROUND)
        } catch (e: RpcFailure) {
            if (e.reason == RpcFailure.Reason.ERROR || e.reason == RpcFailure.Reason.MALFORMED) throw NoEstimate(null, e) else throw e
        }
        if (estimate > MAX_ESTIMATE) throw NoEstimate(ESTIMATE_TOO_HIGH)
        return draft.withFees(draft.nonce, EvmSend.gasLimitOf(estimate), draft.maxFeePerGas, draft.maxPriorityFeePerGas)
    }

    /**
     * No revoke was built because its gas was not estimated: the endpoint refused the estimate, or [words] say it estimated more than an approval
     * costs ([ESTIMATE_TOO_HIGH]). A failed estimate most likely means the call reverts, so it could fail and still cost a fee.
     */
    class NoEstimate(val words: String?, cause: Throwable? = null) : Exception(words ?: "The endpoint gave no gas estimate for this revoke.", cause)

    /** [send] with its ID set to [sendId], the send whose attempts a revoke at its nonce joins (#2764). Its transaction and signature are the same. */
    internal fun inSend(send: PreparedSend, sendId: String): PreparedSend = PreparedSend(
        send.chain, send.index, send.from, send.to, send.valueWei, send.nonce, send.gasLimit, send.maxFeePerGas, send.maxPriorityFeePerGas,
        send.balanceWei, send.token, send.tokenBalance, sendId = sendId, confirmedNonce = send.confirmedNonce, kind = send.kind,
    )
}
