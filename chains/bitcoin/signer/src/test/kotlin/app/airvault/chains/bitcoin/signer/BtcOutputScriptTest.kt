package app.airvault.chains.bitcoin.signer

import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.Chain
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.Test

/** An output script shows an address only when that address encodes back to exactly the script's bytes. */
class BtcOutputScriptTest {
    private val mainnet = Chain.Mainnet.chainHash

    private fun outputOf(hex: String): BtcOutputScript = BtcOutputScript.of(ByteVector.fromHex(hex), mainnet)

    private fun assertPaid(hex: String, address: String) {
        val output = assertIs<BtcOutputScript.Paid>(outputOf(hex), hex)
        assertEquals(address, output.address)
        assertEquals(ByteVector.fromHex(hex), output.script)
    }

    private fun assertRaw(hex: String) {
        assertEquals(BtcOutputScript.Raw(ByteVector.fromHex(hex)), outputOf(hex))
    }

    @Test
    fun aStandardScriptShowsTheAddressItPays() {
        assertPaid("0014751e76e8199196d454941c45d1b3a323f1433bd6", "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4")
        assertPaid("76a914751e76e8199196d454941c45d1b3a323f1433bd688ac", "1BgGZ9tcN4rm9KBzDn7KprQz87SZ26SAMH")
        assertPaid(
            "5120" + "79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798",
            "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0",
        )
        assertPaid("a914" + "751e76e8199196d454941c45d1b3a323f1433bd6" + "87", "3CNHUhP3uyB9EUtRLsmvFUmvGdjGdkTxJw")
        assertPaid(
            "0020" + "1863143c14c5166804bd19203356da136c985678cd4d27a1b8c6329604903262",
            "bc1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3qccfmv3",
        )
    }

    @Test
    fun aScriptWithAPushEncodedLongerThanItNeedsToBeIsShownAsItself() {
        assertRaw("004c14751e76e8199196d454941c45d1b3a323f1433bd6")
        assertRaw("76a94c14751e76e8199196d454941c45d1b3a323f1433bd688ac")
        assertRaw("514c20" + "79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798")
    }

    @Test
    fun aScriptThatPaysNoAddressOrDoesNotParseIsShownAsItself() {
        assertRaw("6a0568656c6c6f")
        assertRaw("6a4c")
        assertRaw("")
    }
}
