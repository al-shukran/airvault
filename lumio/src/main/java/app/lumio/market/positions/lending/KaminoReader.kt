package app.lumio.market.positions.lending

import app.lumio.data.WallClock
import app.lumio.data.asset.AssetId
import app.lumio.data.price.Price
import app.lumio.data.provider.MAX_SOLANA_ACCOUNTS
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.SolanaAccountState
import app.lumio.data.provider.SolanaAccountsRead
import app.lumio.data.provider.SolanaProgramAccount
import app.lumio.data.provider.SolanaProgramAccounts
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.home.HomeAssets
import app.lumio.market.positions.Position
import app.lumio.market.positions.PositionAccount
import app.lumio.market.positions.PositionRead
import app.lumio.market.positions.PositionReader
import app.lumio.portfolio.ChainFamily
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Reads the Kamino lending accounts (obligations) of the accounts on Solana mainnet, through the Solana provider. Kamino's earn vaults and
 * liquidity strategies are other programs and are not read.
 *
 * Amounts and the loan to value are worked out from the reserves as the chain holds them now, not from the values an obligation stored at its last
 * refresh. A read is all or nothing: a provider that fails or an account with another layout makes it [PositionRead.Failed].
 */
class KaminoReader(
    private val find: suspend (SolanaProgramAccounts) -> List<SolanaProgramAccount>,
    private val load: suspend (SolanaAccountsRead) -> List<SolanaAccountState?>,
    private val prices: suspend (Set<AssetId>) -> Map<AssetId, Price>,
    private val nowMs: () -> Long = WallClock::nowMs,
) : PositionReader {
    override val app = "Kamino"
    override val family = ChainFamily.SOL

    private class Held(val account: PositionAccount, val address: String, val obligation: KaminoLayout.Obligation)

    override suspend fun read(accounts: List<PositionAccount>): PositionRead = withContext(Dispatchers.Default) {
        // With no account nothing was looked at, so it is not "nothing held".
        if (accounts.isEmpty()) return@withContext PositionRead.NotSupported
        try {
            PositionRead.Read(positions(obligations(accounts.distinctBy { it.address })), nowMs())
        } catch (e: ProviderError) {
            PositionRead.Failed
        } catch (e: KaminoLayoutException) {
            PositionRead.Failed
        }
    }

    private suspend fun obligations(accounts: List<PositionAccount>): List<Held> = coroutineScope {
        accounts.map { account ->
            async {
                val request = SolanaProgramAccounts(
                    SOLANA_MAINNET, KaminoLayout.PROGRAM, KaminoLayout.OBLIGATION_SIZE, KaminoLayout.OBLIGATION_OWNER_AT, account.address,
                )
                find(request).sortedBy { it.address }.map {
                    val obligation = KaminoLayout.obligation(it.state.owner, it.state.data)
                    if (obligation.owner != account.address) throw KaminoLayoutException()
                    Held(account, it.address, obligation)
                }
            }
        }.awaitAll().flatten()
    }.filter { held -> held.obligation.deposits.any { it.shares.signum() > 0 } || held.obligation.borrows.any { it.amountSf.signum() > 0 } }

    private suspend fun positions(held: List<Held>): List<Position> {
        if (held.isEmpty()) return emptyList()
        val reserveKeys = held.flatMap { it.obligation.deposits.map { d -> d.reserve } + it.obligation.borrows.map { b -> b.reserve } }.distinct()
        val marketKeys = held.map { it.obligation.market }.distinct()
        val states = (reserveKeys + marketKeys).chunked(MAX_SOLANA_ACCOUNTS).flatMap { load(SolanaAccountsRead(SOLANA_MAINNET, it)) }
            .map { it ?: throw KaminoLayoutException() }
        val reserves = reserveKeys.zip(states).associate { (key, state) -> key to KaminoLayout.reserve(state.owner, state.data) }
        val markets = marketKeys.zip(states.drop(reserveKeys.size)).associate { (key, state) -> key to KaminoLayout.market(state.owner, state.data) }
        val quotes = quotesOf(reserves.values.map { assetOf(it.mint) }.toSet())
        // Two loans of one account in one market are numbered, so that their figures can be told apart.
        val loans = HashMap<Pair<PositionAccount, String>, Int>()

        return held.flatMap { one ->
            var supplied = BigDecimal.ZERO
            var owed = BigDecimal.ZERO
            var priced = true

            fun reserveOf(key: String) = reserves.getValue(key).also { if (it.market != one.obligation.market) throw KaminoLayoutException() }

            /**
             * The value of [amount] base units in the market's quote currency, times 2^60 as the price is held; the loan to value is a ratio
             * of two of them. A price that is missing or old leaves the loan to value out.
             */
            fun value(reserve: KaminoLayout.Reserve, amount: BigDecimal): BigDecimal {
                if (reserve.priceSf.signum() == 0 || nowMs() / 1000 - reserve.pricedAtS > MAX_PRICE_AGE_S) priced = false
                return amount.movePointLeft(reserve.decimals) * BigDecimal(reserve.priceSf)
            }

            val deposits = one.obligation.deposits.filter { it.shares.signum() > 0 }.map { deposit ->
                val reserve = reserveOf(deposit.reserve)
                // A reserve with no collateral or no liquidity exchanges one for one.
                val empty = reserve.shareSupply.signum() == 0 || reserve.liquiditySf.signum() == 0
                val base = if (empty) {
                    BigDecimal(deposit.shares)
                } else {
                    BigDecimal(deposit.shares * reserve.liquiditySf).divide(BigDecimal(reserve.shareSupply.shiftLeft(SF_BITS)), SCALE, RoundingMode.DOWN)
                }
                supplied += value(reserve, base)
                val (amount, usd) = figure(reserve, base, quotes)
                Position.Supplied(one.account, symbolOf(reserve), amount, usd)
            }
            val borrows = one.obligation.borrows.filter { it.amountSf.signum() > 0 }.map { borrow ->
                val reserve = reserveOf(borrow.reserve)
                // The rate only grows. A reserve behind the obligation would shrink the debt.
                if (borrow.rate.signum() == 0 || reserve.rate < borrow.rate) throw KaminoLayoutException()
                val base = BigDecimal(borrow.amountSf * reserve.rate).divide(BigDecimal(borrow.rate.shiftLeft(SF_BITS)), SCALE, RoundingMode.UP)
                // klend gives the factor of 100 only to the debt reserve its market names for the group, and that reserve must list the group.
                val elevated = one.obligation.elevationGroup in reserve.elevationGroups &&
                    markets.getValue(one.obligation.market).debtReserves[one.obligation.elevationGroup] == borrow.reserve
                val factor = if (elevated) HUNDRED else reserve.borrowFactorPct.max(HUNDRED)
                owed += value(reserve, base) * BigDecimal(factor)
                val (amount, usd) = figure(reserve, base, quotes)
                Position.Borrowed(one.account, symbolOf(reserve), amount, usd)
            }
            val loan = if (borrows.isEmpty() || !priced || supplied.signum() == 0) {
                null
            } else {
                val market = markets.getValue(one.obligation.market).name.ifEmpty { one.obligation.market.take(4) }
                val number = loans.merge(one.account to market, 1, Int::plus)!!
                // The factor is in percent, so the quotient is too.
                val percent = owed.divide(supplied, SCALE, RoundingMode.UP)
                Position.LoanToValue(one.account, if (number == 1) market else "$market $number", percent)
            }
            deposits + borrows + listOfNotNull(loan)
        }
    }

    private fun figure(reserve: KaminoLayout.Reserve, base: BigDecimal, quotes: Map<AssetId, Price>): Pair<BigDecimal, Double?> {
        val amount = base.movePointLeft(reserve.decimals).stripTrailingZeros()
        return amount to quotes[assetOf(reserve.mint)]?.let { amount.toDouble() * it.usd }
    }

    private fun symbolOf(reserve: KaminoLayout.Reserve): String = reserve.name.ifEmpty { reserve.mint.take(4) }

    private fun assetOf(mint: String): AssetId = if (mint == WRAPPED_SOL) AssetId.Native(SOLANA_MAINNET) else AssetId.Spl(SOLANA_MAINNET, mint)

    /** The prices that need no "as of" mark. A price that cannot be read leaves the dollar value out, and never fails the amounts. */
    private suspend fun quotesOf(assets: Set<AssetId>): Map<AssetId, Price> {
        val quotes = try {
            prices(assets)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyMap()
        }
        return quotes.filterValues { HomeAssets.staleAsOfMs(it, nowMs()) == null }
    }

    private companion object {
        const val WRAPPED_SOL = "So11111111111111111111111111111111111111112"
        const val SF_BITS = 60
        const val SCALE = 18

        /** A reserve that is in use is repriced far more often than this. */
        const val MAX_PRICE_AGE_S = 24 * 60 * 60L
        val HUNDRED: BigInteger = BigInteger.valueOf(100)
    }
}
