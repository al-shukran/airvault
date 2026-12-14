package app.lumio.market

import app.lumio.data.cache.Cache
import app.lumio.data.cache.CachePolicy
import app.lumio.market.provider.SiteOrigin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * The permission of one origin: the account it may see, when it was connected, in epoch milliseconds, and the EVM chain the site was switched to,
 * null while it never was.
 */
@Serializable
data class Connection(val origin: String, val address: String, val connectedAtMs: Long, val chainId: Long? = null)

/**
 * The connected sites of each wallet, one permission per origin. They are last-known entries of the vault's sealed cache, one per wallet, because
 * the vault takes no new record name: their values are sealed and their names are keyed hashes under keys of the open vault, the unlock of
 * another vault purges them (see [Cache.purgeUnreadable]), and a vault erase or a reset deletes them with the database. An entry that does not read
 * holds no permission.
 */
class ConnectionStore(private val cache: Cache, private val now: () -> Long = System::currentTimeMillis) {
    /** The connected sites of wallet [walletId], the newest first. */
    suspend fun list(walletId: String): List<Connection> {
        val bytes = cache.get(CachePolicy.LastKnown, keyOf(walletId))?.value ?: return emptyList()
        return try {
            json.decodeFromString(Stored.serializer(), bytes.decodeToString()).connections
        } catch (e: SerializationException) {
            emptyList()
        } catch (e: IllegalArgumentException) {
            emptyList()
        }
    }

    suspend fun get(walletId: String, origin: SiteOrigin): Connection? = list(walletId).firstOrNull { it.origin == origin.value }

    /** Gives [origin] the account [address] of wallet [walletId], in place of the one it had. */
    suspend fun connect(walletId: String, origin: SiteOrigin, address: String) = change(walletId) { held ->
        listOf(Connection(origin.value, address, now())) + held.filter { it.origin != origin.value }
    }

    /** Puts the site on [origin] on the chain [chainId]. An origin without a permission gets none. */
    suspend fun setChain(walletId: String, origin: SiteOrigin, chainId: Long) = change(walletId) { held ->
        held.map { if (it.origin == origin.value) it.copy(chainId = chainId) else it }
    }

    /** Removes the permission of [origin] in wallet [walletId]. */
    suspend fun disconnect(walletId: String, origin: SiteOrigin) {
        change(walletId) { held -> held.filter { it.origin != origin.value } }
        removed.update { it + 1 }
    }

    /** Removes every permission of wallet [walletId]. */
    suspend fun removeWallet(walletId: String) {
        writes.withLock { cache.delete(CachePolicy.LastKnown, keyOf(walletId)) }
        removed.update { it + 1 }
    }

    private suspend fun change(walletId: String, transform: (List<Connection>) -> List<Connection>) = writes.withLock {
        val next = transform(list(walletId))
        if (next.isEmpty()) {
            cache.delete(CachePolicy.LastKnown, keyOf(walletId))
        } else {
            cache.put(CachePolicy.LastKnown, keyOf(walletId), json.encodeToString(Stored.serializer(), Stored(next)).encodeToByteArray())
        }
    }

    @Serializable
    private class Stored(val connections: List<Connection>)

    companion object {
        private val removed = MutableStateFlow(0)

        /** Changes each time a permission is removed, so an open page is told and a list is read again. */
        val removals: StateFlow<Int> = removed.asStateFlow()

        private val json = Json

        /** One write at a time across every store, so a connect never puts back what another write removed. */
        private val writes = Mutex()

        private fun keyOf(walletId: String): String = "connections/$walletId"
    }
}
