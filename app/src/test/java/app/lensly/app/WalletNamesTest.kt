package app.lensly.app

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.web3j.utils.Numeric

/**
 * Display Names and Auto-Names of wallets and accounts: the names a wallet gives its accounts at creation, the names the
 * owner gives, and their survival across a lock. Reopening the vault with the same key is the unlock that follows a lock.
 */
/** A name that reads as an address: every screen drops it. */
private const val ADDRESS_LIKE = "0x71C7 656E \u2026 976F"

/** A label that reads as an address: every screen drops it. */
private const val ADDRESS_LIKE_LABEL = "0x71C7 656E"

class WalletNamesTest {
    private val keys = MemoryKeystore()

    @get:Rule
    val tmp = TemporaryFolder()

    private val words = List(23) { "abandon" } + "art"
    private val key: ByteArray =
        Numeric.hexStringToByteArray("4c0883a69102937d6231471b5dbb6204fe5129617082792ae468d01a3f362318")
    private lateinit var session: VaultSession
    private lateinit var store: WalletStore

    /** A fresh copy each time, because a closed session zeroes the key it was given. */
    private fun vaultKey(): ByteArray = ByteArray(32) { (it + 7).toByte() }

    @Before
    fun openVault() {
        session = VaultSession(VaultLayout(tmp.root), keys, vaultKey())
        store = WalletStore(session)
    }

    @After
    fun closeVault() {
        session.close()
    }

    /** Locks the vault and unlocks it again, and returns a store on the new session. */
    private fun reopen(): WalletStore {
        session.close()
        session = VaultSession(VaultLayout(tmp.root), keys, vaultKey())
        store = WalletStore(session)
        return store
    }

    private fun newWallet(): String =
        store.create(name = "Seed", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L).also { store.installAll(it) }

    @Test
    fun aNewWalletNamesItsAccountsFromItsNameAtCreation() {
        val id = newWallet()
        val meta = assertNotNull(store.meta(id))

        assertEquals("Seed", meta.name)
        assertEquals("Seed", meta.autoNameBase)
        assertEquals("Seed 0", autoAccountName(meta.autoNameBase, 0))
        assertNull(store.accountName(id, 0))
        assertEquals(emptyMap(), store.accountNames(id, 1))
        assertNull(session.getRecord(id, WalletRecords.accountRecord(0)))
    }

    @Test
    fun aSingleKeyWalletNamesItsAccountFromItsNameAtCreation() {
        val id = store.createSingleKey(name = "Imported", privateKey = key, nowMs = 5L)

        assertEquals("Imported", assertNotNull(store.meta(id)).autoNameBase)
        assertEquals("Imported 0", autoAccountName(assertNotNull(store.meta(id)).autoNameBase, 0))
    }

    @Test
    fun aQuestionMarkInAWalletOrSingleKeyNameIsRefusedAndNothingIsWritten() {
        assertFailsWith<IllegalArgumentException> {
            store.create(name = "Seed?", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        }
        assertFailsWith<IllegalArgumentException> { store.createSingleKey(name = "Key?", privateKey = key, nowMs = 5L) }

        assertEquals(emptyList(), session.listWallets())
    }

    @Test
    fun aNewWalletNameIsStoredTrimmed() {
        val id = store.createSingleKey(name = "  Imported  ", privateKey = key, nowMs = 5L)

        assertEquals("Imported", assertNotNull(store.meta(id)).name)
    }

    @Test
    fun aWalletRenamedWithAQuestionMarkKeepsItsName() {
        val id = newWallet()

        assertFailsWith<IllegalArgumentException> { store.renameWallet(id, "Vault?") }

        assertEquals("Seed", assertNotNull(store.meta(id)).name)
    }

    @Test
    fun aRenamedWalletKeepsItsNameAfterALock() {
        val id = newWallet()
        val before = assertNotNull(store.meta(id))

        store.renameWallet(id, "  Savings  ")
        val after = assertNotNull(reopen().meta(id))

        assertEquals("Savings", after.name)
        assertEquals(before.masterFingerprintHex, after.masterFingerprintHex)
        assertEquals(before.accountCount, after.accountCount)
    }

    @Test
    fun renamingTheWalletKeepsTheAutoNamesAfterALock() {
        val id = newWallet()
        store.addAccount(id)

        store.renameWallet(id, "Vault")
        val meta = assertNotNull(reopen().meta(id))

        assertEquals("Vault", meta.name)
        assertEquals("Seed", meta.autoNameBase)
        assertEquals("Seed 1", autoAccountName(meta.autoNameBase, 1))
    }

    @Test
    fun aRenamedAccountKeepsItsNameAfterALockAndTheOtherAccountsKeepTheirAutoName() {
        val id = newWallet()
        store.addAccount(id)

        store.renameAccount(id, 1, "Rent")
        val reopened = reopen()

        assertEquals("Rent", reopened.accountName(id, 1))
        assertNull(reopened.accountName(id, 0))
        assertEquals(mapOf(1 to "Rent"), reopened.accountNames(id, 2))
    }

    @Test
    fun renamingAnAccountKeepsItsAddressAndTheWalletNameStays() {
        val id = newWallet()
        store.addAccount(id)
        val addresses = store.addresses(id, 2)

        store.renameAccount(id, 0, "Main")

        assertEquals(addresses, store.addresses(id, 2))
        assertEquals("Seed", store.meta(id)?.name)
    }

    @Test
    fun renamingTheWalletNeverRenamesItsAccounts() {
        val id = newWallet()
        store.addAccount(id)
        store.renameAccount(id, 0, "Main")

        store.renameWallet(id, "Vault")

        assertEquals("Vault", store.meta(id)?.name)
        assertEquals(mapOf(0 to "Main"), store.accountNames(id, 2))
    }

    @Test
    fun resetReturnsAnAccountToItsAutoNameAfterALock() {
        val id = newWallet()
        store.renameAccount(id, 0, "Main")

        store.resetAccountName(id, 0)

        assertNull(reopen().accountName(id, 0))
        assertNull(session.getRecord(id, WalletRecords.accountRecord(0)))
    }

    @Test
    fun invalidNamesAreRefusedAndThePreviousNameStays() {
        val id = newWallet()
        store.renameAccount(id, 0, "Main")

        assertFailsWith<IllegalArgumentException> { store.renameAccount(id, 0, "   ") }
        assertFailsWith<IllegalArgumentException> { store.renameAccount(id, 0, "x".repeat(DISPLAY_NAME_MAX_LENGTH + 1)) }
        assertFailsWith<IllegalArgumentException> { store.renameWallet(id, "a\nb") }

        assertEquals("Main", store.accountName(id, 0))
        assertEquals("Seed", store.meta(id)?.name)
    }

    @Test
    fun anAccountThatDoesNotExistCannotBeNamedOrReset() {
        val id = newWallet()

        assertFailsWith<IllegalArgumentException> { store.renameAccount(id, 1, "Rent") }
        assertFailsWith<IllegalArgumentException> { store.resetAccountName(id, 1) }
    }

    /** A record the META record does not name is absent, whatever its file holds, so the account shows its Auto-Name (#3187). */
    @Test
    fun aNameRecordTheMetaRecordDoesNotNameShowsTheAutoName() {
        val id = newWallet()
        session.putRecord(id, WalletRecords.accountRecord(0), byteArrayOf(9, 0, 1, 'x'.code.toByte()))

        assertNull(store.accountName(id, 0))
    }

    /** A typed name that reads as an address is refused with the reason on every path that saves a name, and nothing is written (#3316). */
    @Test
    fun aTypedAddressLikeNameIsRefusedWithTheReasonAndNothingIsWritten() {
        val id = newWallet()
        store.addAccount(id)
        val saves = listOf<() -> Any>(
            { store.create(name = ADDRESS_LIKE, deviceGenerated = false, words = words, passphrase = null, nowMs = 2L) },
            { store.createSingleKey(name = ADDRESS_LIKE, privateKey = key, nowMs = 3L) },
            { store.renameWallet(id, ADDRESS_LIKE) },
            { store.renameAccount(id, 0, ADDRESS_LIKE) },
            { store.saveAccountProfile(id, 0, AccountProfile(name = ADDRESS_LIKE)) },
            // The batch base gives "0x71C7 0" and "0x71C7 1", which read as an address.
            { store.renameAccounts(id, listOf(0, 1), "0x71C7") },
        )

        assertEquals(List(saves.size) { ADDRESS_LIKE_NAME_REASON }, saves.map { save -> assertFailsWith<IllegalArgumentException> { save() }.message })
        assertEquals(listOf(id), store.list().map { it.id })
        assertEquals("Seed", store.meta(id)?.name)
        assertEquals(emptyMap(), store.accountNames(id, 2))
    }

    /** A batch base that is plain on its own but gives account names that read as an address is refused: the check reads each "<base> <index>" (#3316). */
    @Test
    fun aBatchBaseWhoseAccountNamesReadAsAnAddressIsRefused() {
        val id = newWallet()
        // "0x71C" alone is a name; "0x71C 0" joins to "0x71C0", which reads as an address.
        assertEquals("0x71C", typedDisplayNameOf("0x71C"))

        val refused = assertFailsWith<IllegalArgumentException> { store.renameAccounts(id, listOf(0), "0x71C") }

        assertEquals(ADDRESS_LIKE_NAME_REASON, refused.message)
        assertNull(store.accountName(id, 0))
    }

    /** A typed label that reads as an address is refused with the reason on every path that saves a label, and nothing is written (#3326). */
    @Test
    fun aTypedAddressLikeLabelIsRefusedWithTheReasonAndNothingIsWritten() {
        val id = newWallet()
        val saves = listOf<() -> Any>(
            { store.saveAccountProfile(id, 0, AccountProfile(label = ADDRESS_LIKE_LABEL)) },
            { store.changeAccountStyles(id, listOf(0), listOf(StyleChange.Label(ADDRESS_LIKE_LABEL))) },
            { store.saveWalletProfile(id, WalletProfile(label = ADDRESS_LIKE_LABEL)) },
        )

        assertEquals(List(saves.size) { ADDRESS_LIKE_NAME_REASON }, saves.map { save -> assertFailsWith<IllegalArgumentException> { save() }.message })
        assertEquals(AccountProfile(), store.accountProfile(id, 0))
        assertEquals(WalletProfile(), store.walletProfile(id))
    }

    /** A name saved before the check still loads, and stays when the rest of its profile changes (#3316). */
    @Test
    fun anAddressLikeNameSavedBeforeTheCheckStillLoadsAndIsKept() {
        val id = newWallet()
        val meta = assertNotNull(store.meta(id))
        session.putRecords(
            id,
            linkedMapOf(
                WalletRecords.accountRecord(0) to WalletRecords.encodeAccountProfile(AccountProfile(name = ADDRESS_LIKE)),
                WalletRecords.META to WalletRecords.encodeMeta(meta.copy(name = ADDRESS_LIKE, accountProfileRecords = setOf(0))),
            ),
            emptyList(),
        )
        val reopened = reopen()

        assertEquals(ADDRESS_LIKE, reopened.meta(id)?.name)
        assertEquals(ADDRESS_LIKE, reopened.accountName(id, 0))
        reopened.saveAccountProfile(id, 0, AccountProfile(name = ADDRESS_LIKE, colour = ProfileColour.TEAL))
        assertEquals(AccountProfile(name = ADDRESS_LIKE, colour = ProfileColour.TEAL), reopened.accountProfile(id, 0))
    }

    @Test
    fun aNameRecordRoundTrips() {
        assertEquals("Rent", WalletRecords.decodeName(WalletRecords.encodeName("Rent")))
    }
}
