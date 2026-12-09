package app.lumio.send.cancel

import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import java.math.BigInteger

/** The fee per gas of an EVM transaction: its fee cap and its priority fee, in wei. A legacy transaction holds its one gas price in both. */
data class EvmFee(val maxFeePerGas: BigInteger, val maxPriorityFeePerGas: BigInteger)

/**
 * The least fee a transaction must pay to take the slot of a pending one, and the fee a cancel starts with (Decision 2026-12-07, #2805): the network's
 * current Fast fee, each field raised to the replacement minimum when it is lower.
 *
 * EVM: go-ethereum's pool (core/txpool/legacypool/list.go, list.Add, PriceBump 10) takes a transaction in a used nonce only when its fee cap and its
 * priority fee are each at least 10 % above the pending one's. Every field is measured against the highest such field of the send's pending attempts.
 */
object ReplacementFee {
    private val HUNDRED = BigInteger.valueOf(100)
    private val BUMPED = BigInteger.valueOf(110)
    private val TWO = BigInteger.valueOf(2)

    /** The least fee per gas a replacement of a transaction paying [old] per gas must pay: max(old + 1 wei, ceil(old x 110 / 100)). */
    fun evmMinimum(old: BigInteger): BigInteger {
        val bumped = (old * BUMPED + HUNDRED - BigInteger.ONE) / HUNDRED
        return bumped.max(old + BigInteger.ONE)
    }

    /**
     * The Fast stop of the fee sheet (NetworkFeeSheet, FeeStop.Fast) for a send whose suggested fee is [suggested]: twice the priority fee, and the fee
     * cap raised by the same amount.
     */
    fun evmFast(suggested: EvmFee): EvmFee = EvmFee(
        maxFeePerGas = suggested.maxFeePerGas + suggested.maxPriorityFeePerGas,
        maxPriorityFeePerGas = suggested.maxPriorityFeePerGas * TWO,
    )

    /**
     * The least fee a replacement of the pending [attempts] must pay, field by field. Throws IllegalArgumentException when no attempt is pending, or when a
     * pending attempt does not hold its fee terms (stored before they were kept), since no minimum can then be shown to be met.
     */
    fun evmMinimum(attempts: List<SendAttempt>): EvmFee {
        val pending = attempts.filter { it.status == AttemptStatus.PENDING }
        require(pending.isNotEmpty()) { "No attempt of this send is pending." }
        val fees = pending.map { attempt ->
            val cap = requireNotNull(attempt.maxFeePerGas) { "An attempt of this send does not hold its fee." }
            val detail = requireNotNull(attempt.feeDetail as? AttemptFeeDetail.Evm) { "An attempt of this send does not hold its fee." }
            EvmFee(cap, detail.maxPriorityFeePerGas)
        }
        return EvmFee(
            maxFeePerGas = evmMinimum(fees.maxOf { it.maxFeePerGas }),
            maxPriorityFeePerGas = evmMinimum(fees.maxOf { it.maxPriorityFeePerGas }),
        )
    }

    /**
     * The fee a cancel of the pending [attempts] starts with: [fast], each field raised to [evmMinimum] of the attempts when it is lower. The fee cap is
     * never below the priority fee.
     */
    fun evmCancelFee(fast: EvmFee, attempts: List<SendAttempt>): EvmFee {
        val least = evmMinimum(attempts)
        val tip = fast.maxPriorityFeePerGas.max(least.maxPriorityFeePerGas)
        return EvmFee(maxFeePerGas = fast.maxFeePerGas.max(least.maxFeePerGas).max(tip), maxPriorityFeePerGas = tip)
    }
}
