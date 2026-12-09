package app.lensly.app

import app.lensly.core.vault.KeystoreBackend
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * [WalletStore.meta] reads the metadata, the base name and the Bitcoin, Solana and Algorand records in one batch, so the Keystore unwraps
 * the wallet's key once per read, not once per record. Every listing reads it for each wallet.
 */
class WalletStoreMetaReadTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = CountingKeystore(MemoryKeystore())
    private val words = List(23) { "abandon" } + "art"
    private lateinit var session: VaultSession
    private lateinit var store: WalletStore

    @Before
    fun openVault() {
        session = VaultSession(VaultLayout(tmp.root), keys, ByteArray(32) { (it + 3).toByte() })
        store = WalletStore(session)
    }

    @After
    fun closeVault() {
        session.close()
    }

    @Test
    fun theMetadataOfAWalletWithEveryAppUnwrapsItsKeyOnce() {
        val id = store.create(name = "Test", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installAll(id)
        session.listWallets()

        val before = keys.folderKeyCalls
        assertNotNull(store.meta(id))
        assertEquals(1, keys.folderKeyCalls - before)
    }
}

/** The in-memory Keystore, counting the wallet folder key lookups: each unwrap of a wallet's key makes one. */
private class CountingKeystore(private val inner: MemoryKeystore) : KeystoreBackend by inner {
    var folderKeyCalls = 0

    override fun folderKey(keyId: String): SecretKey? {
        folderKeyCalls++
        return inner.folderKey(keyId)
    }
}
