package app.airvault.chains.bitcoin.signer

import app.airvault.chains.bitcoin.signer.RelativeLock as LockKind
import fr.acinq.bitcoin.OutPoint

/** The dust limit in satoshis: an output of an address below it costs more to spend than it holds, and nodes do not relay it. */
internal const val DUST_LIMIT_SATS = 546L

/**
 * A condition of a Bitcoin request that the owner reads on the review before signing. A warning is shown in the review, and it
 * does not stop signing by itself. The review stops signing until the owner confirms the unverified amounts, which is what
 * [BtcReview.requiresConfirmation] asks for. A refusal is different: a refused request is never reviewed.
 */
sealed class BtcWarning {
    /** Inputs that another signer owns. Lensly does not sign them, so their signatures must come from elsewhere. */
    data class ExternalInputs(val count: Int) : BtcWarning()

    /** Input amounts that come from a witness UTXO alone. They are not verified, so the fee is unknown until they are confirmed. */
    data class UnverifiedAmounts(val count: Int) : BtcWarning()

    /** Outputs that name a key of this wallet but do not pay this Account's change path. The owner should check where they go. */
    data class UnknownChange(val count: Int) : BtcWarning()

    /** Outputs that pay an address less than [DUST_LIMIT_SATS]. Nodes do not relay them, so the payment may never arrive. */
    data class DustOutputs(val count: Int) : BtcWarning()

    /** An input the online side marked as carrying an inscription or a rune. Spending it may burn that inscription or rune. */
    data class RiskMarkedInput(val index: Int, val outPoint: OutPoint) : BtcWarning()

    /** Inputs the online side did not mark, so their inscriptions and runes were not checked. Lensly cannot check them offline. */
    data object RiskUnchecked : BtcWarning()

    /**
     * The fee rate is above the owner's limit of [thresholdSatPerVb]. [satPerVbTenths] is the rate in tenths of a satoshi per vbyte,
     * rounded up by the island, so the text never shows less than the real rate.
     */
    data class HighFeeRate(val satPerVbTenths: Long, val thresholdSatPerVb: Int) : BtcWarning()

    /**
     * The fee is above the owner's limit of [thresholdPercent] per cent of the amount the request sends to others. [percentTenths] is
     * that share in tenths of a per cent, rounded up by the island.
     */
    data class HighFeeShare(val percentTenths: Long, val thresholdPercent: Int) : BtcWarning()

    /**
     * The transaction cannot confirm before [lockTime], a block height or a Unix time. The lock holds whenever it is enforced, so
     * the warning does not say whether that point has passed: the review works offline and cannot see the current block or time.
     */
    data class LockTime(val lockTime: Long) : BtcWarning()

    /**
     * Input [input]'s sequence holds a relative lock of [kind] (BIP68), the longest of that kind in the request: the transaction cannot confirm
     * until that long after the coin the input spends confirmed. Offline, the review cannot see when that coin confirmed, so it does not judge
     * whether the lock has passed.
     */
    data class RelativeLock(val kind: LockKind, val input: Int) : BtcWarning()

    /**
     * The request has the shape of a cancel ([isCancel], #2807): its one output is this account's own change, and it spends [coins] coins. It
     * can stop a pending send that spends any of them, but only if it confirms first. Offline, the review cannot see whether such a send exists,
     * so the warning says only what can happen.
     */
    data class Cancel(val coins: Int) : BtcWarning()
}

/** The warnings of this review, in the order the review shows them. An empty list is a review with nothing to point out. */
fun BtcReview.warnings(): List<BtcWarning> = buildList {
    inputs.filter { it.riskMarked }.forEach { add(BtcWarning.RiskMarkedInput(it.index, it.outPoint)) }
    if (inputs.any { !it.riskMarked }) add(BtcWarning.RiskUnchecked)
    val external = inputs.count { it.ownerPath == null }
    if (external > 0) add(BtcWarning.ExternalInputs(external))
    val unverified = inputs.count { !it.amountVerified }
    if (unverified > 0) add(BtcWarning.UnverifiedAmounts(unverified))
    val unknownChange = outputs.count { it.claimsOwnKey && !it.isOwnChange }
    if (unknownChange > 0) add(BtcWarning.UnknownChange(unknownChange))
    // An output with no address, such as OP_RETURN, is not a payment, so only the outputs with an address are checked.
    val dust = outputs.count { it.address != null && it.amountSats < DUST_LIMIT_SATS }
    if (dust > 0) add(BtcWarning.DustOutputs(dust))
    if (lockTimeEnforced) add(BtcWarning.LockTime(lockTime))
    addAll(relativeLockWarnings())
    addAll(feeWarnings)
    if (isCancel) add(BtcWarning.Cancel(inputs.size))
}

/**
 * One relative-lock warning per kind, blocks then time, for the input with the longest lock of that kind, and the first of them on a tie. Every
 * input counts, signed by this wallet or not: a relative lock on any input holds the whole transaction back.
 */
private fun BtcReview.relativeLockWarnings(): List<BtcWarning.RelativeLock> {
    val locked = inputs.mapNotNull { input -> input.relativeLock(version)?.let { BtcWarning.RelativeLock(it, input.index) } }
    val longestBlocks = locked.filter { it.kind is LockKind.Blocks }.maxByOrNull { (it.kind as LockKind.Blocks).blocks }
    val longestTime = locked.filter { it.kind is LockKind.Time }.maxByOrNull { (it.kind as LockKind.Time).seconds }
    return listOfNotNull(longestBlocks, longestTime)
}
