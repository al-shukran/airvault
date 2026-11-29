package app.lumio.pair

import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Reading one paired wallet by its folder, [PairedWallets.get]. A wallet the owner removed is not stored, so it reads as null, as [PairedWallets.list]
 * leaves it out. A wallet that is still stored, whose key then fails authentication, is a tamper signal: it must still throw.
 */
class PairedWalletsGetTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val layout by lazy { VaultLayout(File(tmp.root, "lumio-vault")) }
    // Lazy, because the rule creates the temporary folder only after the test instance is built.
    private val vault by lazy { Vault(layout, MemoryKeystore(), FakeClock(), KDF) }
    private lateinit var session: VaultSession

    @Test
    fun aRemovedWalletReadsAsNullAndIsNotListed() = runBlocking {
        openVault()
        val id = storeWallet()

        PairedWallets.delete(session, id)

        assertNull(PairedWallets.get(session, id))
        assertTrue(PairedWallets.list(session).isEmpty())
    }

    @Test
    fun aStoredWalletWhoseKeyFailsAuthenticationStillThrows() = runBlocking {
        openVault()
        val id = storeWallet()
        // Listing the wallets makes the session hold it as stored. Changing its key file afterwards leaves that listing as it was.
        assertEquals(listOf(id), PairedWallets.list(session).map { it.id })
        val keyFile = layout.walletKeyFile(id)
        val bytes = keyFile.readBytes()
        bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 1).toByte()
        keyFile.writeBytes(bytes)

        val failure = assertFailsWith<VaultException> { PairedWallets.get(session, id) }
        assertTrue(failure.message.orEmpty().contains("failed authentication"))
    }

    private fun storeWallet(): String =
        PairedWallets.save(session, PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Main"))), nowMs = 100L).id

    /** Creates the vault with [OPENER] and opens it. */
    private suspend fun openVault() {
        assertEquals(CreateResult.Created, vault.create(OPENER.toCharArray()))
        session = assertIs<UnlockResult.Unlocked>(vault.unlock(OPENER.toCharArray())).session
    }

    private companion object {
        const val OPENER = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
