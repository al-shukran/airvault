package app.lumio.btc

import app.lumio.data.provider.SHAPE_MESSAGE
import java.io.IOException
import java.math.BigInteger
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** One side of an address's history, in satoshis: the confirmed chain, or the mempool. */
@Serializable
data class EsploraSide(
    val fundedCount: Long,
    val fundedSum: Long,
    val spentCount: Long,
    val spentSum: Long,
    val txCount: Long,
) {
    /** What this side adds to the address: funded minus spent. It is negative when a mempool side spends more than it funds. */
    val net: Long get() = fundedSum - spentSum
}

/** An address's history, confirmed and in the mempool, as `GET /address/{address}` reports it. */
@Serializable
data class EsploraAddressStats(val chain: EsploraSide, val mempool: EsploraSide) {
    /** True once the address has appeared in any transaction, confirmed or not. The gap-limit scan counts an address that is not used. */
    val used: Boolean get() = chain.txCount + mempool.txCount > 0

    /** The coins the address holds, confirmed and unconfirmed. Zero means it holds none, so its unspent outputs are not asked for. */
    val balance: Long get() = chain.net + mempool.net
}

/** The previous output an input spends. [address] is null for a script with no address. */
@Serializable
data class EsploraPrevout(val address: String?, val valueSats: Long)

/**
 * One input of a transaction: the previous output it spends, and the outpoint it spends by [txid] and [vout]. A coinbase input has no previous
 * output, and its outpoint is null.
 */
@Serializable
data class EsploraInput(val prevout: EsploraPrevout?, val txid: String? = null, val vout: Int? = null)

/** One output of a transaction. [address] is null for a script with no address, such as OP_RETURN. */
@Serializable
data class EsploraOutput(val address: String?, val valueSats: Long)

/**
 * A transaction from `GET /address/{address}/txs`. [blockHeight], [blockTimeSec] and [blockHash] are null while it is unconfirmed. The server's height
 * alone does not confirm it: the history checks [blockHash] against the block at that height first (#2931).
 */
@Serializable
data class EsploraTx(
    val txid: String,
    val inputs: List<EsploraInput>,
    val outputs: List<EsploraOutput>,
    val blockHeight: Long?,
    val blockTimeSec: Long?,
    val blockHash: String? = null,
)

/**
 * An unspent output from `GET /address/{address}/utxo`. [blockHeight] and [blockHash] are null while it is unconfirmed. The server's height alone does
 * not confirm it: a send checks [blockHash] against the block at that height first (#3063).
 */
@Serializable
data class EsploraUtxo(val txid: String, val vout: Int, val valueSats: Long, val blockHeight: Long?, val blockHash: String? = null)

/** A block as `GET /block/{hash}` reports it: its hash, its height, and its time in seconds. */
@Serializable
data class EsploraBlock(val hash: String, val height: Long, val timestampSec: Long)

/**
 * A transaction's status as `GET /tx/{txid}` reports it. [blockHeight], [blockHash] and [blockTimeSec] are null while it is unconfirmed.
 */
@Serializable
data class EsploraTxStatus(
    val txid: String,
    val confirmed: Boolean,
    val blockHeight: Long?,
    val blockHash: String?,
    val blockTimeSec: Long?,
) {
    /** The confirmations at chain tip [tipHeight]: zero while unconfirmed, and one in the block itself. */
    fun confirmationsAt(tipHeight: Long): Long = blockHeight?.let { maxOf(0L, tipHeight - it + 1) } ?: 0L
}

/** A server answer that Lumio cannot use: a body that is not the Esplora format, or a body that is too large. */
class EsploraException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The parsers of the Esplora answers. Each one rejects an answer that lacks a field it needs, rather than guessing at it. */
internal object EsploraParse {
    fun addressStats(text: String): EsploraAddressStats = guard(text) { root ->
        val chain = side(root.obj("chain_stats"))
        val mempool = side(root.obj("mempool_stats"))
        // A mempool side may spend more than it funds (a pending spend of confirmed coins), but the confirmed chain may not, and the total may not be
        // negative. No address holds more than every coin, so the combined balance stays inside the money range. Each sum is in 0..MAX_SATS
        // ([sats]), so the confirmed balance is at most MAX_SATS and the unconfirmed one inside the money range either way: one check per bound
        // that can fail, each pinned by its own test (#3333). The sums are exact.
        val confirmed = Math.subtractExact(chain.fundedSum, chain.spentSum)
        val combined = Math.addExact(confirmed, Math.subtractExact(mempool.fundedSum, mempool.spentSum))
        require(confirmed >= 0) { "the confirmed spend is more than was funded" }
        require(combined >= 0) { "the balance is negative" }
        require(combined <= MAX_SATS) { "the balance is out of range" }
        EsploraAddressStats(chain, mempool)
    }

    fun txs(text: String): List<EsploraTx> = guardList(text) { item ->
        val tx = item.jsonObject
        val status = tx.obj("status")
        val confirmed = status.bool("confirmed")
        EsploraTx(
            txid = tx.str("txid"),
            inputs = tx.arr("vin").map { input ->
                val spend = input.jsonObject
                val txid = spend.str("txid")
                val vout = spend.long("vout")
                // A coinbase input spends the null outpoint and no previous output. Every other input names the outpoint and the output it spends:
                // the outpoints of an unconfirmed send tell which coins it holds, so an input without one is refused rather than read as a coinbase.
                if (txid == NULL_TXID && vout == COINBASE_VOUT) return@map EsploraInput(prevout = null)
                require(vout in 0..Int.MAX_VALUE) { "vout out of range" }
                val p = spend.obj("prevout")
                EsploraInput(EsploraPrevout(address = p.optStr("scriptpubkey_address"), valueSats = p.sats("value")), txid, vout.toInt())
            },
            outputs = tx.arr("vout").map { out ->
                val o = out.jsonObject
                EsploraOutput(address = o.optStr("scriptpubkey_address"), valueSats = o.sats("value"))
            },
            blockHeight = if (confirmed) status.blockLong("block_height") else null,
            blockTimeSec = if (confirmed) status.optLong("block_time") else null,
            blockHash = if (confirmed) status.blockStr("block_hash") else null,
        ).also { checkTotals(it) }
    }

    fun utxos(text: String): List<EsploraUtxo> = guardList(text) { item ->
        val utxo = item.jsonObject
        val status = utxo.obj("status")
        val confirmed = status.bool("confirmed")
        EsploraUtxo(
            txid = utxo.str("txid"),
            vout = utxo.long("vout").also { require(it in 0..Int.MAX_VALUE) { "vout out of range" } }.toInt(),
            valueSats = utxo.sats("value"),
            blockHeight = if (confirmed) status.blockLong("block_height") else null,
            blockHash = if (confirmed) status.blockStr("block_hash") else null,
        )
    }

    fun tipHeight(text: String): Long {
        val height = text.trim().toLongOrNull()
        if (height == null || height < 0) throw EsploraException("The server's tip height is not a number.")
        return height
    }

    /** The raw transaction, in hex, as `GET /tx/{txid}/hex` answers it. Lowercase, with an even number of digits. */
    fun rawTx(text: String): String {
        val hex = text.trim()
        if (!HEX.matches(hex) || hex.length % 2 != 0) throw EsploraException("The server's answer is not a transaction in hex.")
        return hex.lowercase()
    }

    /** The transaction id that `POST /tx` answers with: 64 hex digits of text. Lowercase. */
    fun broadcastTxid(text: String): String {
        val txid = text.trim()
        if (!TXID.matches(txid)) throw EsploraException("The server's answer is not a transaction id.")
        return txid.lowercase()
    }

    private val HEX = Regex("[0-9a-fA-F]+")
    private val TXID = Regex("[0-9a-fA-F]{64}")
    private val NULL_TXID = "0".repeat(64)
    private const val COINBASE_VOUT = 0xFFFFFFFFL

    fun feeEstimates(text: String): Map<Int, Double> = guard(text) { root ->
        root.entries.associate { (target, rate) ->
            val blocks = target.toIntOrNull() ?: throw IllegalArgumentException("fee target is not a number")
            blocks to ((rate as? JsonPrimitive)?.doubleOrNull ?: throw IllegalArgumentException("fee rate is not a number"))
        }
    }

    fun block(text: String): EsploraBlock = guard(text) { root ->
        EsploraBlock(hash = root.str("id"), height = root.long("height"), timestampSec = root.long("timestamp"))
    }

    /** The block hash that `GET /block-height/{height}` answers with: 64 hex digits of text. Lowercase. */
    fun blockHash(text: String): String {
        val hash = text.trim()
        if (!TXID.matches(hash)) throw EsploraException("The server's answer is not a block hash.")
        return hash.lowercase()
    }

    /** The status of [requested], which the answer must name: a status for another transaction is refused. */
    fun txStatus(text: String, requested: String): EsploraTxStatus = guard(text) { root ->
        val txid = root.str("txid")
        require(txid.equals(requested, ignoreCase = true)) { "the answer is for another transaction" }
        val status = root.obj("status")
        val confirmed = status.bool("confirmed")
        EsploraTxStatus(
            txid = txid,
            confirmed = confirmed,
            blockHeight = if (confirmed) status.blockLong("block_height") else null,
            blockHash = if (confirmed) status.blockStr("block_hash") else null,
            blockTimeSec = if (confirmed) status.optLong("block_time") else null,
        )
    }

    /**
     * One side of the history. Each count is in 0..Int.MAX_VALUE, so the sum of both sides' transaction counts cannot wrap. A side that funds or
     * spends an output but counts no transaction contradicts itself, and would read a used address as unused: it is refused (#3364).
     */
    private fun side(o: JsonObject): EsploraSide = EsploraSide(
        fundedCount = o.count("funded_txo_count"),
        fundedSum = o.sats("funded_txo_sum"),
        spentCount = o.count("spent_txo_count"),
        spentSum = o.sats("spent_txo_sum"),
        txCount = o.count("tx_count"),
    ).also {
        require(it.txCount > 0 || (it.fundedCount == 0L && it.fundedSum == 0L && it.spentCount == 0L && it.spentSum == 0L)) {
            "a history without a transaction"
        }
    }

    private fun JsonObject.count(key: String): Long = long(key).also { require(it in 0..Int.MAX_VALUE) { "$key out of range" } }

    /** A transaction whose inputs, or whose outputs, add up past the coin supply is not real: it is refused, so no sum after it can overflow. */
    private fun checkTotals(tx: EsploraTx) {
        val supply = BigInteger.valueOf(MAX_SATS)
        require(tx.inputs.sumOf { BigInteger.valueOf(it.prevout?.valueSats ?: 0L) } <= supply) { "the inputs are out of range" }
        require(tx.outputs.sumOf { BigInteger.valueOf(it.valueSats) } <= supply) { "the outputs are out of range" }
    }

    private inline fun <T> guard(text: String, block: (JsonObject) -> T): T = try {
        block(Json.parseToJsonElement(text).jsonObject)
    } catch (e: IllegalArgumentException) {
        throw EsploraException("The server's answer is not in the Esplora format.", e)
    } catch (e: IllegalStateException) {
        throw EsploraException("The server's answer is not in the Esplora format.", e)
    } catch (e: ArithmeticException) {
        // A sum that does not fit 64 bits is refused like any other answer out of range, never wrapped.
        throw EsploraException("The server's answer is not in the Esplora format.", e)
    }

    private inline fun <T> guardList(text: String, block: (JsonElement) -> T): List<T> = try {
        Json.parseToJsonElement(text).let { element ->
            (element as? JsonArray ?: throw IllegalArgumentException("not an array")).map(block)
        }
    } catch (e: IllegalArgumentException) {
        throw EsploraException("The server's answer is not in the Esplora format.", e)
    } catch (e: IllegalStateException) {
        throw EsploraException("The server's answer is not in the Esplora format.", e)
    }

    private fun JsonObject.obj(key: String): JsonObject =
        this[key] as? JsonObject ?: throw IllegalArgumentException("missing object $key")

    private fun JsonObject.arr(key: String): JsonArray =
        this[key] as? JsonArray ?: throw IllegalArgumentException("missing array $key")

    private fun JsonObject.str(key: String): String {
        val primitive = this[key] as? JsonPrimitive
        if (primitive == null || !primitive.isString) throw IllegalArgumentException("missing string $key")
        return primitive.content
    }

    private fun JsonObject.optStr(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return if (primitive.isString) primitive.content else null
    }

    private fun JsonObject.long(key: String): Long =
        (this[key] as? JsonPrimitive)?.longOrNull ?: throw IllegalArgumentException("missing number $key")

    /** An amount in sats, which is never negative and never more than the coin supply. */
    private fun JsonObject.sats(key: String): Long = requireAmount(long(key), "amount $key")

    private fun JsonObject.optLong(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    /** A field of the block that a confirmed status names. A confirmed status without it is refused, so another server is asked (#2932). */
    private fun JsonObject.blockLong(key: String): Long = optLong(key)?.takeIf { it >= 0 } ?: throw EsploraException(SHAPE_MESSAGE)

    /** The hash of the block that a confirmed status names: 64 hex digits, else the status is refused like a missing one. */
    private fun JsonObject.blockStr(key: String): String = optStr(key)?.takeIf { TXID.matches(it) } ?: throw EsploraException(SHAPE_MESSAGE)

    /** A JSON true or false. A missing flag, or one written as a number, text or null, is refused rather than read as false. */
    private fun JsonObject.bool(key: String): Boolean {
        val primitive = this[key] as? JsonPrimitive
        if (primitive == null || primitive.isString) throw IllegalArgumentException("missing boolean $key")
        return primitive.booleanOrNull ?: throw IllegalArgumentException("missing boolean $key")
    }
}
