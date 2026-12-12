package app.lumio.home

import app.lensly.core.btc.BtcNetwork
import app.lumio.btc.BtcRow
import app.lumio.btc.networkId
import app.lumio.btc.sumSats
import app.lumio.chains.CachedNativeBalance
import app.lumio.chains.NativeBalances
import app.lumio.chains.NativeCoin
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.evm.EvmChain
import app.lumio.evm.Holding
import app.lumio.pair.PairedWallet
import java.math.BigDecimal
import java.math.BigInteger

/**
 * The native balances that Home lists, built from the reads the vault holds. They are not read from the network here, so a read that the vault does
 * not hold is not an asset.
 */
object HomeBalances {
    /**
     * The native coin of each chain in [chains] that has a read in [holdings], summed over the wallets and their addresses. A chain with no read has no
     * asset, since its balance is not known yet, so it is never shown as zero.
     */
    fun evm(chains: List<EvmChain>, holdings: List<Holding>): List<NativeAsset> = chains.mapNotNull { chain ->
        val reads = holdings.filter { it.chain.chainId == chain.chainId }
        if (reads.isEmpty()) return@mapNotNull null
        val wei = reads.fold(BigInteger.ZERO) { sum, holding -> sum + holding.wei }
        val network = NetworkId(Networks.evm(chain.chainId), chain.testnet)
        NativeAsset(
            id = NativeAsset.idOf(network),
            symbol = chain.symbol,
            name = chain.name,
            network = network,
            balance = BigDecimal(wei).movePointLeft(chain.decimals),
        )
    }

    /**
     * The Bitcoin coin of each network that has a scan in [rows]. Its balance is the confirmed balance of the scanned accounts, the figure the Bitcoin
     * pages show first. The pending amounts stay on those pages. A network whose accounts add up past the coin supply has no asset, as before a
     * first scan: such a total is no amount, though each account, listed on its own, keeps its balance. A network with an account that has no scan yet,
     * or whose last scan failed part way, is [NativeAsset.incomplete], since its total may be less than the coins held.
     */
    fun bitcoin(rows: List<BtcRow>): List<NativeAsset> = rows
        .groupBy { it.ref.account.network }
        .entries
        .filter { (_, accounts) -> accounts.any { it.snapshot != null } }
        .sortedBy { it.key.ordinal }
        .mapNotNull { (network, accounts) ->
            val sats = sumSats(accounts.mapNotNull { row -> row.snapshot?.confirmedSats }) ?: return@mapNotNull null
            val id = network.networkId()
            NativeAsset(
                id = NativeAsset.idOf(id),
                symbol = "BTC",
                name = if (network == BtcNetwork.TESTNET4) "Bitcoin Testnet4" else "Bitcoin",
                network = id,
                balance = BigDecimal.valueOf(sats).movePointLeft(BTC_DECIMALS),
                incomplete = accounts.any { it.snapshot == null || !it.snapshot.complete },
            )
        }

    /**
     * The Algorand and Solana coin of each of [coins] that has a read in [cache] for an address of [wallets], summed over the wallets and their addresses. A
     * coin with no read is not an asset, so it is never shown as zero.
     */
    fun nativeCoins(wallets: List<PairedWallet>, cache: List<CachedNativeBalance>, coins: List<NativeCoin>): List<NativeAsset> {
        val byKey = cache.associateBy { it.key }
        return coins.mapNotNull { coin ->
            nativeCoin(
                coin,
                wallets.flatMap { wallet ->
                    NativeBalances.addresses(wallet, coin.network).mapNotNull { address -> byKey[Triple(wallet.id, coin.network, address)] }
                },
            )
        }
    }

    /** [coin] with the sum of [reads], its kept reads, or null when there is none, so a coin with no read is never shown as zero. */
    fun nativeCoin(coin: NativeCoin, reads: List<CachedNativeBalance>): NativeAsset? {
        if (reads.isEmpty()) return null
        val base = reads.fold(BigInteger.ZERO) { sum, read -> sum + BigInteger(read.amount) }
        return NativeAsset(
            id = NativeAsset.idOf(coin.network),
            symbol = coin.symbol,
            name = coin.name,
            network = coin.network,
            balance = BigDecimal(base).movePointLeft(coin.decimals),
        )
    }

    private const val BTC_DECIMALS = 8
}
