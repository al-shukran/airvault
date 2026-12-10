package app.lumio.send.cancel

import app.lumio.btc.MAX_FEE_RATE
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptStatus
import app.lumio.data.tx.SendAttempt
import app.lumio.send.solana.SolanaSend
import java.math.BigInteger

/** The fee per gas of an EVM transaction: its fee cap and its priority fee, in wei. A legacy transaction holds its one gas price in both. */
data class EvmFee(val maxFeePerGas: BigInteger, val maxPriorityFeePerGas: BigInteger)

/**
 * The least fee a transaction must pay to take the slot of a pending one, and the fee a cancel starts with (Decision 2026-12-07, #2805): the network's
 * current Fast fee, each field raised to the replacement minimum when it is lower.
 *
 * EVM: go-ethereum's pool (core/txpool/legacypool/list.go, list.Add, PriceBump 10) takes a transaction in a used nonce only when its fee cap and its
 * priority fee are each at least 10 % above the pending one's. Every field is measured against the highest such field of the send's pending attempts.
 *
 * Bitcoin (BIP125 rules 3 and 4, Bitcoin Core's rate rule): the absolute fee at least the fee of the pending attempt it takes the place of, plus
 * [INCREMENTAL_RELAY_SAT_PER_VB] for each of its own vbytes, and its fee rate above that attempt's. The attempts of one send each spend every coin of the
 * attempt they replace (BtcSend.plan with a replaced attempt, BtcCancel.plan), so any two of them conflict and a pool holds at most one: the highest fee
 * and the highest rate among them cover whichever one a node holds.
 *
 * Solana: no minimum. The first transaction a leader processes lands; the fee does not decide it. A cancel turns the Priority Fee switch on.
 *
 * Algorand: no replacement minimum; a transaction in a pending send's lease is placed only above the fee of every attempt (AlgorandSlot). A cancel starts at
 * [ALGORAND_CANCEL_MULTIPLE] times the network's minimum fee (Decision 2026-12-09, #2797: the approved frames draw 0.01 ALGO), raised to the network's
 * fee per byte of the cancel's signed size when that is higher (Decision 2026-12-10, #3154; AlgorandSlot.cancelFeeOf).
 */
object ReplacementFee {
    /**
     * The fee rate a replacement pays for its own size on top of the fees it replaces (BIP125 rule 4), in sat/vB. Bitcoin Core's incremental relay
     * fee is 100 sat/kvB on master and 1,000 sat/kvB in older releases, so 1 sat/vB meets both.
     */
    const val INCREMENTAL_RELAY_SAT_PER_VB = 1L

    private val HUNDRED = BigInteger.valueOf(100)
    private val BUMPED = BigInteger.valueOf(110)
    private val TWO = BigInteger.valueOf(2)
    private val THOUSAND = BigInteger.valueOf(1_000)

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
    fun evmCancelFee(fast: EvmFee, attempts: List<SendAttempt>): EvmFee = evmCancelFee(fast, evmMinimum(attempts))

    /**
     * The fee of a cancel that must pay at least [least] per gas: [fast], each field raised to [least] when it is lower. The fee cap is never below the
     * priority fee.
     */
    fun evmCancelFee(fast: EvmFee, least: EvmFee): EvmFee {
        val tip = fast.maxPriorityFeePerGas.max(least.maxPriorityFeePerGas)
        return EvmFee(maxFeePerGas = fast.maxFeePerGas.max(least.maxFeePerGas).max(tip), maxPriorityFeePerGas = tip)
    }

    /**
     * The least fee, in sat, a Bitcoin transaction of [vsize] vbytes pays to replace the pending [attempts], the attempts of one send: the highest of their
     * fees plus [INCREMENTAL_RELAY_SAT_PER_VB] for each of its own vbytes, and a rate above the rate of each of them in whole sat per 1,000 vB rounded down,
     * the unit Bitcoin Core compares them in (CFeeRate, #3143). Any two attempts of one send conflict, so a pool holds only one of them, and the fees are
     * not added up (PR #3244 review). Throws IllegalArgumentException when no attempt is pending, or when a pending attempt does not hold its virtual size.
     */
    fun bitcoinMinimumFee(attempts: List<SendAttempt>, vsize: Long): Long {
        require(vsize > 0) { "A transaction has a size." }
        val pending = attempts.filter { it.status == AttemptStatus.PENDING }
        require(pending.isNotEmpty()) { "No attempt of this send is pending." }
        val size = BigInteger.valueOf(vsize)
        val relay = pending.maxOf { it.plannedFee } + size * BigInteger.valueOf(INCREMENTAL_RELAY_SAT_PER_VB)
        val aboveRate = pending.maxOf { attempt ->
            val detail = requireNotNull(attempt.feeDetail as? AttemptFeeDetail.Bitcoin) { "An attempt of this send does not hold its size." }
            // The smallest fee whose rate, floor(fee * 1000 / vsize), is above the attempt's, floor(oldFee * 1000 / oldVsize); it is then above the exact rate too.
            val above = attempt.plannedFee * THOUSAND / BigInteger.valueOf(detail.vsize) + BigInteger.ONE
            (above * size + THOUSAND - BigInteger.ONE) / THOUSAND
        }
        return relay.max(aboveRate).longValueExact()
    }

    /**
     * The fee rate, in sat/vB, a Bitcoin cancel of [cancelVsize] vbytes starts with: [fastRate], the Fast stop of the fee sheet, raised when it is lower to
     * the least whole rate at which the cancel pays [bitcoinMinimumFee] of the pending [attempts], and lowered when it is higher to [MAX_FEE_RATE], the
     * highest rate the fee field accepts. Null when that least rate is above [MAX_FEE_RATE]: no rate the field accepts replaces the pending send.
     */
    fun bitcoinCancelRate(fastRate: Double, attempts: List<SendAttempt>, cancelVsize: Long): Double? {
        val least = bitcoinMinimumFee(attempts, cancelVsize)
        val leastRate = ((least + cancelVsize - 1) / cancelVsize).toDouble()
        return if (leastRate > MAX_FEE_RATE) null else fastRate.coerceIn(leastRate, MAX_FEE_RATE)
    }

    /** How many times the network's minimum fee an Algorand cancel pays. */
    const val ALGORAND_CANCEL_MULTIPLE = 10L

    /**
     * The fee, in microAlgos, of an Algorand cancel of [attempts] on a network whose minimum fee is [minFee]: [ALGORAND_CANCEL_MULTIPLE] times it, raised
     * when it is not above every attempt's fee to one microAlgo above the highest.
     */
    fun algorandCancelFee(minFee: Long, attempts: List<SendAttempt>): BigInteger {
        val tenfold = BigInteger.valueOf(minFee).multiply(BigInteger.valueOf(ALGORAND_CANCEL_MULTIPLE))
        val above = attempts.maxOfOrNull { it.plannedFee }?.add(BigInteger.ONE) ?: BigInteger.ZERO
        return tenfold.max(above)
    }

    /** The priority fee, in lamports, a Solana cancel starts with: the Priority Fee switch on, as a SOL send pays it. Solana has no replacement minimum. */
    fun solanaCancelPriority(): Long = SolanaSend.sendPriorityFee(true)
}
