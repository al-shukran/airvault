package app.lensly.core.vault

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Lumio reads the vault format 5 that Lumio 1.1.0 wrote, so a vault of that release opens after the update (#3059), and every file it
 * writes for that vault keeps format 5. Lensly still erases a format 5 vault.
 */
class Lumio110VaultFormatTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()
    private val clock = FakeClock()
    private val layout by lazy { VaultLayout(File(tmp.root, "vault")) }
    private var erased = 0

    private fun vault(readsLumio110: Boolean = true) =
        Vault(layout, keys, clock, KDF, onErased = { erased++ }, readsLumio110 = readsLumio110)

    private fun attempt(vault: Vault, password: String): UnlockResult = runBlocking { vault.unlock(password.toCharArray()) }

    private fun unlocked(vault: Vault, password: String): VaultSession = assertIs<UnlockResult.Unlocked>(attempt(vault, password)).session

    /** A vault of Lumio 1.1.0 that holds one wallet. Returns the wallet's id. */
    private fun lumio110Vault(): String {
        val vault = vault()
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        val session = unlocked(vault, APP)
        val id = session.createWallet()
        session.close()
        Lumio110Vault.rewrite(layout, keys, clock, APP)
        return id
    }

    private fun formats(): Pair<Byte, Byte> = layout.header.readBytes()[4] to layout.vaultKey.readBytes()[4]

    @Test
    fun aVaultOfLumio110OpensWithItsWallets() {
        val id = lumio110Vault()

        val session = unlocked(vault(), APP)

        assertEquals(listOf(id), session.listWallets())
        assertEquals(0, erased)
        assertEquals(LUMIO_110_VAULT_FORMAT to LUMIO_110_VAULT_FORMAT, formats())
    }

    @Test
    fun lenslyErasesAVaultOfFormat5() {
        lumio110Vault()

        assertEquals(UnlockResult.Erased, attempt(vault(readsLumio110 = false), APP))
        assertFalse(layout.exists())
        assertEquals(1, erased)
    }

    @Test
    fun aWrongPasswordIsAWrongTryAndTheRightOneStillOpens() {
        lumio110Vault()
        val vault = vault()

        assertEquals(UnlockResult.Rejected, attempt(vault, WRONG))
        clock.advance(FailureDelay.LEARNING_CAP_MS)
        unlocked(vault, APP)
        assertEquals(0, erased)
    }

    @Test
    fun aNewPasswordKeepsFormat5() {
        lumio110Vault()
        val vault = vault()

        assertEquals(CreateResult.Created, runBlocking { vault.rekey(unlocked(vault, APP), CHANGED.toCharArray()) })

        assertEquals(LUMIO_110_VAULT_FORMAT to LUMIO_110_VAULT_FORMAT, formats())
        clock.advance(FailureDelay.LEARNING_CAP_MS)
        assertEquals(UnlockResult.Rejected, attempt(vault, APP))
        clock.advance(FailureDelay.LEARNING_CAP_MS)
        unlocked(vault, CHANGED)
    }

    @Test
    fun aDuressPasswordOfLumio110PromotesItsDecoy() {
        val vault = vault()
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        val real = unlocked(vault, APP)
        val decoyWallet = arrayOfNulls<String>(1)
        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { decoyWallet[0] = it.createWallet() } })
        runBlocking { vault.awaitPhotoCopies() }
        real.close()
        Lumio110Vault.rewrite(layout, keys, clock, APP, DURESS)

        val promoted = unlocked(vault(), DURESS)

        assertEquals(listOf(assertNotNull(decoyWallet[0])), promoted.listWallets())
        assertEquals(LUMIO_110_VAULT_FORMAT to LUMIO_110_VAULT_FORMAT, formats())
    }

    @Test
    fun aDuressPasswordSetAfterTheUpdateKeepsFormat5() {
        lumio110Vault()
        val vault = vault()
        val real = unlocked(vault, APP)

        assertEquals(DuressResult.Enabled, runBlocking { vault.setDuress(real, DURESS.toCharArray()) { it.createWallet() } })
        runBlocking { vault.awaitPhotoCopies() }

        assertEquals(LUMIO_110_VAULT_FORMAT to LUMIO_110_VAULT_FORMAT, formats())
        clock.advance(FailureDelay.LEARNING_CAP_MS)
        unlocked(vault(), DURESS)
    }

    @Test
    fun theVaultKeyOpensAVaultOfLumio110() {
        lumio110Vault()
        val vault = vault()
        val vaultKey = unlocked(vault, APP).copyOfVaultKey()

        assertNotNull(runBlocking { vault().unlockWithVaultKey(vaultKey, 0) })
    }

    @Test
    fun aKeyFileOfAnotherFormatThanItsHeaderErasesTheVault() {
        val vault = vault()
        assertEquals(CreateResult.Created, runBlocking { vault.create(APP.toCharArray()) })
        val current = layout.vaultKey.readBytes()
        Lumio110Vault.rewrite(layout, keys, clock, APP)
        layout.vaultKey.writeBytes(current)
        val store = FailureStore(layout.root, keys)
        store.recordKeyFile(store.load(clock), VaultKeyFile.digestOf(current), clock)

        assertEquals(UnlockResult.Erased, attempt(vault(), APP))
        assertFalse(layout.exists())
    }

    private companion object {
        const val APP = "TEST_ONLY_q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "TEST_ONLY_Zx8#Vb2!Nm5\$Qw7%Ld4"
        const val DURESS = "TEST_ONLY_Gh5%Rt8!Yu2#Pk6@Ws3Fn"
        const val CHANGED = "TEST_ONLY_Mk3#Jd9!Xc6@Bv1Lq5Sy"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
