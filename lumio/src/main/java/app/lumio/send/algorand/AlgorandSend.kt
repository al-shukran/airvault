package app.lumio.send.algorand

import app.airvault.chains.algorand.AlgoSignRequest
import app.airvault.chains.algorand.AlgoSignRequestEncoder
import app.airvault.chains.algorand.AlgoSignType
import app.airvault.chains.algorand.Payment
import app.airvault.chains.algorand.wallet.AlgorandWallet
import app.lensly.app.export.partsOf
import app.airvault.chains.algorand.AlgoAddress
import app.airvault.core.islands.Islands
import app.airvault.core.islands.PairedSignature
import app.airvault.core.islands.Verdict
import app.lensly.core.algorand.AlgoSignedTxn
import app.lensly.core.algorand.AlgoTxnEncoder
import app.lensly.core.ur.AlgoSignature
import app.lensly.core.wallet.toHex
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.AlgorandIndexedTx
import app.lumio.data.provider.AlgorandParams
import app.lumio.data.provider.AlgorandPendingTx
import app.lumio.data.provider.AlgorandSuggestedParams
import app.lumio.data.provider.AsaHolding
import app.lumio.data.provider.Broadcast
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.NotSent
import app.lumio.data.provider.ProviderError
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptSlot
import app.lumio.send.Landing
import app.lumio.send.algorandLanding
import com.sparrowwallet.hummingbird.UR
import java.math.BigDecimal
import java.math.BigInteger
import java.security.SecureRandom
import java.util.UUID

/**
 * What the network says before a send: the balance of the sending account, the parameters of the next transaction, and the assets the account has
 * opted in to. Each opted-in asset raises the minimum balance that a send must leave in the account.
 */
class AlgorandFunds(val balance: BigInteger, val params: AlgorandSuggestedParams, val holdings: List<AsaHolding> = emptyList()) {
    /** The minimum balance: 0.1 ALGO for the account, and 0.1 ALGO more for each asset it has opted in to. */
    val minimum: BigInteger get() = BigInteger.valueOf(AlgorandSend.MIN_BALANCE * (1 + holdings.size))
}

/**
 * What Lumio asks Lensly to sign on an Algorand account: an ALGO payment ([AlgorandPaymentPlan]), or an asset transfer or opt-in ([AsaSendPlan]). The
 * review, Lensly's answer and the broadcast take this one type. [txnBytes] are the canonical msgpack that Lensly signs as "TX" and these bytes.
 * [signer] is the account's 32-byte public key, [fingerprint] the wallet's master fingerprint, and [accountIndex] the N of m/44'/283'/N'/0/0.
 */
sealed interface AlgorandSendPlan {
    val network: NetworkId
    val signer: ByteArray
    val fromAddress: String
    val accountIndex: Int
    val fingerprint: Long
    val toAddress: String
    val amount: BigInteger
    val fee: BigInteger
    val txnBytes: ByteArray

    /** The last round the transaction is valid in. */
    val lastValid: ULong

    /** The first round the transaction is valid in. */
    val firstValid: ULong

    /** The lease that the transaction holds, or null when it has none. */
    val lease: ByteArray?

    /** The ID of the send, made when the send is prepared. Its broadcast attempts are stored under it. */
    val sendId: String
}

/** A payment of ALGO from [signer] to [toAddress], whose transaction is [txn]. */
class AlgorandPaymentPlan(
    override val network: NetworkId,
    override val signer: ByteArray,
    override val fromAddress: String,
    override val accountIndex: Int,
    override val fingerprint: Long,
    override val toAddress: String,
    override val amount: BigInteger,
    override val fee: BigInteger,
    val txn: Payment,
    override val txnBytes: ByteArray,
    override val sendId: String = UUID.randomUUID().toString(),
) : AlgorandSendPlan {
    override val lastValid: ULong get() = txn.lastValid
    override val firstValid: ULong get() = txn.firstValid
    override val lease: ByteArray? get() = txn.lease
}

/**
 * A signature that the island accepted for [plan]. The broadcast sends [plan]'s transaction with [signature], on [plan]'s network, so no network
 * or plan is passed beside it.
 */
class AlgorandSignedSend(val plan: AlgorandSendPlan, val signature: ByteArray)

/** Thrown before a signed transaction is sent, when the network has passed its last valid round. The network would refuse it, so it is not sent. */
class AlgorandSendExpired(cause: Throwable? = null) : Exception("The transaction is past its last valid round.", cause)

/**
 * An Algorand payment from one account: the amount rules, the fee, the plan that Lensly signs, the check of the signature that comes back, and the
 * broadcast. Lumio holds no wallet key. It builds the transaction from public reads, and it sends only a signed transaction whose signature checks against
 * the account's public key over "TX" and the transaction bytes.
 */
object AlgorandSend {
    /** The ALGO an account keeps for itself: 0.1 ALGO, in microAlgos. Each opted-in asset keeps the same again (see [AlgorandFunds.minimum]). */
    const val MIN_BALANCE = 100_000L

    /** The signer's origin, which the sign request names: the app that asks. */
    const val ORIGIN = "Lumio"

    /** A transaction is valid for this many rounds from its first valid round, as the suggested parameters give it. */
    internal const val VALID_ROUNDS = 1_000L

    /** The fee is worked out again this many times at most, since the size of the signed transaction depends on the fee. */
    private const val FEE_ROUNDS = 3

    /** A lease (msgpack "lx") is this many bytes. */
    internal const val LEASE_BYTES = 32

    private val leases = SecureRandom()

    /**
     * A new lease: [LEASE_BYTES] bytes from SecureRandom. Each send gets its own when it is prepared, so a later cancel or replacement can take its
     * place with the same lease and rounds, and the reviewed and the signed transaction carry the same lease.
     */
    internal fun newLease(): ByteArray = ByteArray(LEASE_BYTES).also(leases::nextBytes)

    /** The slot a broadcast of [plan] spends: its lease as hex, and the first and last rounds it is valid in. */
    fun attemptSlot(plan: AlgorandSendPlan): AttemptSlot.Algorand =
        AttemptSlot.Algorand(plan.lease?.toHex(), plan.firstValid.toLong(), plan.lastValid.toLong())

    private const val DECIMALS = 6
    private val AMOUNT = Regex("[0-9]{1,12}(\\.[0-9]{1,6})?")

    private const val NOT_A_SIGNATURE = "That code is not a signature from Lensly. Scan the signature that Lensly shows."
    private const val WRONG_REQUEST = "This signature answers a different request. Scan the signature for this send."
    private const val WRONG_ACCOUNT = "This signature is from another account."
    private const val WRONG_SIGNATURE = "This signature does not match this transaction. Scan the signature again."
    private const val WRONG_TXID = "The network reported a different transaction id. Check the explorer before you send again."
    internal const val OUTSIDE_SIGNED_RANGE = "An Algorand amount is at most 2^63 - 1 base units."
    internal const val NOT_ENOUGH = "The account cannot pay this amount, the fee and the minimum balance that must stay in it. Lower the amount."

    /** The reason [text] is not an Algorand address, or null when it is one. A valid address has 58 characters and a checksum that matches. */
    fun recipientError(text: String): String? = runCatching { recipientKey(text) }.exceptionOrNull()?.let { "Enter a valid Algorand address." }

    /** The 32-byte public key that the address [text] names. */
    fun recipientKey(text: String): ByteArray = AlgoAddress.decode(text.trim())

    /** The amount in microAlgos that [text] names in ALGO: at most six decimal places, above zero. */
    fun microAlgos(text: String): BigInteger {
        val trimmed = text.trim()
        require(AMOUNT.matches(trimmed)) { "Enter an amount in ALGO, with up to six decimal places." }
        val micro = BigDecimal(trimmed).movePointRight(DECIMALS).toBigIntegerExact()
        require(micro.signum() > 0) { "Enter an amount above 0" }
        return micro
    }

    /** The ALGO text of [micro] as the amount field takes it: the digits, with no trailing zeros. */
    fun algoText(micro: BigInteger): String = BigDecimal(micro).movePointLeft(DECIMALS).stripTrailingZeros().toPlainString()

    /** The largest amount a transaction carries: 2^63 - 1 base units (microAlgos, or an asset's units), the most that [plan] and [AsaSend.plan] accept. */
    internal val SIGNED_LIMIT: BigInteger = BigInteger.valueOf(Long.MAX_VALUE)

    /**
     * The most that can be sent from [funds] with [fee]: the balance less the fee and the minimum balance, and never more than a transaction carries.
     * Zero when nothing can.
     */
    fun maxMicro(funds: AlgorandFunds, fee: BigInteger): BigInteger =
        (funds.balance - funds.minimum - fee).min(SIGNED_LIMIT).max(BigInteger.ZERO)

    /**
     * The most that can be sent from [funds] by [signer] to [to]: the largest amount whose amount and fee together fit in the balance above the
     * minimum. The fee grows with the size of the amount, so the amount and its fee need not settle on an exact balance; the largest that fits is
     * found by bisection, never above the largest amount a transaction carries. Zero when nothing can be sent.
     */
    fun maxSendable(funds: AlgorandFunds, signer: ByteArray, to: ByteArray): BigInteger = maxSendable(funds) { estimateFee(funds, signer, to, it) }

    /** As [maxSendable] above, with [feeOf] the fee of a payment of an amount, such as the fee of a payment placed in a pending send's lease. */
    fun maxSendable(funds: AlgorandFunds, feeOf: (BigInteger) -> BigInteger): BigInteger {
        val available = funds.balance - funds.minimum
        var low = BigInteger.ZERO
        var high = available.min(SIGNED_LIMIT).max(BigInteger.ZERO)
        while (low < high) {
            val mid = (low + high + BigInteger.ONE).shiftRight(1)
            if (mid + feeOf(mid) <= available) low = mid else high = mid - BigInteger.ONE
        }
        return low
    }

    /** The network's balance of [address], the parameters of the next transaction and the assets it has opted in to, read through [scheduler]. */
    suspend fun funds(scheduler: Scheduler, network: NetworkId, address: String): AlgorandFunds {
        val balance = scheduler.run(NativeBalance(network, address), Priority.FOREGROUND)
        val params = scheduler.run(AlgorandParams(network), Priority.FOREGROUND)
        return AlgorandFunds(balance, params, optedInAssets(scheduler, network, address))
    }

    /**
     * The fee of a payment of [amount] from [signer] to [to] at [funds]: the fee per byte times the size of the signed transaction, and never less
     * than the minimum fee. The size depends on the fee, so the fee is worked out again until it settles.
     */
    fun estimateFee(funds: AlgorandFunds, signer: ByteArray, to: ByteArray, amount: BigInteger): BigInteger =
        // The size of a lease depends only on its length, so any lease of LEASE_BYTES gives the fee of the send's own. An all-zero lease is
        // no lease to the canonical encoding, so the stand-in is not zero.
        feeOf(template(funds.params, signer, to, amount, fee = 0UL, lease = ByteArray(LEASE_BYTES) { 1 }), funds.params).toBigInteger()

    /**
     * The plan of a payment of [amount] from account [accountIndex] of the wallet with [fingerprint] to [to], on [network], at [funds]. Throws
     * IllegalArgumentException with the owner's words when the account cannot pay the amount, the fee and the minimum balance. The transaction carries
     * [lease], a new one for each send.
     */
    fun plan(
        network: NetworkId,
        funds: AlgorandFunds,
        fingerprint: Long,
        accountIndex: Int,
        signer: ByteArray,
        to: ByteArray,
        amount: BigInteger,
        lease: ByteArray = newLease(),
    ): AlgorandPaymentPlan {
        require(amount.signum() > 0 && amount.bitLength() < Long.SIZE_BITS) { "Enter an amount above 0" }
        require(lease.size == LEASE_BYTES) { "A lease is $LEASE_BYTES bytes." }
        val fee = feeOf(template(funds.params, signer, to, amount, fee = 0UL, lease = lease), funds.params)
        val txn = template(funds.params, signer, to, amount, fee = fee, lease = lease)
        val total = amount + fee.toBigInteger()
        require(total <= funds.balance - funds.minimum) { NOT_ENOUGH }
        return AlgorandPaymentPlan(
            network = network,
            signer = signer,
            fromAddress = AlgoAddress.encode(signer),
            accountIndex = accountIndex,
            fingerprint = fingerprint,
            toAddress = AlgoAddress.encode(to),
            amount = amount,
            fee = fee.toBigInteger(),
            txn = txn,
            txnBytes = AlgoTxnEncoder.encodePayment(txn),
        )
    }

    /**
     * The animated frames of the sign request for [plan], under the 16-byte [requestId]: the transaction, for Lensly to review and sign. [cancel], the
     * cancel Lensly signs with the send (#2806), goes in as its transaction bytes alone (key 7); with none the request is byte for byte the one Lensly
     * 1.3.0 reads.
     */
    fun requestParts(plan: AlgorandSendPlan, requestId: ByteArray, cancel: AlgorandSendPlan? = null): List<String> = partsOf(
        AlgoSignRequestEncoder.encode(
            AlgoSignRequest(
                requestId = requestId,
                signData = plan.txnBytes,
                derivationPath = AlgorandWallet.pathOf(plan.accountIndex),
                sourceFingerprint = plan.fingerprint.toInt(),
                address = plan.fromAddress,
                origin = ORIGIN,
                signType = AlgoSignType.TRANSACTION,
                cancelSignData = cancel?.txnBytes,
            ),
        ),
    )

    /**
     * The signed transaction for [plan], from the signature in [ur] that Lensly made for [requestId]. The signature is checked against the account's
     * public key over "TX" and the transaction bytes before anything is sent: a signature for another request, another account, or another
     * transaction is refused, with the reason. [allowUnknownKeys] is true only when the paired Lensly announced in its pairing that its signature
     * responses may add keys (pairing feature 2); without that announcement an unknown map key refuses [ur].
     */
    fun signed(plan: AlgorandSendPlan, requestId: ByteArray, ur: UR, allowUnknownKeys: Boolean = false): PairedSignature<AlgorandSignedSend> {
        val answer: AlgoSignature = when (val result = AlgoSignature.decode(ur, allowUnknownKeys)) {
            is AlgoSignature.Result.Ok -> result.signature
            is AlgoSignature.Result.Rejected -> throw IllegalArgumentException(NOT_A_SIGNATURE)
        }
        val verdict = PairedSignature.decide(
            answersThisRequest = answer.requestId.contentEquals(requestId),
            signatureVerifies = AlgoSignedTxn.verify(plan.signer, plan.txnBytes, answer.signature),
            // An answer that names a public key must name the account's. One that names none is checked by its signature alone.
            signerIsPairedAccount = answer.publicKey?.contentEquals(plan.signer) ?: true,
        ) { AlgorandSignedSend(plan, answer.signature) }
        return when (verdict) {
            is Verdict.Accepted -> verdict.acceptance
            is Verdict.Refused -> throw refusalOf(verdict.reasons)
        }
    }

    /** The refusal of a signature that the island refused: another request, then another account, then a signature that does not verify. */
    private fun refusalOf(reasons: Int): IllegalArgumentException = IllegalArgumentException(
        when {
            (reasons and Islands.OTHER_REQUEST) != 0 -> WRONG_REQUEST
            (reasons and Islands.NOT_PAIRED_ACCOUNT) != 0 -> WRONG_ACCOUNT
            else -> WRONG_SIGNATURE
        },
    )

    /**
     * Sends the transaction of [signed]'s plan, with its signature, on the plan's network and returns the transaction ID. Before any call, the ID of
     * the bytes must be the ID of the plan's transaction and the signature must be the account's over it; otherwise nothing is sent. The network must
     * then report the ID of the plan's transaction, so the owner is never sent to a transaction that Lumio did not sign.
     */
    suspend fun broadcast(scheduler: Scheduler, signed: PairedSignature<AlgorandSignedSend>): String = broadcastSigned(scheduler, signed.value)

    /**
     * Sends [send], a transaction whose signature Lumio checked against the account's key, as [broadcast] does. Only [broadcast] and the cancel Lensly
     * signed with a send, checked again when it is read back from the send's attempt ([AlgorandCancel.stored], #2806), call it.
     */
    internal suspend fun broadcastSigned(scheduler: Scheduler, send: AlgorandSignedSend): String {
        val plan = send.plan
        val signature = send.signature
        val raw = AlgoSignedTxn.assemble(plan.txnBytes, signature)
        val expected = AlgoSignedTxn.txid(plan.txnBytes)
        check(AlgoSignedTxn.signedTxid(raw) == expected && AlgoSignedTxn.verify(plan.signer, plan.txnBytes, signature)) {
            "A broadcast sends only the transaction of its own plan, with the account's signature over it."
        }
        val reported = scheduler.run(Broadcast(plan.network, raw), Priority.FOREGROUND)
        // The network accepted the broadcast, so the transaction may be on it: the cause marks the outcome unknown.
        if (reported != expected) throw IllegalArgumentException(WRONG_TXID, ProviderError.Unreadable(WRONG_TXID))
        return reported
    }

    /**
     * Where [txid] stands on [network]: the pool while it holds the transaction, then the indexer, which tells a confirmed transaction from a dropped one.
     * [lastValid] is the last round the transaction was valid in. The indexer is read only once the pool lets the transaction go, or answers with a pool
     * error and no confirmed round, which does not end the transaction before [lastValid] (Decision 2026-12-10).
     */
    suspend fun landing(scheduler: Scheduler, network: NetworkId, txid: String, lastValid: ULong): Landing {
        val pool = try {
            scheduler.run(AlgorandPendingTx(network, txid), Priority.BACKGROUND)
        } catch (e: ProviderError.NotFound) {
            null
        }
        val unheld = pool == null || (pool.confirmedRound == 0L && pool.poolError.isNotEmpty())
        val indexed = if (unheld) scheduler.run(AlgorandIndexedTx(network, txid), Priority.BACKGROUND) else null
        return algorandLanding(pool, indexed, lastValid)
    }

    /**
     * True once a transaction whose last valid round is [lastValid] can no longer be accepted. algod checks a transaction against the round it builds
     * next, the round after [lastRound], so the transaction is refused once [lastRound] has reached [lastValid].
     */
    fun expired(lastRound: Long, lastValid: ULong): Boolean = lastRound.toULong() >= lastValid

    /**
     * Reads the round of [plan]'s network before its signed transaction is sent, and throws [AlgorandSendExpired] when the transaction is past its last
     * valid round, so nothing is sent. A failed read throws its [ProviderError], marked [NotSent] when it could read as an unknown outcome, and the same
     * signed transaction can be sent again.
     */
    suspend fun requireUnexpired(scheduler: Scheduler, plan: AlgorandSendPlan) {
        val round = try {
            scheduler.run(AlgorandParams(plan.network), Priority.FOREGROUND).lastRound
        } catch (e: ProviderError.Transient) {
            throw ProviderError.Transient(NotSent("The round was not read.", e))
        } catch (e: ProviderError.Unreadable) {
            throw ProviderError.Transient(NotSent("The round was not read.", e))
        }
        if (expired(round, plan.lastValid)) throw AlgorandSendExpired()
    }

    /** The page on Lora, the explorer that Algorand testnet and mainnet both use, for the transaction [txid] on [network]. */
    fun explorerUrl(network: NetworkId, txid: String): String =
        "https://lora.algokit.io/${if (network.testnet) "testnet" else "mainnet"}/transaction/$txid"

    /** The words a failure shows: the owner's words for a refusal, else [fallback]. A failed network read has words of its own. */
    fun ownerWords(error: Throwable, fallback: String): String = when (error) {
        is IllegalArgumentException -> error.message ?: fallback
        is ProviderError.Fatal -> error.message ?: fallback
        is ProviderError -> NETWORK_FAILED
        else -> fallback
    }

    /** The network could not be read: the owner tries again. */
    private const val NETWORK_FAILED = "The Algorand network could not be read. Try again."

    /**
     * The payment of [amount] at [fee]. An amount that a transaction cannot carry is refused, not narrowed, so no fee is worked out for another amount.
     */
    internal fun template(params: AlgorandSuggestedParams, signer: ByteArray, to: ByteArray, amount: BigInteger, fee: ULong, lease: ByteArray): Payment {
        require(amount.signum() >= 0 && amount.bitLength() < Long.SIZE_BITS) { OUTSIDE_SIGNED_RANGE }
        val first = params.lastRound.toULong()
        return Payment(
            sender = signer,
            fee = fee,
            firstValid = first,
            lastValid = first + VALID_ROUNDS.toULong(),
            genesisId = params.genesisId,
            genesisHash = params.genesisHash,
            note = ByteArray(0),
            lease = lease,
            group = null,
            rekeyTo = null,
            receiver = to,
            amount = amount.toLong().toULong(),
            closeTo = null,
        )
    }

    private fun feeOf(txn: Payment, params: AlgorandSuggestedParams): ULong {
        val minimum = params.minFee.toULong()
        var fee = minimum
        repeat(FEE_ROUNDS) {
            val size = AlgoSignedTxn.assemble(AlgoTxnEncoder.encodePayment(txn.copy(fee = fee)), ByteArray(AlgoSignedTxn.SIGNATURE_BYTES)).size
            val next = maxOf(minimum, params.feePerByte.toULong() * size.toULong())
            if (next == fee) return fee
            fee = next
        }
        return fee
    }

    private fun ULong.toBigInteger(): BigInteger = BigInteger(toString())
}
