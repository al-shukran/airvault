package app.lensly.app

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import java.util.UUID
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A stored wallet secret that cannot be read, in each way it can fail: the sealed record does not open, the record decodes to a form the
 * record format never writes, or the words decode but make no seed. Each is [UnreadableSecret], so every caller treats it as an unreadable
 * wallet; only a wallet with no secret record has no secret (#2996).
 */
class UnreadableSecretStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val words = List(23) { "abandon" } + "art"
    private lateinit var session: VaultSession
    private lateinit var store: WalletStore

    @Before
    fun openVault() {
        session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it + 5).toByte() })
        store = WalletStore(session)
    }

    @After
    fun closeVault() {
        session.close()
    }

    /** The secret file is there but does not open (its sealed bytes were changed), so getRecord gives null. That is not a missing wallet. */
    @Test
    fun aSecretRecordThatDoesNotOpenIsUnreadable() {
        val id = newWallet()
        val file = VaultLayout(tmp.root).walletRecordFile(id, WalletRecords.SECRET)
        val sealed = file.readBytes()
        sealed[sealed.size / 2] = (sealed[sealed.size / 2].toInt() xor 1).toByte()
        file.writeBytes(sealed)

        assertFailsWith<UnreadableSecret> { store.secret(id) }
        assertFailsWith<UnreadableSecret> { store.addresses(id, 1) }
    }

    @Test
    fun aWalletWithNoSecretRecordHasNoSecret() {
        assertNull(store.secret(UUID.randomUUID().toString()))
    }

    /** A word count above 24 is refused by the decode's own check, an IllegalArgumentException. */
    @Test
    fun aSecretThatTheDecodeRefusesIsUnreadable() {
        val id = newWallet()
        val bytes = WalletRecords.encodeSecret(words, null)
        bytes[1] = 25 // the word count, after the record version
        session.putRecord(id, WalletRecords.SECRET, bytes)

        val e = assertFailsWith<UnreadableSecret> { store.secret(id) }
        assertIs<IllegalArgumentException>(e.cause)
    }

    /** Twelve words decode, but a seed needs a valid 24-word Mnemonic. */
    @Test
    fun aSecretThatDecodesButMakesNoSeedIsUnreadable() {
        val id = newWallet()
        session.putRecord(id, WalletRecords.SECRET, WalletRecords.encodeSecret(words.take(12), null))

        assertFailsWith<UnreadableSecret> { store.addresses(id, 1) }
        assertFailsWith<UnreadableSecret> { store.withKeys(id) {} }
    }

    private fun newWallet(): String = store.create(name = "FIRST", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
}
