package app.lumio.market.positions.lending

import app.lumio.data.asset.AssetId
import app.lumio.data.price.Price
import app.lumio.evm.ContractReads
import app.lumio.evm.EvmSettings
import app.lumio.market.positions.PositionAccount

/**
 * Sky's savings tokens on Ethereum: sUSDS, and sDAI from before Maker took the name Sky. sUSDS is `SUSDS` of chainlog.skyeco.com; both are listed
 * in github.com/sparkdotfi/spark-address-registry at commit 494f592c, `src/Ethereum.sol`.
 */
class SkyReader(reads: ContractReads, settings: () -> EvmSettings, prices: suspend (Set<AssetId>) -> Map<AssetId, Price>) :
    LendingReader(reads, settings, prices) {
    override val app = "Sky"

    override suspend fun holdings(accounts: List<PositionAccount>): List<Holding> = savings(accounts, TOKENS)

    private companion object {
        val TOKENS = listOf(
            "0xa3931d71877C0E7a3148CB7Eb4463524FEc27fbD", // sUSDS
            "0x83F20F44975D03b1b09e64809B757c47f942BEeA", // sDAI
        )
    }
}
