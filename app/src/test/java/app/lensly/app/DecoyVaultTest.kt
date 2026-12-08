package app.lensly.app

import app.lensly.core.registry.UnknownCallPolicy
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.DuressResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DecoyVaultTest {
    private val keys = MemoryKeystore()

    @get:Rule
    val tmp = TemporaryFolder()

    private fun decoy(folder: String, seed: Int): VaultSession =
        VaultSession(VaultLayout(File(tmp.root, folder)), keys, ByteArray(32) { (it * seed + 5).toByte() }, side = 1)

    /** The seed words of the one wallet [session] holds after the populate step ran. */
    private fun populatedWords(session: VaultSession): List<String> {
        DecoyVault.populate(session)
        val store = WalletStore(session)
        val wallet = store.list().single()
        assertEquals(DecoyVault.WALLET_NAME, wallet.name)
        return (store.secret(wallet.id) as WalletSecret.Mnemonic).words.map { String(it) }
    }

    @Test
    fun thePopulateStepLeavesOneNamedWalletWithAWordSeed() {
        val session = decoy("first", seed = 11)

        val words = populatedWords(session)

        assertEquals(24, words.size)
        assertEquals(1, WalletStore(session).list().size)
        session.close()
    }

    /** The setup as the Settings screen runs it: the real vault's settings, read from the real session, go into the decoy. */
    @Test
    fun theDecoyOpenedByTheDuressPasswordHoldsTheSettingsOfTheRealVault() {
        val vault = Vault(VaultLayout(File(tmp.root, "vault")), keys, FakeClock(), KDF)
        val settings = AppSettings(
            hideDelay = HideDelay(minMs = 200L, maxMs = 2_000L),
            unknownCallPolicy = UnknownCallPolicy.REFUSE,
        )
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            val real = (vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session
            SettingsStore(real).save(settings)
            val copied = SettingsStore(real).load()
            assertEquals(
                DuressResult.Enabled,
                vault.setDuress(real, DURESS.toCharArray(), DecoyVault::populate) { DecoyVault.fillRecords(it, copied) },
            )
            real.close()

            val opened = vault.unlock(DURESS.toCharArray())
            assertTrue(opened is UnlockResult.Unlocked, "Expected Unlocked but was $opened")
            val decoy = opened.session
            assertEquals(settings, SettingsStore(decoy).load())
            assertEquals(DecoyVault.WALLET_NAME, WalletStore(decoy).list().single().name)
            decoy.close()
        }
    }

    @Test
    fun eachDecoyGetsItsOwnRandomSeed() {
        val first = decoy("first", seed = 11)
        val second = decoy("second", seed = 13)

        assertNotEquals(populatedWords(first), populatedWords(second))
        first.close()
        second.close()
    }

    @Test
    fun theSeedIsNotEmpty() {
        val session = decoy("seed", seed = 17)

        assertTrue(populatedWords(session).all { it.isNotBlank() })
        session.close()
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val DURESS = "Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
