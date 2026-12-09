package app.lensly.app

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.AccountAddresses
import app.lensly.core.wallet.BulkCap
import app.lensly.core.wallet.HdWallet
import app.lensly.core.wallet.Mnemonic
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.web3j.utils.Numeric

/** Storage round trips for both wallet kinds. */
class WalletStoreKindTest {
    private val keys = MemoryKeystore()

    @get:Rule
    val tmp = TemporaryFolder()

    private val words = List(23) { "abandon" } + "art"
    private val cap = BulkCap.DEFAULT.accounts
    private lateinit var session: VaultSession
    private lateinit var store: WalletStore

    @Before
    fun openVault() {
        session = VaultSession(VaultLayout(tmp.root), keys, ByteArray(32) { (it + 7).toByte() })
        store = WalletStore(session)
    }

    @After
    fun closeVault() {
        session.close()
    }

    /** The test key 0x4c08...2318, which has no funds and is used by no other fixture. */
    private val key: ByteArray = Numeric.hexStringToByteArray(KEY_HEX)

    private fun newSingleKey(): String = store.createSingleKey(name = "Imported", privateKey = key, nowMs = 5L)

    @Test
    fun aSingleKeyWalletHasOneAccountAndNoAccountKey() {
        val id = newSingleKey()

        val meta = assertNotNull(store.meta(id))
        assertEquals(WalletKind.SINGLE_KEY, meta.kind)
        assertEquals("Imported", meta.name)
        assertEquals(5L, meta.createdAtMs)
        assertEquals(false, meta.deviceGenerated)
        assertEquals(1, meta.accountCount)
        assertNull(meta.masterFingerprintHex)
        assertTrue(meta.accountKeys.isEmpty())
        assertEquals(listOf(id), store.list().map { it.id })
    }

    @Test
    fun theStoredKeyComesBackUnchanged() {
        val id = newSingleKey()

        val secret = assertIs<WalletSecret.SingleKey>(store.secret(id))

        assertContentEquals(key, secret.privateKey)
        secret.privateKey.fill(0)
    }

    /**
     * The metadata of a Single Key wallet stores the public key of its key, and its address is derived from that key, so its address is read
     * without its private key (#2661, #3142).
     */
    @Test
    fun aSingleKeyWalletStoresTheAddressOfItsKey() {
        val id = newSingleKey()

        val stored = WalletRecords.decodeMeta(id, assertNotNull(session.getRecord(id, WalletRecords.META)))

        assertContentEquals(AccountAddresses.publicKeyOfPrivateKey(key), stored.singleKeyPublicKey)
        assertEquals(KEY_ADDRESS, stored.singleKeyAddress)
        assertEquals(listOf(KEY_ADDRESS), WalletStore(session, secretSeam = { error("addresses read the key") }).addresses(id, 1))
    }

    @Test
    fun itsOnlyAccountIsTheAddressOfItsKey() {
        val id = newSingleKey()

        assertEquals(listOf(KEY_ADDRESS), store.addresses(id, 1))
    }

    @Test
    fun aSingleKeyWalletRefusesEveryGenerationRequest() {
        val id = newSingleKey()

        assertFailsWith<IllegalArgumentException> { store.addAccount(id) }
        assertFailsWith<IllegalArgumentException> { store.addAccounts(id, count = 1, cap = cap) }
        assertFailsWith<IllegalArgumentException> { store.addresses(id, count = 2) }
        assertEquals(1, store.meta(id)?.accountCount)
    }

    @Test
    fun anInvalidKeyIsNeverSaved() {
        assertFailsWith<IllegalArgumentException> {
            store.createSingleKey(name = "Zero", privateKey = ByteArray(32), nowMs = 1L)
        }
        assertFailsWith<IllegalArgumentException> {
            store.createSingleKey(name = "Short", privateKey = key.copyOf(31), nowMs = 1L)
        }
        assertEquals(emptyList(), store.list())
    }

    @Test
    fun anAccountOfAMnemonicWalletIsTheAddressOfItsIndex() {
        val wallet = HdWallet(Mnemonic.toSeed(words))
        val id = store.create(name = "Seed", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installAll(id)
        store.addAccount(id)

        assertEquals("0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb", store.accountAddress(id, 0))
        assertEquals(wallet.address(1), store.accountAddress(id, 1))
    }

    @Test
    fun anAccountTheWalletDoesNotHaveHasNoAddress() {
        val id = store.create(name = "Seed", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)

        assertFailsWith<IllegalArgumentException> { store.accountAddress(id, 1) }
        assertFailsWith<IllegalArgumentException> { store.accountAddress(id, -1) }
    }

    @Test
    fun theOnlyAccountOfASingleKeyIsTheAddressOfItsKey() {
        val id = newSingleKey()

        assertEquals(KEY_ADDRESS, store.accountAddress(id, 0))
        assertFailsWith<IllegalArgumentException> { store.accountAddress(id, 1) }
    }

    private companion object {
        const val KEY_HEX = "4c0883a69102937d6231471b5dbb6204fe5129617082792ae468d01a3f362318"
        const val KEY_ADDRESS = "0x2c7536E3605D9C16a7a3D7b1898e529396a65c23"
    }
}
