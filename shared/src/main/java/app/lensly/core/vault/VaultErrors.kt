package app.lensly.core.vault

import android.os.Build
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import app.lensly.ui.isEmulator
import java.security.GeneralSecurityException

/**
 * What the device's Keystore provides for the vault key. [probeFailed] is true when the probe stopped on a Keystore error: it then reports
 * [hardwareBacked] false, but that says nothing about the device, which may still hold a hardware-backed key.
 */
data class DeviceSecurity(val strongBox: Boolean, val hardwareBacked: Boolean, val probeFailed: Boolean = false)
/** The vault's stored state is damaged, or its hardware key can no longer unwrap the vault key. */
open class VaultException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
/**
 * The hardware key needs a fresh device authentication, and the owner did not give one. The vault asks first, so a caller sees
 * this only after a cancel.
 */
class VaultAuthRequiredException(message: String, cause: Throwable? = null) : VaultException(message, cause)
/** Android deleted the hardware key, because the screen lock was removed or changed. The vault cannot be opened any more. */
class VaultKeyInvalidatedException(message: String, cause: Throwable? = null) : VaultException(message, cause)
/**
 * The Keystore threw a transient error instead of giving a verdict on a key or a copy of the vault's state. When the fault comes before
 * the password check (while the header or the Failure Delay state is read), the vault was not erased and the try was not counted. A fault
 * later in the check counts the try as any cut-short check does, and on the last allowed try a hardware step that cannot finish still
 * erases the vault, even with the right password. The owner can try again once the Keystore answers.
 */
class VaultKeystoreUnavailableException(message: String, cause: Throwable? = null) : VaultException(message, cause)

/**
 * The Keystore refused a key that works only while the device is unlocked (#3812). It says nothing about the password or the vault's
 * files, so it never counts a try, erases, or turns biometric unlock off: every path that would do so on a [VaultException] rethrows it.
 */
class VaultDeviceLockedException(cause: Throwable? = null) :
    VaultException("The device is locked, so the Keystore refused the vault's key.", cause)
/** The error for a Keystore refusal: a missing device authentication, a lost key, or any other failure. Used by :vault. */
fun keystoreFailure(message: String, e: GeneralSecurityException): VaultException = when (e) {
    is UserNotAuthenticatedException -> VaultAuthRequiredException(message, e)
    is KeyPermanentlyInvalidatedException -> VaultKeyInvalidatedException(message, e)
    else -> VaultKeystoreUnavailableException(message, e)
}
/** What the gate says for a vault in another format. It names no secret. */
const val VAULT_FORMAT_CHANGED = "The vault format changed. Restore your wallets from their seed phrases."
/** What the gate says for vault files without a whole vault. It names no secret. */
const val VAULT_DAMAGED =
    "The vault files are incomplete, so this device cannot open or create a vault. Clear the app's data to start again."
/**
 * `unlock.bin` is in another format than this build reads. It cannot be verified, so an unlock erases the vault, and nothing is migrated: the
 * owner restores the wallets from their seed phrases into a new vault.
 */
class VaultFormatChangedException : VaultException(VAULT_FORMAT_CHANGED)
/**
 * True on an emulator, through the same check the secure-window rule uses. JVM tests have no device values, so a
 * missing one counts as a real device.
 * Used by :vault.
 */
fun deviceIsEmulator(): Boolean {
    val hardware = Build.HARDWARE ?: return false
    val product = Build.PRODUCT ?: return false
    val fingerprint = Build.FINGERPRINT ?: return false
    return isEmulator(hardware, product, fingerprint)
}
