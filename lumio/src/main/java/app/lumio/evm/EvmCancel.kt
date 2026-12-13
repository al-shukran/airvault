package app.lumio.evm

import app.airvault.chains.evm.signer.Rlp
import app.lensly.core.evm.TxSigner
import app.lumio.DebugEvmFunds
import app.lumio.data.provider.GasQuote
import app.lumio.data.provider.NotSent
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.sched.Priority
import app.lumio.data.tx.AttemptFeeDetail
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import app.lumio.data.tx.TxStore
import app.lumio.data.tx.refusedCancelsOf
import app.lumio.send.cancel.EvmFee
import app.lumio.send.cancel.ReplacementFee
import java.math.BigInteger
import java.util.Locale
import org.web3j.utils.Numeric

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
     * [attempts], the broadcasts of one send, with every attempt of [account], the sending account's attempts, on the send's network at its nonce: the
     * send's own and any other send's, all of which a transaction in that nonce must pay more than (#3398, as Replace Send takes them, Decision
     * 2026-12-10). Just [attempts] when they hold no EVM nonce.
     */
    fun atNonce(attempts: List<SendAttempt>, account: List<SendAttempt>): List<SendAttempt> {
        val first = attempts.firstOrNull() ?: return attempts
        val nonce = (first.slot as? AttemptSlot.Evm)?.nonce ?: return attempts
        val others = account.filter { it.chain == first.chain && (it.slot as? AttemptSlot.Evm)?.nonce == nonce }
        return (attempts + others).distinctBy { it.txid }
    }

    /**
     * The cancel of the send [sendId] from [from], the account [index] of its wallet, on [chain], whose broadcasts are [attempts]; [account] are the
     * sending account's attempts. Its nonce is the attempts' slot, and its fee is [fast] raised to the replacement minimum over every attempt of the
     * account at that nonce ([atNonce], [ReplacementFee.evmCancelFee]), cancels already sent included (#3389). Throws IllegalArgumentException when the
     * attempts are not this send's on [chain], hold no common nonce, or do not hold their fee terms.
     */
    fun build(
        chain: EvmChain,
        index: Int,
        from: String,
        sendId: String,
        attempts: List<SendAttempt>,
        account: List<SendAttempt>,
        fast: EvmFee,
        gasLimit: BigInteger,
        balanceWei: BigInteger,
    ): PreparedSend {
        require(attempts.isNotEmpty()) { "This send has no attempt." }
        val network = TxStore.networkKey(NetworkId(Networks.evm(chain.chainId), chain.testnet))
        require(attempts.all { it.chain == network && it.sendId == sendId }) { "These attempts are not this send's." }
        val nonces = attempts.map { (it.slot as? AttemptSlot.Evm)?.nonce }.toSet()
        val nonce = requireNotNull(nonces.singleOrNull()) { "The attempts of this send do not share one nonce." }
        val fee = ReplacementFee.evmCancelFee(fast, atNonce(attempts, account))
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
     * pairing that it signs one, and Lensly 1.3.0 refuses a request that carries one, so the request stays as it was. The send route asks for none for a
     * send that takes a pending send's slot, whose cancel Cancel would never use ([stored]). The cancel is taken at send
     * time: 0 to the sending account with no data, in the send's nonce, at the Fast stop of [shown], the fee the send's review shows (#3810),
     * raised to the replacement minimum over the send itself ([ReplacementFee.evmCancelFee]), with the gas of a plain transfer.
     */
    fun presigned(send: PreparedSend, shown: EvmFee, signsCancel: Boolean): PreparedSend? {
        if (!signsCancel) return null
        val least = EvmFee(ReplacementFee.evmMinimum(send.maxFeePerGas), ReplacementFee.evmMinimum(send.maxPriorityFeePerGas))
        val fee = ReplacementFee.evmCancelFee(ReplacementFee.evmFast(shown), least)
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
     * [cancel], or, while it is the transaction of one of [refused], the signed bytes of the cancels the node refused (#3294), [cancel] with its fee cap
     * 1 wei higher, the smallest fee step, each time. Lensly's signature is deterministic (RFC 6979), so the same transaction signed again would be the
     * refused bytes, which the node refuses again. [cancel] is the transaction of refused bytes when it re-encodes with their signature to them byte for byte.
     */
    fun unlike(cancel: PreparedSend, refused: List<ByteArray>): PreparedSend {
        var now = cancel
        while (refused.any { raw -> signatureOf(raw)?.let { now.tx.encodeSigned(it)?.contentEquals(raw) } == true }) {
            now = PreparedSend(
                chain = now.chain,
                index = now.index,
                from = now.from,
                to = now.from,
                valueWei = BigInteger.ZERO,
                nonce = now.nonce,
                gasLimit = now.gasLimit,
                maxFeePerGas = now.maxFeePerGas + BigInteger.ONE,
                maxPriorityFeePerGas = now.maxPriorityFeePerGas,
                balanceWei = now.balanceWei,
                sendId = now.sendId,
                confirmedNonce = now.confirmedNonce,
            )
        }
        return now
    }

    /**
     * The gas limit of a cancel whose transfer the endpoint estimates at [estimate]: a plain transfer's 21,000 when that is the estimate, since a value
     * transfer to an account with no code costs exactly that, and otherwise the send's own margin ([EvmSend.gasLimitOf]).
     */
    internal fun gasLimitOf(estimate: BigInteger): BigInteger = if (estimate == TRANSFER) TRANSFER else EvmSend.gasLimitOf(estimate)

    /**
     * What the cancel of a send reads before its review opens: [fresh], the cancel Lensly signs now (flow A, #2805); [least], the replacement minimum
     * over every pending attempt of the account at the send's nonce ([atNonce], #3398), below which its fee sheet refuses a fee (Decision 2026-12-10); [stored], the cancel Lensly signed with the
     * send when Lumio uses it ([stored]), else null; [blocksTake], the latest base fee plus the Normal priority fee, per gas; and [refused], the signed
     * bytes of every cancel of the send the node refused ([refusedCancelsOf]), which the cancel review never shows ([unlike], #3294).
     */
    class Loaded(val fresh: PreparedSend, val least: EvmFee, val stored: StoredCancel?, val blocksTake: BigInteger, val refused: List<ByteArray> = emptyList())

    /**
     * Reads what the cancel of the send [sendId], whose broadcasts are [attempts], needs on [chain] and builds it ([build]); [account] are the sending
     * account's attempts, whose attempts at the send's nonce the cancel must pay more than ([atNonce], #3398). It reads the balance, the network's suggested fee, whose Fast stop
     * starts the fee, and the gas of a 0 transfer to [from]. An estimate above the send's ceiling ([EvmSend.MAX_TRANSFER_ESTIMATE]) builds no cancel:
     * it throws [RpcFailure] with the words the cancel page shows (#3069). The cancel stored with the send is offered only at that gas or more ([stored]).
     * It reads through the RPC scheduler, so the caller runs it off the main thread.
     */
    suspend fun load(reads: EvmReads, chain: EvmChain, from: String, index: Int, sendId: String, attempts: List<SendAttempt>, account: List<SendAttempt>): Loaded {
        // Debug builds only: a funded balance, as the send has. Release builds read the network.
        val balance = DebugEvmFunds.balance() ?: reads.balance(chain, from, Priority.FOREGROUND)
        val quote = reads.fees(chain, Priority.FOREGROUND)
        val fast = ReplacementFee.evmFast(EvmFee(quote.baseFee * TWO + quote.priorityFee, quote.priorityFee))
        val estimate = reads.estimateGas(chain, from, from, BigInteger.ZERO, "0x", Priority.FOREGROUND)
        if (estimate > MAX_ESTIMATE) throw RpcFailure(RpcFailure.Reason.ERROR, ESTIMATE_TOO_HIGH)
        val gas = gasLimitOf(estimate)
        val fresh = build(chain, index, from, sendId, attempts, account, fast, gas, balance)
        val stored = stored(chain, index, from, attempts, account, gas, balance)
        return Loaded(fresh, ReplacementFee.evmMinimum(atNonce(attempts, account)), stored, blocksTake(quote), refusedCancelsOf(attempts))
    }

    /** What blocks take per gas now: the latest base fee plus the Normal priority fee (the fee sheet's Normal stop, NetworkFeeSheet.fieldsFor). */
    fun blocksTake(quote: GasQuote): BigInteger = quote.baseFee + quote.priorityFee

    /**
     * Whether the fee of [stored] is low now (#2806, Decision 2026-12-07): what blocks take per gas, [blocksTake], is above its fee cap, so it can wait
     * too. The cancel review then offers a new cancel signed on Lensly first.
     */
    fun isLow(stored: PreparedSend, blocksTake: BigInteger): Boolean = blocksTake > stored.maxFeePerGas

    /**
     * The cancel Lensly signed with the send whose broadcasts are [attempts] (#2806), ready to send as it is, or null when Lumio does not use it and
     * Cancel runs flow A instead (Decision 2026-12-07): the send has more than its first attempt, its attempt holds no cancel, the stored bytes are not
     * a cancel of the send on [chain] signed by [from], its fee is below the replacement minimum over every attempt of [account], the sending account's
     * attempts, at the send's nonce ([atNonce], #3398), the balance [balanceWei] does not cover
     * what it can cost (#3049), or its gas limit is below [gasLimit], the gas of the cancel Lumio builds now: a signed gas limit cannot change, and a
     * network that charges more than it before execution refuses it (#3162, Arbitrum One and zkSync Era for 21,000).
     */
    fun stored(
        chain: EvmChain,
        index: Int,
        from: String,
        attempts: List<SendAttempt>,
        account: List<SendAttempt>,
        gasLimit: BigInteger,
        balanceWei: BigInteger,
    ): StoredCancel? {
        val send = attempts.singleOrNull()?.takeIf { it.kind == AttemptKind.SEND } ?: return null
        val kept = send.presignedCancel ?: return null
        val detail = kept.feeDetail as? AttemptFeeDetail.Evm ?: return null
        val cap = kept.maxFeePerGas ?: return null
        val nonce = (send.slot as? AttemptSlot.Evm)?.nonce ?: return null
        val sendId = send.sendId ?: return null
        val network = TxStore.networkKey(NetworkId(Networks.evm(chain.chainId), chain.testnet))
        if (send.chain != network || detail.legacy) return null
        val cancel = PreparedSend(
            chain = chain,
            index = index,
            from = from,
            to = from,
            valueWei = BigInteger.ZERO,
            nonce = nonce,
            gasLimit = detail.gasLimit,
            maxFeePerGas = cap,
            maxPriorityFeePerGas = detail.maxPriorityFeePerGas,
            balanceWei = balanceWei,
            sendId = sendId,
        )
        val raw = runCatching { Numeric.hexStringToByteArray(kept.raw) }.getOrNull() ?: return null
        val signature = signatureOf(raw) ?: return null
        // The stored bytes must be exactly this cancel with a signature by the sending account, as Lumio kept it (EvmSend.signedCancel).
        if (cancel.tx.encodeSigned(signature)?.contentEquals(raw) != true) return null
        if (TxSigner.recoverSigner(cancel.payload, signature) != from) return null
        val least = runCatching { ReplacementFee.evmMinimum(atNonce(attempts, account)) }.getOrNull() ?: return null
        if (cancel.maxFeePerGas < least.maxFeePerGas || cancel.maxPriorityFeePerGas < least.maxPriorityFeePerGas) return null
        if (refusal(cancel) != null || cancel.gasLimit < gasLimit) return null
        return StoredCancel(cancel, raw, kept.signedAtMs)
    }

    /** The signature of the signed EIP-1559 transaction [raw], as r || s || v, or null when [raw] is not one. [stored] checks it re-encodes to [raw]. */
    private fun signatureOf(raw: ByteArray): ByteArray? {
        if (raw.isEmpty() || raw[0] != EIP1559_TYPE) return null
        val fields = (runCatching { Rlp.decode(raw.copyOfRange(1, raw.size)) }.getOrNull() as? Rlp.Lst)?.items ?: return null
        if (fields.size != SIGNED_FIELDS) return null
        val (v, r, s) = fields.takeLast(3).map { (it as? Rlp.Str)?.bytes ?: return null }
        if (v.size > 1 || r.size > WORD || s.size > WORD) return null
        return ByteArray(WORD - r.size) + r + ByteArray(WORD - s.size) + s + byteArrayOf(v.firstOrNull() ?: 0)
    }

    /**
     * Sends [stored] as Lensly signed it, and returns its hash (#2806 T5). It is sent only while the send's nonce is unused: [confirmedNonce] reads the
     * account's confirmed transaction count, and a count above the nonce means a transaction in that slot confirmed, so nothing is sent: it throws
     * [NonceUsed]. A failed read of the count sends nothing, so its [RpcFailure] is marked [NotSent]: it says nothing about the stored bytes. The
     * endpoint must report the hash of the bytes ([EvmSend.reportedHashOf]). It never changes or signs anything: a refusal leaves the stored bytes as
     * they are.
     */
    suspend fun sendStored(stored: StoredCancel, confirmedNonce: suspend () -> Long, broadcast: suspend (ByteArray) -> String): String {
        val nonce = stored.cancel.nonce
        val confirmed = try {
            confirmedNonce()
        } catch (e: RpcFailure) {
            throw RpcFailure(e.reason, e.message.orEmpty(), NotSent("The confirmed transaction count was not read.", e))
        }
        if (confirmed > nonce) throw NonceUsed(nonce)
        return EvmSend.reportedHashOf(stored.raw, broadcast(stored.raw))
    }

    private const val EIP1559_TYPE: Byte = 0x02
    private const val SIGNED_FIELDS = 12
    private const val WORD = 32
}

/**
 * The cancel Lensly signed together with a send (#2806), as Lumio stored it and checked it before use ([EvmCancel.stored]): [cancel] is its
 * transaction, [raw] the signed bytes, whose signature recovers to the sending account, and [signedAtMs] the time Lumio read Lensly's reply.
 */
class StoredCancel internal constructor(val cancel: PreparedSend, val raw: ByteArray, val signedAtMs: Long)

/**
 * The send's nonce [nonce] is already used by a confirmed transaction, the send's or another in its place ([EvmCancel.sendStored]): nothing was sent,
 * and the send is no longer pending, so nothing is left to cancel.
 */
class NonceUsed internal constructor(val nonce: Long) : Exception("Nonce $nonce is already used by a confirmed transaction.")
