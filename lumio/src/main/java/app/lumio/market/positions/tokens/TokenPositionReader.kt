package app.lumio.market.positions.tokens

import app.lumio.data.asset.AssetId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.price.Price
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.SplBalance
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmSettings
import app.lumio.evm.RpcFailure
import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionRead
import app.lumio.market.positions.PositionReader
import app.lumio.portfolio.ChainFamily
import app.lumio.tokens.TokenBalances
import java.math.BigDecimal
import java.math.BigInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * The readers of the apps whose position is a token balance: Lido, ether.fi, Rocket Pool, Ethena and Ondo on Ethereum, Jito and Marinade on
 * Solana. They read mainnet only, keep nothing, and change no Portfolio figure. With Ethereum switched off, its apps are not read.
 */
object TokenPositions {
    private val ETHEREUM = EvmChain(chainId = 1L, name = "Ethereum", symbol = "ETH", decimals = 18, testnet = false, explorerUrl = null)
    private val ETHEREUM_NET = NetworkId(Networks.evm(1L), testnet = false)

    /**
     * [reads] serves Ethereum mainnet. [splBalances] gives every token account of a Solana mainnet address, under both token programs, and throws
     * when either cannot be read. [settings] gives the EVM network switches, asked on each read. [prices] gives the prices Lumio has.
     */
    fun readers(
        reads: ContractReads,
        settings: () -> EvmSettings,
        splBalances: suspend (owner: String) -> List<SplBalance>,
        prices: suspend (Collection<AssetId>) -> Map<AssetId, Price>,
        nowMs: () -> Long = System::currentTimeMillis,
    ): List<PositionReader> {
        fun ethereum(app: String, tokens: List<PositionToken>, position: MakePosition) = TokenPositionReader(
            app, ChainFamily.EVM, { ETHEREUM.name.takeIf { ETHEREUM.chainId !in settings().enabled } }, tokens, position, { AssetId.Erc20.of(ETHEREUM_NET, it.id) },
            { address -> evmAmounts(reads, address, tokens) }, prices, nowMs,
        )

        fun solana(app: String, tokens: List<PositionToken>) = TokenPositionReader(
            app, ChainFamily.SOL, { null }, tokens, Position::Staked, { AssetId.Spl(SOLANA_MAINNET, it.id) },
            { address -> solanaAmounts(splBalances(address), tokens) }, prices, nowMs,
        )

        return listOf(
            ethereum("Lido", PositionTokens.LIDO, Position::Staked),
            ethereum("ether.fi", PositionTokens.ETHERFI, Position::Staked),
            ethereum("Rocket Pool", PositionTokens.ROCKET_POOL, Position::Staked),
            ethereum("Ethena", PositionTokens.ETHENA, Position::Held),
            ethereum("Ondo", PositionTokens.ONDO, Position::Held),
            solana("Jito", PositionTokens.JITO),
            solana("Marinade", PositionTokens.MARINADE),
        )
    }

    /** The balance of [address] in each of [tokens], in order and in base units, or null when one of them did not answer. */
    private suspend fun evmAmounts(reads: ContractReads, address: String, tokens: List<PositionToken>): List<BigInteger>? {
        val balances = TokenBalances.read(reads, ETHEREUM, address, tokens.map { it.id })
        return tokens.map { balances[it.id] ?: return null }
    }

    /** The sum of each of [tokens] over [accounts], or null when an account of one of them gives other decimals than the mint has. */
    private fun solanaAmounts(accounts: List<SplBalance>, tokens: List<PositionToken>): List<BigInteger>? = tokens.map { token ->
        val held = accounts.filter { it.mint == token.id }
        if (held.any { it.decimals != token.decimals }) return null
        held.sumOf { it.amount }
    }
}

private typealias MakePosition = (account: PositionAccount, symbol: String, amount: BigDecimal, usd: Double?) -> Position.Tokens

/**
 * One app whose positions are the balances of [tokens]. [amounts] gives an address's balance of each, or null when the answer cannot be used.
 * Every account must be read: one that is not makes the whole read [PositionRead.Failed].
 */
private class TokenPositionReader(
    override val app: String,
    override val family: ChainFamily,
    private val networkOff: () -> String?,
    private val tokens: List<PositionToken>,
    private val position: MakePosition,
    private val assetOf: (PositionToken) -> AssetId,
    private val amounts: suspend (address: String) -> List<BigInteger>?,
    private val prices: suspend (Collection<AssetId>) -> Map<AssetId, Price>,
    private val nowMs: () -> Long,
) : PositionReader {
    private class Balance(val account: PositionAccount, val token: PositionToken, val base: BigInteger)

    override fun switchedOff(): List<String> = listOfNotNull(networkOff())

    override suspend fun read(accounts: List<PositionAccount>): PositionRead {
        // With no account nothing was looked at, so it is not "nothing held".
        if (accounts.isEmpty()) return PositionRead.NotSupported
        // No address leaves the phone for a network that is switched off.
        val off = switchedOff()
        if (off.isNotEmpty()) return PositionRead.NetworkOff(off)
        // An address named twice would be counted twice. An EVM address is the same in either case, a Solana one is not.
        val unique = accounts.distinctBy { if (family == ChainFamily.EVM) it.address.lowercase() else it.address }
        val read = try {
            coroutineScope { unique.map { account -> async { account to amounts(account.address) } }.awaitAll() }
        } catch (e: RpcFailure) {
            return PositionRead.Failed
        } catch (e: ProviderError) {
            return PositionRead.Failed
        }
        val atMs = nowMs()
        val held = read.flatMap { (account, balances) ->
            if (balances == null) return PositionRead.Failed
            tokens.zip(balances).filter { (_, base) -> base.signum() > 0 }.map { (token, base) -> Balance(account, token, base) }
        }
        val priced = pricesOf(held.map { assetOf(it.token) }.distinct())
        return PositionRead.Read(
            held.map { balance ->
                val amount = BigDecimal(balance.base).movePointLeft(balance.token.decimals)
                // A kept price of an earlier time would read as current beside the time of this read, so it is left out.
                val price = priced[assetOf(balance.token)]?.takeUnless { it.stale }
                position(balance.account, balance.token.symbol, amount, price?.let { amount.toDouble() * it.usd })
            },
            atMs,
        )
    }

    /** A price that cannot be read leaves the dollar value out. It never fails the balances. */
    private suspend fun pricesOf(assets: List<AssetId>): Map<AssetId, Price> = if (assets.isEmpty()) {
        emptyMap()
    } else {
        try {
            prices(assets)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyMap()
        }
    }
}
