package app.lumio.btc

import android.util.Log
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CachePolicy
import app.lumio.data.cache.MAX_VALUE_BYTES
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * The last known balance of each account: its last scan, kept in the Lumio cache under the last-known policy. It stays until a newer scan replaces
 * it. A screen reads it at once when it opens, so a balance shows before any server answers. Each scan also raises the account's highest used index
 * in [usedIndexes], which sets the addresses the account recognises as its own.
 */
class BtcStore(private val cache: Cache, private val usedIndexes: BtcUsedIndexes) {

    /**
     * The last scan of the account [key], or null when there is none, or the stored copy does not read. A stored scan is used only when it passes
     * the checks a fresh scan passes (issues #2275, #2277): one whose balance, unspent values, unspent total or transaction totals leave the coin
     * supply reads as no scan yet, until a scan replaces it. The used-address window lives in [BtcUsedIndexes] and stays.
     */
    suspend fun snapshot(key: String): BtcSnapshot? = try {
        stored(key)?.also { it.requireAmounts() }
    } catch (e: IllegalArgumentException) {
        null
    }

    /**
     * The addresses that the last scan of the account [key] found in use, or none when there is no stored scan or it does not read. They are read
     * whether or not the scan's amounts pass the checks of [snapshot]: an address is not an amount, and removing a wallet or reading an account's
     * activity needs them while its balance reads as no scan yet.
     */
    suspend fun addresses(key: String): List<String> = stored(key)?.addresses.orEmpty()

    /** The stored scan of [key] as written, its amounts not checked; null when there is none or it does not read. */
    private suspend fun stored(key: String): BtcSnapshot? = try {
        cache.get(CachePolicy.LastKnown, nameOf(key))?.let { SnapshotCodec.decode(it.value).values.firstOrNull() }
    } catch (e: IOException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    private val oversized = ConcurrentHashMap.newKeySet<String>()

    /**
     * Stores [snapshot] in place of the earlier scan of its account, and raises the account's highest used index to the one the scan found. A scan too
     * large for one cache value is not stored, and the earlier saved scan of that account is removed, so the account shows no balance until its next
     * scan. The skip is logged once per account.
     */
    suspend fun save(snapshot: BtcSnapshot) {
        usedIndexes.raise(snapshot.key, snapshot.highestUsed)
        val encoded = SnapshotCodec.encode(listOf(snapshot))
        if (encoded.size > MAX_VALUE_BYTES) {
            if (oversized.add(snapshot.key)) Log.w("BtcStore", "a scan is ${encoded.size} bytes, over the ${MAX_VALUE_BYTES} byte cache limit, so it is not kept")
            cache.delete(CachePolicy.LastKnown, nameOf(snapshot.key))
            return
        }
        oversized.remove(snapshot.key)
        cache.put(CachePolicy.LastKnown, nameOf(snapshot.key), encoded)
    }

    /**
     * Drops the stored scans of accounts that are no longer paired, so a deleted wallet leaves no balance behind. [keys] are the paired accounts. The
     * last-known entries that are not scans, such as the prices, are not this store's to drop, so they stay. The highest used indexes stay too: an
     * unreadable pairing keeps its window, and [PairedWallets.delete] drops the indexes of a deleted one.
     */
    suspend fun retain(keys: Set<String>) {
        cache.retainStored(CachePolicy.LastKnown) { bytes ->
            try {
                SnapshotCodec.decode(bytes).keys.all { it in keys }
            } catch (e: IOException) {
                true
            } catch (e: IllegalArgumentException) {
                true
            }
        }
    }

    private fun nameOf(key: String): String = "btc-scan/$key"
}

/**
 * Refuses, with an [IllegalArgumentException], a stored scan with an amount that a fresh scan cannot hold: a balance, an unspent value, the unspent total
 * or a transaction's total outside the coin supply. A scan stored by Lumio 1.1.0, whose server answers were not range-checked, can hold any value.
 */
private fun BtcSnapshot.requireAmounts() {
    requireAmount(confirmedSats, "the stored confirmed balance")
    requireUnconfirmed(unconfirmedSats, "the stored unconfirmed balance")
    requireBalance(confirmedSats + unconfirmedSats, "the stored balance")
    for (utxo in utxos) requireAmount(utxo.valueSats, "a stored unspent value")
    requireNotNull(sumSats(utxos.map { it.valueSats })) { "the stored unspent total is out of range" }
    for (tx in transactions) requireNet(tx.netSats, "a stored transaction total")
}

/**
 * The snapshot record: a version byte, the count, then each snapshot in full, in DataOutputStream style. [decode] checks the shape only; the amounts are
 * checked when [BtcStore.snapshot] reads a scan, so [BtcStore.addresses] and [BtcStore.retain] still read a record whose amounts fail.
 */
private object SnapshotCodec {
    private const val VERSION = 5
    private const val MAX_ENTRIES = 256
    private const val MAX_LIST = 100_000

    fun encode(snapshots: Collection<BtcSnapshot>): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeByte(VERSION)
            out.writeInt(snapshots.size)
            for (s in snapshots) {
                out.writeUTF(s.key)
                out.writeUTF(s.identity)
                out.writeLong(s.scannedAtMs)
                out.writeLong(s.tipHeight)
                out.writeLong(s.confirmedSats)
                out.writeLong(s.unconfirmedSats)
                out.writeInt(s.nextReceiveIndex)
                out.writeInt(s.utxos.size)
                for (u in s.utxos) {
                    out.writeUTF(u.txid)
                    out.writeInt(u.vout)
                    out.writeLong(u.valueSats)
                    writeOptionalLong(out, u.blockHeight)
                }
                out.writeInt(s.transactions.size)
                for (t in s.transactions) {
                    out.writeUTF(t.txid)
                    out.writeLong(t.netSats)
                    writeOptionalLong(out, t.blockHeight)
                    writeOptionalLong(out, t.blockTimeSec)
                }
                out.writeInt(s.addresses.size)
                for (address in s.addresses) out.writeUTF(address)
                out.writeBoolean(s.complete)
            }
        }
        return bytes.toByteArray()
    }

    fun decode(bytes: ByteArray): Map<String, BtcSnapshot> = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        require(input.readUnsignedByte() == VERSION) { "unknown scan cache version" }
        val count = input.readInt()
        require(count in 0..MAX_ENTRIES) { "scan cache count out of range" }
        List(count) {
            val key = input.readUTF()
            val identity = input.readUTF()
            val scannedAtMs = input.readLong()
            val tipHeight = input.readLong()
            val confirmedSats = input.readLong()
            val unconfirmedSats = input.readLong()
            val nextReceiveIndex = input.readInt()
            val utxoCount = input.readInt()
            require(utxoCount in 0..MAX_LIST) { "utxo count out of range" }
            val utxos = List(utxoCount) {
                BtcUtxo(input.readUTF(), input.readInt(), input.readLong(), readOptionalLong(input))
            }
            val txCount = input.readInt()
            require(txCount in 0..MAX_LIST) { "transaction count out of range" }
            val txs = List(txCount) {
                BtcTx(input.readUTF(), input.readLong(), readOptionalLong(input), readOptionalLong(input))
            }
            val addresses = readAddresses(input)
            BtcSnapshot(
                key = key,
                identity = identity,
                scannedAtMs = scannedAtMs,
                tipHeight = tipHeight,
                confirmedSats = confirmedSats,
                unconfirmedSats = unconfirmedSats,
                nextReceiveIndex = nextReceiveIndex,
                utxos = utxos,
                transactions = txs,
                addresses = addresses,
                complete = input.readBoolean(),
            )
        }.associateBy { it.key }
    }

    private fun readAddresses(input: DataInputStream): List<String> {
        val count = input.readInt()
        require(count in 0..MAX_LIST) { "address count out of range" }
        return List(count) { input.readUTF() }
    }

    private fun writeOptionalLong(out: DataOutputStream, value: Long?) {
        out.writeBoolean(value != null)
        out.writeLong(value ?: 0L)
    }

    private fun readOptionalLong(input: DataInputStream): Long? {
        val present = input.readBoolean()
        val value = input.readLong()
        return if (present) value else null
    }
}
