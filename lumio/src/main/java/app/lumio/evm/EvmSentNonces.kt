package app.lumio.evm

import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultSession
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** One EVM send that Lumio broadcast: the paired wallet [wallet], the chain [chainId], the sending [account] in lowercase, and its [nonce]. */
@Serializable
data class EvmSentNonce(val wallet: String, val chainId: Long, val account: String, val nonce: Long)

/**
 * The nonce of each EVM send that Lumio broadcast, or whose broadcast had an unknown outcome, kept as the vault record [RECORD] (#1894). The review of a
 * new send reads it to tell when the send uses the nonce of an own send that is still pending, and so can replace it. A nonce below the account's
 * confirmed count is used up, whichever transaction used it, so [dropConfirmed] drops it. At most [MAX_PER_ACCOUNT] nonces are kept for each account
 * on each chain, the oldest dropped first. A vault with no record, as Lumio 1.1.0 left it, reads as no send. A record that does not parse, or fails
 * authentication, reads as empty, so a damaged record never stops the vault from opening, but [holds] answers null for it: it cannot show a nonce
 * clean (#3576). [add] leaves such a record as it is, so a later send never reads it as clean either (#3583). [dropWallet] drops the sends of a
 * deleted pairing.
 *
 * The record is read and written on each change, never cached, so two callers never hold different copies of it.
 */
object EvmSentNonces {
    /** The vault record that holds the nonces. */
    const val RECORD = "lumio-evm-sent-nonces"

    /** The most nonces kept for one account on one chain. */
    const val MAX_PER_ACCOUNT = 64

    // Every field is written, so a stored nonce never reads as a default of a later version.
    private val json = Json { encodeDefaults = true }
    private val listSerializer = ListSerializer(EvmSentNonce.serializer())
    private val LOCK = Any()

    /** The sends that [session] stores, oldest first: empty when none is stored, or when the record does not parse or fails authentication. */
    fun read(session: VaultSession): List<EvmSentNonce> = load(session) ?: emptyList()

    /** The sends that [session] stores, oldest first: empty when none is stored, null when the record does not parse or fails authentication. */
    private fun load(session: VaultSession): List<EvmSentNonce>? {
        val bytes = try {
            session.getVaultRecord(RECORD)
        } catch (e: VaultException) {
            return null
        } ?: return emptyList()
        return try {
            json.decodeFromString(listSerializer, bytes.decodeToString())
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /**
     * Records that wallet [wallet] broadcast a send from [account] on chain [chainId] with [nonce]. The oldest nonce of the account past the cap is
     * dropped. A record that does not parse or fails authentication is left as it is: a list written over it would drop the sends it held, and [holds]
     * would then show their nonces clean (#3583).
     */
    fun add(session: VaultSession, wallet: String, chainId: Long, account: String, nonce: Long) = synchronized(LOCK) {
        val held = load(session) ?: return@synchronized
        val entry = EvmSentNonce(wallet, chainId, account.lowercase(), nonce)
        if (entry in held) return@synchronized
        val next = held + entry
        val same = next.filter { it.chainId == chainId && it.account == entry.account }
        val dropped = same.take((same.size - MAX_PER_ACCOUNT).coerceAtLeast(0)).toSet()
        write(session, next.filterNot { it in dropped })
    }

    /**
     * True when a send from [account] on chain [chainId] with [nonce] is recorded, whichever paired wallet sent it. Null when the record does not parse
     * or fails authentication, so nothing shows that no such send is recorded (#3576).
     */
    fun holds(session: VaultSession, chainId: Long, account: String, nonce: Long): Boolean? =
        load(session)?.any { it.chainId == chainId && it.account == account.lowercase() && it.nonce == nonce }

    /** Drops the nonces of [account] on chain [chainId] below [confirmedCount]: the network has used them up. */
    fun dropConfirmed(session: VaultSession, chainId: Long, account: String, confirmedCount: Long) = synchronized(LOCK) {
        val held = read(session)
        val kept = held.filterNot { it.chainId == chainId && it.account == account.lowercase() && it.nonce < confirmedCount }
        if (kept.size != held.size) write(session, kept)
    }

    /** Drops the sends of wallet [walletId], so a deleted pairing leaves no nonce behind. */
    fun dropWallet(session: VaultSession, walletId: String) = synchronized(LOCK) {
        val held = read(session)
        val kept = held.filterNot { it.wallet == walletId }
        if (kept.size != held.size) write(session, kept)
    }

    private fun write(session: VaultSession, next: List<EvmSentNonce>) {
        session.putVaultRecord(RECORD, json.encodeToString(listSerializer, next).encodeToByteArray())
    }
}
