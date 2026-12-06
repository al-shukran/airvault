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
 * from index 0 that Lumio 1.1.0 recognised. [raise] writes the record as scans find more. It only rises: a scan that reads less keeps what an earlier
 * scan found, so an account's window never shrinks. Nothing drops an index while its pairing is only unreadable, since a leftover index only widens the
 * window, which is safe; [dropWallet] drops them when the owner deletes the pairing. A record that does not parse, or fails authentication, reads as
 * empty, so a damaged record never stops the vault from opening.
 *
 * The record is read and written on each change, never cached, so an instance and [dropWallet] never hold different copies of it.
 */
class BtcUsedIndexes(private val session: VaultSession) {

    /** Raises the highest used index of the account [key] to [used] on each chain, and writes the record when that changes it. */
    fun raise(key: String, used: BtcUsed) = synchronized(LOCK) {
        val held = read(session)
        val before = held[key] ?: BtcUsed.NONE
        val after = before.raisedTo(used)
        if (after != before) write(session, held + (key to after))
    }

    companion object {
        /** The vault record that holds the highest used indexes. */
        const val RECORD = "lumio-btc-used"

        // Every field is written, so a stored index never reads as a default of a later version.
        private val json = Json { encodeDefaults = true }
        private val mapSerializer = MapSerializer(String.serializer(), BtcUsed.serializer())
        private val LOCK = Any()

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

        /** Drops the indexes of the accounts of wallet [walletId], so a deleted pairing leaves no index behind. Its key starts with the wallet id. */
        fun dropWallet(session: VaultSession, walletId: String) = synchronized(LOCK) {
            val held = read(session)
            val kept = held.filterKeys { !it.startsWith(walletId + "_") }
            if (kept.size != held.size) write(session, kept)
        }

        private fun write(session: VaultSession, next: Map<String, BtcUsed>) {
            session.putVaultRecord(RECORD, json.encodeToString(mapSerializer, next).encodeToByteArray())
        }
    }
}
