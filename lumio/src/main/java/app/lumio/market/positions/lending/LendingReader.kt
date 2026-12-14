package app.lumio.market.positions.lending

import app.lumio.data.WallClock
import app.lumio.data.asset.AssetId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.price.Price
import app.lumio.evm.ContractReads
import app.lumio.evm.EvmChain
import app.lumio.evm.RpcFailure
import app.lumio.home.HomeAssets
import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionRead
import app.lumio.market.positions.PositionReader
import app.lumio.portfolio.ChainFamily
import app.lumio.portfolio.PortfolioFormat
import app.lumio.tokens.Abi
import app.lumio.tokens.AbiException
import app.lumio.tokens.Erc20
import app.lumio.tokens.Multicall3
import java.math.BigDecimal
import java.math.BigInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Reads the lending positions of one app on Ethereum mainnet, the only network the readers cover.
 *
 * A read is all or nothing: a call that fails, reverts or answers with another length than its layout makes the whole read
 * [PositionRead.Failed], so a partial answer never shows as a complete figure or as nothing held. An amount too small for Lumio to show as
 * anything but zero is left out.
 */
sealed class LendingReader(
    private val reads: ContractReads,
    private val prices: suspend (Set<AssetId>) -> Map<AssetId, Price>,
) : PositionReader {
    override val family = ChainFamily.EVM

    override suspend fun read(accounts: List<PositionAccount>): PositionRead = withContext(Dispatchers.Default) {
        try {
            PositionRead.Read(priced(holdings(accounts)), WallClock.nowMs())
        } catch (e: RpcFailure) {
            PositionRead.Failed
        } catch (e: AbiException) {
            PositionRead.Failed
        }
    }

    /** What [accounts] hold, in base units. Amounts of zero are left out. */
    internal abstract suspend fun holdings(accounts: List<PositionAccount>): List<Holding>

    /**
     * The answers of [calls] in order, through Multicall3. Each must succeed and have the number of words its [Call] names; 0 words means any
     * length, for an answer with a dynamic part.
     */
    internal suspend fun batch(calls: List<Call>): List<ByteArray> = coroutineScope {
        calls.chunked(CALLS_PER_REQUEST).map { chunk ->
            async {
                val request = Multicall3.aggregate3(chunk.map { Multicall3.Call(it.to, allowFailure = true, it.data) })
                val reply = reads.call(ETHEREUM, Multicall3.ADDRESS, request)
                Multicall3.decodeAggregate3(reply, chunk.size).mapIndexed { i, result ->
                    val words = chunk[i].words
                    if (!result.success || (words != 0 && result.data.size != words * Abi.WORD)) {
                        throw AbiException("A lending call did not answer as expected.")
                    }
                    result.data
                }
            }
        }.awaitAll().flatten()
    }

    private suspend fun priced(holdings: List<Holding>): List<Position> {
        val tokens = holdings.filterIsInstance<Holding.Amount>().mapNotNull { it.token }.map { it.lowercase() }.distinct()
        val facts = batch(tokens.flatMap { listOf(Call(it, Erc20.SYMBOL, words = 0), Call(it, Erc20.DECIMALS, words = 1)) })
        val known = tokens.withIndex().associate { (i, token) ->
            val symbol = Erc20.text(facts[2 * i]) ?: throw AbiException("A token has no symbol.")
            val decimals = Abi.uint(facts[2 * i + 1])
            if (decimals > MAX_DECIMALS) throw AbiException("A token's decimals are out of range.")
            token to Token(symbol, decimals.toInt(), AssetId.Erc20(MAINNET, token))
        }
        val assets = holdings.filterIsInstance<Holding.Amount>().map { it.token?.let { t -> known.getValue(t.lowercase()).asset } ?: AssetId.Native(MAINNET) }
        val quotes = quotesOf(assets.toSet())
        fun tokenOf(holding: Holding.Amount) = holding.token?.let { known.getValue(it.lowercase()) } ?: Token("ETH", WAD, AssetId.Native(MAINNET))
        fun shownAmount(holding: Holding.Amount): BigDecimal? =
            BigDecimal(holding.units, tokenOf(holding).decimals).takeIf { PortfolioFormat.coins(it) != "0" }
        return holdings.mapNotNull { holding ->
            when (holding) {
                // A loan whose every debt is left out shows no debt, so it shows no health factor either.
                is Holding.Health ->
                    if (holding.debts.all { shownAmount(it) == null }) null else Position.HealthFactor(holding.account, BigDecimal(holding.wad, WAD))
                is Holding.Amount -> {
                    val token = tokenOf(holding)
                    val amount = shownAmount(holding) ?: return@mapNotNull null
                    val usd = quotes[token.asset]?.let { amount.toDouble() * it.usd }
                    when (holding.kind) {
                        Kind.SUPPLIED -> Position.Supplied(holding.account, token.symbol, amount, usd)
                        Kind.BORROWED -> Position.Borrowed(holding.account, token.symbol, amount, usd)
                        Kind.HELD -> Position.Held(holding.account, token.symbol, amount, usd)
                    }
                }
            }
        }
    }

    /** The prices that need no "as of" mark. A position carries no time of its price, so an old price is left out. */
    private suspend fun quotesOf(assets: Set<AssetId>): Map<AssetId, Price> {
        if (assets.isEmpty()) return emptyMap()
        val quotes = try {
            prices(assets)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyMap()
        }
        return quotes.filterValues { HomeAssets.staleAsOfMs(it, WallClock.nowMs()) == null }
    }

    private class Token(val symbol: String, val decimals: Int, val asset: AssetId)

    internal enum class Kind { SUPPLIED, BORROWED, HELD }

    internal sealed interface Holding {
        /** [units] of [token], or of ETH when [token] is null. */
        class Amount(val account: PositionAccount, val kind: Kind, val token: String?, val units: BigInteger) : Holding

        /** The health factor of the loan that owes [debts]. */
        class Health(val account: PositionAccount, val wad: BigInteger, val debts: List<Amount>) : Holding
    }

    /** One call of a batch: [data] to [to], answered with [words] 32-byte words. */
    internal class Call(val to: String, val data: String, val words: Int)

    private companion object {
        val MAINNET = NetworkId(Networks.evm(1), false)
        val ETHEREUM = EvmChain(1, "Ethereum", "ETH", 18, testnet = false, explorerUrl = null)

        /** Few enough that the slowest calls (Compound V2 accrues interest) stay under a public endpoint's gas limit for one call. */
        const val CALLS_PER_REQUEST = 80
        const val WAD = 18
        val MAX_DECIMALS: BigInteger = BigInteger.valueOf(36)
    }
}

/** [selector] followed by [arguments], each one word. */
internal fun callData(selector: String, vararg arguments: ByteArray): String = selector + arguments.joinToString("") { Abi.hex(it).removePrefix("0x") }

/** The address in the word at [index] of an answer. */
internal fun ByteArray.addressAt(index: Int): String = "0x" + Abi.hex(copyOfRange(index * Abi.WORD + 12, (index + 1) * Abi.WORD)).removePrefix("0x")

internal fun ByteArray.uintAt(index: Int): BigInteger = Abi.uint(this, index * Abi.WORD)

/** The addresses of an answer that is one dynamic array of addresses. */
internal fun addressList(reply: ByteArray): List<String> {
    val at = Abi.index(reply, 0)
    val count = Abi.index(reply, at)
    if (at + Abi.WORD * (1 + count) != reply.size) throw AbiException("An address list has the wrong length.")
    return (0 until count).map { reply.addressAt(at / Abi.WORD + 1 + it) }
}

/** The savings tokens `balanceOf` of each account. */
internal suspend fun LendingReader.savings(accounts: List<PositionAccount>, tokens: List<String>): List<LendingReader.Holding> {
    val asked = accounts.flatMap { account -> tokens.map { account to it } }
    val answers = batch(asked.map { (account, token) -> LendingReader.Call(token, Erc20.balanceOf(account.address), words = 1) })
    return asked.zip(answers).mapNotNull { (ask, answer) ->
        answer.uintAt(0).takeIf { it.signum() > 0 }?.let { LendingReader.Holding.Amount(ask.first, LendingReader.Kind.HELD, ask.second, it) }
    }
}
