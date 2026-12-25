package app.lumio.send.solana

import app.airvault.chains.solana.signer.SolCluster
import app.airvault.core.islands.Islands
import app.airvault.core.islands.PairedSignature
import app.airvault.core.islands.Verdict
import app.airvault.chains.solana.wallet.SolanaWallet
import app.airvault.chains.solana.signer.SolSignRequest
import app.airvault.chains.solana.signer.SolSignType
import app.lensly.app.export.partsOf
import app.lensly.core.solana.SolanaNonce
import app.lensly.core.solana.SolanaPriorityFee
import app.lensly.core.solana.SolanaTransaction
import app.lensly.core.ur.SolSignRequestEncoder
import app.lensly.core.ur.SolSignature
import app.lensly.core.wallet.Ed25519Signer
import app.lensly.core.wallet.toHex
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.Broadcast
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.NotSent
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.RecentBlockhash
import app.lumio.data.provider.SolanaAccountRead
import app.lumio.data.provider.SolanaAccountState
import app.lumio.data.provider.SolanaBlockHeight
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.data.sched.Priority
import app.lumio.data.sched.Scheduler
import app.lumio.data.tx.AttemptKind
import app.lumio.data.tx.AttemptSlot
import app.lumio.data.tx.SendAttempt
import com.sparrowwallet.hummingbird.UR
import fr.acinq.bitcoin.Base58
import java.math.BigDecimal
import java.math.BigInteger
import java.security.SecureRandom
import java.util.UUID

/** The fee of a one-signature transfer: 5000 lamports. */
const val SOLANA_FEE_LAMPORTS = 5_000L

/** The rent-exempt reserve a send leaves in the sender: 0.00089088 SOL, which is 890880 lamports. */
const val SOLANA_RENT_RESERVE_LAMPORTS = 890_880L

/** The origin Lumio names in its sign request. */
private const val ORIGIN = "Lumio"

/** The Solana account a send comes from: N of m/44'/501'/N', its public key, and the fingerprint of the wallet's root key. */
class SolanaSendAccount(val index: Int, val key: ByteArray, val sourceFingerprint: Int?) {
    /** The account's address, in base58. */
    val address: String get() = Base58.encode(key)
}

/**
 * When a setup's blockhash stops being valid: the last block height at which it is accepted. A setup is refused once the chain's block height passes
 * [lastValidBlockHeight].
 */
class SetupWindow(val lastValidBlockHeight: Long)

/** Thrown before a signed setup is sent, when the chain has passed its blockhash's last valid height. The network would refuse it, so it is not sent. */
class BlockhashExpired : Exception(SETUP_EXPIRED)

/**
 * A send from one Solana account, as far as Lumio can build it without a key: the legacy message that Lensly signs, the blockhash it names, and the
 * request ID that Lensly's answer must echo. [lamports] goes to [recipient] and [feeLamports] is the network fee. A one-time setup carries its
 * [window]; a send that names a nonce does not expire, so it has none.
 */
class SolanaSendPlan(
    val network: NetworkId,
    val account: SolanaSendAccount,
    val recipient: ByteArray,
    val lamports: Long,
    val feeLamports: Long,
    /** The priority fee that the Priority Fee switch adds, in lamports, and zero when the switch is off. It is an upper bound, as Lensly shows it. */
    val priorityFeeLamports: Long = 0L,
    val blockhash: ByteArray,
    val requestId: ByteArray,
    val message: ByteArray,
    val window: SetupWindow? = null,
    /** The SPL token that the send moves, or null for a SOL send. A token send moves [SplSendToken.amount] and no lamports. */
    val token: SplSendToken? = null,
    /** The ID of the send, made when the send is prepared. Its broadcast attempts are stored under it. */
    val sendId: String = UUID.randomUUID().toString(),
) {
    /** The sender's address, in base58. */
    val senderAddress: String get() = account.address

    /** The recipient's address, in base58. */
    val recipientAddress: String get() = Base58.encode(recipient)
}

/**
 * A signed transaction of [plan], as `sendTransaction` takes it, and the signature the network must report for it. The broadcast uses [plan]'s
 * network, so no network is passed beside it.
 */
class SolanaSignedSend(val plan: SolanaSendPlan, val raw: ByteArray, val signature: String)

/**
 * The nonce that a send names: the one-time setup while the account has no nonce account, or the nonce value that an initialized nonce account of the
 * account holds. A [Durable] send names no blockhash that ages out, so it stays valid until its nonce moves.
 */
sealed interface SolanaNoncePath {
    data object Setup : SolanaNoncePath

    class Durable(val nonceValue: ByteArray) : SolanaNoncePath
}

/** What the owner reads when the one-time setup is refused because its blockhash has aged out. Nothing was created, so the setup is started again. */
internal const val SETUP_EXPIRED = "The setup is too old for the network, so no nonce account was made. Start the setup again. Sign and scan back within about a minute."

/**
 * The attempt among [attempts] that a new send naming [nonceValue] would reuse the nonce of: an attempt whose durable nonce value is [nonceValue], the one
 * sent last when there are several. A durable transaction that lands advances the nonce, so an attempt with the same value has not landed and can still
 * land, and only one of the two can go through. A cancel is never the attempt: it moves nothing and is stored under the send it stops, which is the attempt
 * (#2805). Null when no attempt names it, and when [nonceValue] is null, as for the one-time setup, which names no nonce.
 */
fun reusedNonceAttempt(attempts: List<SendAttempt>, nonceValue: ByteArray?): SendAttempt? {
    val value = nonceValue?.toHex() ?: return null
    return attempts.filter { it.kind != AttemptKind.CANCEL && (it.slot as? AttemptSlot.Solana)?.nonceValue == value }.maxByOrNull { it.sentAtMs }
}

/** What the owner reads when a send is refused because the nonce it names has moved since the send was prepared. */
internal const val NONCE_MOVED = "The nonce no longer matches this send. Prepare the send again."

/** What the owner reads when the account at the nonce address is not an initialized nonce account of this account. */
internal const val NONCE_UNUSABLE = "The nonce account of this account cannot be used for a send."

/**
 * A send from one Solana account. Lumio reads the balance and a recent blockhash, builds the legacy message of the transfer, and holds no wallet key. It
 * broadcasts only a signature that Lensly made for this message, after the signature has been checked against the account's public key.
 */
object SolanaSend {
    private val random = SecureRandom()

    /**
     * The priority fee of a SOL send when the Priority Fee switch is [priority]: one nonce advance, one transfer and the price instruction itself, all builtins, so
     * three builtins' units. Zero when the switch is off.
     */
    fun sendPriorityFee(priority: Boolean): Long = if (priority) SolanaPriorityFee.lamports(3 * SolanaPriorityFee.SYSTEM_UNITS) else 0L

    /**
     * The most that can be sent from [balance]: the balance less the fee, the priority fee when [priority] is set, and the rent reserve. While the one-time
     * setup is pending, [setupRentLamports] is its rent, and the setup is paid from the same balance first, so it comes off too. Null when the balance
     * does not cover them.
     */
    fun maxLamports(balance: BigInteger, priority: Boolean = false, setupRentLamports: Long? = null): Long? {
        val setup = setupRentLamports?.let { setupLamports(it) } ?: 0L
        val spendable = balance - BigInteger.valueOf(SOLANA_FEE_LAMPORTS + sendPriorityFee(priority) + SOLANA_RENT_RESERVE_LAMPORTS + setup)
        if (spendable.signum() <= 0) return null
        return spendable.min(BigInteger.valueOf(Long.MAX_VALUE)).toLong()
    }

    private const val SYSTEM_PROGRAM = "11111111111111111111111111111111"

    /**
     * The nonce path of a send from [account], given the state of its nonce account. While no nonce account exists the path is [SolanaNoncePath.Setup].
     * Otherwise the nonce account must be the System Program's and name [account] as its authority, and the path is [SolanaNoncePath.Durable] with the
     * nonce value that it holds. Throws IllegalArgumentException, with the owner's words, for any other account.
     */
    fun noncePath(state: SolanaAccountState?, account: ByteArray): SolanaNoncePath {
        if (state == null) return SolanaNoncePath.Setup
        val nonceValue = state.takeIf { it.owner == SYSTEM_PROGRAM }?.let { SolanaNonce.nonceValue(it.data, account) }
            ?: throw IllegalArgumentException(NONCE_UNUSABLE)
        return SolanaNoncePath.Durable(nonceValue)
    }

    /**
     * Whether the network can no longer include the transaction of [plan]. A one-time setup is dropped once the block height passes its window. A send
     * that names a nonce is dropped once the nonce account no longer holds the nonce value that it names, since another transaction advanced it.
     */
    internal suspend fun dropped(scheduler: Scheduler, plan: SolanaSendPlan): Boolean {
        plan.window?.let { window ->
            return scheduler.run(SolanaBlockHeight(plan.network), Priority.BACKGROUND) > window.lastValidBlockHeight
        }
        val address = Base58.encode(SolanaNonce.accountOf(plan.account.key))
        val state = scheduler.run(SolanaAccountRead(plan.network, address), Priority.BACKGROUND)
        val nonceValue = state?.takeIf { it.owner == SYSTEM_PROGRAM }?.let { SolanaNonce.nonceValue(it.data, plan.account.key) }
        return nonceValue == null || !nonceValue.contentEquals(plan.blockhash)
    }

    /** A fresh 16-byte request ID. Lensly's answer must echo it, so an old answer cannot be used for this send. */
    fun newRequestId(): ByteArray = ByteArray(REQUEST_ID_BYTES).also { random.nextBytes(it) }

    /**
     * The send of [lamports] from [account] to [recipient], with [balance] in the account, as a transfer that advances the account's nonce.
     * [nonceValue] is the nonce that the account's nonce account holds, and the message names it as its recent blockhash. Throws
     * IllegalArgumentException, with the owner's words, when the amount is not positive or the balance does not cover the amount, the fee and the
     * rent reserve. [priority] adds the priority fee of [sendPriorityFee] to the message and to the fee the balance must cover.
     */
    fun plan(
        network: NetworkId,
        account: SolanaSendAccount,
        recipient: ByteArray,
        lamports: Long,
        balance: BigInteger,
        nonceValue: ByteArray,
        requestId: ByteArray,
        priority: Boolean = false,
    ): SolanaSendPlan {
        require(lamports > 0) { "Enter an amount above 0" }
        SolanaAssets.overBalance(SolanaAssets.native, BigInteger.valueOf(lamports), balance)?.let { throw IllegalArgumentException(it) }
        val priorityFee = sendPriorityFee(priority)
        val needed = BigInteger.valueOf(lamports) + BigInteger.valueOf(SOLANA_FEE_LAMPORTS + priorityFee + SOLANA_RENT_RESERVE_LAMPORTS)
        require(balance >= needed) { "This account does not hold enough SOL for the fee and the rent reserve." }
        return SolanaSendPlan(
            network = network,
            account = account,
            recipient = recipient,
            lamports = lamports,
            feeLamports = SOLANA_FEE_LAMPORTS,
            priorityFeeLamports = priorityFee,
            blockhash = nonceValue,
            requestId = requestId,
            message = SolanaNonce.transferMessage(account.key, recipient, lamports, nonceValue, priority),
        )
    }

    /**
     * Checks that [balance] covers the one-time setup of a nonce account, which costs [rentLamports] of rent: the rent, the fee and the rent
     * reserve. Throws IllegalArgumentException, with the owner's words, when it does not.
     */
    fun checkSetupFunds(balance: BigInteger, rentLamports: Long) {
        val needed = BigInteger.valueOf(setupLamports(rentLamports) + SOLANA_RENT_RESERVE_LAMPORTS)
        require(balance >= needed) { "This account does not hold enough SOL for the nonce account, the fee and the rent reserve." }
    }

    /** What the one-time setup takes from the balance before the reserve: its rent, which goes into the nonce account, and the setup's fee. */
    private fun setupLamports(rentLamports: Long): Long = rentLamports + SOLANA_FEE_LAMPORTS

    /**
     * The one-time setup of [account]'s nonce account, at [blockhash], which is valid until [window] says. It pays [rentLamports] of rent into the
     * nonce account, which is the plan's recipient. Throws IllegalArgumentException, as [checkSetupFunds] does.
     */
    fun setupPlan(
        network: NetworkId,
        account: SolanaSendAccount,
        rentLamports: Long,
        balance: BigInteger,
        blockhash: ByteArray,
        requestId: ByteArray,
        window: SetupWindow,
    ): SolanaSendPlan {
        checkSetupFunds(balance, rentLamports)
        return SolanaSendPlan(
            network = network,
            account = account,
            recipient = SolanaNonce.accountOf(account.key),
            lamports = rentLamports,
            feeLamports = SOLANA_FEE_LAMPORTS,
            blockhash = blockhash,
            requestId = requestId,
            message = SolanaNonce.setupMessage(account.key, blockhash, rentLamports),
            window = window,
        )
    }

    /** The one-time setup of [account] at the latest blockhash of [network], as the chain confirms it. */
    suspend fun setupAt(scheduler: Scheduler, network: NetworkId, account: SolanaSendAccount, rentLamports: Long): SolanaSendPlan {
        val latest = scheduler.run(RecentBlockhash(network), Priority.FOREGROUND)
        val available = scheduler.run(NativeBalance(network, account.address), Priority.FOREGROUND)
        return setupPlan(
            network = network,
            account = account,
            rentLamports = rentLamports,
            balance = available,
            blockhash = Base58.decode(latest.blockhash),
            requestId = newRequestId(),
            window = SetupWindow(latest.lastValidBlockHeight),
        )
    }

    /** True once [height] has passed [lastValidBlockHeight]: a blockhash is accepted at its last valid height and no later. */
    fun expired(height: Long, lastValidBlockHeight: Long): Boolean = height > lastValidBlockHeight

    /**
     * Reads the block height of [network] before a setup is sent, and throws [BlockhashExpired] when [window] has run out, so nothing is sent. A
     * failed read throws its [ProviderError], marked [NotSent] when it could read as an unknown outcome, and the same signed setup can be sent again.
     */
    suspend fun requireUnexpired(scheduler: Scheduler, network: NetworkId, window: SetupWindow) {
        val height = try {
            scheduler.run(SolanaBlockHeight(network), Priority.FOREGROUND)
        } catch (e: ProviderError.Transient) {
            throw ProviderError.Transient(NotSent("The block height was not read.", e))
        } catch (e: ProviderError.Unreadable) {
            throw ProviderError.Transient(NotSent("The block height was not read.", e))
        }
        if (expired(height, window.lastValidBlockHeight)) throw BlockhashExpired()
    }

    /**
     * The sign request of [plan] as the frames of an animated code. It names the account's path m/44'/501'/N' and its key, so Lensly refuses a
     * request for another account. It also states the cluster of the plan's network, which Lensly shows as stated by Lumio. [cancel], the cancel Lensly
     * signs with the send (#2806), goes in as its message alone (key 8); with none the request is byte for byte the one Lensly 1.3.0 reads.
     */
    fun requestParts(plan: SolanaSendPlan, cancel: SolanaSendPlan? = null): List<String> {
        val request = SolSignRequest(
            requestId = plan.requestId,
            signData = plan.message,
            derivationPath = SolanaWallet.pathOf(plan.account.index),
            sourceFingerprint = plan.account.sourceFingerprint,
            address = plan.account.key,
            origin = ORIGIN,
            signType = SolSignType.TRANSACTION,
            cluster = requireNotNull(SolCluster.fromWire(plan.network.name)) {
                "Lumio has no Solana cluster named ${plan.network.name}."
            },
            cancelSignData = cancel?.message,
        )
        return partsOf(SolSignRequestEncoder.encode(request))
    }

    /**
     * The signed transaction that [ur] carries for [plan]. The answer must be a sol-signature for this request, and its signature must verify under the
     * account's key over the plan's message. Nothing is signed or sent for an answer that fails either check. [allowUnknownKeys] is true only when
     * the paired Lensly announced in its pairing that its signature responses may add keys (pairing feature 2); without that announcement an
     * unknown map key refuses [ur]. Throws IllegalArgumentException, with the owner's words.
     */
    fun signed(plan: SolanaSendPlan, ur: UR, allowUnknownKeys: Boolean = false): PairedSignature<SolanaSignedSend> {
        val answer = when (val decoded = SolSignature.decode(ur, allowUnknownKeys)) {
            is SolSignature.Result.Ok -> decoded.signature
            is SolSignature.Result.Rejected -> throw IllegalArgumentException("This code is not a signature from Lensly.")
        }
        val verdict = PairedSignature.decide(
            answersThisRequest = answer.requestId.contentEquals(plan.requestId),
            // The signature is checked against the account's own key, so a valid signature is by the paired account.
            signatureVerifies = Ed25519Signer.verify(plan.account.key, plan.message, answer.signature),
            signerIsPairedAccount = true,
        ) {
            SolanaSignedSend(
                plan = plan,
                raw = SolanaTransaction.signed(listOf(answer.signature), plan.message),
                signature = Base58.encode(answer.signature),
            )
        }
        return when (verdict) {
            is Verdict.Accepted -> verdict.acceptance
            is Verdict.Refused -> throw refusalOf(verdict.reasons)
        }
    }

    /** The refusal of a signature that the island refused: another request, then a signature that does not match the account. */
    private fun refusalOf(reasons: Int): IllegalArgumentException = IllegalArgumentException(
        if ((reasons and Islands.OTHER_REQUEST) != 0) {
            "This signature is for a different request."
        } else {
            "This signature does not match the account. Scan the signature that Lensly shows for this send."
        },
    )

    /**
     * Sends [signed] on its plan's network and returns its signature. Before any call, its bytes must be the ones its plan's message and its signature
     * make; otherwise nothing is sent. The network must report the signature of [signed], so the owner is never sent to a transaction that Lumio did
     * not sign. The call is routed by the scheduler, as every Solana call is.
     */
    suspend fun broadcast(scheduler: Scheduler, signed: PairedSignature<SolanaSignedSend>): String = broadcastSigned(scheduler, signed.value)

    /**
     * Sends [send], a transaction whose signature Lumio checked against the account's key, as [broadcast] does. Only [broadcast] and the cancel Lensly
     * signed with a send, checked again when it is read back from the send's attempt ([SolanaCancel.stored], #2806), call it.
     */
    internal suspend fun broadcastSigned(scheduler: Scheduler, send: SolanaSignedSend): String {
        val assembled = runCatching { SolanaTransaction.signed(listOf(Base58.decode(send.signature)), send.plan.message) }.getOrNull()
        check(assembled != null && assembled.contentEquals(send.raw)) { "A broadcast sends only the transaction of its own plan, with its signature." }
        val reported = scheduler.run(Broadcast(send.plan.network, send.raw), Priority.FOREGROUND)
        if (reported != send.signature) {
            // The network accepted the broadcast, so the transaction may be on it: the cause marks the outcome unknown.
            val words = "The server reported a different signature. Check the explorer before you send again."
            throw IllegalArgumentException(words, ProviderError.Unreadable(words))
        }
        return reported
    }

    /** The explorer page of [signature] on [network]: a test cluster names its cluster, and mainnet-beta is the default cluster, so it names none. */
    fun explorerTxUrl(network: NetworkId, signature: String): String =
        "https://explorer.solana.com/tx/$signature" + if (network == SOLANA_MAINNET) "" else "?cluster=${network.name}"

    private const val REQUEST_ID_BYTES = 16
}

/**
 * The owner's inputs for a send, checked. Each check throws IllegalArgumentException with the words the form shows, and an amount is read as an exact
 * count of lamports, never through a float.
 */
object SolanaSendInput {
    private const val MAX_AMOUNT_CHARS = 20
    private const val SOL_DECIMALS = 9
    private val BASE58 = Regex("[1-9A-HJ-NP-Za-km-z]{32,44}")
    private val DECIMAL = Regex("\\d+(\\.\\d+)?")

    /** The recipient as its 32 bytes. [text] is a base58 address, or a `solana:` link that holds one; any query after the address is ignored. */
    fun recipient(text: String): ByteArray = Base58.decode(recipientAddress(text))

    /** The recipient address in base58, when [text] is an address or a `solana:` link that holds one. Throws IllegalArgumentException otherwise. */
    fun recipientAddress(text: String): String {
        val address = text.trim().removePrefix("solana:").substringBefore('?').trim()
        require(address.isNotEmpty()) { "Enter the recipient address." }
        require(BASE58.matches(address)) { "Enter a Solana address." }
        require(Base58.decode(address).size == 32) { "Enter a Solana address." }
        return address
    }

    /** The amount of [text] in SOL, in lamports. It has at most 9 decimal places and is more than zero. */
    fun lamports(text: String): Long {
        val amount = text.trim()
        require(amount.length <= MAX_AMOUNT_CHARS && DECIMAL.matches(amount)) { "Enter an amount in SOL, such as 0.1." }
        val value = BigDecimal(amount)
        require(value.stripTrailingZeros().scale() <= SOL_DECIMALS) { "Use at most 9 decimal places for SOL." }
        val lamports = value.movePointRight(SOL_DECIMALS).toBigIntegerExact()
        require(lamports.signum() > 0) { "Enter an amount above 0" }
        require(lamports <= BigInteger.valueOf(Long.MAX_VALUE)) { "The amount is more than all the SOL there is." }
        return lamports.toLong()
    }

    /** The base units of [text] in a token with [decimals] places: a plain amount with at most that many decimal places, above zero. */
    fun tokenUnits(text: String, decimals: Int): BigInteger {
        val amount = text.trim()
        require(amount.length <= MAX_AMOUNT_CHARS && DECIMAL.matches(amount)) { "Enter an amount, such as 1.5." }
        val value = BigDecimal(amount)
        require(value.stripTrailingZeros().scale() <= decimals) { "Use at most $decimals decimal places for this token." }
        val units = value.movePointRight(decimals).toBigIntegerExact()
        require(units.signum() > 0) { "Enter an amount above 0" }
        require(units.bitLength() < Long.SIZE_BITS) { "The amount is more than all of this token there is." }
        return units
    }

    /** [lamports] in SOL, as the form shows it: plain digits with no trailing zeros. */
    fun format(lamports: BigInteger): String = BigDecimal(lamports, SOL_DECIMALS).stripTrailingZeros().toPlainString()
}
