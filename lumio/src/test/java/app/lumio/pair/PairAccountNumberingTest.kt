package app.lumio.pair

import app.airvault.chains.algorand.algorandTestnet
import app.airvault.chains.solana.SOLANA_DEVNET
import app.airvault.core.model.ChainId
import app.airvault.core.model.Curve
import app.lensly.app.export.PairingAccount
import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.app.export.accountSteps
import app.lensly.app.export.keyExport
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.solana.SolanaAccount
import com.sparrowwallet.hummingbird.UR
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Lumio's records keep the single-key accounts of one chain family (Ethereum, Solana, Algorand) by position, and read an account's Auto-Name and
 * signing path from that position. A pairing whose accounts of one family are not numbered 0 to n-1 in order is refused, also when they sit on
 * two networks of that family, so the position is always the account index of the key path (#3667).
 */
class PairAccountNumberingTest {

    @Test
    fun solanaAccountsOnTwoClustersAreRefused() {
        val devnet = PairingAccount(
            keyExport(SOLANA_DEVNET, fp, accountSteps(44, 501, 0), Curve.ED25519_SLIP10, SolanaAccount.publicKey(PairFixtures.seed, 0)),
            "Demo 1", null, null,
        )
        val accounts = listOf(PairFixtures.solanaAccount(0, "Demo 1"), PairFixtures.solanaAccount(1, "Demo 2"), devnet)

        assertEquals(OUT_OF_ORDER, refusalOf(PairFixtures.payloadOf(accounts)))
    }

    @Test
    fun algorandAccountsOnTwoNetworksAreRefused() {
        val testnet = PairingAccount(
            keyExport(algorandTestnet, fp, accountSteps(44, 283, 0, 0, 0), Curve.ED25519_BIP32, AlgorandAccount.publicKey(PairFixtures.seed, 0)),
            "Demo 1", null, null,
        )
        val accounts = listOf(PairFixtures.algorandAccount(0, "Demo 1"), PairFixtures.algorandAccount(1, "Demo 2"), testnet)

        assertEquals(OUT_OF_ORDER, refusalOf(PairFixtures.payloadOf(accounts)))
    }

    @Test
    fun ethereumAccountsOnTwoNetworksAreRefused() {
        val sepolia = PairingAccount(
            keyExport(ChainId("eip155:11155111"), fp, accountSteps(44, 60, 0, 0, 0), Curve.SECP256K1, PairFixtures.ethereumKey(PairFixtures.seed, 0)),
            "Demo 1", null, null,
        )
        val accounts = listOf(PairFixtures.ethereumAccount(0, "Demo 1"), PairFixtures.ethereumAccount(1, "Demo 2"), sepolia)

        assertEquals(OUT_OF_ORDER, refusalOf(PairFixtures.payloadOf(accounts)))
    }

    @Test
    fun solanaAccountsOnOneClusterOtherThanMainnetArePaired() {
        val devnet = (0 until 2).map { index ->
            PairingAccount(
                keyExport(SOLANA_DEVNET, fp, accountSteps(44, 501, index), Curve.ED25519_SLIP10, SolanaAccount.publicKey(PairFixtures.seed, index)),
                "Demo ${index + 1}", null, null,
            )
        }

        assertEquals(2, PairImport.of(urOf(PairFixtures.payloadOf(devnet))).accounts.size)
    }

    private val fp = PairFixtures.fingerprint(PairFixtures.seed)

    private fun urOf(payload: PairingPayload): UR = UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null))

    private fun refusalOf(payload: PairingPayload): String? = assertThrows(PairingRefusal::class.java) { PairImport.of(urOf(payload)) }.message

    private companion object {
        const val OUT_OF_ORDER = "The code's accounts on one chain are not numbered 0 to n-1 in order."
    }
}
