package app.lumio.data.tx

import app.lumio.data.ETH
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.algorand.ALGORAND_MAINNET
import java.math.BigInteger
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/** #3659: which transactions are of an unverified token, the test that marks an activity row and a transaction page UNVERIFIED. */
class TxUnverifiedTest {
    private val unlisted = "0x" + "ee".repeat(20)
    private val listed = "0x" + "aa".repeat(20)
    private val added = "0x" + "bb".repeat(20)
    private val spam = TxSpam(isKnownToken = { _, contract -> contract == listed }, isCustomToken = { _, contract -> contract == added })

    private fun tx(contract: String?, network: NetworkId = ETH, direction: TxDirection = TxDirection.IN): LumioTx = LumioTx(
        id = "tx-$contract",
        network = network,
        account = "0x" + "ab".repeat(20),
        hash = "0x" + "1a".repeat(32),
        timestampMs = 0L,
        asset = TxAsset(contract, "TKN", "Token", 18),
        amount = BigInteger.TEN,
        direction = direction,
        fee = null,
        counterparty = "0x" + "cd".repeat(20),
        status = TxStatus.CONFIRMED,
        confirmations = 100L,
        inputData = null,
        memo = null,
    )

    @Test
    fun anUnlistedEvmTokenIsUnverifiedReceivedOrSentOnMainnetAndTestnet() {
        assertTrue(spam.isUnverified(tx(unlisted)))
        assertTrue(spam.isUnverified(tx(unlisted, direction = TxDirection.OUT)))
        assertTrue(spam.isUnverified(tx(unlisted, network = NetworkId(Networks.evm(11155111), testnet = true))))
    }

    @Test
    fun aListedAnAddedANativeAndAnAlgorandAssetAreNotUnverified() {
        assertFalse(spam.isUnverified(tx(listed)))
        assertFalse(spam.isUnverified(tx(added)))
        assertFalse(spam.isUnverified(tx(null)))
        assertFalse(spam.isUnverified(tx("31566704", network = ALGORAND_MAINNET)))
    }
}
