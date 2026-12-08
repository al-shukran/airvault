package app.lensly.app

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.SecretStringScan
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The word and passphrase arrays that a key use reads from the record are zeroed when the use returns,
 * on every path, and the path from the record to the seed makes no String of them that the wipe would miss (#1916).
 */
class WalletStoreSecretWipeTest {
    private val keys = MemoryKeystore()

    @get:Rule
    val tmp = TemporaryFolder()

    private val words = List(23) { "abandon" } + "art"
    private val read = mutableListOf<WalletSecret>()
    private lateinit var session: VaultSession
    private lateinit var store: WalletStore

    @Before
    fun openVault() {
        session = VaultSession(VaultLayout(tmp.root), keys, ByteArray(32) { (it + 7).toByte() })
        store = WalletStore(session) { read += it }
    }

    @After
    fun closeVault() {
        session.close()
    }

    @Test
    fun withKeysZeroesTheWordsAndThePassphraseWhenItReturns() {
        val id = newWallet()

        store.withKeys(id) {
            // While the keys are in use, the arrays still hold the words and the passphrase.
            assertEquals(words, secretRead().words.map { String(it) })
            assertEquals("TREZOR", secretRead().passphrase?.let { String(it) })
        }

        assertAllZero(secretRead())
    }

    @Test
    fun withKeysZeroesTheWordsAndThePassphraseWhenTheUseFails() {
        val id = newWallet()

        assertFailsWith<IllegalStateException> { store.withKeys(id) { error("the caller failed") } }

        assertAllZero(secretRead())
    }

    /**
     * The source of the signing path, from the record to the seed, builds no String of the words or the passphrase, so the arrays the
     * tests above check are the only copies it makes. Mnemonic's side of the path is scanned in MnemonicTest.theCharArrayPathBuildsNoString.
     */
    @Test
    fun theSigningPathBuildsNoStringOfTheWordsOrThePassphrase() {
        val file = File(WALLET_STORE)
        assertTrue(file.isFile, "$WALLET_STORE is not found from ${File("").absolutePath}")

        assertEquals(
            emptyList(),
            SecretStringScan.findings(file.readText(), SIGNING_PATH),
            "$WALLET_STORE builds a String on the signing path",
        )
    }

    /** A Mnemonic wallet with a passphrase. The reads the store makes while creating it are cleared from [read]. */
    private fun newWallet(): String {
        val id = store.create(name = "Seed", deviceGenerated = false, words = words, passphrase = "TREZOR", nowMs = 1L)
        read.clear()
        return id
    }

    /** The one secret that the call under test read. */
    private fun secretRead(): WalletSecret.Mnemonic = assertIs<WalletSecret.Mnemonic>(read.single())

    private fun assertAllZero(secret: WalletSecret.Mnemonic) {
        assertTrue(secret.words.all { word -> word.all { it == '\u0000' } })
        assertTrue(assertNotNull(secret.passphrase).all { it == '\u0000' })
    }

    private companion object {
        const val WALLET_STORE = "src/main/java/app/lensly/app/WalletStore.kt"

        /** The declarations of the functions that carry the words and the passphrase from the record to the seed. */
        val SIGNING_PATH = listOf(
            "fun secret(id: String)",
            "fun mnemonicSecret(id: String)",
            "fun seedOf(secret: WalletSecret.Mnemonic)",
            "fun seedOf(id: String)",
            "fun <T> withKeys(id: String",
            "fun decodeSecret(bytes: ByteArray)",
            "fun readUtfChars(input: DataInputStream)",
        )
    }
}
