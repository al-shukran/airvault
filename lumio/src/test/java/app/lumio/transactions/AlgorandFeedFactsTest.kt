package app.lumio.transactions

import app.lumio.data.asset.AssetId
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import app.lumio.data.provider.algorand.ALGORAND_TESTNET
import app.lumio.data.tx.ALGO_ASSET
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.data.tx.TxStore
import app.lumio.data.tx.algorandAssetOf
import app.lumio.data.provider.AsaInfo
import java.math.BigInteger
import kotlin.test.assertEquals
import org.junit.Test

/** The facts the store and the feed take from an Algorand network: its chain's name, its fee's decimals, its finality and its prices' keys. */
class AlgorandFeedFactsTest {
    @Test
    fun theFeedNamesTheAlgorandNetworks() {
        assertEquals("Algorand", chainLabel(ALGORAND_MAINNET, emptyMap()))
        assertEquals("Algorand Testnet", chainLabel(ALGORAND_TESTNET, emptyMap()))
    }

    @Test
    fun anAlgorandFeeHasSixDecimalsAndARowIsFinalInItsRound() {
        assertEquals(6, TxStore.feeDecimals(ALGORAND_MAINNET))
        assertEquals(1L, TxStore.finalityOf(ALGORAND_MAINNET))
    }

    @Test
    fun anAssetRowIsPricedByItsAssetIdAndAnAlgoRowByTheNetwork() {
        val row = LumioTx(
            id = "x", network = ALGORAND_MAINNET, account = "A", hash = "h", timestampMs = 0L, asset = algorandAssetOf(31566704UL, AsaInfo(6, "USDC", "USDC")),
            amount = BigInteger.ONE, direction = TxDirection.IN, fee = null, counterparty = null, status = TxStatus.CONFIRMED, confirmations = 1L,
            inputData = null, memo = null,
        )
        assertEquals(AssetId.Asa(ALGORAND_MAINNET, 31566704UL), assetIdOf(row))
        assertEquals(AssetId.Native(ALGORAND_MAINNET), assetIdOf(row.copy(asset = ALGO_ASSET)))
    }
}
