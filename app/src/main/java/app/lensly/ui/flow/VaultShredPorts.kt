package app.lensly.ui.flow

import app.lensly.app.VaultGate
import app.lensly.app.WalletStore
import app.lensly.core.vault.VaultDeviceLockedException
import app.lensly.core.vault.VaultException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

// The app's ShredPorts for Delete Wallet and Remove Duress Password. Wipe, the one that erases the whole vault, is WipeVaultPorts in
// :vault-gate, which checks the App Password itself before it wipes.

/**
 * The app's [ShredPorts] for Delete Wallet. The App Password goes through [PasswordAccepted.check], and the erase crypto-shreds
 * one wallet through the open session. The other wallets are not touched.
 */
internal class DeleteWalletPorts(
    private val gate: VaultGate,
    private val walletId: String,
) : ShredPorts {

    override suspend fun checkPassword(password: CharArray): ShredCheck = PasswordAccepted.check(gate, password)

    /** NonCancellable, so leaving the screen cannot stop the shred half way. */
    override suspend fun erase(accepted: PasswordAccepted): ShredOutcome = withContext(Dispatchers.IO + NonCancellable) {
        val session = gate.openSession() ?: return@withContext ShredOutcome.LOCKED
        try {
            WalletStore(session).delete(walletId)
            ShredOutcome.ERASED
        } catch (e: CancellationException) {
            throw e
        } catch (e: VaultException) {
            // The wallet is already gone. Only its Keystore key is left, and the next unlock deletes it. Listed before
            // IllegalStateException, which VaultException extends.
            ShredOutcome.ERASED_KEY_PENDING
        } catch (e: IllegalStateException) {
            // A closed session. The vault was locked while the erase was starting.
            if (gate.openSession() == null) ShredOutcome.LOCKED else ShredOutcome.UNAVAILABLE
        } catch (e: IOException) {
            ShredOutcome.UNAVAILABLE
        } catch (e: IllegalArgumentException) {
            ShredOutcome.UNAVAILABLE
        }
    }
}

/**
 * The app's [ShredPorts] for Remove Duress Password. The App Password goes through [PasswordAccepted.check]. The erase removes the
 * Duress Password, through the open session. NonCancellable, so a removal that has started runs to its end.
 */
internal class RemoveDuressPorts(private val gate: VaultGate) : ShredPorts {

    override suspend fun checkPassword(password: CharArray): ShredCheck = PasswordAccepted.check(gate, password)

    override suspend fun erase(accepted: PasswordAccepted): ShredOutcome = withContext(Dispatchers.IO + NonCancellable) {
        val session = gate.openSession() ?: return@withContext ShredOutcome.LOCKED
        try {
            gate.removeDuress(session)
            ShredOutcome.ERASED
        } catch (e: CancellationException) {
            throw e
        } catch (e: VaultDeviceLockedException) {
            // Nothing was removed. The screen leaves as for a lock (#3820).
            ShredOutcome.LOCKED
        } catch (e: VaultException) {
            ShredOutcome.UNAVAILABLE
        } catch (e: IllegalStateException) {
            // A closed session. The vault was locked while the removal was starting.
            if (gate.openSession() == null) ShredOutcome.LOCKED else ShredOutcome.UNAVAILABLE
        } catch (e: IOException) {
            ShredOutcome.UNAVAILABLE
        }
    }
}
