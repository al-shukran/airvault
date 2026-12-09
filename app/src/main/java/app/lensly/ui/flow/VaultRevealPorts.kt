package app.lensly.ui.flow

import app.lensly.app.UnreadableSecret
import app.lensly.app.VaultGate
import app.lensly.app.WalletSecret
import app.lensly.app.WalletStore
import app.lensly.core.wallet.Mnemonic
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The app's [RevealPorts] for one wallet. The App Password is checked through the same unlock as the gate, so the Failure
 * Delay applies. The secret is read from the open session, and only after the owner has asked to see it.
 */
internal class VaultRevealPorts(
    private val gate: VaultGate,
    private val walletId: String,
) : RevealPorts {

    override suspend fun checkPassword(password: CharArray): PasswordCheck = checkAppPassword(gate, password)

    /** Reads the secret from the open session. A Single Key's bytes are zeroed by [RevealedSecret.ofKey]. */
    override suspend fun loadSecret(): SecretLoad = withContext(Dispatchers.IO) {
        val session = gate.openSession() ?: return@withContext SecretLoad.Locked
        try {
            when (val secret = WalletStore(session).secret(walletId)) {
                // The words go into a Mnemonic that the RevealedSecret owns, and wipes when the secret is cleared. The
                // passphrase becomes text here, because the screen shows it as text.
                is WalletSecret.Mnemonic -> try {
                    val mnemonic = Mnemonic.ofChars(secret.words)
                    SecretLoad.Loaded(RevealedSecret.ofMnemonic(mnemonic, secret.passphrase?.let { String(it) }))
                } finally {
                    secret.wipe()
                }
                is WalletSecret.SingleKey -> SecretLoad.Loaded(RevealedSecret.ofKey(secret.privateKey))
                null -> SecretLoad.Unavailable
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            // A closed session or a damaged vault. Only a session that was closed means the vault was locked meanwhile.
            if (gate.openSession() == null) SecretLoad.Locked else SecretLoad.Unavailable
        } catch (e: UnreadableSecret) {
            // A secret record that does not open or does not decode. The screen says the wallet could not be read, and nothing is shown.
            SecretLoad.Unreadable
        } catch (e: IOException) {
            SecretLoad.Unavailable
        } catch (e: IllegalArgumentException) {
            // Stored words that decode but are not a Mnemonic: the wallet could not be read.
            SecretLoad.Unreadable
        }
    }
}
