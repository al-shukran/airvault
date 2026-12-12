package app.lensly.app

import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.WalletPad
import app.lensly.core.vault.WalletRecordNames
import app.lensly.core.wallet.BulkCap
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A Bitcoin, Solana or Algorand record whose sealed file does not open (#3044). An erased record and one that does not open are both random
 * bytes on disk, so the META record names the Apps whose own record the wallet holds. A named record that does not open reads as unreadable,
 * never as a record with no accounts, and no write replaces it. A record the META record does not name, as after an uninstall or in an unused
 * padded slot, reads as empty.
 */
class WalletStoreRecordPresenceTest {
    private val keys = MemoryKeystore()

    @get:Rule
    val tmp = TemporaryFolder()

    private val vaultKey = ByteArray(32) { (it + 23).toByte() }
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
    fun aBitcoinRecordThatDoesNotOpenIsUnreadableAndNoWriteReplacesIt() = assertUnreadableAndKept(WalletApp.BITCOIN)

    @Test
    fun aSolanaRecordThatDoesNotOpenIsUnreadableAndNoWriteReplacesIt() = assertUnreadableAndKept(WalletApp.SOLANA)

    @Test
    fun anAlgorandRecordThatDoesNotOpenIsUnreadableAndNoWriteReplacesIt() = assertUnreadableAndKept(WalletApp.ALGORAND)

    @Test
    fun theRecordOfAnUninstalledAppReadsAsEmptyAndTheAppInstallsAgain() {
        val id = walletWithThreeOfEach()
        APPS_WITH_RECORDS.forEach { store.uninstallApp(id, it) }

        // The erased files are there with random bytes and do not open, as a record that cannot be read does not.
        APPS_WITH_RECORDS.forEach { app ->
            assertTrue(session.hasRecord(id, recordName(app)), app.label)
            assertNull(session.getRecord(id, recordName(app)), app.label)
        }
        // The META record names none of them, so they are absent: the wallet reads, with no account of those Apps, and installs them again.
        assertNotNull(store.meta(id))
        assertEquals(mapOf(WalletApp.BITCOIN to 0, WalletApp.ETHEREUM to 1, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), store.accountCounts(id))
        store.installAll(id)
        assertEquals(WalletApp.entries.associateWith { 1 }, store.accountCounts(id))
        assertEquals(listOf(id), store.list().map { it.id })
    }

    @Test
    fun aWalletInAPaddedSlotReadsTheAppsItHasNotInstalledAsEmpty() {
        session.close()
        val pad = WalletPad(layout, keys, vaultKey, section = 0).also { it.ensure(emptySet()) }
        session = VaultSession(layout, keys, vaultKey, pad = pad)
        store = WalletStore(session)

        val id = store.create(name = "Padded", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)

        // The slot had a file of random bytes for every record, so the Apps not installed yet have files that do not open.
        listOf(WalletRecordNames.SOLANA, WalletRecordNames.ALGORAND).forEach { name ->
            assertTrue(session.hasRecord(id, name), name)
            assertNull(session.getRecord(id, name), name)
        }
        assertNotNull(store.meta(id))
        assertEquals(mapOf(WalletApp.BITCOIN to 1, WalletApp.ETHEREUM to 0, WalletApp.SOLANA to 0, WalletApp.ALGORAND to 0), store.accountCounts(id))
        store.installAll(id)
        assertEquals(WalletApp.entries.associateWith { 1 }, store.accountCounts(id))
        assertEquals(listOf(id), store.list().map { it.id })
    }

    @Test
    fun eachAppsRecordIsNamedOnItsOwnSoAChangeToOneLeavesTheOthersAsTheyWere() {
        val other = store.create(name = "Other", deviceGenerated = false, words = otherWords, passphrase = null, nowMs = 0L)
        val id = walletWithThreeOfEach()

        // Uninstalling Solana drops only its record from the META record: Bitcoin's is still named, so its file that does not open still
        // reads as unreadable, and the Algorand record keeps reading its accounts.
        store.uninstallApp(id, WalletApp.SOLANA)
        val bitcoin = flipOneByte(id, WalletRecords.BITCOIN)
        assertEquals(setOf(WalletApp.BITCOIN), store.meta(id)?.unreadableApps)
        assertFailsWith<UnreadableWallet> { store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap) }
        assertEquals(3, store.algorandKeys(id).size)
        layout.walletRecordFile(id, WalletRecords.BITCOIN).writeBytes(bitcoin)

        // Installing Solana again names its record and keeps Algorand's named, so an Algorand file that does not open is unreadable too.
        store.installApp(id, WalletApp.SOLANA)
        flipOneByte(id, WalletRecordNames.ALGORAND)
        assertEquals(setOf(WalletApp.ALGORAND), store.meta(id)?.unreadableApps)
        assertFailsWith<UnreadableWallet> { store.addAlgorandAccounts(id, 1, cap) }
        assertEquals(3, store.bitcoinAccounts(id).size)
        assertEquals(1, store.solanaKeys(id).size)

        // Both wallets stay listed (#3045), and the other wallet takes writes as before.
        assertEquals(listOf(other, id), store.list().map { it.id })
        assertEquals(1, store.addSolanaAccounts(other, 1, cap)?.size)
    }

    /**
     * A wallet with three accounts of each of Bitcoin, Solana and Algorand, and one Ethereum account. With [app]'s record changed so that it
     * does not open, only that App is refused (#3045): every write of its record is refused, and the file stays as it is: put back, it holds
     * the three accounts.
     */
    private fun assertUnreadableAndKept(app: WalletApp) {
        val id = walletWithThreeOfEach()
        val name = recordName(app)
        val firstBitcoin = store.bitcoinAccounts(id).first()
        val before = flipOneByte(id, name)
        val flipped = layout.walletRecordFile(id, name).readBytes()

        assertNull(session.getRecord(id, name))
        assertEquals(setOf(app), store.meta(id)?.unreadableApps)
        assertTrue(store.list().any { it.id == id })
        val appWrites = listOf<Triple<WalletApp, String, () -> Unit>>(
            Triple(WalletApp.BITCOIN, "Bitcoin Bulk Run", { store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap) }),
            Triple(WalletApp.SOLANA, "Solana Bulk Run", { store.addSolanaAccounts(id, 1, cap) }),
            Triple(WalletApp.ALGORAND, "Algorand Bulk Run", { store.addAlgorandAccounts(id, 1, cap) }),
            Triple(WalletApp.BITCOIN, "Bitcoin profile", { store.saveBitcoinProfile(id, firstBitcoin, AccountProfile(name = "Savings")) }),
        )
        val writes = appWrites.filter { it.first == app }.map { it.second to it.third } + listOf<Pair<String, () -> Unit>>(
            "install" to { store.installApp(id, app) },
            "uninstall" to { store.uninstallApp(id, app) },
        )
        writes.forEach { (write, run) -> assertFailsWith<UnreadableWallet>(write) { run() } }
        assertContentEquals(flipped, layout.walletRecordFile(id, name).readBytes())

        layout.walletRecordFile(id, name).writeBytes(before)
        assertNotNull(store.meta(id))
        assertEquals(mapOf(WalletApp.BITCOIN to 3, WalletApp.ETHEREUM to 1, WalletApp.SOLANA to 3, WalletApp.ALGORAND to 3), store.accountCounts(id))
    }

    private fun walletWithThreeOfEach(): String {
        val id = store.create(name = "Test", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installAll(id)
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 2, cap)
        store.addSolanaAccounts(id, 2, cap)
        store.addAlgorandAccounts(id, 2, cap)
        return id
    }

    /** Flips one bit in the middle of the sealed file of record [name] of wallet [id], so the record no longer opens. Returns the file before. */
    private fun flipOneByte(id: String, name: String): ByteArray {
        val file = layout.walletRecordFile(id, name)
        val before = file.readBytes()
        val middle = before.size / 2
        file.writeBytes(before.copyOf().also { it[middle] = (it[middle].toInt() xor 1).toByte() })
        return before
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
