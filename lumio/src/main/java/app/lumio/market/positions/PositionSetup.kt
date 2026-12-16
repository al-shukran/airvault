package app.lumio.market.positions

import app.lensly.app.autoAccountName
import app.lensly.core.vault.VaultSession
import app.airvault.chains.solana.wallet.SolanaWallet
import app.lumio.LumioApp
import app.lumio.data.asset.AssetId
import app.lumio.data.net.Networks
import app.lumio.data.price.Price
import app.lumio.data.provider.SplBalance
import app.lumio.data.sched.Priority
import app.lumio.data.provider.SplTokenBalances
import app.lumio.data.provider.solana.SOLANA_MAINNET
import app.lumio.evm.EvmSettingsStore
import app.lumio.market.positions.lending.AaveReader
import app.lumio.market.positions.lending.CompoundReader
import app.lumio.market.positions.lending.KaminoReader
import app.lumio.market.positions.lending.SkyReader
import app.lumio.market.positions.lending.SparkReader
import app.lumio.market.positions.perps.perpsReaders
import app.lumio.market.positions.tokens.TokenPositions
import app.lumio.pair.PairedWallet
import app.lumio.portfolio.ChainFamily

/**
 * Every position reader of [session]. Each reads mainnet. With the marketplace off there is no reader, so no address leaves the phone for a
 * position.
 */
fun positionReaders(app: LumioApp, session: VaultSession, marketplaceOn: Boolean): List<PositionReader> {
    if (!marketplaceOn) return emptyList()
    val reads = app.evmReadsFor(session)
    val settings = { EvmSettingsStore.read(session) }
    val prices: suspend (Collection<AssetId>) -> Map<AssetId, Price> = { app.prices.assetPrices(it) }
    val solana: suspend (String) -> List<SplBalance> = { owner ->
        app.nativeSchedulerFor(session).run(SplTokenBalances(SOLANA_MAINNET, owner), Priority.VISIBLE)
    }
    val kamino = KaminoReader(
        { app.nativeSchedulerFor(session).run(it, Priority.VISIBLE) },
        { app.nativeSchedulerFor(session).run(it, Priority.VISIBLE) },
        { prices(it) },
    )
    return perpsReaders(true, app.rpcHttp.client, reads, settings) +
        TokenPositions.readers(reads, settings, solana, prices) +
        listOf(AaveReader(reads, settings, prices), CompoundReader(reads, settings, prices), SkyReader(reads, settings, prices), SparkReader(reads, settings, prices), kamino)
}

/**
 * All accounts of [wallet] that positions are read for: every paired Ethereum and Solana account, so that "No position found" is not said while an
 * account the wallet does not list on screen was never asked.
 */
fun positionAccounts(wallet: PairedWallet): Map<ChainFamily, List<PositionAccount>> = mapOf(
    ChainFamily.EVM to wallet.evmAccounts.map { PositionAccount(it.name ?: autoAccountName(wallet.autoNameBase, it.index), it.address) },
    ChainFamily.SOL to wallet.solana.mapIndexed { index, key ->
        PositionAccount(
            wallet.solanaNameAt(index) ?: autoAccountName(wallet.autoNameBase, index),
            SolanaWallet.addresses.fromPublicKey(Networks.SOL_MAINNET, key),
        )
    },
)
