package app.lumio.send.algorand

import app.airvault.chains.algorand.AlgoAddress
import app.airvault.chains.algorand.AssetTransfer
import app.airvault.chains.algorand.Payment
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.core.algorand.AlgoTxnEncoder
import app.lumio.data.net.NetworkId
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxStore
import app.lumio.send.Landing
import java.math.BigInteger

/**
 * The slot of a pending Algorand send (#2797): its lease and its first and last valid rounds, which every attempt of the send holds. A cancel or a
 * replacement takes the slot unchanged (the lease is never made again), so the network confirms at most one of the send and the transactions placed in
 * its slot. Each is planned under the send's ID, so its broadcast is stored as the next attempt of the send.
 *
 * A transaction is placed in a slot only when the slot is the send's beyond doubt: every attempt is of the same send, on the account's network, and
 * holds the same lease and rounds; the lease is there; the signing account is the account that broadcast every attempt; the network has not passed
 * the last valid round; and the fee is above the fee of every attempt.
 */
object AlgorandSlot {
    /**
     * The account that signs a transaction placed in a slot. [address] is the account that broadcast every attempt of the send ([SendAttempt.account]);
     * [signer] is its 32-byte public key, [fingerprint] the wallet's master fingerprint and [accountIndex] the N of m/44'/283'/N'/0/0.
     */
    class Account(val network: NetworkId, val address: String, val signer: ByteArray, val fingerprint: Long, val accountIndex: Int)

    /** An asset that a replacement moves in place of ALGO: the asset [id], the units the account [held], and whether the recipient has opted in. */
    class Asset(val id: ULong, val held: BigInteger, val recipientOptedIn: Boolean)

    /**
     * Where one attempt of a slot stands. [CONFIRMED] is the attempt the network confirmed; then the attempts sent before it are [REPLACED], by the
     * user's choice, and those sent after it are [DROPPED]. An attempt the network refused before any confirmed is [DROPPED]. Once the network has
     * passed the last valid round and refused every attempt, all are [EXPIRED] when the attempts are known to be every broadcast of the send, and
     * [NOT_CONFIRMED] otherwise: a broadcast in the slot that has no stored attempt may have confirmed, so funds may have left the account and a
     * caller never presents [NOT_CONFIRMED] as Expired (#3135).
     */
    enum class AttemptLanding { PENDING, CONFIRMED, REPLACED, DROPPED, EXPIRED, NOT_CONFIRMED }

    /** The slot that every attempt of the send holds, checked. */
    private class Slot(val sendId: String, val lease: ByteArray, val firstValid: ULong, val lastValid: ULong)

    /** The refusal of a cancel whose send's last valid round has passed: nothing can take the send's place (the expiry check of [cancelOf]). */
    internal const val SEND_EXPIRED_WORDS = "The network has passed the last valid round of this send, so nothing can take its place."

    private val LEASE_HEX = Regex("[0-9a-f]{${AlgorandSend.LEASE_BYTES * 2}}")

    /**
     * The cancel of the send whose broadcasts are [attempts]: a payment of 0 ALGO from [account] to itself, with no close-to and no rekey, in the
     * send's slot, at [fee] in microAlgos. Throws IllegalArgumentException when the slot is not the send's beyond doubt (see [AlgorandSlot]), when
     * [fee] is below the network's fee for the transaction, or when the account cannot pay [fee] and keep its minimum balance in [funds].
     */
    fun cancelOf(attempts: List<SendAttempt>, account: Account, funds: AlgorandFunds, fee: BigInteger): AlgorandPaymentPlan {
        val slot = slotOf(attempts, account, funds, fee)
        val txn = paymentIn(slot, account, funds, account.signer, BigInteger.ZERO, fee)
        val bytes = AlgoTxnEncoder.encodePayment(txn)
        requireNetworkFee(bytes, funds, fee)
        require(funds.balance >= fee + funds.minimum) { AsaSend.NOT_ENOUGH_ALGO }
        return AlgorandPaymentPlan(
            network = account.network,
            signer = account.signer,
            fromAddress = account.address,
            accountIndex = account.accountIndex,
            fingerprint = account.fingerprint,
            toAddress = account.address,
            amount = BigInteger.ZERO,
            fee = fee,
            txn = txn,
            txnBytes = bytes,
            sendId = slot.sendId,
        )
    }

    /**
     * The replacement of the send whose broadcasts are [attempts]: a payment of [amount] microAlgos to [to] or, with [asset], a transfer of [amount]
     * units of it, from [account], in the send's slot, at [fee] in microAlgos. It is refused as [cancelOf] is, and as the plan of a new send is: an
     * amount that is not positive, a balance that cannot pay it, the fee and the minimum balance, an asset not held or a recipient not opted in.
     */
    fun replaceOf(
        attempts: List<SendAttempt>,
        account: Account,
        funds: AlgorandFunds,
        to: ByteArray,
        amount: BigInteger,
        asset: Asset?,
        fee: BigInteger,
    ): AlgorandSendPlan {
        require(amount.signum() > 0 && amount.bitLength() < Long.SIZE_BITS) { "Enter an amount above 0" }
        val slot = slotOf(attempts, account, funds, fee)
        if (asset == null) {
            val txn = paymentIn(slot, account, funds, to, amount, fee)
            val bytes = AlgoTxnEncoder.encodePayment(txn)
            requireNetworkFee(bytes, funds, fee)
            require(amount + fee <= funds.balance - funds.minimum) { AlgorandSend.NOT_ENOUGH }
            return AlgorandPaymentPlan(
                network = account.network,
                signer = account.signer,
                fromAddress = account.address,
                accountIndex = account.accountIndex,
                fingerprint = account.fingerprint,
                toAddress = AlgoAddress.encode(to),
                amount = amount,
                fee = fee,
                txn = txn,
                txnBytes = bytes,
                sendId = slot.sendId,
            )
        }
        require(asset.id > 0UL) { "An asset ID is more than 0." }
        require(asset.held >= amount) { AsaSend.NOT_HELD }
        require(asset.recipientOptedIn) { AsaSend.NOT_OPTED_IN }
        val txn = transferIn(slot, account, funds, to, asset.id, amount, fee)
        val bytes = AlgoTxnEncoder.encodeAssetTransfer(txn)
        requireNetworkFee(bytes, funds, fee)
        require(funds.balance >= fee + funds.minimum) { AsaSend.NOT_ENOUGH_ALGO }
        return AsaSendPlan(
            network = account.network,
            signer = account.signer,
            fromAddress = account.address,
            accountIndex = account.accountIndex,
            fingerprint = account.fingerprint,
            toAddress = AlgoAddress.encode(to),
            assetId = asset.id,
            amount = amount,
            fee = fee,
            txn = txn,
            txnBytes = bytes,
            sendId = slot.sendId,
        )
    }

    /**
     * The opt-in of [account] to the asset [assetId] in the slot of the send whose broadcasts are [attempts] (#3465): a transfer of zero units of it
     * from the account to itself, at [fee] in microAlgos. It is refused as [cancelOf] is, and as a new opt-in is ([AsaSend.optIn]): a balance that
     * cannot pay the fee and the minimum balance raised by [ASSET_MIN_BALANCE] for the new asset.
     */
    fun optInOf(attempts: List<SendAttempt>, account: Account, funds: AlgorandFunds, assetId: ULong, fee: BigInteger): AsaSendPlan {
        require(assetId > 0UL) { "An asset ID is more than 0." }
        val slot = slotOf(attempts, account, funds, fee)
        val txn = transferIn(slot, account, funds, account.signer, assetId, BigInteger.ZERO, fee)
        val bytes = AlgoTxnEncoder.encodeAssetTransfer(txn)
        requireNetworkFee(bytes, funds, fee)
        require(funds.balance >= fee + funds.minimum + BigInteger.valueOf(ASSET_MIN_BALANCE)) { AsaSend.NOT_ENOUGH_ALGO }
        return AsaSendPlan(
            network = account.network,
            signer = account.signer,
            fromAddress = account.address,
            accountIndex = account.accountIndex,
            fingerprint = account.fingerprint,
            toAddress = account.address,
            assetId = assetId,
            amount = BigInteger.ZERO,
            fee = fee,
            txn = txn,
            txnBytes = bytes,
            sendId = slot.sendId,
        )
    }

    /**
     * Where each of [attempts], the broadcasts of one send, stands at the network's last round [round], by attempt index. [reads] says where one
     * transaction ID stands, as AlgorandSend.landing reads it. Throws IllegalArgumentException when the attempts do not share one send and one slot,
     * and IllegalStateException when more than one reads as confirmed, which one slot cannot hold; nothing is marked then.
     *
     * [everyBroadcastStored] is true only when the caller holds evidence that [attempts] are every broadcast of the send: no transaction in the slot
     * was taken by the network without a stored attempt, and no attempt row of the send failed to open. The store alone never shows this:
     * recordBroadcast and afterBroadcast drop a failed store, algorandSubmit stores nothing after an answer it cannot read, and
     * TxAttemptStore.attempts skips rows that do not open. Without it, a window passed with every attempt refused is [AttemptLanding.NOT_CONFIRMED],
     * never [AttemptLanding.EXPIRED].
     */
    suspend fun landingOf(
        attempts: List<SendAttempt>,
        round: Long,
        everyBroadcastStored: Boolean,
        reads: suspend (txid: String) -> Landing,
    ): Map<Int, AttemptLanding> {
        require(attempts.isNotEmpty()) { "This send has no attempt." }
        val sendId = requireNotNull(attempts.first().sendId) { "These attempts are not of one send." }
        require(attempts.all { it.sendId == sendId && it.chain == attempts.first().chain }) { "These attempts are not of one send." }
        val slot = requireNotNull(attempts.map { it.slot as? AttemptSlot.Algorand }.toSet().singleOrNull()) {
            "The attempts of this send do not share one lease and one pair of valid rounds."
        }
        val read = attempts.associate { it.index to reads(it.txid) }
        val confirmed = attempts.filter { read[it.index] == Landing.LANDED }
        check(confirmed.size <= 1) { "More than one attempt of one slot reads as confirmed." }
        val landed = confirmed.singleOrNull()
        if (landed != null) {
            return attempts.associate {
                it.index to when {
                    it.index == landed.index -> AttemptLanding.CONFIRMED
                    it.index < landed.index -> AttemptLanding.REPLACED
                    else -> AttemptLanding.DROPPED
                }
            }
        }
        val expired = AlgorandSend.expired(round, slot.lastValid.toULong()) && read.values.all { it.failed }
        return attempts.associate {
            it.index to when {
                expired && everyBroadcastStored -> AttemptLanding.EXPIRED
                expired -> AttemptLanding.NOT_CONFIRMED
                read.getValue(it.index).failed -> AttemptLanding.DROPPED
                else -> AttemptLanding.PENDING
            }
        }
    }

    /**
     * The slot of [attempts], checked for a transaction from [account] at [fee] with the network at [funds]: one send, on the account's network, one
     * lease of [AlgorandSend.LEASE_BYTES] bytes and one pair of rounds, the account's key, a last valid round still ahead, and a fee above every
     * attempt's.
     */
    private fun slotOf(attempts: List<SendAttempt>, account: Account, funds: AlgorandFunds, fee: BigInteger): Slot {
        require(attempts.isNotEmpty()) { "This send has no attempt." }
        val sendId = requireNotNull(attempts.first().sendId) { "These attempts are not this send's." }
        val network = TxStore.networkKey(account.network)
        require(attempts.all { it.chain == network && it.sendId == sendId }) { "These attempts are not this send's." }
        require(
            account.signer.size == AlgoAddress.PUBLIC_KEY_BYTES && AlgoAddress.encode(account.signer) == account.address &&
                attempts.all { it.account == account.address },
        ) {
            "The signing key is not the key of the account that made this send."
        }
        val slots = attempts.map { it.slot as? AttemptSlot.Algorand }.toSet()
        val slot = requireNotNull(slots.singleOrNull()) { "The attempts of this send do not share one lease and one pair of valid rounds." }
        val lease = requireNotNull(slot.lease?.takeIf(LEASE_HEX::matches)) { "This send has no lease, so nothing can take its place." }
        require(slot.firstValid >= 0 && slot.firstValid <= slot.lastValid) { "The valid rounds of this send are out of order." }
        require(!AlgorandSend.expired(funds.params.lastRound, slot.lastValid.toULong())) { SEND_EXPIRED_WORDS }
        require(fee.bitLength() < Long.SIZE_BITS && attempts.all { fee > it.plannedFee }) { "The fee must be above the fee of every attempt of this send." }
        return Slot(sendId, lease.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), slot.firstValid.toULong(), slot.lastValid.toULong())
    }

    /**
     * The fee of the cancel ([cancelOf]) of the send whose broadcasts are [attempts]: [start], raised when it is lower to the network's fee for the
     * cancel's signed size at that fee, the fee per byte times the size (#3154). A higher fee never lowers the size, so the fee only rises. Throws
     * IllegalArgumentException as [cancelOf] does when the slot is not the send's or [start] is not above every attempt's fee.
     */
    fun cancelFeeOf(attempts: List<SendAttempt>, account: Account, funds: AlgorandFunds, start: BigInteger): BigInteger {
        val slot = slotOf(attempts, account, funds, start)
        return raisedFee(start, funds) { fee -> AlgoTxnEncoder.encodePayment(paymentIn(slot, account, funds, account.signer, BigInteger.ZERO, fee)) }
    }

    /**
     * The fee of the replacement ([replaceOf]) of [amount] to [to], or of [amount] units of [asset], in the slot of the send whose broadcasts are
     * [attempts]: [start], the cancel's fee (Decision 2026-12-10, #2797: ReplacementFee.algorandCancelFee), raised when it is lower to the network's fee
     * for the replacement's signed size at that fee, as [cancelFeeOf] raises the cancel's. Throws IllegalArgumentException as [replaceOf] does when the
     * slot is not the send's or [start] is not above every attempt's fee.
     */
    fun replaceFeeOf(
        attempts: List<SendAttempt>,
        account: Account,
        funds: AlgorandFunds,
        to: ByteArray,
        amount: BigInteger,
        asset: Asset?,
        start: BigInteger,
    ): BigInteger {
        val slot = slotOf(attempts, account, funds, start)
        return raisedFee(start, funds) { fee ->
            if (asset == null) {
                AlgoTxnEncoder.encodePayment(paymentIn(slot, account, funds, to, amount, fee))
            } else {
                AlgoTxnEncoder.encodeAssetTransfer(transferIn(slot, account, funds, to, asset.id, amount, fee))
            }
        }
    }

    /**
     * The sends of the account [address] on [network] whose slot a new transaction can take (Decision 2026-12-07, #2797), each as its attempts in the
     * order they were sent, from [attempts], the account's stored attempts: every attempt of the send holds one lease of [AlgorandSend.LEASE_BYTES]
     * bytes and one pair of valid rounds, and the network at [lastRound] has not passed the last valid round. Oldest send first.
     */
    fun leaseSendsOf(attempts: List<SendAttempt>, network: NetworkId, address: String, lastRound: Long): List<List<SendAttempt>> {
        val chain = TxStore.networkKey(network)
        return attempts
            .filter { it.chain == chain && it.account == address && it.sendId != null }
            .groupBy { it.sendId }
            .values
            .filter { send ->
                val slot = send.map { it.slot as? AttemptSlot.Algorand }.toSet().singleOrNull()
                slot != null && slot.lease?.let(LEASE_HEX::matches) == true && slot.firstValid in 0..slot.lastValid &&
                    !AlgorandSend.expired(lastRound, slot.lastValid.toULong())
            }
            .map { send -> send.sortedBy { it.index } }
            .sortedBy { it.first().sentAtMs }
    }

    /**
     * [start], raised when it is lower to the network's fee for the transaction that [bytesAt] encodes at a fee ([networkFeeOf]). A higher fee never
     * lowers the size, so the fee only rises.
     */
    private fun raisedFee(start: BigInteger, funds: AlgorandFunds, bytesAt: (BigInteger) -> ByteArray): BigInteger {
        var fee = start
        repeat(FEE_ROUNDS) {
            val floor = BigInteger.valueOf(networkFeeOf(bytesAt(fee), funds))
            if (fee >= floor) return fee
            fee = floor
        }
        // Still below after the last round: the builder refuses it with words.
        return fee
    }

    private const val FEE_ROUNDS = 4

    /** A payment of [amount] microAlgos from [account] to [to], with no close-to and no rekey, in [slot], at [fee] in microAlgos. */
    private fun paymentIn(slot: Slot, account: Account, funds: AlgorandFunds, to: ByteArray, amount: BigInteger, fee: BigInteger): Payment =
        AlgorandSend.template(funds.params, account.signer, to, amount, fee.toLong().toULong(), slot.lease)
            .copy(firstValid = slot.firstValid, lastValid = slot.lastValid)

    /** A transfer of [amount] units of the asset [assetId] from [account] to [to], in [slot], at [fee] in microAlgos. */
    private fun transferIn(slot: Slot, account: Account, funds: AlgorandFunds, to: ByteArray, assetId: ULong, amount: BigInteger, fee: BigInteger): AssetTransfer =
        AsaSend.template(funds.params, account.signer, to, assetId, amount, fee.toLong().toULong(), slot.lease)
            .copy(firstValid = slot.firstValid, lastValid = slot.lastValid)

    /** What the network asks for the transaction [bytes]: the minimum fee, or the fee per byte of its signed size, in microAlgos. */
    private fun networkFeeOf(bytes: ByteArray, funds: AlgorandFunds): Long {
        val size = AlgoSignedTxn.assemble(bytes, ByteArray(AlgoSignedTxn.SIGNATURE_BYTES)).size.toLong()
        return maxOf(funds.params.minFee, Math.multiplyExact(funds.params.feePerByte, size))
    }

    /** Refuses [fee] when it is below what the network asks for the transaction [bytes] ([networkFeeOf]). */
    private fun requireNetworkFee(bytes: ByteArray, funds: AlgorandFunds, fee: BigInteger) {
        require(fee >= BigInteger.valueOf(networkFeeOf(bytes, funds))) { "The fee is below the network's fee for this transaction." }
    }
}
