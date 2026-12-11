package app.lensly.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.lensly.core.vault.Argon2Kdf
import app.lensly.core.vault.KdfCalibration
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.PasswordForm
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.camera.GalleryScreen
import app.lensly.ui.camera.PhotoStore
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.gate.UnlockScreen
import java.util.Arrays
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The media folder that [password] opens, with the photo key of that vault. Null when it is not a password of this vault, or the vault
 * cannot be read. It goes through [Vault.unlock], so it behaves as any unlock: the Failure Delay counts gallery guesses too, and the
 * Duress Password erases the real vault, promotes the Decoy Vault and opens the promoted vault's folder, with no wrong try counted. It
 * returns as soon as the unlock has, for every password, and never waits for the cleanup of a promotion. The session is handed to
 * [Vault.closeAfterCleanup], which closes it at once, or when the cleanup that needs it ends, so the vault stays locked. NonCancellable, so
 * a session that opened is always closed. [password] is zeroed by the vault. A wrong try that is the
 * owner's last allowed one erases the vault, and [onErased] runs instead of a folder.
 *
 * With no vault, [Vault.unlock] refuses at once. The gate then spends the stretches that a wrong try on a vault spends (one, or two for a
 * password not in NFC), each as [stretchPass] runs until a vault's stretch time has passed, so the time of a try does not tell whether a
 * vault exists (#3477). The password is not stretched, and nothing is read, counted, saved or erased.
 */
suspend fun galleryStoreFor(
    vault: Vault,
    layout: VaultLayout,
    password: CharArray,
    onErased: () -> Unit = {},
    stretchPass: () -> Unit = ::stretchPassOnFixedInput,
): PhotoStore? =
    withContext(NonCancellable) {
        // Both are read before the unlock, which zeroes the password.
        val noVault = !vault.exists()
        val stretches = stretchesOfAWrongTry(password)
        try {
            when (val result = vault.unlock(password)) {
                is UnlockResult.Unlocked -> {
                    val session = result.session
                    try {
                        PhotoStore.of(layout, side = session.side, privateKey = session.photoPrivateKey())
                    } finally {
                        vault.closeAfterCleanup(session)
                    }
                }
                UnlockResult.Rejected -> {
                    if (noVault) withContext(Dispatchers.Default) { repeat(stretches) { spendStretchTime(stretchPass) } }
                    null
                }
                UnlockResult.Erased -> {
                    onErased()
                    null
                }
            }
        } catch (e: VaultException) {
            null
        }
    }

/** The stretches of a wrong try on a vault: one, and one more for the NFC form of a password that is not in NFC. */
private fun stretchesOfAWrongTry(password: CharArray): Int {
    val nfc = PasswordForm.nfcOrNull(password) ?: return 1
    nfc.fill(NUL)
    return 2
}

/**
 * The time of one stretch of a vault, whose parameters were calibrated to take about [KdfCalibration.TARGET_MS] on this device. No
 * calibration is kept before setup, so [stretchPass] runs until that time has passed, at most [KdfCalibration.MAX_ITERATIONS] times, as
 * the calibration's iterations are.
 */
private fun spendStretchTime(stretchPass: () -> Unit) {
    val started = System.nanoTime()
    var passes = 0
    do {
        stretchPass()
        passes++
    } while ((System.nanoTime() - started) / 1_000_000L < KdfCalibration.TARGET_MS && passes < KdfCalibration.MAX_ITERATIONS)
}

/** One Argon2 pass at the calibration's first memory, on a fixed input that is not secret, under a zero salt. The result is discarded. */
private fun stretchPassOnFixedInput() {
    val input = FIXED_INPUT.toCharArray()
    try {
        Arrays.fill(Argon2Kdf.derive(input, ByteArray(SALT_BYTES), FIXED_PASS), 0)
    } finally {
        input.fill(NUL)
    }
}

private const val FIXED_INPUT = "lensly.gallery.no-vault"
private const val SALT_BYTES = 16
private const val NUL = 0.toChar()
private val FIXED_PASS = KdfParams(memoryKiB = KdfCalibration.DEFAULT_MEMORY_KIB, iterations = 1)

/**
 * The gallery as the camera opens it. It asks for a vault password first, then shows the folder that the password opens. A wrong
 * password clears the field and says nothing, as the hidden area's gate does. Each visit asks again, and leaving the screen drops the
 * photos. Before the first setup there is no vault, so every password is refused as a wrong one: the gate looks and acts as it does after
 * setup, and no photo is read, counted or shown.
 */
@Composable
fun GalleryGate(vault: Vault, onBack: () -> Unit, onErased: () -> Unit) {
    val context = LocalContext.current
    val layout = VaultLayout.of(context)
    val scope = rememberCoroutineScope()
    val buffer = remember { PasswordBuffer() }
    var length by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var store by remember { mutableStateOf<PhotoStore?>(null) }
    // Leaving the gallery zeroes its photo key, so no key outlives the screen that held it.
    DisposableEffect(Unit) {
        onDispose {
            buffer.clear()
            store?.close()
        }
    }

    val opened = store
    if (opened != null) {
        GalleryScreen(store = opened, onBack = onBack)
    } else {
        HiddenBackdrop {
            UnlockScreen(
                length = length,
                busy = busy,
                onKey = { c ->
                    if (!busy && buffer.append(c)) length = buffer.length
                },
                onBackspace = {
                    if (!busy) {
                        buffer.backspace()
                        length = buffer.length
                    }
                },
                onSubmit = submit@{
                    if (busy || buffer.isEmpty()) return@submit
                    val password = buffer.toCharArray()
                    buffer.clear()
                    length = 0
                    busy = true
                    scope.launch {
                        val loaded = galleryStoreFor(vault, layout, password, onErased)
                        // The screen may have been left while the password was checked. Then no screen holds the key, so it is zeroed here.
                        if (isActive) store = loaded else loaded?.close()
                        busy = false
                    }
                },
            )
        }
    }
}
