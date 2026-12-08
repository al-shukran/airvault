package app.lumio.pair

import app.lensly.app.addressKeyOf
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.WalletRecordNames
import app.lumio.btc.BtcAccountRef
import app.lumio.btc.BtcSnapshot
import app.lumio.btc.BtcStore
import app.lumio.btc.BtcUsed
import app.lumio.btc.BtcUsedIndexes
import app.lumio.data.FakeClock
import app.lumio.data.FakeKvDao
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CacheKeys
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The Bitcoin addresses that a paired wallet recognises as its own. An account recognises its addresses out to its highest used index and the gap
 * after it. A vault with no record recognises only the gap from index 0, as Lumio 1.1.0 did.
 */
class BtcOwnWindowTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy { VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() }) }
    private val used by lazy { BtcUsedIndexes(session) }
    private val bitcoin = PairFixtures.account(PairFixtures.seed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT)

    /** Pairs [bitcoin] as "Cold storage" and returns the id of its wallet. */
    private fun pair(): String = PairedWallets.save(
        session,
        PairFixtures.payloadOf(listOf(PairFixtures.bitcoinAccount(bitcoin, "Cold storage"))),
        nowMs = 100L,
    ).id

    /** The name that the paired wallets give [address], or null when they do not recognise it as one of their own. */
    private fun nameOf(address: String): String? = ownAccountsOf(PairedWallets.list(session))[addressKeyOf(address)]?.displayName

    /** Stores a scan of [bitcoin] in wallet [walletId] that found [highest] in use, through the store a scan writes to. */
    private fun scanFound(walletId: String, highest: BtcUsed) {
        val cache = Cache(FakeKvDao(), CacheKeys(ByteArray(32) { 1 }, ByteArray(32) { 2 }), FakeClock(1_000L))
        val ref = BtcAccountRef(walletId, bitcoin)
        runBlocking {
            BtcStore(cache, used).save(
                BtcSnapshot(
                    key = ref.key,
                    identity = bitcoin.receiveAddress(0),
                    scannedAtMs = 1_000L,
                    tipHeight = 1L,
                    confirmedSats = 0L,
                    unconfirmedSats = 0L,
                    nextReceiveIndex = 0,
                    utxos = emptyList(),
                    transactions = emptyList(),
                    highestUsed = highest,
                ),
            )
        }
    }

    @Test
    fun aReceiveAddressPastTheGapIsRecognisedOnceTheAccountHasUsedTheIndexBeforeIt() {
        val walletId = pair()
        assertNull(nameOf(bitcoin.receiveAddress(25)))

        scanFound(walletId, BtcUsed(receive = 20))

        assertEquals("Cold storage", nameOf(bitcoin.receiveAddress(25)))
        assertEquals("the last index of the gap after 20", "Cold storage", nameOf(bitcoin.receiveAddress(40)))
        assertNull(nameOf(bitcoin.receiveAddress(41)))
    }

    @Test
    fun aTransactionUnderReceive25AndChange22IsNamedAfterTheScan() {
        val walletId = pair()
        assertNull("before the scan, receive 25 is outside the gap from index 0", nameOf(bitcoin.receiveAddress(25)))
        assertNull("before the scan, change 22 is outside the gap from index 0", nameOf(bitcoin.changeAddress(22)))

        scanFound(walletId, BtcUsed(receive = 25, change = 22))

        assertEquals("Cold storage", nameOf(bitcoin.receiveAddress(25)))
        assertEquals("Cold storage", nameOf(bitcoin.changeAddress(22)))
        assertNull("25 + 1 + 20 is the first index outside the window", nameOf(bitcoin.receiveAddress(46)))
    }

    @Test
    fun aChangeAddressPastTheGapIsRecognisedToo() {
        val walletId = pair()

        scanFound(walletId, BtcUsed(change = 20))

        assertEquals("Cold storage", nameOf(bitcoin.changeAddress(25)))
        assertNull(nameOf(bitcoin.changeAddress(41)))
    }

    @Test
    fun anAddressThatAnotherWalletOwnsStaysForeign() {
        val walletId = pair()
        scanFound(walletId, BtcUsed(receive = 20, change = 20))
        val other = PairFixtures.account(PairFixtures.otherSeed, BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT)

        assertNull(nameOf(other.receiveAddress(25)))
        assertNull(nameOf(other.changeAddress(25)))
    }

    @Test
    fun aVaultWithNoRecordRecognisesTheGapFromIndexZeroAsLumio11Did() {
        pair()

        assertEquals(emptyMap<String, BtcUsed>(), BtcUsedIndexes.read(session))
        assertEquals("Cold storage", nameOf(bitcoin.receiveAddress(BtcAccount.GAP_LIMIT - 1)))
        assertEquals("Cold storage", nameOf(bitcoin.changeAddress(BtcAccount.GAP_LIMIT - 1)))
        assertNull(nameOf(bitcoin.receiveAddress(BtcAccount.GAP_LIMIT)))
        assertNull(nameOf(bitcoin.changeAddress(BtcAccount.GAP_LIMIT)))
    }

    @Test
    fun aPairingThatBecomesUnreadableKeepsItsWindowThroughARefresh() {
        val walletId = pair()
        scanFound(walletId, BtcUsed(receive = 20))
        val intact = checkNotNull(session.getRecord(walletId, WalletRecordNames.BITCOIN))
        session.putRecords(walletId, mapOf(WalletRecordNames.BITCOIN to "not a record".encodeToByteArray()), emptyList())
        assertNull("the pairing no longer reads", nameOf(bitcoin.receiveAddress(25)))

        // The refresh at launch keeps the stores of the accounts that the paired wallets read, which is none here.
        val refresh = Cache(FakeKvDao(), CacheKeys(ByteArray(32) { 1 }, ByteArray(32) { 2 }), FakeClock(1_000L))
        runBlocking { BtcStore(refresh, used).retain(PairedWallets.list(session).flatMap { w -> w.bitcoin.map { BtcAccountRef(w.id, it).key } }.toSet()) }

        assertEquals(BtcUsed(receive = 20), BtcUsedIndexes.read(session)[BtcAccountRef(walletId, bitcoin).key])
        session.putRecords(walletId, mapOf(WalletRecordNames.BITCOIN to intact), emptyList())
        assertEquals("the window is back once the pairing reads", "Cold storage", nameOf(bitcoin.receiveAddress(25)))
    }

    @Test
    fun deletingThePairingDropsItsWindow() {
        val walletId = pair()
        scanFound(walletId, BtcUsed(receive = 20))

        PairedWallets.delete(session, walletId)

        assertEquals(emptyMap<String, BtcUsed>(), BtcUsedIndexes.read(session))
    }

    @Test
    fun aScanThatRaisesAnIndexRefreshesTheWalletListAndDerivesOnceForTheNewWindow() {
        val walletId = pair()
        PairedWallets.list(session)
        val before = BtcAddressKeys.derivations
        repeat(3) { PairedWallets.list(session) }
        assertEquals("a read that finds nothing new derives nothing", 0, BtcAddressKeys.derivations - before)

        scanFound(walletId, BtcUsed(receive = 20))

        assertEquals("Cold storage", nameOf(bitcoin.receiveAddress(25)))
        assertEquals("the new window is derived once for the account", 1, BtcAddressKeys.derivations - before)
        repeat(3) { PairedWallets.list(session) }
        assertEquals("a later read derives nothing more", 1, BtcAddressKeys.derivations - before)
    }
}
