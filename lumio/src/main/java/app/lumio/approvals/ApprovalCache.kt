package app.lumio.approvals

import app.lensly.core.wallet.toHex
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CachePolicy
import app.lumio.data.cache.MAX_VALUE_BYTES
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * A token and a spender that an Approval event of an owner named: an allowance worth reading again. Addresses in lower case. A [permit2] candidate
 * is an allowance held inside Permit2 (#3341), named by a Permit2 event.
 */
@Serializable
data class ApprovalCandidate(val token: String, val spender: String, val permit2: Boolean = false)

/**
 * What the approvals scan has read for one owner on one chain: every block up to [scannedTo] (-1 for none) for the token set whose hash is
 * [tokens], and the [candidates] those blocks named. It speeds the next check up and is never shown as a result.
 */
@Serializable
data class ApprovalEntry(
    val kind: String,
    val chainId: Long,
    val owner: String,
    val scannedTo: Long,
    val tokens: String,
    val candidates: List<ApprovalCandidate>,
)

/** The approvals scan's entries, one per chain and owner, kept in the vault's sealed cache as last-known values. */
class ApprovalCache(private val cache: Cache) {
    /** The entry of [owner] on [chainId], or null when there is none or it does not read. */
    suspend fun read(chainId: Long, owner: String): ApprovalEntry? =
        cache.get(CachePolicy.LastKnown, keyOf(chainId, owner))?.let { decodeOrNull(it.value) }?.takeIf { it.chainId == chainId && it.owner == owner.lowercase() }

    /** Stores [entry] in place of the earlier one. An entry too large for the cache is dropped instead, so the next check reads from block 0. */
    suspend fun write(entry: ApprovalEntry) {
        val bytes = json.encodeToString(ApprovalEntry.serializer(), entry).encodeToByteArray()
        if (bytes.size > MAX_VALUE_BYTES) cache.delete(CachePolicy.LastKnown, keyOf(entry.chainId, entry.owner)) else cache.put(CachePolicy.LastKnown, keyOf(entry.chainId, entry.owner), bytes)
    }

    /** Deletes the entries of [owners] on every chain. Removing a wallet calls it with its EVM addresses. Other last-known values stay. */
    suspend fun removeOwners(owners: Collection<String>) {
        val gone = owners.map { it.lowercase() }.toSet()
        cache.retainStored(CachePolicy.LastKnown) { bytes -> decodeOrNull(bytes)?.owner !in gone }
    }

    companion object {
        /** Marks an [ApprovalEntry] among the other last-known values of the cache. */
        const val KIND = "lumio-approvals-v2"

        private val json = Json

        /** The hash of a token set: SHA-256 of the sorted lower-case contracts. A different set restarts the scan at block 0. */
        fun tokensHash(tokens: List<String>): String =
            MessageDigest.getInstance("SHA-256").digest(tokens.map { it.lowercase() }.distinct().sorted().joinToString(",").encodeToByteArray()).toHex()

        private fun keyOf(chainId: Long, owner: String): String = "approvals/$chainId/${owner.lowercase()}"

        private fun decodeOrNull(bytes: ByteArray): ApprovalEntry? = try {
            json.decodeFromString(ApprovalEntry.serializer(), bytes.decodeToString()).takeIf { it.kind == KIND }
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}
