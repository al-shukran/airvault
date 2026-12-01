package app.lensly.core.vault

import android.os.Build
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import app.lensly.ui.camera.PhotoStore
import app.lensly.ui.isEmulator
import java.io.File
import java.security.GeneralSecurityException

/** What the device's Keystore provides for the vault key. */
data class DeviceSecurity(val strongBox: Boolean, val hardwareBacked: Boolean)
/** The vault's stored state is damaged, or its hardware key can no longer unwrap the vault key. */
open class VaultException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
/**
 * The hardware key needs a fresh device authentication, and the owner did not give one. The vault asks first, so a caller sees
 * this only after a cancel.
 */
class VaultAuthRequiredException(message: String, cause: Throwable? = null) : VaultException(message, cause)
/** Android deleted the hardware key, because the screen lock was removed or changed. The vault cannot be opened any more. */
class VaultKeyInvalidatedException(message: String, cause: Throwable? = null) : VaultException(message, cause)
/** The error for a Keystore refusal: a missing device authentication, a lost key, or any other failure. */
internal fun keystoreFailure(message: String, e: GeneralSecurityException): VaultException = when (e) {
    is UserNotAuthenticatedException -> VaultAuthRequiredException(message, e)
    is KeyPermanentlyInvalidatedException -> VaultKeyInvalidatedException(message, e)
    else -> VaultException(message, e)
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
 */
internal fun deviceIsEmulator(): Boolean {
    val hardware = Build.HARDWARE ?: return false
    val product = Build.PRODUCT ?: return false
    val fingerprint = Build.FINGERPRINT ?: return false
    return isEmulator(hardware, product, fingerprint)
}
/**
 * Shreds the files of the other side's photo folder that the folder of [side] holds no file of the same name for. The cover saves every
 * photo twice under one name, so a vault that never had a Duress Password holds a twin of each of its photos. After a promotion the old
 * vault's folder is the twin folder, and a file there without a twin was deleted from the promoted vault's gallery, which a never-promoted
 * vault does not show. The rest stay: no key opens them. The listing runs on the thread that seals the cover's photos (see
 * [PhotoStore.whileNoSaveRuns]), so a photo saved meanwhile keeps its twin and a file half written is not listed. The shredding runs after it.
 */
internal fun shredTwinlessPhotos(layout: VaultLayout, side: Int, shred: (File) -> Unit = ::shredPhotoFile) {
    val twinless = PhotoStore.whileNoSaveRuns {
        val kept = layout.photoDir(side).list().orEmpty().toSet()
        layout.photoDir(1 - side).listFiles().orEmpty().filter { it.name !in kept }
    }
    // Outside the sealer: a new photo has a new name, so none of these files gains a twin, and the vault's lock is not held while a video seals.
    twinless.forEach(shred)
}
