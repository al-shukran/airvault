package app.lumio.data.price

import app.lumio.data.asset.AssetId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DayChartKeyOfTest {
    private val ethereum = NetworkId(Networks.evm(1), testnet = false)
    private val contract = "0x" + "a".repeat(40)

    @Test
    fun anAssetWithAPriceSourceKeysItsDayChartAfterItsPriceKey() {
        val asset = AssetId.Native(ethereum)
        assertEquals("day-chart:" + priceKeyOf(asset), dayChartKeyOf(asset))
    }

    @Test
    fun aNativeCoinKeysItsDayChartByItsCoin() {
        assertEquals("day-chart:native-price:ethereum", dayChartKeyOf(AssetId.Native(ethereum)))
    }

    @Test
    fun aTokenKeysItsDayChartByItsChainPrefixAndContract() {
        assertEquals("day-chart:token-price:ethereum:$contract", dayChartKeyOf(AssetId.Erc20(ethereum, contract)))
    }

    @Test
    fun anAssetWithNoPriceSourceHasNoDayChartKey() {
        assertNull(dayChartKeyOf(AssetId.Native(NetworkId(Networks.evm(1), testnet = true))))
    }
}
