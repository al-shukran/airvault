package app.lumio.btc

import app.lensly.core.btc.BtcAccount
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultSession
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * The highest index that each chain of a Bitcoin account has used, as its scans found it: the receive chain and the change chain. A chain with no use
 * holds [NO_INDEX], so [NONE] is an account that has never been used.
 */
@Serializable
data class BtcUsed(val receive: Int = NO_INDEX, val change: Int = NO_INDEX) {
    /**
     * How many indexes of each chain the account's addresses are recognised at: the highest index used on either chain, then the gap of
     * [BtcAccount.GAP_LIMIT] after it. It is never less than the gap from index 0, so an account with no use recognises what Lumio always has.
     */
    val window: Int get() = maxOf(receive, change).coerceIn(NO_INDEX, MAX_INDEX) + 1 + BtcAccount.GAP_LIMIT

    /** This raised to [other] on each chain, so a scan that reads less keeps what an earlier scan found. */
    fun raisedTo(other: BtcUsed): BtcUsed = BtcUsed(maxOf(receive, other.receive), maxOf(change, other.change))

    /** This with each index held within [NO_INDEX] and [MAX_INDEX], so a stored value past the maximum reads as the maximum. */
    fun clamped(): BtcUsed = BtcUsed(receive.coerceIn(NO_INDEX, MAX_INDEX), change.coerceIn(NO_INDEX, MAX_INDEX))

    companion object {
        const val NO_INDEX = -1

        /** The highest index a stored record may hold. A real account stays far below it; a damaged value cannot make the window huge. */
        const val MAX_INDEX = 10_000
        val NONE = BtcUsed()
    }
}

/**
 * The highest used index of each paired Bitcoin account, kept as the vault record [RECORD]. [PairedWallets] reads it to set the addresses that each
 * account recognises as its own. A vault with no record, as Lumio 1.1.0 left it, reads as no index for any account, so every account keeps the gap
 * from index 0 that Lumio 1.1.0 recognised. The record is read when the instance is built, which is when the vault opens, and [raise] writes it as
 * scans find more. It only rises: a scan that reads less keeps what an earlier scan found, so an account's window never shrinks. A record that does
 * not parse, or fails authentication, reads as empty, so a damaged record never stops the vault from opening. Each open vault owns one instance, so
 * [held] is the record it holds.
 */
class BtcUsedIndexes(private val session: VaultSession) {
    private var held: Map<String, BtcUsed> = read(session)

    /** Raises the highest used index of the account [key] to [used] on each chain, and writes the record when that changes it. */
    @Synchronized
    fun raise(key: String, used: BtcUsed) {
        val before = held[key] ?: BtcUsed.NONE
        val after = before.raisedTo(used)
        if (after != before) write(held + (key to after))
    }

    /** Drops the accounts that are not in [keys], so an account that is no longer paired leaves no index behind. */
    @Synchronized
    fun retain(keys: Set<String>) {
        if (held.keys.all { it in keys }) return
        write(held.filterKeys { it in keys })
    }

    private fun write(next: Map<String, BtcUsed>) {
        session.putVaultRecord(RECORD, json.encodeToString(mapSerializer, next).encodeToByteArray())
        held = next
    }

    companion object {
        /** The vault record that holds the highest used indexes. */
        const val RECORD = "lumio-btc-used"

        // Every field is written, so a stored index never reads as a default of a later version.
        private val json = Json { encodeDefaults = true }
        private val mapSerializer = MapSerializer(String.serializer(), BtcUsed.serializer())

        /**
         * The highest used index of each account that [session] stores: empty when none is stored, or when the record does not parse or fails
         * authentication.
         */
        fun read(session: VaultSession): Map<String, BtcUsed> {
            val bytes = try {
                session.getVaultRecord(RECORD)
            } catch (e: VaultException) {
                null
            } ?: return emptyMap()
            return try {
                json.decodeFromString(mapSerializer, bytes.decodeToString()).mapValues { it.value.clamped() }
            } catch (e: SerializationException) {
                emptyMap()
            } catch (e: IllegalArgumentException) {
                emptyMap()
            }
        }
    }
}
