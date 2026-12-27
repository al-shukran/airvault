package app.lumio.market.sign.transaction

import app.airvault.abi.AbiDecoder
import app.airvault.abi.CallDecode
import app.airvault.abi.WhitelistParam
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.EvmRequestBody
import app.airvault.chains.evm.signer.EvmRequestParser
import app.airvault.chains.evm.signer.EvmReviewBuilder
import app.airvault.chains.evm.signer.EvmReviewResult
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.chains.evm.wallet.EvmWallet
import app.airvault.core.model.ReviewSection
import app.airvault.core.model.Warning
import app.airvault.core.model.text
import app.airvault.core.signer.ParseOutcome
import app.lensly.core.evm.TxSigner
import app.lensly.core.parse.ParserLimits
import app.lensly.core.registry.Registry
import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.ur.EthSignRequestEncoder
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.toHex
import app.lumio.DebugEvmFunds
import app.lumio.data.sched.Priority
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmFormat
import app.lumio.evm.EvmOwnPending
import app.lumio.evm.EvmReads
import app.lumio.evm.EvmSend
import app.lumio.evm.EvmSentNonces
import app.lumio.evm.OwnPendingCheck
import app.lumio.evm.RpcFailure
import app.lumio.send.FeeCheck
import com.sparrowwallet.hummingbird.URDecoder
import java.math.BigInteger
import org.web3j.utils.Numeric

/** What a site's transaction does, as far as the reader of Lensly's review reads its bytes. */
sealed interface TransactionDetails {
    /** A transaction with no data: the network's coin goes to [to]. */
    class Send(val to: String) : TransactionDetails

    /**
     * A call of [contract] that the reader reads as [function]. [sections] are the reader's own rows: the arguments with their amounts and
     * addresses, the step lines or the calls of a batch, and before them the header rows the transaction's fields do not give, such as a
     * batch's deadline. [token] is the registry's symbol of [contract] when the call is a token's own.
     */
    class Call(val function: String, val contract: String, val token: String?, val sections: List<ReviewSection>) : TransactionDetails

    /**
     * A call of [contract] that the reader does not read, in whole or in part. [data] is all of its data. [unknownCallWarning] is the reader's
     * warning of a call outside the signed list, which Lensly's Unknown Contract Calls setting can refuse, or null for a call on the list that
     * is read only in part, which that setting does not refuse.
     */
    class Unread(val contract: String, val data: ByteArray, val unknownCallWarning: String?) : TransactionDetails
}

/**
 * A site's transaction, ready for its sheet and for Lensly: the unsigned EIP-1559 bytes are [payload], and everything here is read from
 * them. [from] signs it.
 */
class SiteTransaction internal constructor(
    val chain: EvmChain,
    val from: String,
    val tx: UnsignedTx,
    val payload: ByteArray,
    /** The confirmed transaction count of [from] at the read. */
    private val confirmedNonce: Long,
    /** The balance of [from] at the read. */
    private val balance: BigInteger,
    val details: TransactionDetails,
    /** The warning of this kind of transaction, shown first. */
    val warning: String,
    /** The warning of a fee that is large for this account or amount, or null. */
    val feeWarning: String?,
    /** The warnings Lensly's review shows for the same bytes. */
    val lenslyWarnings: List<String>,
    /** The reader's note on a fee that is not the whole cost, or null. */
    val feeNote: String?,
) {
    /** The most the gas can cost, at the fee cap, in wei. */
    val maxFeeWei: BigInteger get() = tx.gasLimit * checkNotNull(tx.maxFeePerGas)

    /**
     * The warning of a nonce that a send Lumio broadcast still holds, or that could not be checked, or null (#1894). It reads the vault, so
     * call it off the main thread.
     */
    fun ownPendingWarning(session: VaultSession): String? {
        val nonce = tx.nonce.toLong()
        EvmSentNonces.dropConfirmed(session, chain.chainId, from, confirmedNonce)
        val check = when (EvmSentNonces.holds(session, chain.chainId, from, nonce)) {
            true -> OwnPendingCheck.PENDING
            false -> OwnPendingCheck.CLEAR
            null -> OwnPendingCheck.UNREADABLE
        }
        return EvmOwnPending.warningOf(check, nonce)
    }

    /** This transaction with [data] for its data, read again from its new bytes. Its nonce, gas and fees stay. */
    fun withData(registry: Registry, index: Int, fingerprint: Long, data: ByteArray, origin: String): SiteTransactionResult =
        SiteTransactions.read(registry, chain, from, origin, index, fingerprint, tx.copy(data = "0x" + data.toHex()), confirmedNonce, balance)

    /**
     * The signed raw transaction of [signature]. Throws IllegalArgumentException when [signature] is not an EIP-1559 signature of
     * [payload] by [from].
     */
    fun signedTransaction(signature: ByteArray): ByteArray {
        val raw = requireNotNull(tx.encodeSigned(signature)) { "This signature is not one for an EIP-1559 transaction." }
        require(TxSigner.recoverSigner(payload, signature).equals(from, ignoreCase = true)) { "This signature is from a different account." }
        return raw
    }
}

sealed interface SiteTransactionResult {
    class Ready(val transaction: SiteTransaction) : SiteTransactionResult

    class Refused(val refusal: TransactionRefusal) : SiteTransactionResult
}

/** Builds a site's transaction with Lumio's nonce and fee, and reads it from its bytes. */
object SiteTransactions {
    const val CALL_WARNING = "Lumio cannot check what this contract does with your funds. They can be lost."
    const val UNREAD_WARNING = "Lumio cannot read this request, so it cannot say what it does. It can move your funds."

    /** The warning of a send of the network's coin [coin]. */
    fun sendWarning(coin: String) = "This sends your $coin to the address below. A sent amount cannot be taken back."

    /** The largest gas estimate Lumio takes for a site's contract call. A plain send takes [EvmSend.MAX_TRANSFER_ESTIMATE]. */
    const val MAX_CALL_ESTIMATE = 10_000_000L

    private const val NO_ESTIMATE = "The gas for this transaction could not be estimated, so Lumio did not build it."

    /** The codes of the review's warnings on a call it does not read: one outside the signed list, and one on it that it cannot describe. */
    private val UNREAD_CALL_CODES = setOf(UNKNOWN_CALL_CODE, "evm.whitelisted-call")

    /** The start of the check the review asks for a part it does not read: a router's command or call, or a Bulker action. */
    private const val UNREAD_PART_CHECK = "I understand Lensly cannot read "

    /** The header rows of the review that repeat the transaction's fields: [FROM_ROW], and these. */
    private val TRANSACTION_FIELDS = setOf("evm.to", "evm.data.function", "evm.value", "evm.type", "evm.nonce")

    /** The row of the site's name, which the sheet states itself. The review ends with it, in whichever section is last. */
    private const val ORIGIN_FIELD = "evm.origin"
    private const val FROM_ROW = "From"
    private const val FEE_NOTE_LABEL = "Fee Note"
    private const val REQUEST_ID_BYTES = 16
    private const val UNKNOWN_CALL_CODE = "evm.unknown-call"

    /** Large enough that every request Lensly reads fits one frame. */
    private const val ONE_FRAME = 1 shl 20

    /**
     * Reads the nonce, the fees, the balance and the gas estimate, builds the EIP-1559 transaction of [call] for [from] (the account at
     * [index] of the wallet [fingerprint]) and reads it. Throws IllegalArgumentException, with the words to show, when the gas cannot be
     * estimated or the balance is too low, and [RpcFailure] when the network cannot be read. [registry] is [lenslyRegistry]. Run it off the
     * main thread.
     */
    suspend fun prepare(
        reads: EvmReads,
        registry: Registry,
        chain: EvmChain,
        from: String,
        origin: String,
        index: Int,
        fingerprint: Long,
        call: SiteTransactionParams.Call,
    ): SiteTransactionResult {
        val balance = DebugEvmFunds.balance() ?: reads.balance(chain, from, Priority.FOREGROUND)
        require(call.value <= balance) { "More than your available ${EvmFormat.amount(balance, chain.decimals, chain.symbol)}" }
        val counts = reads.pendingNonce(chain, from, Priority.FOREGROUND)
        val fees = reads.fees(chain, Priority.FOREGROUND)
        val tx = UnsignedTx(
            type = TxType.EIP1559,
            chainId = BigInteger.valueOf(chain.chainId),
            nonce = BigInteger.valueOf(counts.pending),
            to = call.to,
            value = call.value,
            data = "0x" + call.data.toHex(),
            gasLimit = gasLimit(reads, chain, from, call),
            gasPrice = null,
            maxPriorityFeePerGas = fees.priorityFee,
            maxFeePerGas = fees.baseFee * BigInteger.valueOf(2) + fees.priorityFee,
        )
        val cost = call.value + tx.gasLimit * checkNotNull(tx.maxFeePerGas)
        require(cost <= balance) {
            "The balance is ${EvmFormat.amount(balance, chain.decimals, chain.symbol)}, but this transaction can cost up to " +
                EvmFormat.amount(cost, chain.decimals, chain.symbol) + "."
        }
        return read(registry, chain, from, origin, index, fingerprint, tx, counts.confirmed, balance)
    }

    private suspend fun gasLimit(reads: EvmReads, chain: EvmChain, from: String, call: SiteTransactionParams.Call): BigInteger {
        val estimate = try {
            reads.estimateGas(chain, from, call.to, call.value, "0x" + call.data.toHex())
        } catch (e: RpcFailure) {
            if (e.reason != RpcFailure.Reason.ERROR && e.reason != RpcFailure.Reason.MALFORMED) throw e
            throw IllegalArgumentException(NO_ESTIMATE, e)
        }
        val most = if (call.data.isEmpty()) EvmSend.MAX_TRANSFER_ESTIMATE else MAX_CALL_ESTIMATE
        require(estimate <= BigInteger.valueOf(most)) { NO_ESTIMATE }
        return EvmSend.gasLimitOf(estimate)
    }

    /**
     * Reads [tx] with the reader of Lensly's review, from the request Lumio would show to Lensly. A request the parser or the reader
     * refuses, or cannot read, is refused. [decodeCall] reads the arguments of a call the registry approves.
     */
    internal fun read(
        registry: Registry,
        chain: EvmChain,
        from: String,
        origin: String,
        index: Int,
        fingerprint: Long,
        tx: UnsignedTx,
        confirmedNonce: Long,
        balance: BigInteger,
        decodeCall: (ByteArray, List<WhitelistParam>) -> CallDecode = AbiDecoder::decode,
    ): SiteTransactionResult {
        val payload = tx.encode() ?: return refused(TransactionRefusal.Unreadable)
        val review = try {
            val request = EthSignRequest(
                requestId = ByteArray(REQUEST_ID_BYTES),
                signData = payload,
                dataType = DataType.TYPED_TRANSACTION,
                chainId = chain.chainId,
                derivationPath = EvmWallet.pathOf(index),
                sourceFingerprint = fingerprint.toInt(),
                address = Numeric.hexStringToByteArray(from),
                origin = origin,
            )
            // The encoder refuses a request Lensly would not read, with that reason.
            val frame = try {
                EthSignRequestEncoder.encode(request, ONE_FRAME).first()
            } catch (e: IllegalArgumentException) {
                return refused(TransactionRefusal.Check(e.message.orEmpty()))
            }
            val ur = URDecoder.decode(frame)
            when (val outcome = EvmRequestParser.parse(ur.type, ur.cborBytes, ParserLimits())) {
                is ParseOutcome.Refused -> return refused(TransactionRefusal.Check(outcome.reason))
                is ParseOutcome.Parsed -> {
                    val builder = EvmReviewBuilder(registry, decodeCall, unknownCalls = UnknownCallPolicy.WARN)
                    when (val result = builder.review(EvmRequestBody.decode(outcome.request.body), from)) {
                        is EvmReviewResult.Refused -> return refused(TransactionRefusal.Check(result.reason))
                        is EvmReviewResult.Ok -> result.review
                    }
                }
            }
        } catch (e: Exception) {
            return refused(TransactionRefusal.Unreadable)
        }
        val to = checkNotNull(tx.to)
        val data = Numeric.hexStringToByteArray(tx.data)
        val details = when {
            data.isEmpty() -> TransactionDetails.Send(to)
            review.warnings.any(::saysUnread) -> TransactionDetails.Unread(to, data, review.warnings.firstOrNull { it.code == UNKNOWN_CALL_CODE }?.message)
            else -> TransactionDetails.Call(review.title, to, registry.token(chain.chainId, to)?.symbol, callSections(review.sections))
        }
        val warning = when (details) {
            is TransactionDetails.Send -> sendWarning(chain.symbol)
            is TransactionDetails.Call -> CALL_WARNING
            is TransactionDetails.Unread -> UNREAD_WARNING
        }
        return SiteTransactionResult.Ready(
            SiteTransaction(
                chain = chain,
                from = from,
                tx = tx,
                payload = payload,
                confirmedNonce = confirmedNonce,
                balance = balance,
                details = details,
                warning = warning,
                feeWarning = feeWarning(chain, tx, balance),
                lenslyWarnings = review.warnings.map { it.message },
                feeNote = review.facts.firstOrNull { it.label == FEE_NOTE_LABEL }?.value?.text(),
            ),
        )
    }

    /** Whether [warning] says the reader does not read the call, or a part of it. */
    private fun saysUnread(warning: Warning): Boolean =
        warning.code in UNREAD_CALL_CODES || warning.acknowledge?.startsWith(UNREAD_PART_CHECK) == true

    /** The review's [sections] without the header rows that repeat the transaction, and without the site's name. */
    private fun callSections(sections: List<ReviewSection>): List<ReviewSection> = sections.mapIndexedNotNull { index, section ->
        val rows = section.rows.filterNot {
            it.field?.value == ORIGIN_FIELD || index == 0 && (it.label == FROM_ROW || it.field?.value in TRANSACTION_FIELDS)
        }
        section.copy(rows = rows).takeIf { rows.isNotEmpty() }
    }

    /** The fee check of Lumio's own sends (#1895), on a site's transaction. */
    private fun feeWarning(chain: EvmChain, tx: UnsignedTx, balance: BigInteger): String? {
        val fee = tx.gasLimit * checkNotNull(tx.maxFeePerGas)
        val finding = FeeCheck.check(fee, balance, tx.value.takeIf { tx.data == "0x" }) ?: return null
        val lead = "The fee can be up to ${EvmFormat.amount(fee, chain.decimals, chain.symbol)}."
        return FeeCheck.warning(lead, finding, EvmFormat.amount(tx.value, chain.decimals, chain.symbol), chain.symbol)
    }

    private fun refused(refusal: TransactionRefusal) = SiteTransactionResult.Refused(refusal)
}
