package app.lumio.evm

import app.lumio.DebugEvmFunds
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.sched.Priority
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxStore
import app.lumio.send.cancel.EvmFee
import app.lumio.send.cancel.ReplacementFee
import java.math.BigInteger
import java.util.Locale

/**
 * The cancel of a pending EVM send (#2805): a transaction from the sending account to itself, of 0 in the native coin with no data, in the send's
 * nonce, at a fee that the network takes as a replacement. A token send's cancel calls no token, so it moves no token. Only one of the send and its
 * cancel can confirm. The cancel is a [PreparedSend] under the send's own ID, so its broadcast is stored as the next attempt of the send.
 */
object EvmCancel {
    private val TRANSFER = BigInteger.valueOf(EvmSend.TRANSFER_GAS)
    private val TWO = BigInteger.valueOf(2)
    private val MAX_ESTIMATE = BigInteger.valueOf(EvmSend.MAX_TRANSFER_ESTIMATE)

    /** The cancel page's words when the endpoint estimates the cancel above [EvmSend.MAX_TRANSFER_ESTIMATE] (#3069). */
    private val ESTIMATE_TOO_HIGH = "The endpoint estimated more than %,d gas for this cancel, far more than a plain transfer costs. Lumio did not build the cancel."
        .format(Locale.US, EvmSend.MAX_TRANSFER_ESTIMATE)

    /**
     * The cancel of the send [sendId] from [from], the account [index] of its wallet, on [chain], whose broadcasts are [attempts]. Its nonce is the
     * attempts' slot, and its fee is [fast] raised to the replacement minimum ([ReplacementFee.evmCancelFee]). Throws IllegalArgumentException when the
     * attempts are not this send's on [chain], hold no common nonce, or do not hold their fee terms.
     */
    fun build(
        chain: EvmChain,
        index: Int,
        from: String,
        sendId: String,
        attempts: List<SendAttempt>,
        fast: EvmFee,
        gasLimit: BigInteger,
        balanceWei: BigInteger,
    ): PreparedSend {
        require(attempts.isNotEmpty()) { "This send has no attempt." }
        val network = TxStore.networkKey(NetworkId(Networks.evm(chain.chainId), chain.testnet))
        require(attempts.all { it.chain == network && it.sendId == sendId }) { "These attempts are not this send's." }
        val nonces = attempts.map { (it.slot as? AttemptSlot.Evm)?.nonce }.toSet()
        val nonce = requireNotNull(nonces.singleOrNull()) { "The attempts of this send do not share one nonce." }
        val fee = ReplacementFee.evmCancelFee(fast, attempts)
        return PreparedSend(
            chain = chain,
            index = index,
            from = from,
            to = from,
            valueWei = BigInteger.ZERO,
            nonce = nonce,
            gasLimit = gasLimit,
            maxFeePerGas = fee.maxFeePerGas,
            maxPriorityFeePerGas = fee.maxPriorityFeePerGas,
            balanceWei = balanceWei,
            sendId = sendId,
        )
    }

    /**
     * The cancel that Lensly signs together with [send] (#2806), or null when [signsCancel] is false: the paired Lensly did not announce in its
     * pairing that it signs one, and Lensly 1.3.0 refuses a request that carries one, so the request stays as it was. The cancel is taken at send
     * time: 0 to the sending account with no data, in the send's nonce, at the Fast stop of [suggested], the network's suggested fee for the send,
     * raised to the replacement minimum over the send itself ([ReplacementFee.evmCancelFee]), with the gas of a plain transfer.
     */
    fun presigned(send: PreparedSend, suggested: EvmFee, signsCancel: Boolean): PreparedSend? {
        if (!signsCancel) return null
        val least = EvmFee(ReplacementFee.evmMinimum(send.maxFeePerGas), ReplacementFee.evmMinimum(send.maxPriorityFeePerGas))
        val fee = ReplacementFee.evmCancelFee(ReplacementFee.evmFast(suggested), least)
        return PreparedSend(
            chain = send.chain,
            index = send.index,
            from = send.from,
            to = send.from,
            valueWei = BigInteger.ZERO,
            nonce = send.nonce,
            gasLimit = TRANSFER,
            maxFeePerGas = fee.maxFeePerGas,
            maxPriorityFeePerGas = fee.maxPriorityFeePerGas,
            balanceWei = send.balanceWei,
            sendId = send.sendId,
            confirmedNonce = send.confirmedNonce,
        )
    }

    /**
     * Whether [cancel] is a cancel of [send]: the same chain, account, transaction type and nonce, 0 to the sending account with no data, and a fee cap
     * and a priority fee each above the send's. Only such a cancel is kept with its send (#2806).
     */
    fun isCancelOf(cancel: PreparedSend, send: PreparedSend): Boolean {
        val a = cancel.tx
        val b = send.tx
        val sameSlot = a.chainId == b.chainId && a.type == b.type && a.nonce == b.nonce && cancel.index == send.index && cancel.from == send.from
        val movesNothing = a.to.equals(send.from, ignoreCase = true) && a.value.signum() == 0 && a.data == "0x" && cancel.token == null
        val paysMore = cancel.maxFeePerGas > send.maxFeePerGas && cancel.maxPriorityFeePerGas > send.maxPriorityFeePerGas
        return sameSlot && movesNothing && paysMore
    }

    /**
     * Why [cancel] cannot go to Lensly, or null when it can: the balance does not cover what it can cost at its fees (#3049). The
     * review shows it as soon as the cancel loads, as a send's amount page does, and Change Fee stays open to lower the fee.
     */
    fun refusal(cancel: PreparedSend): String? {
        if (cancel.maxCostWei <= cancel.balanceWei) return null
        val chain = cancel.chain
        return "The balance is ${EvmFormat.amount(cancel.balanceWei, chain.decimals, chain.symbol)}, " +
            "but this cancel can cost up to ${EvmFormat.amount(cancel.maxCostWei, chain.decimals, chain.symbol)} at these fees."
    }

    /**
     * [cancel] with the gas limit and the fees of [edited], as the fee sheet applied them. The nonce, the parties, the amount and the send's ID stay the
     * cancel's, so no edit in the sheet can move the cancel out of the send's slot.
     */
    fun withFees(cancel: PreparedSend, edited: PreparedSend): PreparedSend = PreparedSend(
        chain = cancel.chain,
        index = cancel.index,
        from = cancel.from,
        to = cancel.from,
        valueWei = BigInteger.ZERO,
        nonce = cancel.nonce,
        gasLimit = edited.gasLimit,
        maxFeePerGas = edited.maxFeePerGas,
        maxPriorityFeePerGas = edited.maxPriorityFeePerGas,
        balanceWei = cancel.balanceWei,
        sendId = cancel.sendId,
        confirmedNonce = cancel.confirmedNonce,
    )

    /**
     * The gas limit of a cancel whose transfer the endpoint estimates at [estimate]: a plain transfer's 21,000 when that is the estimate, since a value
     * transfer to an account with no code costs exactly that, and otherwise the send's own margin ([EvmSend.gasLimitOf]).
     */
    internal fun gasLimitOf(estimate: BigInteger): BigInteger = if (estimate == TRANSFER) TRANSFER else EvmSend.gasLimitOf(estimate)

    /**
     * Reads what the cancel of the send [sendId] needs on [chain] and builds it ([build]): the balance, the network's suggested fee, whose Fast stop
     * starts the fee, and the gas of a 0 transfer to [from]. An estimate above the send's ceiling ([EvmSend.MAX_TRANSFER_ESTIMATE]) builds no cancel:
     * it throws [RpcFailure] with the words the cancel page shows (#3069). It reads through the RPC scheduler, so the caller runs it off the main thread.
     */
    suspend fun prepare(reads: EvmReads, chain: EvmChain, from: String, index: Int, sendId: String, attempts: List<SendAttempt>): PreparedSend {
        // Debug builds only: a funded balance, as the send has. Release builds read the network.
        val balance = DebugEvmFunds.balance() ?: reads.balance(chain, from, Priority.FOREGROUND)
        val quote = reads.fees(chain, Priority.FOREGROUND)
        val fast = ReplacementFee.evmFast(EvmFee(quote.baseFee * TWO + quote.priorityFee, quote.priorityFee))
        val estimate = reads.estimateGas(chain, from, from, BigInteger.ZERO, "0x", Priority.FOREGROUND)
        if (estimate > MAX_ESTIMATE) throw RpcFailure(RpcFailure.Reason.ERROR, ESTIMATE_TOO_HIGH)
        val gas = gasLimitOf(estimate)
        return build(chain, index, from, sendId, attempts, fast, gas, balance)
    }
}
