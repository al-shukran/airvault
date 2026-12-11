package app.lumio.send

import app.lensly.app.ADDRESS_LIKE_NAME_REASON
import app.lensly.app.YOUR_ACCOUNT
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lensly.core.btc.ScriptType
import app.lensly.core.solana.SolanaAccount
import app.lumio.pair.BtcAddressKeys
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallet
import kotlin.test.assertEquals
import org.junit.Test

/** The owner's own accounts offered under "Your Accounts": each account of the wallet on the chain, except the one the send comes from. */
class OwnAccountChoicesTest {
    private val seed = PairFixtures.seed

    private fun wallet(
        bitcoin: List<BtcWatchOnlyAccount> = emptyList(),
        solana: List<ByteArray> = emptyList(),
        algorand: List<ByteArray> = emptyList(),
    ) = BtcAddressKeys.inOneRead {
        PairedWallet(
            id = "wallet",
            name = "Demo",
            fingerprint = PairFixtures.fingerprint(seed).toLong(),
            createdAtMs = 1L,
            bitcoin = bitcoin,
            solana = solana,
            algorand = algorand,
        )
    }

    @Test
    fun theOtherBitcoinAccountsOnTheSendNetworkAreOffered() {
        val testnetNative = PairFixtures.account(seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)
        val testnetTaproot = PairFixtures.account(seed, BtcNetwork.TESTNET4, ScriptType.TAPROOT)
        val mainnet = PairFixtures.account(seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT)
        val choices = bitcoinOwnChoices(
            wallet(bitcoin = listOf(testnetNative, testnetTaproot, mainnet)),
            BtcNetwork.TESTNET4,
            from = testnetNative.receiveAddress(0),
        )

        assertEquals(listOf("Account 2"), choices.map { it.title })
        assertEquals(listOf(testnetTaproot.receiveAddress(0)), choices.map { it.address })
    }

    @Test
    fun theOtherSolanaAccountsAreOffered() {
        val keys = (0..2).map { SolanaAccount.publicKey(seed, it) }
        val choices = solanaOwnChoices(wallet(solana = keys), from = SolanaAccount.address(seed, 0))

        // Lensly names Solana account N "<base> N", counted from 0 (#3159).
        assertEquals(listOf("Demo 1", "Demo 2"), choices.map { it.title })
        assertEquals(listOf(SolanaAccount.address(seed, 1), SolanaAccount.address(seed, 2)), choices.map { it.address })
    }

    @Test
    fun theOtherAlgorandAccountsAreOffered() {
        val keys = (0..2).map { AlgorandAccount.publicKey(seed, it) }
        val choices = algorandOwnChoices(wallet(algorand = keys), from = AlgorandAccount.addressOf(keys[1]))

        assertEquals(listOf("Demo 0", "Demo 2"), choices.map { it.title })
        assertEquals(listOf(AlgorandAccount.addressOf(keys[0]), AlgorandAccount.addressOf(keys[2])), choices.map { it.address })
        assertEquals(listOf(YOUR_ACCOUNT, YOUR_ACCOUNT), choices.map { it.detail })
    }

    /**
     * #3442: a wallet named before the address-like-name check ("0x71C7656E", Lensly 1.3.0) gives Auto-Names that look like part of an address, and a
     * pairing can carry such a Display Name. A Solana or Algorand choice drops it as every other place does, for its Auto-Name or "Account N", and its
     * line says why.
     */
    @Test
    fun anAddressLikeNameIsDroppedAndTheChoiceSaysWhy() {
        val solana = (0..1).map { SolanaAccount.publicKey(seed, it) }
        val algorand = (0..1).map { AlgorandAccount.publicKey(seed, it) }
        val old = wallet(solana = solana, algorand = algorand).copy(name = "0x71C7656E", autoNameBase = "0x71C7656E")
        val reasoned = "$ADDRESS_LIKE_NAME_REASON\n$YOUR_ACCOUNT"
        for (choice in listOf(solanaOwnChoices(old, SolanaAccount.address(seed, 0)), algorandOwnChoices(old, AlgorandAccount.addressOf(algorand[0])))) {
            assertEquals("Account 2", choice.single().title)
            assertEquals(reasoned, choice.single().detail)
        }
        val carried = wallet(solana = solana, algorand = algorand).copy(solanaNames = listOf(null, ADDRESS_LIKE), algorandNames = listOf(null, ADDRESS_LIKE))
        for (choice in listOf(solanaOwnChoices(carried, SolanaAccount.address(seed, 0)), algorandOwnChoices(carried, AlgorandAccount.addressOf(algorand[0])))) {
            assertEquals("Demo 1", choice.single().title)
            assertEquals(reasoned, choice.single().detail)
        }
    }

    private companion object {
        const val ADDRESS_LIKE = "0x71C7656EC7ab88b098defB751B7401B5f6d8976F"
    }
}
