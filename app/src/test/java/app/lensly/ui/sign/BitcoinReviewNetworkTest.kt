package app.lensly.ui.sign

import app.airvault.chains.bitcoin.bitcoinManifest
import app.airvault.chains.bitcoin.signer.InputVerificationPolicy
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.wallet.Mnemonic
import org.junit.Assert.assertEquals
import org.junit.Test

/** A mainnet review goes through bitcoinReviewOf, so the network and chain it shows are the ones the screens name (#2160). */
class BitcoinReviewNetworkTest {
    private val seed = Mnemonic.toSeed(List(23) { "abandon" } + "art")

    @Test
    fun aMainnetReviewNamesItsNetworkAndChainAsTheScreensDo() {
        val account = BtcAccount.fromSeed(seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT)
        val spend = BtcFixtures.Spend(BtcFixtures.funding(account, 0, 0, 100_000L), account, 0, 0)
        val psbt = BtcFixtures.psbt(listOf(spend), BtcFixtures.paying(account, paid = 30_000L, change = 60_000L), withPreviousTransaction = false)
        val review = BtcFixtures.signerOf(account, seed, InputVerificationPolicy.SEGWIT_WITNESS_UTXO_WITH_WARNING).review(psbt)

        val core = bitcoinReviewOf(review, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, SAMPLE_SIGNER.address)

        assertEquals("Bitcoin Mainnet", core.network.name)
        assertEquals(false, core.network.testnet)
        assertEquals(bitcoinManifest.networks.single { !it.testnet }.chainId, core.chain)
    }
}
