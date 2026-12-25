package app.lumio.evm

import app.lumio.send.cancel.EvmFee
import app.airvault.chains.evm.signer.DataType
import app.airvault.chains.evm.signer.EthSignRequest
import app.airvault.chains.evm.signer.TxType
import app.airvault.chains.evm.signer.UnsignedTx
import app.airvault.chains.evm.wallet.EvmWallet
import app.airvault.core.islands.Islands
import app.airvault.core.islands.PairedSignature
import app.airvault.core.islands.Verdict
import app.lensly.core.evm.TxSigner
import app.lensly.core.ur.EthSignature
import app.lensly.core.wallet.toHex
import app.lumio.DebugEvmFunds
import app.lumio.data.provider.ProviderError
import app.lumio.data.sched.Priority
import app.lumio.tokens.CustomTokenLookup
import app.lumio.tokens.Erc20
import app.lumio.tokens.Permit2
import app.lumio.tokens.Token
import app.lumio.tokens.TokenBalances
import com.sparrowwallet.hummingbird.UR
import java.math.BigDecimal
import java.math.BigInteger
import org.web3j.crypto.Hash
import org.web3j.crypto.Keys
import org.web3j.utils.Numeric
import java.util.UUID

/**
 * A send as far as Lumio can build it without a key: the inputs the owner gave, checked, and the unsigned EIP-1559 transaction they make.
 * The wallet signs [payload]. Lumio holds no wallet key, so it can only show the request and check the answer.
 *
 * With no [token] the send moves the native coin: [valueWei] goes to [to]. With a [token] it moves that ERC-20 token: the transaction calls the
 * token contract with transfer([to], [valueWei]) and no value, so [valueWei] is in the token's base units.
 *
 * A [SendKind.REVOKE] moves nothing (#2762): the transaction calls the [token] contract with approve([to], 0) and no value, so [to] is the spender
 * whose allowance becomes 0, and [valueWei] must be 0 ([EvmRevoke]). A [SendKind.PERMIT2_REVOKE] does the same for an allowance held inside Permit2
 * (#3341): it calls Permit2 with approve([token], [to], 0, 0).
 */
class PreparedSend(
    val chain: EvmChain,
    /** The account number of the sending account: the account path is m/44'/60'/[index]'/0/0. */
    val index: Int,
    /** The EIP-55 address that sends. */
    val from: String,
    /** The EIP-55 address that receives. */
    val to: String,
    /** The amount in the base units of [token], or in wei for the native coin. */
    val valueWei: BigInteger,
    /** The nonce: the pending transaction count of [from]. */
    val nonce: Long,
    /** The gas limit. */
    val gasLimit: BigInteger,
    /** The fee cap per gas, in wei. */
    val maxFeePerGas: BigInteger,
    /** The priority fee per gas, in wei. */
    val maxPriorityFeePerGas: BigInteger,
    /** The native balance of [from] at the read, in wei. It pays the gas, and a native send's amount too. */
    val balanceWei: BigInteger,
    /** The ERC-20 token that is sent, or null for the native coin. */
    val token: Token? = null,
    /** The balance of [token] that [from] holds at the read, in its base units. Null for the native coin. */
    val tokenBalance: BigInteger? = null,
    /** The ID of the send, made when the send is prepared. Its broadcast attempts are stored under it. */
    val sendId: String = UUID.randomUUID().toString(),
    /** The confirmed transaction count of [from], read with the pending count from the same endpoint. Each nonce below it is used up. */
    val confirmedNonce: Long = 0L,
    /** What the transaction does: a transfer of [valueWei] to [to], or a revoke of [to]'s allowance on [token]. */
    val kind: SendKind = SendKind.TRANSFER,
) {
    private val call = callOf(to, valueWei, token, kind)

    /** The unsigned transaction. */
    val tx: UnsignedTx = UnsignedTx(
        type = TxType.EIP1559,
        chainId = BigInteger.valueOf(chain.chainId),
        nonce = BigInteger.valueOf(nonce),
        to = call.target,
        value = call.value,
        data = call.data,
        gasLimit = gasLimit,
        gasPrice = null,
        maxPriorityFeePerGas = maxPriorityFeePerGas,
        maxFeePerGas = maxFeePerGas,
    )

    /** The payload that the wallet signs: [tx] in the form the Lensly parser reads back. */
    val payload: ByteArray = checkNotNull(tx.encode()) { "The transaction is not in canonical form." }

    /** The most the gas can cost, at the fee cap, in wei. */
    val maxFeeWei: BigInteger get() = gasLimit * maxFeePerGas

    /**
     * The most the send can cost in the native coin, in wei: the gas at the fee cap, and for a native send the amount too. A token send spends
     * its token amount on the token, so only its gas is native.
     */
    val maxCostWei: BigInteger get() = (if (token == null) valueWei else BigInteger.ZERO) + maxFeeWei

    /**
     * This send in the slot of the pending send [sendId] (#2764 T3): its [nonce], at [fee], so its broadcast is stored as that send's next attempt. The
     * amount, the parties, the gas limit and the kind stay.
     */
    fun inSlot(sendId: String, nonce: Long, fee: EvmFee): PreparedSend = PreparedSend(
        chain, index, from, to, valueWei, nonce, gasLimit, fee.maxFeePerGas, fee.maxPriorityFeePerGas, balanceWei, token, tokenBalance,
        sendId = sendId,
        confirmedNonce = confirmedNonce,
        kind = kind,
    )

    /** This send with the nonce, the gas limit and the fees replaced, as the owner edits them. The amount, the parties and the kind stay. */
    fun withFees(nonce: Long, gasLimit: BigInteger, maxFeePerGas: BigInteger, maxPriorityFeePerGas: BigInteger): PreparedSend = PreparedSend(
        chain, index, from, to, valueWei, nonce, gasLimit, maxFeePerGas, maxPriorityFeePerGas, balanceWei, token, tokenBalance,
        confirmedNonce = confirmedNonce,
        kind = kind,
    )
}

/** What a [PreparedSend] does: moves the native coin or a token, or revokes a spender's allowance on a token (#2762) or inside Permit2 (#3341). */
enum class SendKind { TRANSFER, REVOKE, PERMIT2_REVOKE }

/** The call a send makes: the [target] address, the native [value] it carries, and the [data]. */
private class Call(val target: String, val value: BigInteger, val data: String)

/**
 * The call of a send of [valueWei] to [to]: a native transfer, or the token contract's transfer(to, amount) when a [token] is sent. A
 * [SendKind.REVOKE] is the [token] contract's approve(to, 0) with no value, and [SendKind.PERMIT2_REVOKE] Permit2's approve(token, to, 0, 0); each
 * throws IllegalArgumentException without a token, with an amount other than 0, or with a spender or contract [EvmRevoke.requireRevocable] refuses.
 */
private fun callOf(to: String, valueWei: BigInteger, token: Token?, kind: SendKind = SendKind.TRANSFER): Call = when (kind) {
    SendKind.TRANSFER -> if (token == null) {
        Call(to, valueWei, "0x")
    } else {
        Call(Keys.toChecksumAddress(token.contract), BigInteger.ZERO, Erc20.transfer(to, valueWei))
    }
    SendKind.REVOKE -> {
        requireNotNull(token) { "A revoke names its token." }
        require(valueWei.signum() == 0) { "A revoke moves nothing: its amount is 0." }
        EvmRevoke.requireRevocable(token, to)
        Call(Keys.toChecksumAddress(token.contract), BigInteger.ZERO, Erc20.approve(to, BigInteger.ZERO))
    }
    SendKind.PERMIT2_REVOKE -> {
        requireNotNull(token) { "A revoke names its token." }
        require(valueWei.signum() == 0) { "A revoke moves nothing: its amount is 0." }
        EvmRevoke.requireRevocable(token, to)
        Call(Permit2.ADDRESS, BigInteger.ZERO, Permit2.revoke(token.contract, to))
    }
}

/**
 * What [EvmSend.prepare] gives: a send that is ready, or, when the gas could not be estimated, no send at all until the owner sets its gas limit.
 * Lumio never picks a gas limit on its own after a failed estimate (#1927).
 */
sealed interface SendPreparation {
    /** The send, with the estimate times 1.5 as its gas limit. */
    class Ready(val send: PreparedSend) : SendPreparation

    /**
     * The gas could not be estimated. Nothing is prepared: the fee sheet opens with [suggestedGas] as a starting point, and the send is made by
     * [EvmSend.withGasLimit] once the owner applies a gas limit. [start] is the send at the reads, which only the sheet's own check turns into a send.
     */
    class NeedsGasLimit internal constructor(internal val start: PreparedSend) : SendPreparation {
        /** The gas limit the fee sheet opens with: [EvmSend.SUGGESTED_NATIVE_GAS], or [EvmSend.SUGGESTED_TOKEN_GAS] for a token send. */
        val suggestedGas: BigInteger get() = start.gasLimit
    }
}

/**
 * A signed transaction that the island accepted for [send]: [raw] is [send]'s transaction with [signature]. The broadcast uses [send]'s chain, so
 * no chain is passed beside it. [cancel] is the cancel Lensly signed with it (#2806), or null when none was asked for or none was kept.
 */
class EvmSignedSend(val send: PreparedSend, val signature: ByteArray, val raw: ByteArray, val cancel: EvmSignedCancel? = null)

/**
 * The cancel Lensly signed together with a send (#2806): [raw] is [cancel]'s transaction with [signature], which recovers to the sending account.
 * Lumio read Lensly's reply at [signedAtMs]. It is stored with the send's attempt and never broadcast with the send.
 */
class EvmSignedCancel(val cancel: PreparedSend, val signature: ByteArray, val raw: ByteArray, val signedAtMs: Long)

/** A send from one address of a paired wallet, as the owner builds it, and the sign request and answer that go with it. */
object EvmSend {
    private const val MISMATCH = "The endpoint reported a different transaction hash. Check the explorer before you send again."
    private const val NOT_EIP1559 = "This signature is not one for an EIP-1559 transaction."
    private const val NO_DECIMALS = "This token no longer reports its decimals. Lumio did not build the send."

    /** The gas of a plain transfer: the least gas limit a send can have. */
    const val TRANSFER_GAS = 21_000L

    /** The gas limit the fee sheet suggests for a native send whose gas could not be estimated. */
    const val SUGGESTED_NATIVE_GAS = 100_000L

    /** The gas limit the fee sheet suggests for a token or contract call whose gas could not be estimated. */
    const val SUGGESTED_TOKEN_GAS = 300_000L

    /** The origin that the sign request names, so Lensly's review shows which app asked. */
    const val ORIGIN = "Lumio"

    private val TRANSFER = BigInteger.valueOf(TRANSFER_GAS)
    private val TWO = BigInteger.valueOf(2)
    private val THREE = BigInteger.valueOf(3)

    /**
     * Reads what a send of [valueWei] from [from] needs on [chain], and builds it: the balances, the pending nonce, the priority fee, a fee cap of
     * twice the next base fee plus the priority fee, and the gas limit: the estimate times 1.5. A [token] send moves that token's [valueWei] in its
     * base units, and its balance is checked first, so a short token is named before the gas is read. The native balance must then cover the gas.
     * When the endpoint refuses to estimate the gas, or estimates more than [MAX_TRANSFER_ESTIMATE], no send is prepared: the result is
     * [SendPreparation.NeedsGasLimit], and the owner sets the gas limit. A [token] that is not [listed] (in the bundled list) is first asked for its decimals() again: when the answer is not its stored
     * decimals, or is no answer Lumio accepts, no send is built (#1896). Throws IllegalArgumentException, or [RpcFailure], with the owner's words. It
     * reads through the RPC scheduler, so the caller runs it off the main thread.
     */
    suspend fun prepare(
        reads: EvmReads,
        chain: EvmChain,
        from: String,
        index: Int,
        to: String,
        valueWei: BigInteger,
        token: Token? = null,
        listed: Boolean = false,
    ): SendPreparation {
        if (token != null && !listed) checkDecimals(reads, chain, token)
        // Debug builds only: a funded balance for the check, so the send reaches its signature and its broadcast. Release builds read the network.
        val balance = DebugEvmFunds.balance() ?: reads.balance(chain, from, Priority.FOREGROUND)
        val tokenBalance = token?.let { TokenBalances.balance(reads, chain, from, it.contract) }
        if (token != null && tokenBalance != null && valueWei > tokenBalance) {
            throw IllegalArgumentException("More than your available ${EvmFormat.amount(tokenBalance, token.decimals, token.symbol)}")
        }
        if (token == null && valueWei > balance) {
            throw IllegalArgumentException("More than your available ${EvmFormat.amount(balance, chain.decimals, chain.symbol)}")
        }
        val counts = reads.pendingNonce(chain, from, Priority.FOREGROUND)
        val fees = reads.fees(chain, Priority.FOREGROUND)
        val gas = gasFor(reads, chain, from, callOf(to, valueWei, token))
        val send = PreparedSend(
            chain, index, from, to, valueWei, counts.pending, gas ?: suggestedGas(token), fees.baseFee * TWO + fees.priorityFee, fees.priorityFee, balance,
            token, tokenBalance, confirmedNonce = counts.confirmed,
        )
        // No estimate: the owner sets the gas limit, and the fee sheet's check holds its cost against the balance.
        if (gas == null) return SendPreparation.NeedsGasLimit(send)
        require(send.maxCostWei <= balance) {
            val spent = if (token == null) "this send can cost" else "the gas for this send can cost"
            "The balance is ${EvmFormat.amount(balance, chain.decimals, chain.symbol)}, but $spent up to " +
                EvmFormat.amount(send.maxCostWei, chain.decimals, chain.symbol) + "."
        }
        return SendPreparation.Ready(send)
    }

    /**
     * The send of [needs] with the gas limit [gasLimit] that the owner set, at the fees that were read. Its cost against the balance is checked by
     * [EvmAdvanced.check], as for every fee edit.
     */
    fun withGasLimit(needs: SendPreparation.NeedsGasLimit, gasLimit: BigInteger): PreparedSend {
        val start = needs.start
        return start.withFees(start.nonce, gasLimit, start.maxFeePerGas, start.maxPriorityFeePerGas)
    }

    /**
     * Reads the decimals of [token] again and throws IllegalArgumentException, with the owner's words, when the answer is not its stored decimals or is
     * no answer Lumio accepts. A transfer carries only base units, so a send built from wrong decimals moves another amount than the one typed.
     */
    private suspend fun checkDecimals(reads: ContractReads, chain: EvmChain, token: Token) {
        val now = CustomTokenLookup.decimals(reads, chain, token.contract) ?: throw IllegalArgumentException(NO_DECIMALS)
        require(now == token.decimals) {
            "This token now reports $now decimals, not ${token.decimals}. Lumio did not build the send. Remove the token and add it again if this is right."
        }
    }

    /** The gas limit the fee sheet starts from when the gas could not be estimated: higher for a token, whose transfer runs contract code. */
    private fun suggestedGas(token: Token?): BigInteger = BigInteger.valueOf(if (token == null) SUGGESTED_NATIVE_GAS else SUGGESTED_TOKEN_GAS)

    /**
     * The sign request for [send], for the wallet with master fingerprint [fingerprint], under the request ID [requestId]. A [cancel]
     * ([EvmCancel.presigned]) goes in key 8, so Lensly signs it with the send; with none the request is the one Lensly 1.3.0 reads.
     */
    fun request(send: PreparedSend, fingerprint: Long, requestId: ByteArray, cancel: PreparedSend? = null): EthSignRequest = EthSignRequest(
        requestId = requestId,
        signData = send.payload,
        dataType = DataType.TYPED_TRANSACTION,
        chainId = send.chain.chainId,
        derivationPath = EvmWallet.pathOf(send.index),
        sourceFingerprint = fingerprint.toInt(),
        address = Numeric.hexStringToByteArray(send.from),
        origin = ORIGIN,
        cancelSignData = cancel?.payload,
    )

    /** A signature that Lensly gave for another send: another request ID, or another account. Lumio never broadcasts it. */
    class SignatureForAnotherSend(message: String) : IllegalArgumentException(message)

    /**
     * The raw signed transaction that [ur] answers for [send], with the island's acceptance of the answer. Throws IllegalArgumentException,
     * with the owner's words, when [ur] is not a signature for this request: another type, another request ID, a signature that is not an
     * EIP-1559 signature, or a signer other than the account that sends. A signature for another request or another account throws
     * [SignatureForAnotherSend]. The cancel signature of [ur] is kept only for the [cancel] that the request carried ([signedCancel]); any other is
     * dropped, and the send goes on without it. [allowUnknownKeys] is true only when the paired Lensly announced in its pairing that its signature
     * responses may add keys (pairing feature 2); without that announcement an unknown map key refuses [ur].
     */
    fun signed(
        send: PreparedSend,
        requestId: ByteArray,
        ur: UR,
        cancel: PreparedSend? = null,
        nowMs: Long = System.currentTimeMillis(),
        allowUnknownKeys: Boolean = false,
    ): PairedSignature<EvmSignedSend> {
        val answer = when (val parsed = EthSignature.decode(ur, allowUnknownKeys)) {
            is EthSignature.Result.Ok -> parsed.signature
            is EthSignature.Result.Rejected -> throw IllegalArgumentException("This code is not a signature from Lensly.")
        }
        val raw = send.tx.encodeSigned(answer.signature)
        // The signer is the address the signature recovers to. Only a signature of the EIP-1559 form, which encodeSigned checks, is recovered.
        val signer = raw?.let { TxSigner.recoverSigner(send.payload, answer.signature) }
        val verdict = PairedSignature.decide(
            answersThisRequest = answer.requestId.contentEquals(requestId),
            signatureVerifies = signer != null,
            signerIsPairedAccount = signer == send.from,
        ) {
            val signedRaw = raw ?: throw IllegalArgumentException(NOT_EIP1559)
            EvmSignedSend(send, answer.signature, signedRaw, signedCancel(send, cancel, answer.cancelSignature, nowMs))
        }
        return when (verdict) {
            is Verdict.Accepted -> verdict.acceptance
            is Verdict.Refused -> throw refusalOf(verdict.reasons, isEip1559 = raw != null)
        }
    }

    /**
     * The signed cancel of [send], or null when it is not one Lumio keeps: no [cancel] was asked for, Lensly gave no [signature] for it, [cancel] is not
     * a cancel of [send] ([EvmCancel.isCancelOf]), or [signature] is not an EIP-1559 signature of [cancel] by the account that sends.
     */
    internal fun signedCancel(send: PreparedSend, cancel: PreparedSend?, signature: ByteArray?, nowMs: Long): EvmSignedCancel? {
        if (cancel == null || signature == null || !EvmCancel.isCancelOf(cancel, send)) return null
        val raw = cancel.tx.encodeSigned(signature) ?: return null
        if (TxSigner.recoverSigner(cancel.payload, signature) != send.from) return null
        return EvmSignedCancel(cancel, signature, raw, nowMs)
    }

    /**
     * The refusal of a signature that the island refused, for its [reasons]. The first reason that applies wins, in the order they have
     * always been reported: another request, then a form that is not EIP-1559, then another account.
     */
    private fun refusalOf(reasons: Int, isEip1559: Boolean): Exception = when {
        (reasons and Islands.OTHER_REQUEST) != 0 -> SignatureForAnotherSend("This signature answers a different request.")
        !isEip1559 -> IllegalArgumentException(NOT_EIP1559)
        else -> SignatureForAnotherSend("This signature is from a different account.")
    }

    /**
     * Broadcasts the signed transaction [signed] on the chain of its send and returns its hash. Before any call, its bytes must be the encoding
     * of its send's transaction with its signature; otherwise nothing is sent. The endpoint must report the hash of its bytes, so the owner is
     * never sent to a transaction that Lumio did not sign. The broadcast is routed by the scheduler: with an MEV-protected provider healthy, only
     * such a provider receives it.
     */
    suspend fun broadcast(reads: EvmReads, signed: PairedSignature<EvmSignedSend>): String {
        val send = signed.value.send
        val raw = signed.value.raw
        check(send.tx.encodeSigned(signed.value.signature)?.contentEquals(raw) == true) { "A broadcast sends only the transaction of its own send." }
        return reportedHashOf(raw, reads.broadcast(send.chain, raw))
    }

    /**
     * [reported], the hash an endpoint reported for the broadcast of [raw], once it is the hash of [raw]. Otherwise it throws: the endpoint accepted the
     * broadcast, so the transaction may be on the network, and the cause marks the outcome unknown.
     */
    internal fun reportedHashOf(raw: ByteArray, reported: String): String {
        if (reported != "0x" + Hash.sha3(raw).toHex()) throw RpcFailure(RpcFailure.Reason.MALFORMED, MISMATCH, ProviderError.Unreadable(MISMATCH))
        return reported
    }

    /** The hash of the signed transaction of [signed], as the network names it. Lumio knows it before the broadcast. */
    fun txidOf(signed: PairedSignature<EvmSignedSend>): String = txidOf(signed.value.raw)

    /** The hash of the signed transaction [raw], as the network names it. */
    fun txidOf(raw: ByteArray): String = "0x" + Hash.sha3(raw).toHex()

    /** The explorer page of [hash] on [chain], or null when no explorer is on file for it. */
    fun explorerLink(chain: EvmChain, hash: String): String? = chain.explorerUrl?.let { "$it/tx/$hash" }

    /** The largest gas estimate Lumio takes for its own sends, a transfer or a token transfer. A larger one is handled as no estimate (#1895). */
    const val MAX_TRANSFER_ESTIMATE = 1_000_000L

    private val MAX_ESTIMATE = BigInteger.valueOf(MAX_TRANSFER_ESTIMATE)

    /**
     * The gas limit of [call]: the endpoint's estimate times 1.5, rounded up, and never below a plain transfer. Null when the endpoint refuses to
     * estimate it (an error or an answer that does not read), or when the estimate is above [MAX_TRANSFER_ESTIMATE], so the owner sets it. Any other
     * failure, such as no connection, is thrown.
     */
    private suspend fun gasFor(reads: EvmReads, chain: EvmChain, from: String, call: Call): BigInteger? = try {
        reads.estimateGas(chain, from, call.target, call.value, call.data).takeIf { it <= MAX_ESTIMATE }?.let(::gasLimitOf)
    } catch (e: RpcFailure) {
        if (e.reason == RpcFailure.Reason.ERROR || e.reason == RpcFailure.Reason.MALFORMED) null else throw e
    }

    /** The gas limit for an [estimate]: the estimate times 1.5, rounded up, and at least a plain transfer. */
    internal fun gasLimitOf(estimate: BigInteger): BigInteger = (estimate * THREE + BigInteger.ONE).divide(TWO).max(TRANSFER)
}

/** The owner's inputs for a send, checked. Each check throws IllegalArgumentException, with the words the form shows. */
object SendInput {
    private const val MAX_AMOUNT_CHARS = 40
    private val ADDRESS = Regex("0x[0-9a-fA-F]{40}")
    private val DECIMAL = Regex("\\d+(\\.\\d+)?")

    /**
     * The recipient as an EIP-55 address. Its capitals must match the checksum. An address in one case only has no checksum to check, so it
     * is refused, and the owner copies it with its capitals.
     */
    fun recipient(text: String): String {
        val address = text.trim()
        require(ADDRESS.matches(address)) { "Enter the recipient: 0x and 40 hex characters." }
        require(!checksumMismatch(address)) { "The checksum does not match. Check the recipient address." }
        require(Keys.toChecksumAddress(address) == address) { "This address has no checksum. Enter it with its EIP-55 capital letters." }
        return address
    }

    /** True when [address], 0x and 40 hex digits, mixes capitals and lowercase letters but its capitals do not match its EIP-55 checksum. */
    internal fun checksumMismatch(address: String): Boolean {
        val hex = address.substring(2)
        return hex != hex.lowercase() && hex != hex.uppercase() && Keys.toChecksumAddress(address) != address
    }

    /** The amount of [text] in wei, for a chain whose native coin has [decimals] decimal places. It must be more than zero. */
    fun amountWei(text: String, decimals: Int, symbol: String): BigInteger {
        val amount = text.trim()
        require(amount.length <= MAX_AMOUNT_CHARS && DECIMAL.matches(amount)) { "Enter an amount in $symbol, such as 0.01." }
        val value = BigDecimal(amount)
        require(value.stripTrailingZeros().scale() <= decimals) { "Use at most $decimals decimal places for $symbol." }
        val wei = value.movePointRight(decimals).toBigIntegerExact()
        require(wei.signum() > 0) { "Enter an amount above 0" }
        return wei
    }
}
