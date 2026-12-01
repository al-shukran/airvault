package app.lensly.ui.flow

import app.lensly.app.EntryGestureHolder
import app.lensly.app.VaultGate
import app.lensly.core.vault.VaultException
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * The [ShredPorts] for Wipe. The App Password goes through [checkAppPassword]. The wipe removes the whole vault and resets the Hidden
 * Entry Gesture.
 *
 * It is the only call outside the vault that wipes it (FS-655 property 3), so it wipes only after its own check accepted the App
 * Password: [erase] without that check, or after a check that did not accept, erases nothing. Each accepted check allows one wipe.
 */
class WipeVaultPorts(
    private val gate: VaultGate,
    private val gestures: EntryGestureHolder? = null,
) : ShredPorts {

    /** True from a check that accepted the App Password until the wipe it allows. */
    private val checked = AtomicBoolean(false)

    override suspend fun checkPassword(password: CharArray): PasswordCheck =
        checkAppPassword(gate, password).also { checked.set(it == PasswordCheck.Accepted) }

    /**
     * Locks first, so the Vault Key is zeroed before any file goes. NonCancellable, so a wipe that has started runs to its end. Without an
     * accepted check it is [ShredOutcome.UNAVAILABLE], and the vault is not touched.
     */
    override suspend fun erase(): ShredOutcome {
        if (!checked.getAndSet(false)) return ShredOutcome.UNAVAILABLE
        return withContext(Dispatchers.IO + NonCancellable) {
            gate.lock()
            try {
                gate.vault.wipe()
                val gestureReset = gestures?.reset() ?: true
                // A reset that failed leaves the old gesture in place, so the wipe is not reported as complete.
                if (gestureReset) ShredOutcome.ERASED else ShredOutcome.UNAVAILABLE
            } catch (e: VaultException) {
                ShredOutcome.UNAVAILABLE
            } catch (e: GeneralSecurityException) {
                ShredOutcome.UNAVAILABLE
            } catch (e: ProviderException) {
                ShredOutcome.UNAVAILABLE
            }
        }
    }
}
