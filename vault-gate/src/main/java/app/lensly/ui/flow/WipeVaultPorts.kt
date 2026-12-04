package app.lensly.ui.flow

import app.lensly.app.EntryGestureHolder
import app.lensly.app.VaultGate
import app.lensly.core.vault.VaultException
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * The [ShredPorts] for Wipe. The App Password goes through [PasswordAccepted.check]. The wipe removes the whole vault and resets the Hidden
 * Entry Gesture.
 *
 * It is the only call outside the vault that wipes it (FS-655 property 3), so it wipes only after its own check accepted the App
 * Password: [erase] takes the [PasswordAccepted] of that check. One from another check, or from before a check that did not accept, erases
 * nothing. Each accepted check allows one wipe.
 */
class WipeVaultPorts(
    private val gate: VaultGate,
    private val gestures: EntryGestureHolder? = null,
) : ShredPorts {

    /** What the last check gave if it accepted the App Password, until the wipe it allows. */
    private val unused = AtomicReference<PasswordAccepted?>(null)

    override suspend fun checkPassword(password: CharArray): ShredCheck =
        PasswordAccepted.check(gate, password).also { unused.set(it as? PasswordAccepted) }

    /**
     * Locks first, so the Vault Key is zeroed before any file goes. NonCancellable, so a wipe that has started runs to its end. Unless
     * [accepted] is the unused one of the last check, it is [ShredOutcome.UNAVAILABLE], and the vault is not touched.
     */
    override suspend fun erase(accepted: PasswordAccepted): ShredOutcome {
        if (!unused.compareAndSet(accepted, null)) return ShredOutcome.UNAVAILABLE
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
