package app.lumio.data.tx

import androidx.sqlite.db.SimpleSQLiteQuery
import app.lensly.core.vault.Aead
import app.lumio.data.db.CHECKPOINT_SQL
import app.lumio.data.db.TxAttemptDao
import app.lumio.data.db.TxAttemptRow
import app.lumio.data.db.truncateLog
import app.lumio.data.net.NetworkId
import java.math.BigInteger
import java.security.GeneralSecurityException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.web3j.utils.Numeric

/** What a broadcast attempt is: the send itself, a cancel that takes the send's slot, or a replacement placed in the send's slot. All three are attempts of the same send. */
enum class AttemptKind { SEND, CANCEL, REPLACE, REVOKE }

/** Where an attempt stands. Attempts are written [PENDING] at broadcast; the landing states are written later. */
enum class AttemptStatus { PENDING }

/**
 * The slot an attempt spends: the part of the chain that a second attempt of the same send shares with the first. [Evm] is the account's nonce.
 * [Bitcoin] is the inputs spent, each as txid and vout joined by a colon. [Solana] is the durable nonce value, as hex. [Algorand] is the lease as hex,
 * null when the transaction has none, and the first and last rounds it is valid in.
 */
@Serializable
sealed interface AttemptSlot {
    @Serializable
    @SerialName("evm")
    data class Evm(val nonce: Long) : AttemptSlot

    @Serializable
    @SerialName("bitcoin")
    data class Bitcoin(val inputs: List<String>) : AttemptSlot

    @Serializable
    @SerialName("solana")
    data class Solana(val nonceValue: String) : AttemptSlot

    @Serializable
    @SerialName("algorand")
    data class Algorand(val lease: String?, val firstValid: Long, val lastValid: Long) : AttemptSlot
}

/**
 * The fee terms of an attempt, beyond its planned fee. [Evm] holds the priority fee per gas, in wei, and the gas limit; the fee cap per gas is
 * [SendAttempt.maxFeePerGas]. A [Evm.legacy] transaction pays one gas price, held in both fields. [Bitcoin] holds the virtual size in vbytes. [Solana] holds the priority fee in lamports, zero when the
 * Priority Fee switch was off. [Algorand] holds nothing more.
 */
@Serializable
sealed interface AttemptFeeDetail {
    @Serializable
    @SerialName("evm")
    data class Evm(
        @Serializable(with = BigIntegerSerializer::class) val maxPriorityFeePerGas: BigInteger,
        @Serializable(with = BigIntegerSerializer::class) val gasLimit: BigInteger,
        val legacy: Boolean,
    ) : AttemptFeeDetail

    @Serializable
    @SerialName("bitcoin")
    data class Bitcoin(val vsize: Long) : AttemptFeeDetail

    @Serializable
    @SerialName("solana")
    data class Solana(val priorityLamports: Long) : AttemptFeeDetail

    @Serializable
    @SerialName("algorand")
    data object Algorand : AttemptFeeDetail
}

/**
 * One broadcast of a send as the store reads it: its place among the send's attempts, and what the attempt holds. [amount] is in base units of [asset],
 * which [recipient] receives. [amount], [asset], [recipient], [feeDetail], [sendId] and [account] are null for an attempt stored before they were kept.
 */
data class SendAttempt(
    val index: Int,
    val kind: AttemptKind,
    val txid: String,
    val plannedFee: BigInteger,
    val sentAtMs: Long,
    val status: AttemptStatus,
    val chain: String,
    val slot: AttemptSlot,
    val amount: BigInteger? = null,
    val asset: TxAsset? = null,
    val recipient: String? = null,
    val feeDetail: AttemptFeeDetail? = null,
    /** The max fee per gas of an EVM attempt, in wei. It is null for the other chains. */
    val maxFeePerGas: BigInteger? = null,
    /** The ID of the send the attempt belongs to, so that a transaction placed in its slot is stored as its next attempt. */
    val sendId: String? = null,
    /** The address of the account that broadcast the attempt, so that only that account places a transaction in the attempt's slot. */
    val account: String? = null,
    /** The cancel Lensly signed with this attempt's send, or null when it signed none. */
    val presignedCancel: PresignedCancel? = null,
    /**
     * The signed bytes, each as lowercase hex without 0x, of every cancel of this attempt's send that the node refused ([TxAttemptStore.dropPresignedCancel],
     * [TxAttemptStore.addRefusedCancel], #3294), oldest first. A cancel planned for the send never has any of these bytes.
     */
    val refusedCancels: List<String> = emptyList(),
    /** The signed bytes of the attempt, as lowercase hex without 0x, or null when Lumio did not keep them. "Send Again" sends them again (#3379). */
    val raw: String? = null,
)

/**
 * The cancel Lensly signed together with a send (#2806), kept in the send attempt's sealed payload and never broadcast with the send. [raw] is the signed
 * transaction as lowercase hex without 0x, [maxFeePerGas] its fee cap in wei, null for a Bitcoin cancel, whose fee its coins give, and for a Solana
 * cancel, whose fee its bytes give, [feeDetail] its other fee terms, and [signedAtMs] the time Lumio read Lensly's reply.
 */
@Serializable
data class PresignedCancel(
    val raw: String,
    @Serializable(with = BigIntegerSerializer::class) val maxFeePerGas: BigInteger?,
    val feeDetail: AttemptFeeDetail,
    val signedAtMs: Long,
)

/** The attempt that broadcast a transaction, and how many attempts its send has. */
data class AttemptOfTx(val attempt: SendAttempt, val attempts: Int)

/**
 * The payload of an attempt, sealed as a whole. [plannedFee] is the decimal count of base units of the chain's native coin, and [amount] the decimal count
 * of base units of [asset]. [sendId] is the send's ID, sealed with the rest, so the table still holds it only as a keyed hash. The fields after [slot] have
 * defaults, so a payload stored before they were kept still opens.
 */
@Serializable
private data class AttemptPayload(
    val kind: AttemptKind,
    val txid: String,
    val plannedFee: String,
    val sentAtMs: Long,
    val status: AttemptStatus,
    val chain: String,
    val slot: AttemptSlot,
    val amount: String? = null,
    val asset: TxAsset? = null,
    val recipient: String? = null,
    val feeDetail: AttemptFeeDetail? = null,
    val maxFeePerGas: String? = null,
    val sendId: String? = null,
    val account: String? = null,
    val presignedCancel: PresignedCancel? = null,
    val refusedCancels: List<String> = emptyList(),
    val raw: String? = null,
)

/** The signed bytes of every cancel the node refused of the send whose broadcasts are [attempts] ([SendAttempt.refusedCancels], #3294). */
fun refusedCancelsOf(attempts: List<SendAttempt>): List<ByteArray> =
    attempts.flatMap { it.refusedCancels }.mapNotNull { runCatching { Numeric.hexStringToByteArray(it) }.getOrNull() }

/**
 * The broadcast attempts of each send, in Room. A send's ID is random, made when the send is prepared, and both are stored as keyed hashes, so the table
 * holds neither in the clear. Each attempt is sealed under the vault's encryption key and bound to its send, its account and its index, so an attempt cannot be
 * moved to another send, account or index. [record] writes an attempt after its broadcast; the reads return a send's attempts in broadcast order.
 */
class TxAttemptStore(private val dao: TxAttemptDao, private val keys: TxKeys) {
    /** Stores one broadcast of the send [sendId] from the account [account], as its next attempt, of the kind [kind]. */
    suspend fun record(
        sendId: String,
        account: String,
        network: NetworkId,
        txid: String,
        plannedFee: BigInteger,
        slot: AttemptSlot,
        sentAtMs: Long,
        kind: AttemptKind = AttemptKind.SEND,
        amount: BigInteger? = null,
        asset: TxAsset? = null,
        recipient: String? = null,
        feeDetail: AttemptFeeDetail? = null,
        maxFeePerGas: BigInteger? = null,
        presignedCancel: PresignedCancel? = null,
        raw: ByteArray? = null,
    ) {
        val sendKey = sendKeyOf(sendId)
        val accountKey = keys.accountKey(account)
        val payload = AttemptPayload(
            kind = kind,
            txid = txid,
            plannedFee = plannedFee.toString(),
            sentAtMs = sentAtMs,
            status = AttemptStatus.PENDING,
            chain = TxStore.networkKey(network),
            slot = slot,
            amount = amount?.toString(),
            asset = asset,
            recipient = recipient,
            feeDetail = feeDetail,
            maxFeePerGas = maxFeePerGas?.toString(),
            sendId = sendId,
            account = account,
            presignedCancel = presignedCancel,
            raw = raw?.let(Numeric::toHexStringNoPrefix),
        )
        val plain = json.encodeToString(AttemptPayload.serializer(), payload).encodeToByteArray()
        dao.append(sendKey, accountKey) { index -> keys.encKey.use { Aead.seal(it, attemptAad(sendKey, accountKey, index), plain) } }
    }

    /**
     * Deletes every attempt broadcast from the accounts [accounts], as the transaction store deletes the rows of an account. The log is then truncated
     * when an attempt was deleted, so it holds no copy of the deleted attempts.
     */
    suspend fun removeAccounts(accounts: Collection<String>) {
        var removed = 0
        for (account in accounts) {
            removed += dao.deleteAccount(keys.accountKey(account))
        }
        if (removed > 0) truncateLog { dao.truncateLog(SimpleSQLiteQuery(CHECKPOINT_SQL)) }
    }

    /** The attempts of the send [sendId], in the order they were broadcast. An attempt that does not open under the key is left out. */
    suspend fun attempts(sendId: String): List<SendAttempt> = dao.rowsOf(sendKeyOf(sendId)).mapNotNull { open(it) }

    /** The attempts broadcast from the account [account], of every send, each send's in broadcast order. An attempt that does not open under the key is left out. */
    suspend fun attemptsOf(account: String): List<SendAttempt> = dao.rowsOfAccount(keys.accountKey(account)).mapNotNull { open(it) }

    /** The number of attempts of the send [sendId]. */
    suspend fun countOf(sendId: String): Int = dao.countOf(sendKeyOf(sendId))

    /**
     * The number of attempts of the send that each broadcast transaction ID belongs to, for every attempt that opens under the key. A row of the
     * activity reads its count here by its hash, since a transaction row holds no send ID.
     */
    suspend fun countsByTxid(): Map<String, Int> {
        val opened = dao.all().mapNotNull { row -> open(row)?.let { row.sendKey.toList() to it.txid } }
        val perSend = opened.groupingBy { it.first }.eachCount()
        return opened.associate { (send, txid) -> txid to perSend.getValue(send) }
    }

    /**
     * The attempt that broadcast the transaction [txid], with the number of attempts its send has, or null when no attempt that opens under the key holds it.
     * A transaction row reads its attempt here by its hash, as it reads [countsByTxid].
     */
    suspend fun attemptOf(txid: String): AttemptOfTx? {
        val opened = dao.all().mapNotNull { row -> open(row)?.let { row.sendKey.toList() to it } }
        val (send, attempt) = opened.firstOrNull { it.second.txid == txid } ?: return null
        return AttemptOfTx(attempt = attempt, attempts = opened.count { it.first == send })
    }

    /**
     * Deletes every attempt that does not open under the key: those of a vault that a Duress Password unlock replaced, whose key no session holds.
     * The log is truncated when an attempt was deleted.
     */
    suspend fun purgeUnreadable() {
        var removed = 0
        for (row in dao.all()) {
            if (open(row) == null) removed += dao.delete(row.sendKey, row.attemptIndex)
        }
        if (removed > 0) truncateLog { dao.truncateLog(SimpleSQLiteQuery(CHECKPOINT_SQL)) }
    }

    /**
     * Removes the cancel Lensly signed with the send [sendId] from its attempts (#3174). An endpoint refused those bytes, so Cancel never offers them
     * again and runs a new cancel signed on Lensly. The bytes join the attempt's [SendAttempt.refusedCancels], so a cancel planned again never asks
     * Lensly to sign them again (#3294). Everything else in each attempt stays as it was.
     */
    suspend fun dropPresignedCancel(sendId: String) {
        for (row in dao.rowsOf(sendKeyOf(sendId))) {
            val payload = payloadOf(row) ?: continue
            val kept = payload.presignedCancel ?: continue
            replace(row, payload.copy(presignedCancel = null, refusedCancels = payload.refusedCancels + kept.raw))
        }
    }

    /**
     * Keeps [raw], the signed bytes of a cancel of the send [sendId] that the node refused, with the send's first attempt ([SendAttempt.refusedCancels]),
     * so a cancel planned again never asks Lensly to sign them again (#3294). Bytes kept already are not kept twice.
     */
    suspend fun addRefusedCancel(sendId: String, raw: ByteArray) {
        val hex = Numeric.toHexStringNoPrefix(raw)
        val row = dao.rowsOf(sendKeyOf(sendId)).firstOrNull() ?: return
        val payload = payloadOf(row) ?: return
        if (hex !in payload.refusedCancels) replace(row, payload.copy(refusedCancels = payload.refusedCancels + hex))
    }

    private suspend fun replace(row: TxAttemptRow, payload: AttemptPayload) {
        val plain = json.encodeToString(AttemptPayload.serializer(), payload).encodeToByteArray()
        dao.replacePayload(row.sendKey, row.attemptIndex, keys.encKey.use { Aead.seal(it, attemptAad(row.sendKey, row.accountKey, row.attemptIndex), plain) })
    }

    private fun payloadOf(row: TxAttemptRow): AttemptPayload? = try {
        val plain = keys.encKey.use { Aead.open(it, attemptAad(row.sendKey, row.accountKey, row.attemptIndex), row.payload) }
        json.decodeFromString(AttemptPayload.serializer(), plain.decodeToString())
    } catch (e: GeneralSecurityException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: SerializationException) {
        null
    }

    private fun open(row: TxAttemptRow): SendAttempt? = try {
        val payload = payloadOf(row) ?: return null
        SendAttempt(
            index = row.attemptIndex,
            kind = payload.kind,
            txid = payload.txid,
            plannedFee = BigInteger(payload.plannedFee),
            sentAtMs = payload.sentAtMs,
            status = payload.status,
            chain = payload.chain,
            slot = payload.slot,
            amount = payload.amount?.let(::BigInteger),
            asset = payload.asset,
            recipient = payload.recipient,
            feeDetail = payload.feeDetail,
            maxFeePerGas = payload.maxFeePerGas?.let { BigInteger(it) },
            sendId = payload.sendId,
            account = payload.account,
            presignedCancel = payload.presignedCancel,
            refusedCancels = payload.refusedCancels,
            raw = payload.raw,
        )
    } catch (e: GeneralSecurityException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: SerializationException) {
        null
    }

    private fun sendKeyOf(sendId: String): ByteArray = keys.name(SEND_LABEL, sendId)

    private fun attemptAad(sendKey: ByteArray, accountKey: ByteArray, index: Int): ByteArray =
        ATTEMPT_AAD + sendKey + accountKey + index.toString().toByteArray(Charsets.UTF_8)

    companion object {
        private const val SEND_LABEL = "send"
        private val ATTEMPT_AAD = "lumio-tx-attempt-v1".toByteArray(Charsets.UTF_8)
        private val json = Json
    }
}

/**
 * Runs [record], which stores the attempt of a send that the network accepted. The network holds the transaction by then, so anything [record] throws is
 * dropped, as [recordBroadcast] drops a failed store: the send still reads as sent and only its history lacks the attempt. The chain record helpers run
 * their whole body in it, so that building the attempt cannot turn a sent transaction into a failure on screen.
 */
internal inline fun afterBroadcast(record: () -> Unit) {
    try {
        record()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The attempt is history only: the network has the transaction already.
    }
}

/**
 * Stores the broadcast of a send that the network accepted. The network holds the transaction by then, so a failure to store its attempt is not raised:
 * the send still reads as sent and only its history lacks the attempt.
 */
internal suspend fun TxAttemptStore.recordBroadcast(
    sendId: String,
    account: String,
    network: NetworkId,
    txid: String,
    plannedFee: BigInteger,
    slot: AttemptSlot,
    kind: AttemptKind = AttemptKind.SEND,
    amount: BigInteger? = null,
    asset: TxAsset? = null,
    recipient: String? = null,
    feeDetail: AttemptFeeDetail? = null,
    maxFeePerGas: BigInteger? = null,
    presignedCancel: PresignedCancel? = null,
    raw: ByteArray? = null,
) {
    try {
        record(
            sendId, account, network, txid, plannedFee, slot, System.currentTimeMillis(), kind, amount, asset, recipient, feeDetail, maxFeePerGas,
            presignedCancel, raw,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The attempt is history only: the network has the transaction already.
    }
}
