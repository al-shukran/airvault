package app.lumio.tokens

import app.lensly.app.isolated
import app.lensly.app.plainNameOf
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultSession
import app.lumio.data.config.UnreadableRecordException
import app.lumio.data.config.decodeOrRefuse
import app.lumio.data.net.NetworkId
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * An ERC-20 token on one chain: its [contract] (lowercase), the [symbol] and [name] the contract gives, and its [decimals]. The same shape serves
 * the bundled default list and the tokens the owner adds.
 */
@Serializable
data class Token(
    val chainId: Long,
    val contract: String,
    val symbol: String,
    val name: String,
    val decimals: Int,
)

/** The token lists: the bundled defaults, which the app ships, and the owner's own tokens, which the vault keeps. */
object TokenCatalog {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private class ListFile(val tokens: List<Token> = emptyList())

    /** The tokens of a list file such as `assets/tokens/default-tokens.json`. Throws SerializationException for a file that does not parse. */
    fun parse(text: String): List<Token> = json.decodeFromString(ListFile.serializer(), text).tokens

    /** The tokens read on [chainId]: the defaults, then the owner's. A contract listed twice is read once, from its first entry. */
    fun onChain(defaults: List<Token>, custom: List<Token>, chainId: Long): List<Token> =
        (defaults + custom).filter { it.chainId == chainId }.distinctBy { it.contract }

    /**
     * The Token value a review gives a token that Lumio's lists do not hold (#1896): its [symbol] as plain text, set apart so it cannot reorder the mark,
     * then the mark. The send review and the Token Approvals row and revoke review (#3724) use it.
     */
    fun customTokenValue(symbol: String): String = "${isolated(plainNameOf(symbol))} · custom token, not verified"

    /** True when the bundled list [defaults] holds [token]'s contract on its chain. The contract is compared without case. */
    fun isBundled(defaults: List<Token>, token: Token): Boolean =
        defaults.any { it.chainId == token.chainId && it.contract.equals(token.contract, ignoreCase = true) }
}

/** The tokens the owner added, kept as one vault record, so they are encrypted under the vault key like the other settings. */
object CustomTokenStore {
    /** The vault record that holds the owner's tokens. */
    const val RECORD = "lumio-custom-tokens"

    private val json = Json

    @Serializable
    private class StoreFile(val tokens: List<Token> = emptyList())

    /**
     * The owner's tokens in [session], on every chain. A record that does not parse or fails authentication (#3578) reads as none. Each symbol and
     * name is read as plain text
     * ([plainNameOf]; a name keeps up to [CustomTokenLookup.MAX_NAME] characters, as the lookup does), since a token added by an earlier Lumio
     * can hold characters that reorder the text around it (#3080).
     */
    fun read(session: VaultSession): List<Token> = try {
        load(session).map { it.copy(symbol = plainNameOf(it.symbol), name = plainNameOf(it.name, CustomTokenLookup.MAX_NAME)) }
    } catch (e: UnreadableRecordException) {
        emptyList()
    } catch (e: VaultException) {
        emptyList()
    }

    /** The owner's tokens in [session]. Empty when none are stored. @throws UnreadableRecordException when the record does not parse. */
    private fun load(session: VaultSession): List<Token> {
        val bytes = session.getVaultRecord(RECORD) ?: return emptyList()
        return decodeOrRefuse("tokens") { json.decodeFromString(StoreFile.serializer(), bytes.decodeToString()).tokens }
    }

    /** [load], with a record that fails authentication read as none: it holds nothing that can ever be read, so a write replaces it (#3578). */
    private fun loadForWrite(session: VaultSession): List<Token> = try {
        load(session)
    } catch (e: VaultException) {
        emptyList()
    }

    /**
     * Adds [token] to [session]. Throws IllegalArgumentException, with the owner's words, when the chain already lists the contract. A stored record
     * that does not parse is left as it is, and this throws [UnreadableRecordException].
     */
    fun add(session: VaultSession, token: Token) {
        val current = loadForWrite(session)
        require(current.none { it.chainId == token.chainId && it.contract == token.contract }) { "That token is already in your list." }
        write(session, current + token)
    }

    /** True when [tokens] lists [contract] on the chain of [network]. The contract is compared without case. */
    fun holds(tokens: List<Token>, network: NetworkId, contract: String): Boolean =
        tokens.any { it.chainId.toString() == network.name && it.contract.equals(contract, ignoreCase = true) }

    /**
     * Removes the token at [contract] on [chainId] from [session]. A token that is not there is left as it is. A stored record that does not parse is
     * left as it is, and this throws [UnreadableRecordException].
     */
    fun remove(session: VaultSession, chainId: Long, contract: String) {
        write(session, loadForWrite(session).filterNot { it.chainId == chainId && it.contract == contract })
    }

    private fun write(session: VaultSession, tokens: List<Token>) {
        session.putVaultRecord(RECORD, json.encodeToString(StoreFile.serializer(), StoreFile(tokens)).encodeToByteArray())
    }
}
