package app.lensly.app

import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.WalletRecordNames
import app.lensly.core.wallet.BulkCap
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * One App record that cannot be read refuses only that App (#3045, Decision 2026-12-09): the wallet stays listed, its other Apps read and take
 * writes, every write of the App's record is refused and leaves the file as it is, and Set Up Again (Decision 2026-12-10) erases only that
 * record and makes the App again with its account at index 0.
 */
class WalletStoreUnreadableAppTest {
    private val keys = MemoryKeystore()

    @get:Rule
    val tmp = TemporaryFolder()

    private val vaultKey = ByteArray(32) { (it + 41).toByte() }
    private val words = List(23) { "abandon" } + "art"
    private val otherWords = "legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth title".split(" ")
    private val cap = BulkCap.DEFAULT.accounts
    private lateinit var layout: VaultLayout
    private lateinit var session: VaultSession
    private lateinit var store: WalletStore

    @Before
    fun openVault() {
        layout = VaultLayout(tmp.root)
        session = VaultSession(layout, keys, vaultKey)
        store = WalletStore(session)
    }

    @After
    fun closeVault() {
        session.close()
    }

    @Test
    fun anUnreadableBitcoinRecordRefusesOnlyBitcoinAndSetUpAgainMakesItAgain() = assertOnlyThatAppIsRefused(WalletApp.BITCOIN)

    @Test
    fun anUnreadableSolanaRecordRefusesOnlySolanaAndSetUpAgainMakesItAgain() = assertOnlyThatAppIsRefused(WalletApp.SOLANA)

    @Test
    fun anUnreadableAlgorandRecordRefusesOnlyAlgorandAndSetUpAgainMakesItAgain() = assertOnlyThatAppIsRefused(WalletApp.ALGORAND)

    @Test
    fun twoUnreadableRecordsAreBothNamedInAppOrder() {
        val id = walletWithThreeOfEach()
        flipOneByte(id, WalletRecordNames.ALGORAND)
        flipOneByte(id, WalletRecords.BITCOIN)

        assertEquals(listOf(WalletApp.BITCOIN, WalletApp.ALGORAND), assertNotNull(store.meta(id)).unreadableApps.toList())
        assertEquals(mapOf(WalletApp.BITCOIN to 0, WalletApp.ETHEREUM to 1, WalletApp.SOLANA to 3, WalletApp.ALGORAND to 0), store.accountCounts(id))
    }

    @Test
    fun setUpAgainRefusesAnAppWhoseRecordCanBeReadAndErasesNothing() {
        val id = walletWithThreeOfEach()
        APPS_WITH_RECORDS.forEach { app ->
            val before = layout.walletRecordFile(id, recordName(app)).readBytes()
            assertFailsWith<IllegalArgumentException>(app.label) { store.setUpAppAgain(id, app) }
            assertContentEquals(before, layout.walletRecordFile(id, recordName(app)).readBytes(), app.label)
        }
        assertFailsWith<IllegalArgumentException> { store.setUpAppAgain(id, WalletApp.ETHEREUM) }
        assertEquals(mapOf(WalletApp.BITCOIN to 3, WalletApp.ETHEREUM to 1, WalletApp.SOLANA to 3, WalletApp.ALGORAND to 3), store.accountCounts(id))
    }

    @Test
    fun setUpAgainErasesNothingWhenTheSecretCannotBeRead() {
        val id = walletWithThreeOfEach()
        flipOneByte(id, WalletRecords.BITCOIN)
        flipOneByte(id, WalletRecords.SECRET)
        val damaged = layout.walletRecordFile(id, WalletRecords.BITCOIN).readBytes()

        assertFailsWith<UnreadableSecret> { store.setUpAppAgain(id, WalletApp.BITCOIN) }
        assertContentEquals(damaged, layout.walletRecordFile(id, WalletRecords.BITCOIN).readBytes())
        assertEquals(setOf(WalletApp.BITCOIN), assertNotNull(store.meta(id)).unreadableApps)
    }

    /**
     * A secret that opens but whose words make no seed (twelve words) fails Set Up Again before anything is written: the damaged record stays
     * as it is and the App stays unreadable, so its page is still reachable (#3208 review).
     */
    @Test
    fun setUpAgainErasesNothingWhenTheSecretMakesNoSeed() {
        val id = walletWithThreeOfEach()
        APPS_WITH_RECORDS.forEach { app -> flipOneByte(id, recordName(app)) }
        session.putRecord(id, WalletRecords.SECRET, WalletRecords.encodeSecret(words.take(12), null))

        APPS_WITH_RECORDS.forEach { app ->
            val damaged = layout.walletRecordFile(id, recordName(app)).readBytes()
            assertFailsWith<UnreadableSecret>(app.label) { store.setUpAppAgain(id, app) }
            assertContentEquals(damaged, layout.walletRecordFile(id, recordName(app)).readBytes(), app.label)
        }
        assertEquals(APPS_WITH_RECORDS.toSet(), assertNotNull(store.meta(id)).unreadableApps)
    }

    /**
     * Set Up Again replaces the damaged record and keeps the META record naming it in one write, so a failed write leaves the App unreadable
     * as it was, and never an erased App with no record (#3208 review).
     */
    @Test
    fun setUpAgainReplacesTheRecordInOneWrite() {
        val id = walletWithThreeOfEach()
        APPS_WITH_RECORDS.forEach { app ->
            flipOneByte(id, recordName(app))
            val before = session.writeCount
            store.setUpAppAgain(id, app)
            assertEquals(before + 1, session.writeCount, app.label)
        }
        assertEquals(emptySet(), assertNotNull(store.meta(id)).unreadableApps)
    }

    /**
     * A wallet with three accounts of each of Bitcoin, Solana and Algorand and one Ethereum account, next to another wallet, with [app]'s record
     * changed so that it does not open.
     */
    private fun assertOnlyThatAppIsRefused(app: WalletApp) {
        val other = store.create(name = "Other", deviceGenerated = false, words = otherWords, passphrase = null, nowMs = 0L)
        val id = walletWithThreeOfEach()
        val firstBitcoin = store.bitcoinAccounts(id).first()
        val firstSolana = store.solanaKeys(id).first()
        val firstAlgorand = store.algorandKeys(id).first()
        val name = recordName(app)
        flipOneByte(id, name)
        val damaged = layout.walletRecordFile(id, name).readBytes()

        // The wallet stays listed, with the App named as unreadable and none of its accounts.
        val meta = assertNotNull(store.meta(id))
        assertEquals(setOf(app), meta.unreadableApps)
        assertEquals(listOf(other, id), store.list().map { it.id })
        assertEquals(setOf(app), store.list().single { it.id == id }.unreadableApps)
        val counts = mapOf(WalletApp.BITCOIN to 3, WalletApp.ETHEREUM to 1, WalletApp.SOLANA to 3, WalletApp.ALGORAND to 3) + (app to 0)
        assertEquals(counts, store.accountCounts(id))

        // Every write of the App's record is refused, and the file stays as it is.
        val writes = buildList<Pair<String, () -> Unit>> {
            add("install" to { store.installApp(id, app) })
            add("uninstall" to { store.uninstallApp(id, app) })
            when (app) {
                WalletApp.BITCOIN -> {
                    add("Bitcoin Bulk Run" to { store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap) })
                    add("Bitcoin profile" to { store.saveBitcoinProfile(id, firstBitcoin, AccountProfile(name = "Savings")) })
                }
                WalletApp.SOLANA -> add("Solana Bulk Run" to { store.addSolanaAccounts(id, 1, cap) })
                WalletApp.ALGORAND -> add("Algorand Bulk Run" to { store.addAlgorandAccounts(id, 1, cap) })
                WalletApp.ETHEREUM -> error("Ethereum keeps its accounts in the META record.")
            }
            add("pairing" to { store.pairingParts(id, brotli = null) })
        }
        writes.forEach { (write, run) -> assertFailsWith<UnreadableWallet>(write) { run() } }
        assertContentEquals(damaged, layout.walletRecordFile(id, name).readBytes())

        // The other Apps read and take writes as before.
        store.addAccount(id)
        APPS_WITH_RECORDS.filter { it != app }.forEach { readable ->
            when (readable) {
                WalletApp.BITCOIN -> store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap)
                WalletApp.SOLANA -> store.addSolanaAccounts(id, 1, cap)
                WalletApp.ALGORAND -> store.addAlgorandAccounts(id, 1, cap)
                WalletApp.ETHEREUM -> error("Ethereum keeps its accounts in the META record.")
            }
        }
        val grown = mapOf(WalletApp.BITCOIN to 4, WalletApp.ETHEREUM to 2, WalletApp.SOLANA to 4, WalletApp.ALGORAND to 4) + (app to 0)
        assertEquals(grown, store.accountCounts(id))
        assertContentEquals(damaged, layout.walletRecordFile(id, name).readBytes())
        assertEquals(setOf(app), assertNotNull(store.meta(id)).unreadableApps)

        // Set Up Again erases only that record and makes the App again with its account at index 0, the one the seed always derives.
        store.setUpAppAgain(id, app)
        assertEquals(emptySet(), assertNotNull(store.meta(id)).unreadableApps)
        assertEquals(grown + (app to 1), store.accountCounts(id))
        when (app) {
            WalletApp.BITCOIN -> assertEquals(firstBitcoin.key, store.bitcoinAccounts(id).single().key)
            WalletApp.SOLANA -> assertContentEquals(firstSolana, store.solanaKeys(id).single())
            WalletApp.ALGORAND -> assertContentEquals(firstAlgorand, store.algorandKeys(id).single())
            WalletApp.ETHEREUM -> error("Ethereum keeps its accounts in the META record.")
        }
        assertTrue(store.pairingParts(id, brotli = null).isNotEmpty())
        // The other wallet was never touched.
        assertEquals(mapOf(WalletApp.BITCOIN to 1, WalletApp.ETHEREUM to 0, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), store.accountCounts(other))
    }

    private fun walletWithThreeOfEach(): String {
        val id = store.create(name = "Test", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installAll(id)
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 2, cap)
        store.addSolanaAccounts(id, 2, cap)
        store.addAlgorandAccounts(id, 2, cap)
        return id
    }

    /** Flips one bit in the middle of the sealed file of record [name] of wallet [id], so the record no longer opens. */
    private fun flipOneByte(id: String, name: String) {
        val file = layout.walletRecordFile(id, name)
        val bytes = file.readBytes()
        val middle = bytes.size / 2
        bytes[middle] = (bytes[middle].toInt() xor 1).toByte()
        file.writeBytes(bytes)
    }

    private fun recordName(app: WalletApp): String = when (app) {
        WalletApp.BITCOIN -> WalletRecords.BITCOIN
        WalletApp.SOLANA -> WalletRecordNames.SOLANA
        WalletApp.ALGORAND -> WalletRecordNames.ALGORAND
        WalletApp.ETHEREUM -> error("Ethereum keeps its accounts in the META record.")
    }

    private companion object {
        val APPS_WITH_RECORDS = listOf(WalletApp.BITCOIN, WalletApp.SOLANA, WalletApp.ALGORAND)
    }
}
