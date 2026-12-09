package app.lumio.pair

import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.Lumio110FailureState
import app.lensly.core.vault.Lumio110Vault
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A vault that Lumio 1.1.0 left, with its vault format 5 (#3059) and its version 7 failure state (#2229), opens after the update with its
 * paired wallets, and is not erased.
 */
class Lumio110VaultUnlockTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()
    private val clock = FakeClock()
    private val layout by lazy { VaultLayout(File(tmp.root, "lumio-vault")) }

    private fun vault(readsLumio110: Boolean) = Vault(layout, keys, clock, KDF, readsLumio110 = readsLumio110)

    @Test
    fun aVaultOfLumio110OpensAfterTheUpdate() = runBlocking {
        val id = storeWalletAsLumio110()

        val session = assertIs<UnlockResult.Unlocked>(vault(readsLumio110 = true).unlock(OPENER.toCharArray())).session

        assertEquals(listOf(id), PairedWallets.list(session).map { it.id })
    }

    @Test
    fun aVaultWithoutTheLumio110ReaderIsErased() = runBlocking {
        storeWalletAsLumio110()

        // The defects of #2229 and #3059: the version 7 copies read as unverified, and the format 5 header does not verify, so the unlock
        // erases the vault before it checks the password.
        assertIs<UnlockResult.Erased>(vault(readsLumio110 = false).unlock(OPENER.toCharArray()))
        Unit
    }

    /** Creates the vault, stores a paired wallet, and leaves the vault files and the failure state as Lumio 1.1.0 wrote them. Returns the wallet's id. */
    private suspend fun storeWalletAsLumio110(): String {
        val vault = vault(readsLumio110 = true)
        assertEquals(CreateResult.Created, vault.create(OPENER.toCharArray()))
        val session = assertIs<UnlockResult.Unlocked>(vault.unlock(OPENER.toCharArray())).session
        val id = PairedWallets.save(session, PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Main"))), nowMs = 100L).id
        Lumio110Vault.rewrite(layout, keys, clock, OPENER)
        Lumio110FailureState.rewrite(layout.root, keys, clock)
        return id
    }

    private companion object {
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
