package app.lensly.ui.navigation

import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.registry.ProxyPolicy
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A Proxy Policy save whose App Password is the last wrong try the Failure Limits allow reports the erase, not a wrong password (#3113). */
class ProxyPolicyEraseTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun theLastAllowedWrongPasswordAnswersErased() = runBlocking {
        val clock = FakeClock()
        val vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), clock, KDF)
        val gate: VaultGate = testVaultGate(vault)
        assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
        gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
        assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            clock.advance(FailureDelay.MAX_CAP_MS + 1)
            assertEquals(PolicyOutcome.Rejected, savePolicy(gate, WRONG.toCharArray(), ProxyPolicy.REFUSE_ALL_PROXIES))
        }
        clock.advance(FailureDelay.MAX_CAP_MS + 1)

        assertEquals(PolicyOutcome.Erased, savePolicy(gate, WRONG.toCharArray(), ProxyPolicy.REFUSE_ALL_PROXIES))

        assertFalse(vault.exists(), "The vault was erased.")
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "wrongpassword"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
