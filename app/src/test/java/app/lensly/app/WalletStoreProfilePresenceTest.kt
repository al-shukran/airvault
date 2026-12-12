package app.lensly.app

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.WalletPad
import app.lensly.core.wallet.BulkCap
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * An account or wallet profile record whose sealed file does not open (#3187). An erased profile record, and the record files of an unused
 * padded slot, are random bytes on disk, as a record that does not open is, so the META record names the profile records the wallet holds.
 * A named record that does not open never reads as the default profile, and no profile edit replaces it. A record the META record does not
 * name reads as the default.
 */
class WalletStoreProfilePresenceTest {
    private val keys = MemoryKeystore()

    @get:Rule
    val tmp = TemporaryFolder()

    private val vaultKey = ByteArray(32) { (it + 29).toByte() }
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
    fun anAccountProfileRecordThatDoesNotOpenIsNeverReadAsTheDefaultAndNoEditReplacesIt() {
        val other = store.create(name = "Other", deviceGenerated = false, words = otherWords, passphrase = null, nowMs = 0L)
        store.installApp(other, WalletApp.ETHEREUM)
        store.saveAccountProfile(other, 0, AccountProfile(name = "Spending"))
        val id = walletWithThreeEthereumAccounts()
        val main = AccountProfile(name = "Main", label = "Cold", group = "Savings")
        store.saveAccountProfile(id, 0, main)
        store.saveAccountProfile(id, 1, AccountProfile(name = "Spare"))
        val before = flipOneByte(id, WalletRecords.accountRecord(0))
        val files = filesOf(id, WalletRecords.accountRecord(0), WalletRecords.accountRecord(1))

        // The wallet stays listed. Every read of the account's profile refuses, and so does every edit that touches it.
        assertNotNull(store.meta(id))
        assertEquals(listOf(other, id), store.list().map { it.id })
        val reads = listOf<Pair<String, () -> Unit>>(
            "accountProfile" to { store.accountProfile(id, 0) },
            "accountName" to { store.accountName(id, 0) },
            "accountProfiles" to { store.accountProfiles(id, 3) },
            "accountNames" to { store.accountNames(id, 3) },
            "ethereumAccounts" to { store.ethereumAccounts(id) },
            "AirVault pairing" to { store.pairingParts(id, brotli = null) },
        )
        reads.forEach { (read, run) -> assertFailsWith<UnreadableWallet>(read) { run() } }
        val edits = listOf<Pair<String, () -> Unit>>(
            "profile save" to { store.saveAccountProfile(id, 0, AccountProfile(name = "New", colour = ProfileColour.RED)) },
            "empty profile save" to { store.saveAccountProfile(id, 0, AccountProfile()) },
            "rename" to { store.renameAccount(id, 0, "Renamed") },
            "name reset" to { store.resetAccountName(id, 0) },
            "batch rename" to { store.renameAccounts(id, listOf(0, 1), "Base") },
            "batch reset" to { store.resetAccountNames(id, listOf(0, 1)) },
            "batch style" to { store.changeAccountStyles(id, listOf(0, 1), listOf(StyleChange.Colour(ProfileColour.RED))) },
        )
        edits.forEach { (edit, run) -> assertFailsWith<UnreadableWallet>(edit) { run() } }
        files.forEach { (name, bytes) -> assertContentEquals(bytes, layout.walletRecordFile(id, name).readBytes(), name) }

        // A review names the other wallet's account and none of this wallet's, rather than this wallet's with a default in place of its profile.
        val internal = internalAccountsOf(store, null)
        assertEquals("Spending", internal[addressKeyOf(store.accountAddress(other, 0))]?.displayName)
        assertNull(internal[addressKeyOf(store.accountAddress(id, 1))])

        // An edit of another account keeps the record named, and the file put back reads the profile it held.
        store.renameAccount(id, 2, "Third")
        assertFailsWith<UnreadableWallet> { store.accountProfile(id, 0) }
        layout.walletRecordFile(id, WalletRecords.accountRecord(0)).writeBytes(before)
        assertEquals(mapOf(0 to main, 1 to AccountProfile(name = "Spare"), 2 to AccountProfile(name = "Third")), store.accountProfiles(id, 3))
    }

    @Test
    fun aNamedAccountProfileRecordThatDoesNotDecodeIsNeverReadAsTheDefault() {
        val id = walletWithThreeEthereumAccounts()
        store.saveAccountProfile(id, 0, AccountProfile(name = "Main"))
        // The record opens, but holds a version no build writes.
        val damaged = byteArrayOf(9, 0)
        session.putRecord(id, WalletRecords.accountRecord(0), damaged)

        assertFailsWith<UnreadableWallet> { store.accountProfile(id, 0) }
        assertFailsWith<UnreadableWallet> { store.renameAccount(id, 0, "Renamed") }
        assertContentEquals(damaged, session.getRecord(id, WalletRecords.accountRecord(0)))
    }

    @Test
    fun aWalletProfileRecordThatDoesNotOpenLeavesTheWalletUnreadableAndNoWriteReplacesIt() {
        val other = store.create(name = "Other", deviceGenerated = false, words = otherWords, passphrase = null, nowMs = 0L)
        val id = walletWithThreeEthereumAccounts()
        val profile = WalletProfile(label = "Cold", groups = listOf("Savings"))
        store.saveWalletProfile(id, profile)
        val before = flipOneByte(id, WalletRecords.PROFILE)
        val files = filesOf(id, WalletRecords.PROFILE)

        // The wallet is unreadable, as with an App record that does not open (#3044), so no screen shows it with the default look.
        assertNull(store.meta(id))
        assertEquals(listOf(other), store.list().map { it.id })
        assertFailsWith<UnreadableWallet> { store.walletProfile(id) }
        val writes = listOf<Pair<String, () -> Unit>>(
            "profile save" to { store.saveWalletProfile(id, WalletProfile(label = "Hot")) },
            "profile reset" to { store.saveWalletProfile(id, WalletProfile()) },
            "wallet rename" to { store.renameWallet(id, "Renamed") },
            "account profile save" to { store.saveAccountProfile(id, 0, AccountProfile(name = "Main")) },
        )
        writes.forEach { (write, run) -> assertFailsWith<UnreadableWallet>(write) { run() } }
        files.forEach { (name, bytes) -> assertContentEquals(bytes, layout.walletRecordFile(id, name).readBytes(), name) }

        layout.walletRecordFile(id, WalletRecords.PROFILE).writeBytes(before)
        assertEquals(profile, store.walletProfile(id))
        assertEquals(listOf(other, id), store.list().map { it.id })
    }

    @Test
    fun aNamedWalletProfileRecordThatDoesNotDecodeLeavesTheWalletUnreadableAndNoWriteReplacesIt() {
        val id = walletWithThreeEthereumAccounts()
        store.saveWalletProfile(id, WalletProfile(label = "Cold", groups = listOf("Savings")))
        // The record opens, but holds a version no build writes.
        val damaged = byteArrayOf(9, 0)
        session.putRecord(id, WalletRecords.PROFILE, damaged)

        assertNull(store.meta(id))
        assertEquals(emptyList(), store.list().map { it.id })
        assertFailsWith<UnreadableWallet> { store.walletProfile(id) }
        assertFailsWith<UnreadableWallet> { store.saveWalletProfile(id, WalletProfile(label = "Hot")) }
        assertFailsWith<UnreadableWallet> { store.saveWalletProfile(id, WalletProfile()) }
        assertFailsWith<UnreadableWallet> { store.renameAccount(id, 0, "Renamed") }
        assertContentEquals(damaged, session.getRecord(id, WalletRecords.PROFILE))
    }

    @Test
    fun aProfileRecordTheMetaRecordDoesNotNameReadsAsTheDefault() {
        session.close()
        val pad = WalletPad(layout, keys, vaultKey, section = 0).also { it.ensure(emptySet()) }
        session = VaultSession(layout, keys, vaultKey, pad = pad)
        store = WalletStore(session)
        val id = walletWithThreeEthereumAccounts()

        // The slot had a file of random bytes for every record, so the profile records the wallet has not written yet do not open.
        val profileRecords = listOf(WalletRecords.PROFILE) + (0 until 3).map { WalletRecords.accountRecord(it) }
        profileRecords.forEach { name ->
            assertTrue(session.hasRecord(id, name), name)
            assertNull(session.getRecord(id, name), name)
        }
        assertEquals(AccountProfile(), store.accountProfile(id, 0))
        assertEquals(emptyMap(), store.accountProfiles(id, 3))
        assertEquals(emptyMap(), store.ethereumAccounts(id)?.profiles)
        assertEquals(WalletProfile(), store.walletProfile(id))

        // An edit builds on the default and names the record it writes.
        store.renameAccount(id, 0, "Main")
        store.saveWalletProfile(id, WalletProfile(label = "Cold"))
        assertEquals(setOf(0), store.meta(id)?.accountProfileRecords)
        assertEquals(true, store.meta(id)?.walletProfileRecord)

        // A profile that becomes empty is erased, so its file is random bytes again, and it is no longer named: it reads as the default.
        store.resetAccountName(id, 0)
        store.saveWalletProfile(id, WalletProfile())
        val meta = assertNotNull(store.meta(id))
        assertEquals(emptySet(), meta.accountProfileRecords)
        assertFalse(meta.walletProfileRecord)
        assertNull(session.getRecord(id, WalletRecords.accountRecord(0)))
        assertNull(session.getRecord(id, WalletRecords.PROFILE))
        assertEquals(AccountProfile(), store.accountProfile(id, 0))
        assertEquals(WalletProfile(), store.walletProfile(id))
        store.renameAccount(id, 0, "Again")
        assertEquals("Again", store.accountName(id, 0))
    }

    @Test
    fun aRecordThatOpensButIsNotNamedReadsAsTheDefault() {
        // What a crash leaves between the META record and an erase: the record still opens, but the META record no longer names it.
        val id = walletWithThreeEthereumAccounts()
        session.putRecord(id, WalletRecords.accountRecord(1), WalletRecords.encodeAccountProfile(AccountProfile(name = "Ghost")))
        session.putRecord(id, WalletRecords.PROFILE, WalletRecords.encodeWalletProfile(WalletProfile(label = "Ghost")))

        assertNotNull(store.meta(id))
        assertEquals(AccountProfile(), store.accountProfile(id, 1))
        assertEquals(emptyMap(), store.accountProfiles(id, 3))
        assertEquals(WalletProfile(), store.walletProfile(id))
    }

    @Test
    fun anEthereumUninstallKeepsTheProfileRecordsNamed() {
        val id = walletWithThreeEthereumAccounts()
        store.saveAccountProfile(id, 0, AccountProfile(name = "Main"))

        store.uninstallApp(id, WalletApp.ETHEREUM)
        assertEquals(setOf(0), store.meta(id)?.accountProfileRecords)
        val before = flipOneByte(id, WalletRecords.accountRecord(0))
        store.installApp(id, WalletApp.ETHEREUM)

        assertFailsWith<UnreadableWallet> { store.accountProfile(id, 0) }
        layout.walletRecordFile(id, WalletRecords.accountRecord(0)).writeBytes(before)
        assertEquals("Main", store.accountName(id, 0))
    }

    private fun walletWithThreeEthereumAccounts(): String {
        val id = store.create(name = "Test", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installApp(id, WalletApp.ETHEREUM)
        store.addAccounts(id, 2, cap)
        return id
    }

    /** The bytes on disk of the META record of wallet [id] and of each record in [names], by name. */
    private fun filesOf(id: String, vararg names: String): Map<String, ByteArray> =
        (listOf(WalletRecords.META) + names).associateWith { layout.walletRecordFile(id, it).readBytes() }

    /** Flips one bit in the middle of the sealed file of record [name] of wallet [id], so the record no longer opens. Returns the file before. */
    private fun flipOneByte(id: String, name: String): ByteArray {
        val file = layout.walletRecordFile(id, name)
        val before = file.readBytes()
        val middle = before.size / 2
        file.writeBytes(before.copyOf().also { it[middle] = (it[middle].toInt() xor 1).toByte() })
        return before
    }
}
