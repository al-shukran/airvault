package app.lumio.market.positions.lending

import app.lumio.data.asset.AssetId
import app.lumio.data.price.Price
import app.lumio.evm.ContractReads
import app.lumio.evm.EvmSettings
import app.lumio.market.positions.PositionAccount
import app.lumio.tokens.Abi
import app.lumio.tokens.AbiException
import java.math.BigInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * Aave's lending pools on Ethereum: V2 (main, AMM and Arc), the four V3 markets and the V4 spokes.
 *
 * Addresses are those of github.com/bgd-labs/aave-address-book at commit c0c9dade: `AaveV2Ethereum*.sol`, `AaveV3Ethereum*.sol`,
 * `AaveV4Ethereum.sol` and `AaveV4EthereumSentoraCurated.sol`. A market or spoke deployed later is not read until it is listed here.
 */
class AaveReader(reads: ContractReads, settings: () -> EvmSettings, prices: suspend (Set<AssetId>) -> Map<AssetId, Price>) :
    LendingReader(reads, settings, prices) {
    override val app = "Aave"

    override suspend fun holdings(accounts: List<PositionAccount>): List<Holding> = coroutineScope {
        val pools = async { poolHoldings(accounts, MARKETS) }
        val spokes = async { spokeHoldings(accounts, SPOKES) }
        pools.await() + spokes.await()
    }

    private companion object {
        val MARKETS = listOf(
            // V3: core, Lido, EtherFi, Horizon.
            PoolMarket.V3("V3 Core", "0x87870Bca3F3fD6335C3F4ce8392D69350B4fA4E2", "0x2f39d218133AFaB8F2B819B1066c7E434Ad94E9e"),
            PoolMarket.V3("V3 Lido", "0x4e033931ad43597d96D6bcc25c280717730B58B1", "0xcfBf336fe147D643B9Cb705648500e101504B16d"),
            PoolMarket.V3("V3 EtherFi", "0x0AA97c284e98396202b6A04024F5E2c65026F3c0", "0xeBa440B438Ad808101d1c451C1C5322c90BEFCdA"),
            PoolMarket.V3("V3 Horizon", "0xAe05Cd22df81871bc7cC2a04BeCfb516bFe332C8", "0x5D39E06b825C1F2B80bf2756a73e28eFAA128ba0"),
            // V2: main, AMM, Arc. Their data providers do not change.
            PoolMarket.V2("V2", "0x7d2768dE32b0b80b7a3454c06BdAc94A69DDc7A9", "0x057835Ad21a177dbdd3090bB1CAE03EaCF78Fc6d"),
            PoolMarket.V2("V2 AMM", "0x7937D4799803FbBe595ed57278Bc4cA21f3bFfCB", "0xc443AD9DDE3cecfB9dfC5736578f447aFE3590ba"),
            PoolMarket.V2("V2 Arc", "0x37D7306019a38Af123e4b245Eb6C28AF552e0bB0", "0x71B53fC437cCD988b1b89B1D4605c3c3d0C810ea"),
        )

        val SPOKES = mapOf(
        "0x973a023A77420ba610f06b3858aD991Df6d85A08" to "V4 Bluechip",
        "0x58131E79531caB1d52301228d1f7b842F26B9649" to "V4 Ethena Correlated",
        "0xba1B3D55D249692b669A164024A838309B7508AF" to "V4 Ethena Ecosystem",
        "0xD8B93635b8C6d0fF98CbE90b5988E3F2d1Cd9da1" to "V4 Forex",
        "0x65407b940966954b23dfA3caA5C0702bB42984DC" to "V4 Gold",
        "0x7EC68b5695e803e98a21a9A05d744F28b0a7753D" to "V4 Lombard BTC",
        "0x94e7A5dCbE816e498b89aB752661904E2F56c485" to "V4 Main",
        "0xAD75cE6354f87F3135cE10621d385d8D1e2562C2" to "V4 PAXG Gold",
        "0x956d8e0A89cfa3744428C4641b5a53B56167a7f9" to "V4 USDG Pendle",
        "0xbF10BDfE177dE0336aFD7fcCF80A904E15386219" to "V4 EtherFi",
        "0x3131FE68C4722e726fe6B2819ED68e514395B9a4" to "V4 Kelp",
        "0xe1900480ac69f0B296841Cd01cC37546d92F35Cd" to "V4 Lido",
        "0x115aF1C2db26cD8ECa3f29055E4E424AF4edF616" to "V4 PAXG Paxos",
        "0x774b9655413c34809c1f1b16b654465A89EBE989" to "V4 USDG Maple",
        "0x9EbF0C19BF7dFE859820Cc09E846114b53814e52" to "V4 Sentora RLUSD Yield",
        "0xbb97b61Ad6747D337E5805F2d159d275BB1f0828" to "V4 Sentora OUSD Yield",
        "0xA37e7cdC557f3C7f745FB3F337b6439979662c46" to "V4 Sentora Bluechip",
        )
    }
}

/**
 * SparkLend, an Aave V3 pool, and Spark's Savings V2 vaults, whose share token is the position. Addresses are those of
 * github.com/sparkdotfi/spark-address-registry at commit 494f592c, `src/SparkLend.sol` and `src/Ethereum.sol`.
 */
class SparkReader(reads: ContractReads, settings: () -> EvmSettings, prices: suspend (Set<AssetId>) -> Map<AssetId, Price>) :
    LendingReader(reads, settings, prices) {
    override val app = "Spark"

    override suspend fun holdings(accounts: List<PositionAccount>): List<Holding> =
        poolHoldings(accounts, listOf(MARKET)) + savings(accounts, VAULTS)

    private companion object {
        val MARKET = PoolMarket.V3("SparkLend", "0xC13e21B648A5Ee794902342038FF3aDAB66BE987", "0x02C3eA4e34C0cBd694D2adFa2c690EECbC1793eE")
        val VAULTS = listOf(
            "0xfE6eb3b609a7C8352A241f7F3A21CEA4e9209B8f", // spETH
            "0x80128DbB9f07b93DDE62A6daeadb69ED14a7D354", // spPYUSD
            "0x28B3a8fb53B741A8Fd78c0fb9A6B2393d896a43d", // spUSDC
            "0xe2e7a17dFf93280dec073C995595155283e3C372", // spUSDT
        )
    }
}

/** A pool with a data provider that answers an account's balance of each reserve: Aave V2 and V3, and SparkLend. */
private sealed class PoolMarket(val name: String, val pool: String) {
    /** A V3 market: its addresses provider names the data provider in use, which an upgrade replaces. */
    class V3(name: String, pool: String, val addressesProvider: String) : PoolMarket(name, pool)

    class V2(name: String, pool: String, val dataProvider: String) : PoolMarket(name, pool)
}

private const val RESERVES_LIST = "0xd1946dbc" // getReservesList()
private const val POOL_DATA_PROVIDER = "0xe860accb" // getPoolDataProvider()
private const val USER_RESERVE_DATA = "0x28dd2d01" // getUserReserveData(address asset, address user)
private const val USER_ACCOUNT_DATA = "0xbf92857c" // getUserAccountData(address user)

private suspend fun LendingReader.poolHoldings(accounts: List<PositionAccount>, markets: List<PoolMarket>): List<LendingReader.Holding> {
    val setup = batch(
        markets.flatMap { market ->
            listOfNotNull(
                LendingReader.Call(market.pool, RESERVES_LIST, words = 0),
                (market as? PoolMarket.V3)?.let { LendingReader.Call(it.addressesProvider, POOL_DATA_PROVIDER, words = 1) },
            )
        },
    ).iterator()
    val listed = markets.map { market ->
        val reserves = addressList(setup.next())
        if (reserves.isEmpty()) throw AbiException("A lending pool lists no reserve.")
        val data = when (market) {
            is PoolMarket.V3 -> setup.next().addressAt(0)
            is PoolMarket.V2 -> market.dataProvider
        }
        Triple(market, data, reserves)
    }

    val calls = accounts.flatMap { account ->
        val user = Abi.addressWord(account.address)
        listed.flatMap { (market, data, reserves) ->
            listOf(LendingReader.Call(market.pool, callData(USER_ACCOUNT_DATA, user), words = 6)) +
                reserves.map { LendingReader.Call(data, callData(USER_RESERVE_DATA, Abi.addressWord(it), user), words = 9) }
        }
    }
    val answers = batch(calls).iterator()
    return accounts.flatMap { account ->
        listed.flatMap { (market, _, reserves) ->
            val totals = answers.next()
            val balances = reserves.flatMap { asset ->
                // currentATokenBalance, currentStableDebt, currentVariableDebt, and six words Lumio does not use.
                val reply = answers.next()
                listOf(
                    LendingReader.Holding.Amount(account, LendingReader.Kind.SUPPLIED, asset, reply.uintAt(0)),
                    LendingReader.Holding.Amount(account, LendingReader.Kind.BORROWED, asset, reply.uintAt(1) + reply.uintAt(2)),
                )
            }
            // totalCollateralBase, totalDebtBase, ..., healthFactor.
            loan(account, market.name, balances, totals.uintAt(0), totals.uintAt(1), healthFactor = totals.uintAt(5))
        }
    }
}

private const val RESERVE_COUNT = "0x99806546" // getReserveCount()
private const val RESERVE = "0x77778db3" // getReserve(uint256 reserveId)
private const val USER_SUPPLIED = "0xf1568a89" // getUserSuppliedAssets(uint256 reserveId, address user)
private const val USER_DEBT = "0x9b7172a6" // getUserTotalDebt(uint256 reserveId, address user)

/** A V4 spoke holds its reserves itself (github.com/aave/aave-v4, `src/spoke/interfaces/ISpoke.sol`). */
private suspend fun LendingReader.spokeHoldings(accounts: List<PositionAccount>, names: Map<String, String>): List<LendingReader.Holding> {
    val spokes = names.keys.toList()
    val counts = batch(spokes.map { LendingReader.Call(it, RESERVE_COUNT, words = 1) }).map { answer ->
        val count = answer.uintAt(0)
        if (count > BigInteger.valueOf(MAX_RESERVES)) throw AbiException("A spoke lists too many reserves.")
        count.toInt()
    }
    val reserves = spokes.zip(counts).flatMap { (spoke, count) -> (0 until count).map { spoke to Abi.word(it) } }
    // Reserve: underlying, hub, assetId, decimals, collateralRisk, flags, dynamicConfigKey.
    val underlying = reserves.zip(batch(reserves.map { (spoke, id) -> LendingReader.Call(spoke, callData(RESERVE, id), words = 7) }))
        .map { (reserve, answer) -> Triple(reserve.first, reserve.second, answer.addressAt(0)) }
        .groupBy { it.first }

    val calls = accounts.flatMap { account ->
        val user = Abi.addressWord(account.address)
        spokes.flatMap { spoke ->
            listOf(LendingReader.Call(spoke, callData(USER_ACCOUNT_DATA, user), words = 7)) +
                underlying[spoke].orEmpty().flatMap { (_, id, _) ->
                    listOf(
                        LendingReader.Call(spoke, callData(USER_SUPPLIED, id, user), words = 1),
                        LendingReader.Call(spoke, callData(USER_DEBT, id, user), words = 1),
                    )
                }
        }
    }
    val answers = batch(calls).iterator()
    return accounts.flatMap { account ->
        spokes.flatMap { spoke ->
            // riskPremium, avgCollateralFactor, healthFactor, totalCollateralValue, totalDebtValueRay, activeCollateralCount, borrowCount.
            val totals = answers.next()
            val balances = underlying[spoke].orEmpty().flatMap { (_, _, asset) ->
                listOf(
                    LendingReader.Holding.Amount(account, LendingReader.Kind.SUPPLIED, asset, answers.next().uintAt(0)),
                    LendingReader.Holding.Amount(account, LendingReader.Kind.BORROWED, asset, answers.next().uintAt(0)),
                )
            }
            // The spoke counts each reserve with a debt, and each supply in use as collateral, so a reserve missed beside another one shows.
            val supplies = balances.count { it.kind == LendingReader.Kind.SUPPLIED && it.units.signum() > 0 }
            val debts = balances.count { it.kind == LendingReader.Kind.BORROWED && it.units.signum() > 0 }
            if (totals.uintAt(5) > supplies.toBigInteger() || totals.uintAt(6) != debts.toBigInteger()) {
                throw AbiException("A spoke's counts do not match its balances.")
            }
            loan(account, names.getValue(spoke), balances, totals.uintAt(3), totals.uintAt(4), healthFactor = totals.uintAt(2))
        }
    }
}

private const val MAX_RESERVES = 512L

/**
 * The holdings of one account in one market, with its health factor while it owes. The market's own totals must agree: collateral with no supply
 * balance, or debt with no debt balance, means that a reserve was missed.
 */
private fun loan(
    account: PositionAccount,
    market: String,
    balances: List<LendingReader.Holding.Amount>,
    collateral: BigInteger,
    debt: BigInteger,
    healthFactor: BigInteger,
): List<LendingReader.Holding> {
    val held = balances.filter { it.units.signum() > 0 }
    val owes = held.any { it.kind == LendingReader.Kind.BORROWED }
    val supplies = held.any { it.kind == LendingReader.Kind.SUPPLIED }
    if ((debt.signum() > 0 && !owes) || (collateral.signum() > 0 && !supplies)) {
        throw AbiException("A market's totals do not match its balances.")
    }
    // With a debt total of 0 the health factor is the largest number, not a figure.
    return if (owes && debt.signum() > 0) held + LendingReader.Holding.Health(account, market, healthFactor) else held
}
