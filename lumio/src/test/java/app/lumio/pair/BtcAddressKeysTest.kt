package app.lumio.pair

import app.lensly.app.addressKeyOf
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lensly.core.btc.ScriptType
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/** The Bitcoin address keys of a paired wallet: each account is derived once, and reading the wallet again derives nothing. */
class BtcAddressKeysTest {
    private val seed = PairFixtures.seed
    private val bitcoin = PairFixtures.account(seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT)
    private val testnet = PairFixtures.account(seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)

    private fun wallet(id: String, vararg accounts: BtcWatchOnlyAccount) = PairedWallet(
        id = id,
        name = id,
        fingerprint = 0x5436d724L,
        createdAtMs = 1L,
        bitcoin = accounts.toList(),
    )

    @Test
    fun eachBitcoinAccountIsDerivedOnceHoweverOftenTheWalletIsBuilt() {
        val before = BtcAddressKeys.derivations
        repeat(5) { wallet("derived-once", bitcoin, testnet) }

        assertEquals(2, BtcAddressKeys.derivations - before)
    }

    @Test
    fun namingTheAddressesOfAWalletDerivesNothing() {
        val wallets = listOf(wallet("named-without-derivation", bitcoin))
        val before = BtcAddressKeys.derivations
        repeat(10) { ownAccountsOf(wallets) }

        assertEquals(0, BtcAddressKeys.derivations - before)
        assertTrue(addressKeyOf(bitcoin.receiveAddress(BtcAccount.GAP_LIMIT - 1)) in ownAccountsOf(wallets))
    }

    @Test
    fun aWiderWindowIsDerivedAsItsOwnKeyAndIsKept() {
        val before = BtcAddressKeys.derivations
        val narrow = BtcAddressKeys.of("window-keys", bitcoin, window = 3)
        val wide = BtcAddressKeys.of("window-keys", bitcoin, window = 4)

        assertEquals(2, BtcAddressKeys.derivations - before)
        assertEquals(6, narrow.size)
        assertEquals(8, wide.size)
        assertEquals(narrow, BtcAddressKeys.of("window-keys", bitcoin, window = 3))
        assertEquals(2, BtcAddressKeys.derivations - before)
    }

    @Test
    fun aCopyWithOtherBitcoinAccountsHoldsTheKeysOfThoseAccounts() {
        val copied = wallet("copy-keys").copy(bitcoin = listOf(testnet))

        assertEquals(listOf(BtcAddressKeys.of("copy-keys", testnet)), copied.bitcoinKeys)
        assertTrue(addressKeyOf(testnet.receiveAddress(0)) in copied.bitcoinKeys.single())
    }

    @Test
    fun theKeysHoldEachReceiveAndChangeAddressWithinTheGapLimitAndNoFurther() {
        val keys = wallet("gap-edges", bitcoin).bitcoinKeys.single()

        assertEquals(2 * BtcAccount.GAP_LIMIT, keys.size)
        assertTrue(addressKeyOf(bitcoin.changeAddress(BtcAccount.GAP_LIMIT - 1)) in keys)
        assertFalse(addressKeyOf(bitcoin.receiveAddress(BtcAccount.GAP_LIMIT)) in keys)
    }
}
