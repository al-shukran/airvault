package app.lumio.market

import app.lumio.data.cache.Cache
import app.lumio.data.cache.CachePolicy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A site in Recent: its [origin], the host it opened, and the time it was last opened, [atMs]. */
@Serializable
data class RecentSite(val origin: String, val atMs: Long) {
    /** The chain family the site sits on: that of its app in the list, or Ethereum for a site the list does not know. */
    val family: MarketChainFamily
        get() = ListedOrigins.appOf("https://$origin", MarketApps.ALL)?.chainFamily ?: MarketChainFamily.ETHEREUM
}

/**
 * Recent: the sites each paired wallet opened, newest first, up to [CAP] for each wallet. Each wallet's list is one entry of the vault's cache, sealed
 * under the vault's keys: a Duress Password unlock drops the entries its key cannot read (the cache's purge on unlock), a lock keeps them, and the
 * vault's erase removes them. [drop] removes the list of a wallet that is removed.
 */
object RecentSites {
    /** The most sites one wallet keeps, and the most the Explore page shows. */
    const val CAP = 5

    private val json = Json

    private fun keyOf(walletId: String): String = "market-recent/$walletId"

    /** The sites of [walletId], newest first. An entry that does not parse reads as none. */
    suspend fun read(cache: Cache, walletId: String): List<RecentSite> {
        val bytes = cache.get(CachePolicy.LastKnown, keyOf(walletId))?.value ?: return emptyList()
        return try {
            json.decodeFromString(ListSerializer(RecentSite.serializer()), bytes.decodeToString())
        } catch (e: SerializationException) {
            emptyList()
        }
    }

    /** Opens [origin] on [walletId] at [atMs]: it becomes the newest site of that wallet, an earlier entry for it is removed, and the list keeps [CAP]. */
    suspend fun record(cache: Cache, walletId: String, origin: String, atMs: Long) {
        val next = (listOf(RecentSite(origin, atMs)) + read(cache, walletId).filter { it.origin != origin }).take(CAP)
        cache.put(CachePolicy.LastKnown, keyOf(walletId), json.encodeToString(ListSerializer(RecentSite.serializer()), next).encodeToByteArray())
    }

    /** The sites of every wallet in [walletIds], newest first, once per origin. */
    suspend fun entries(cache: Cache, walletIds: Collection<String>): List<RecentSite> =
        walletIds.flatMap { read(cache, it) }.sortedByDescending { it.atMs }.distinctBy { it.origin }

    /** Empties the Recent list of every wallet in [walletIds]. */
    suspend fun clear(cache: Cache, walletIds: Collection<String>) {
        walletIds.forEach { cache.delete(CachePolicy.LastKnown, keyOf(it)) }
    }

    /** Removes the Recent list of [walletId], which goes with its wallet. */
    suspend fun drop(cache: Cache, walletId: String) {
        cache.delete(CachePolicy.LastKnown, keyOf(walletId))
    }
}

/** The sites Explore lists under [chip]: the first [RecentSites.CAP] of this newest-first list whose family the chip holds. */
fun List<RecentSite>.shownUnder(chip: MarketChip): List<RecentSite> = filter { chip.holds(it.family) }.take(RecentSites.CAP)
