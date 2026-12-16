package app.lumio.market.positions.lending

import app.lumio.data.asset.AssetId
import app.lumio.data.price.Price
import app.lumio.evm.ContractReads
import app.lumio.evm.EvmSettings
import app.lumio.market.positions.PositionAccount
import app.lumio.tokens.Abi
import app.lumio.tokens.AbiException
import java.math.BigInteger

/**
 * Compound on Ethereum: the V3 (Comet) markets and the V2 cToken markets.
 *
 * The V3 markets are those of github.com/compound-finance/comet at commit f766f515, `deployments/mainnet/<market>/roots.json`; a later market is
 * not read until it is listed here. The V2 Comptroller and cETH are those of github.com/compound-finance/compound-protocol at commit a3214f67,
 * `networks/mainnet.json`; the Comptroller names its markets on each read.
 */
class CompoundReader(reads: ContractReads, settings: () -> EvmSettings, prices: suspend (Set<AssetId>) -> Map<AssetId, Price>) :
    LendingReader(reads, settings, prices) {
    override val app = "Compound"

    override suspend fun holdings(accounts: List<PositionAccount>): List<Holding> = comet(accounts) + cTokens(accounts)

    /** A V3 market lends one base token against collateral tokens. Collateral is a supply too. */
    private suspend fun comet(accounts: List<PositionAccount>): List<Holding> {
        val setup = batch(COMETS.flatMap { listOf(Call(it, BASE_TOKEN, words = 1), Call(it, NUM_ASSETS, words = 1)) })
        val markets = COMETS.mapIndexed { i, comet ->
            val count = setup[2 * i + 1].uintAt(0)
            if (count > BigInteger.valueOf(MAX_COLLATERALS)) throw AbiException("A market lists too many collaterals.")
            Triple(comet, setup[2 * i].addressAt(0), count.toInt())
        }
        // AssetInfo: offset, asset, priceFeed, scale and four factors.
        val infos = batch(markets.flatMap { (comet, _, count) -> (0 until count).map { Call(comet, callData(ASSET_INFO, Abi.word(it)), words = 8) } }).iterator()
        val collaterals = markets.map { (_, _, count) -> (0 until count).map { infos.next().addressAt(1) } }

        val calls = accounts.flatMap { account ->
            val user = Abi.addressWord(account.address)
            markets.flatMapIndexed { i, (comet, _, _) ->
                listOf(Call(comet, callData(BALANCE, user), words = 1), Call(comet, callData(BORROW_BALANCE, user), words = 1)) +
                    collaterals[i].map { Call(comet, callData(USER_COLLATERAL, user, Abi.addressWord(it)), words = 2) }
            }
        }
        val answers = batch(calls).iterator()
        return accounts.flatMap { account ->
            markets.flatMapIndexed { i, (_, base, _) ->
                listOf(
                    Holding.Amount(account, Kind.SUPPLIED, base, answers.next().uintAt(0)),
                    Holding.Amount(account, Kind.BORROWED, base, answers.next().uintAt(0)),
                ) + collaterals[i].map { Holding.Amount(account, Kind.SUPPLIED, it, answers.next().uintAt(0)) }
            }
        }.filter { it.units.signum() > 0 }
    }

    /** A V2 market is a cToken. Both balances are asked in the underlying token, with interest up to the block that answers. */
    private suspend fun cTokens(accounts: List<PositionAccount>): List<Holding> {
        val markets = addressList(batch(listOf(Call(COMPTROLLER, ALL_MARKETS, words = 0))).single())
        if (markets.isEmpty()) throw AbiException("The Comptroller lists no market.")
        // cETH holds ETH itself and has no underlying().
        val tokens = markets.filterNot { it.equals(CETH, ignoreCase = true) }
        val underlying = tokens.zip(batch(tokens.map { Call(it, UNDERLYING, words = 1) })).associate { (market, answer) -> market to answer.addressAt(0) }

        val calls = accounts.flatMap { account ->
            val user = Abi.addressWord(account.address)
            markets.flatMap { listOf(Call(it, callData(BALANCE_UNDERLYING, user), words = 1), Call(it, callData(BORROW_CURRENT, user), words = 1)) }
        }
        val answers = batch(calls).iterator()
        return accounts.flatMap { account ->
            markets.flatMap { market ->
                listOf(
                    Holding.Amount(account, Kind.SUPPLIED, underlying[market], answers.next().uintAt(0)),
                    Holding.Amount(account, Kind.BORROWED, underlying[market], answers.next().uintAt(0)),
                )
            }
        }.filter { it.units.signum() > 0 }
    }

    private companion object {
        val COMETS = listOf(
            "0xc3d688B66703497DAA19211EEdff47f25384cdc3", // USDC
            "0x5D409e56D886231aDAf00c8775665AD0f9897b56", // USDS
            "0x3Afdc9BCA9213A35503b077a6072F3D0d5AB0840", // USDT
            "0xe85Dc543813B8c2CFEaAc371517b925a166a9293", // WBTC
            "0xA17581A9E3356d9A858b789D68B4d866e593aE94", // WETH
            "0x3D0bb1ccaB520A66e607822fC55BC921738fAFE3", // wstETH
        )
        const val COMPTROLLER = "0x3d9819210A31b4961b30EF54bE2aeD79B9c9Cd3B"
        const val CETH = "0x4Ddc2D193948926D02f9B1fE9e1daa0718270ED5"
        const val MAX_COLLATERALS = 64L

        const val BASE_TOKEN = "0xc55dae63" // baseToken()
        const val NUM_ASSETS = "0xa46fe83b" // numAssets()
        const val ASSET_INFO = "0xc8c7fe6b" // getAssetInfo(uint8 i)
        const val BALANCE = "0x70a08231" // balanceOf(address account)
        const val BORROW_BALANCE = "0x374c49b4" // borrowBalanceOf(address account)
        const val USER_COLLATERAL = "0x2b92a07d" // userCollateral(address account, address asset)
        const val ALL_MARKETS = "0xb0772d0b" // getAllMarkets()
        const val UNDERLYING = "0x6f307dc3" // underlying()
        const val BALANCE_UNDERLYING = "0x3af9e669" // balanceOfUnderlying(address owner)
        const val BORROW_CURRENT = "0x17bfdfbc" // borrowBalanceCurrent(address account)
    }
}
