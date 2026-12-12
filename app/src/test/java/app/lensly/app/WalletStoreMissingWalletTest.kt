package app.lensly.app

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import kotlin.test.assertFailsWith
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A change to a wallet or an account that is no longer in the vault is refused as [UnreadableWallet], as one that cannot be read is (#3700).
 * Every profile and rename screen sends that refusal to the notice that the wallet could not be read, so none of them shows the vault's
 * message, which names the internal wallet id.
 */
@RunWith(RobolectricTestRunner::class)
class WalletStoreMissingWalletTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy { VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it + 5).toByte() }) }

    private fun store(): Pair<WalletStore, String> {
        val store = WalletStore(session)
        val id = store.create(name = "Seed wallet", deviceGenerated = false, words = List(23) { "abandon" } + "art", passphrase = null, nowMs = 1L)
        store.installAll(id)
        return store to id
    }

    @Test
    fun aChangeToAWalletNoLongerThereIsRefusedAsUnreadable() {
        val (store, missing) = store()
        session.deleteWallet(missing)
        assertFailsWith<UnreadableWallet> { store.changeAccountStyles(missing, listOf(0), listOf(StyleChange.Reset)) }
        assertFailsWith<UnreadableWallet> { store.renameAccounts(missing, listOf(0), "Base") }
        assertFailsWith<UnreadableWallet> { store.saveAccountProfile(missing, 0, AccountProfile(label = "x")) }
        assertFailsWith<UnreadableWallet> { store.renameWallet(missing, "Name") }
        assertFailsWith<UnreadableWallet> { store.saveWalletProfile(missing, WalletProfile(label = "x")) }
    }

    @Test
    fun aChangeToAnAccountNoLongerThereIsRefusedAsUnreadable() {
        val (store, id) = store()
        assertFailsWith<UnreadableWallet> { store.changeAccountStyles(id, listOf(7), listOf(StyleChange.Reset)) }
        assertFailsWith<UnreadableWallet> { store.renameAccounts(id, listOf(7), "Base") }
        assertFailsWith<UnreadableWallet> { store.saveAccountProfile(id, 7, AccountProfile(label = "x")) }
    }
}
