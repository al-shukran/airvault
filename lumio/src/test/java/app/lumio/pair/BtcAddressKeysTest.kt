package app.lumio.pair

import app.lensly.app.addressKeyOf
import app.lensly.core.algorand.AlgorandAccount
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.BtcWatchOnlyAccount
import app.lensly.core.btc.ScriptType
import app.lensly.core.solana.SolanaAccount
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.chains.CachedNativeBalance
import app.lumio.chains.NativeBalances
import app.lumio.network.NetworkMode
import app.lumio.wallets.WalletAccounts
import java.math.BigDecimal
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The Bitcoin address keys of a paired wallet: each account is derived once, and reading the wallet again derives nothing. */
class BtcAddressKeysTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy { VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() }) }

    @After
    fun noHookOutlivesATest() {
        BtcAddressKeys.onDerive = null
        BtcAddressKeys.onClear = null
    }

    private val seed = PairFixtures.seed
    private val bitcoin = PairFixtures.account(seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT)
    private val testnet = PairFixtures.account(seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)

    private fun wallet(id: String, vararg accounts: BtcWatchOnlyAccount) = BtcAddressKeys.inOneRead {
        PairedWallet(
            id = id,
            name = id,
            fingerprint = 0x5436d724L,
            createdAtMs = 1L,
            bitcoin = accounts.toList(),
        )
    }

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
        val copied = BtcAddressKeys.inOneRead { wallet("copy-keys").copy(bitcoin = listOf(testnet)) }

        assertEquals(listOf(BtcAddressKeys.of("copy-keys", testnet)), copied.bitcoinKeys)
        assertTrue(addressKeyOf(testnet.receiveAddress(0)) in copied.bitcoinKeys.single())
    }

    @Test
    fun aDerivationThatEndsAfterAForgetIsNotKept() {
        val held = CountDownLatch(1)
        val resume = CountDownLatch(1)
        BtcAddressKeys.onDerive = {
            BtcAddressKeys.onDerive = null
            held.countDown()
            resume.await(10, TimeUnit.SECONDS)
        }
        var derived: List<String>? = null
        val reader = thread { derived = BtcAddressKeys.of("forgotten-while-deriving", bitcoin, window = 2) }
        try {
            assertTrue(held.await(10, TimeUnit.SECONDS), "the derivation reached the hook")
            PairedWallets.forget(session)
        } finally {
            resume.countDown()
            reader.join(10_000)
        }

        assertFalse(reader.isAlive, "the derivation ended")
        assertEquals((0 until 2).flatMap { listOf(addressKeyOf(bitcoin.receiveAddress(it)), addressKeyOf(bitcoin.changeAddress(it))) }, derived)
        assertEquals(0, BtcAddressKeys.size, "a derivation that began before the forget is not kept")
    }

    @Test
    fun aWalletWithABitcoinAccountBuiltOutsideAReadTripsTheDebugCheckAndKeepsNoAddress() {
        PairedWallets.forget(session)
        val before = BtcAddressKeys.derivations
        assertFailsWith<IllegalStateException> { PairedWallet(id = "outside", name = "outside", fingerprint = 0x5436d724L, createdAtMs = 1L, bitcoin = listOf(bitcoin)) }

        assertEquals(0, BtcAddressKeys.size, "a wallet built outside a read keeps no derived address")
        assertEquals(0, BtcAddressKeys.derivations - before, "a wallet built outside a read derives no address")
    }

    @Test
    fun aWalletReadThatBeganBeforeAForgetKeepsNoAccountItDerivesAfterIt() {
        PairedWallets.save(
            session,
            PairFixtures.payloadOf(listOf(PairFixtures.bitcoinAccount(bitcoin, "A"), PairFixtures.bitcoinAccount(testnet, "B"))),
            nowMs = 1L,
        )
        PairedWallets.forget(session)
        assertEquals(0, BtcAddressKeys.size, "the test starts with no derived address")

        val held = CountDownLatch(1)
        val resume = CountDownLatch(1)
        BtcAddressKeys.onDerive = {
            BtcAddressKeys.onDerive = null // hold only the first account's derivation
            held.countDown()
            resume.await(10, TimeUnit.SECONDS)
        }
        var listed: List<PairedWallet>? = null
        val reader = thread { listed = PairedWallets.list(session) }
        try {
            assertTrue(held.await(10, TimeUnit.SECONDS), "the read reached the first account's derivation")
            PairedWallets.forget(session)
        } finally {
            resume.countDown()
            reader.join(20_000)
        }

        assertFalse(reader.isAlive, "the read ended")
        assertEquals(2, listed!!.single().bitcoinKeys.size, "the read still returns both accounts' addresses")
        assertEquals(0, BtcAddressKeys.size, "a wallet read that began before the forget keeps no address it derived, before or after the forget")
    }

    @Test
    fun aSingleWalletReadThatBeganBeforeAForgetKeepsNoAccountItDerivesAfterIt() {
        val id = PairedWallets.save(
            session,
            PairFixtures.payloadOf(listOf(PairFixtures.bitcoinAccount(bitcoin, "A"), PairFixtures.bitcoinAccount(testnet, "B"))),
            nowMs = 1L,
        ).id
        PairedWallets.forget(session)

        val held = CountDownLatch(1)
        val resume = CountDownLatch(1)
        BtcAddressKeys.onDerive = {
            BtcAddressKeys.onDerive = null
            held.countDown()
            resume.await(10, TimeUnit.SECONDS)
        }
        var read: PairedWallet? = null
        val reader = thread { read = PairedWallets.get(session, id) }
        try {
            assertTrue(held.await(10, TimeUnit.SECONDS), "the read reached the first account's derivation")
            PairedWallets.forget(session)
        } finally {
            resume.countDown()
            reader.join(20_000)
        }

        assertFalse(reader.isAlive, "the read ended")
        assertEquals(2, read!!.bitcoinKeys.size)
        assertEquals(0, BtcAddressKeys.size, "a read of one wallet that began before the forget keeps no address it derived")
    }

    @Test
    fun aDerivationThatStoresWhileAClearIsBetweenItsStepsIsNotKept() {
        BtcAddressKeys.clear()
        val inDerive = CountDownLatch(1)
        val goDerive = CountDownLatch(1)
        BtcAddressKeys.onDerive = {
            BtcAddressKeys.onDerive = null
            inDerive.countDown()
            goDerive.await(10, TimeUnit.SECONDS)
        }
        val reader = thread { BtcAddressKeys.of("cleared-mid-step", bitcoin, window = 2) }
        assertTrue(inDerive.await(10, TimeUnit.SECONDS), "the call noted the generation before the clear")
        val inClear = CountDownLatch(1)
        val goClear = CountDownLatch(1)
        BtcAddressKeys.onClear = {
            inClear.countDown()
            goClear.await(10, TimeUnit.SECONDS)
        }
        val clearer = thread { BtcAddressKeys.clear() }
        try {
            assertTrue(inClear.await(10, TimeUnit.SECONDS), "the clear is between its two steps")
            goDerive.countDown()
            reader.join(10_000) // the call stores and checks the generation while the clear waits between its steps
            assertFalse(reader.isAlive, "the derivation ended")
        } finally {
            goDerive.countDown()
            goClear.countDown()
            clearer.join(10_000)
            reader.join(10_000)
        }

        assertFalse(clearer.isAlive, "the clear ended")
        assertEquals(0, BtcAddressKeys.size, "once the clear returns, nothing derived by a call that began before it is kept")
    }

    @Test
    fun walletAccountRowsBuiltAfterAForgetKeepNoBitcoinAddress() {
        PairedWallets.save(
            session,
            PairFixtures.payloadOf(
                listOf(
                    PairFixtures.bitcoinAccount(bitcoin, "A"),
                    PairFixtures.solanaAccount(0, "S0"),
                    PairFixtures.solanaAccount(1, "S1"),
                    PairFixtures.algorandAccount(0, "G0"),
                ),
            ),
            nowMs = 1L,
        )
        val wallet = PairedWallets.list(session).single()
        // The lock lands after the wallet read and before the Wallets screen builds its account rows from it (issue #2927).
        PairedWallets.forget(session)
        assertEquals(0, BtcAddressKeys.size, "the forget drops what the read derived")

        val coins = NativeBalances.coinsOf(NetworkMode.MAINNET)
        val sol = coins.first { it.network.isSol }
        val algo = coins.first { it.network.isAlgo }
        val cache = listOf(
            CachedNativeBalance(wallet.id, sol.network, SolanaAccount.addressOf(wallet.solana[1]), "2500000000", atMs = 1L),
            CachedNativeBalance(wallet.id, algo.network, AlgorandAccount.addressOf(wallet.algorand[0]), "1000000", atMs = 1L),
        )
        val before = BtcAddressKeys.derivations
        val rows = WalletAccounts.of(wallet, NetworkMode.MAINNET, emptyList(), emptyList(), 0, emptyList(), coins, cache)

        assertEquals(0, BtcAddressKeys.size, "account rows built after the forget keep no derived Bitcoin address")
        assertEquals(0, BtcAddressKeys.derivations - before, "building the account rows derives no Bitcoin address")
        val solana = rows.filter { it.namespace == sol.network.chain.namespace }
        assertEquals(null, solana[0].balance, "the first Solana account has no kept read")
        assertEquals(0, BigDecimal("2.5").compareTo(solana[1].balance!!.balance), "the second Solana account shows its own read")
        assertEquals(0, BigDecimal("1").compareTo(rows.single { it.namespace == algo.network.chain.namespace }.balance!!.balance))
    }

    @Test
    fun forgetLeavesNoDerivedAddress() {
        wallet("forgotten", bitcoin, testnet)
        assertTrue(BtcAddressKeys.size > 0)

        PairedWallets.forget(session)

        assertEquals(0, BtcAddressKeys.size)
        val before = BtcAddressKeys.derivations
        wallet("forgotten", bitcoin)
        assertEquals(1, BtcAddressKeys.derivations - before, "a read after the forget derives again and is kept")
        assertEquals(1, BtcAddressKeys.size)
    }

    @Test
    fun theKeysHoldEachReceiveAndChangeAddressWithinTheGapLimitAndNoFurther() {
        val keys = wallet("gap-edges", bitcoin).bitcoinKeys.single()

        assertEquals(2 * BtcAccount.GAP_LIMIT, keys.size)
        assertTrue(addressKeyOf(bitcoin.changeAddress(BtcAccount.GAP_LIMIT - 1)) in keys)
        assertFalse(addressKeyOf(bitcoin.receiveAddress(BtcAccount.GAP_LIMIT)) in keys)
    }
}
