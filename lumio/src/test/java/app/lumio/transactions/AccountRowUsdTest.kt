package app.lumio.transactions

import app.lumio.data.asset.AssetId
import app.lumio.data.net.NetworkId
import app.lumio.data.price.Price
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.tx.ALGO_ASSET
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.evm.EvmChain
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The dollar value of an account row (#2802): a mainnet Algorand row that moved a priced coin has one; testnet, other chains and opt-ins have none. */
class AccountRowUsdTest {
    private val usdc = TxAsset(contract = "31566704", symbol = "USDC", name = "USDC", decimals = 6)
    private val prices = mapOf(
        AssetId.Native(ALGORAND_MAINNET) to price(0.185),
        AssetId.token(ALGORAND_MAINNET, "31566704") to price(1.0),
        AssetId.Native(ALGORAND_TESTNET) to price(0.185),
    )

    private fun price(usd: Double) = Price(usd = usd, change24hPct = null, asOfMs = 0L, stale = true)

    private fun tx(amount: String, asset: TxAsset = ALGO_ASSET, network: NetworkId = ALGORAND_MAINNET, direction: TxDirection = TxDirection.OUT) = LumioTx(
        id = "r", network = network, account = "ME", hash = "H", timestampMs = 0L, asset = asset, amount = BigInteger(amount), direction = direction,
        fee = BigInteger.valueOf(1000L), counterparty = null, status = TxStatus.CONFIRMED, confirmations = 1L, inputData = null, memo = null,
    )

    @Test
    fun aMainnetAlgoRowIsItsCoinsTimesThePrice() {
        assertEquals(46.25, accountRowUsd(tx("250000000"), prices)!!, 1e-9)
    }

    @Test
    fun aMainnetAssetRowIsPricedByItsAssetIdAndDecimals() {
        assertEquals(18_250.75, accountRowUsd(tx("18250750000", asset = usdc, direction = TxDirection.IN), prices)!!, 1e-9)
    }

    @Test
    fun aTestnetRowHasNoValue() {
        assertNull(accountRowUsd(tx("250000000", network = ALGORAND_TESTNET), prices))
    }

    @Test
    fun anOptInMovedNothingAndHasNoValue() {
        assertNull(accountRowUsd(tx("0", asset = usdc, direction = TxDirection.SELF), prices))
    }

    @Test
    fun anUnpricedAssetHasNoValue() {
        assertNull(accountRowUsd(tx("5", asset = usdc.copy(contract = "2200000001")), prices))
    }

    @Test
    fun anotherChainsRowHasNoValue() {
        val ethereum = evmNetwork(EvmChain(1L, "Ethereum", "ETH", 18, false, null))
        val eth = TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18)
        assertNull(accountRowUsd(tx("1000000000000000000", asset = eth, network = ethereum), prices + (AssetId.Native(ethereum) to price(3000.0))))
    }
}
