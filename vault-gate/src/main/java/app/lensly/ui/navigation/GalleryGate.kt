package app.lensly.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lensly.app.VaultGate
import app.lensly.core.vault.Argon2Kdf
import app.lensly.core.vault.KdfCalibration
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.PasswordForm
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultException
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.camera.GalleryScreen
import app.lensly.ui.camera.PhotoStore
import app.lensly.ui.gate.PasswordBuffer
import app.lensly.ui.gate.UnlockScreen
import java.util.Arrays
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The media folder that [password] opens, with the photo key of that vault. Null when it is not a password of this vault, or the vault
 * cannot be read. It goes through [Vault.unlock], so it behaves as any unlock: the Failure Delay counts gallery guesses too, and the
 * Duress Password erases the real vault, promotes the Decoy Vault and opens the promoted vault's folder, with no wrong try counted. It
 * returns as soon as the unlock has, for every password, and never waits for the cleanup of a promotion. The session is handed to
 * [release], by default [Vault.closeAfterCleanup], which closes it at once, or when the cleanup that needs it ends, so the vault stays
 * locked. [GalleryGate] passes [VaultGate.release], which runs the app's purge first, in the background (#3723). NonCancellable, so
 * a session that opened is always closed. [password] is zeroed by the vault. A wrong try that is the
 * owner's last allowed one erases the vault, and [onErased] runs instead of a folder.
 *
 * Before it looks at the password or at the vault, the gate runs [Vault.deviceCheck], which asks for a device authentication whenever
 * the hardware step of an unlock would, and a little sooner. Every password that an unlock checks runs that step, so without this check
 * a try on a vault would ask and a try with no vault would not. With it, a try asks the same before setup, with a vault, during a
 * Failure Delay and after an erase, whatever the password. An authentication that passes it still covers the hardware step, and no
 * second prompt follows, while the try reaches that step within the margin between the two windows and the check key can be used (see
 * [Vault.deviceCheck]). A check the owner declines, or whose prompt fails, ends the try as a refused password does: the result is null,
 * the password is zeroed, and nothing is stretched, read, counted or erased. On a device where the check key cannot be used, such as one
 * with no screen lock, the gate goes on to the unlock without the check. A prompt that the unlock then shows is the unlock's own:
 * declining it leaves the try counted, and on the last allowed try it erases the vault, whichever password was typed.
 *
 * With no vault, [Vault.unlock] refuses at once. The gate then spends the stretches that a wrong try on a vault spends (one, or two for a
 * password not in NFC), each as [stretchPass] runs until a vault's stretch time has passed, so the time of a try does not tell whether a
 * vault exists (#3477). It then calls the device check key once more ([Vault.spendDeviceCheckKeyUse]), as a wrong try on a vault runs one
 * hardware-backed unwrap after its stretch. The password is not stretched, and nothing is read, counted, saved or erased.
 */
suspend fun galleryStoreFor(
    vault: Vault,
    layout: VaultLayout,
    password: CharArray,
    onErased: () -> Unit = {},
    stretchPass: () -> Unit = ::stretchPassOnFixedInput,
    release: (VaultSession) -> Unit = vault::closeAfterCleanup,
): PhotoStore? =
    withContext(NonCancellable) {
        // First, and the same on every path: nothing of the password or the vault is looked at before it.
        val passed = try {
            vault.deviceCheck()
        } catch (e: Exception) {
            // A prompt that could not be shown is a declined one.
            false
        }
        if (!passed) {
            password.fill(NUL)
            return@withContext null
        }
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
                        release(session)
                    }
                }
                UnlockResult.Rejected -> {
                    if (noVault) {
                        withContext(Dispatchers.Default) { repeat(stretches) { spendStretchTime(stretchPass) } }
                        vault.spendDeviceCheckKeyUse()
                    }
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
 * Whether no vault can ever exist on this device: there is none before setup, and [Vault.canNeverCreate] is true. Any doubt keeps the
 * gate: vault files that exist or are partial, a device that may create a vault, a Keystore probe that failed, and a check that throws.
 * It reads the Keystore, so the caller runs it off the main thread.
 */
private fun noVaultCanEverExist(vault: Vault): Boolean =
    try {
        vault.isBeforeSetup() && vault.canNeverCreate()
    } catch (e: Exception) {
        false
    }

/**
 * The gallery as the camera opens it. It asks for a vault password first, then shows the folder that the password opens. A wrong
 * password clears the field and says nothing, as the hidden area's gate does. Each visit asks again, and leaving the screen drops the
 * photos. Before the first setup there is no vault, so every password is refused as a wrong one: the gate looks and acts as it does after
 * setup, and no photo is read, counted or shown. On a device that can never hold a vault (see [noVaultCanEverExist]) no password is asked
 * for, and the photos taken so far open at once; reading them erases nothing. Until the device has answered, the gate is shown and no photo
 * is read. A password typed then never replaces photos that opened meanwhile. The check and the photos it opened are held by [GalleryWork], so a
 * rotation keeps them and still routes an erase (#3608). The gate unlocks [gate]'s vault, and each session a password opens goes to
 * [VaultGate.release], which runs the app's purge on it (#3723); taking the gate, not the vault, leaves no way to skip that purge.
 */
@Composable
fun GalleryGate(
    gate: VaultGate,
    onBack: () -> Unit,
    onErased: () -> Unit,
) {
    val vault = gate.vault
    val context = LocalContext.current
    val layout = VaultLayout.of(context)
    val work = viewModel { GalleryWork() }
    val buffer = remember { PasswordBuffer() }
    var length by remember { mutableIntStateOf(0) }
    // Null until the device has answered.
    val noVault by produceState<Boolean?>(null, vault) {
        value = withContext(Dispatchers.IO) { noVaultCanEverExist(vault) }
    }

    DisposableEffect(Unit) {
        onDispose { buffer.clear() }
    }
    // The erase is routed by the screen on show, so one that ends while a rotation recreates the screen is still routed.
    LaunchedEffect(work.erased) {
        if (work.erased) onErased()
    }

    LaunchedEffect(noVault) {
        if (noVault == true) {
            // NonCancellable, so the photos read reach keep, which zeroes their key when the gallery was left meanwhile or photos are on
            // screen already (a rotation reads them again).
            withContext(NonCancellable) {
                work.keep(withContext(Dispatchers.IO) { PhotoStore.of(layout, side = 0, privateKey = vault.readPendingPhotoKey()) })
            }
        }
    }

    val opened = work.store
    when {
        opened != null -> GalleryScreen(store = opened, onBack = onBack)
        // The photos of a device with no vault are being read; no password screen is shown for them.
        noVault == true -> HiddenBackdrop {}
        else -> HiddenBackdrop {
            UnlockScreen(
                length = length,
                busy = work.busy,
                refused = work.refused,
                // work.busy is read at the press, not from the last composition, so a key in the frame the check starts is held too.
                onKey = { c ->
                    if (!work.busy && buffer.append(c)) length = buffer.length
                },
                onBackspace = {
                    if (!work.busy) {
                        buffer.backspace()
                        length = buffer.length
                    }
                },
                onSubmit = submit@{
                    if (work.busy || buffer.isEmpty()) return@submit
                    val password = buffer.toCharArray()
                    buffer.clear()
                    length = 0
                    work.open { onErased -> galleryStoreFor(vault, layout, password, onErased, release = gate::release) }
                },
            )
        }
    }
}

/**
 * The password check of [GalleryGate] and the photos it opened. It is a view model of the gallery's back stack entry, so a configuration
 * change (rotation) recreates the gate with the check still running, and the recreated screen shows the photos or routes the erase (#3608).
 * Leaving the gallery clears it, which zeroes the photo key, so no key outlives the screen that held it.
 */
internal class GalleryWork : ViewModel() {
    /** The password is being checked. */
    var busy by mutableStateOf(false)
        private set

    /** The photos on screen, or null while the gate asks for a password. */
    var store by mutableStateOf<PhotoStore?>(null)
        private set

    /** The check was the last allowed wrong try and erased the vault. The screen routes it. */
    var erased by mutableStateOf(false)
        private set

    /** The last check opened nothing, so the try is announced as refused. False again while the next one runs. */
    var refused by mutableStateOf(false)
        private set

    /** The gallery was left. */
    private var cleared = false

    /**
     * Shows [loaded], unless the gallery was left or photos are already on screen: then no screen holds [loaded], so its key is zeroed
     * here.
     */
    fun keep(loaded: PhotoStore?) {
        if (!cleared && store == null) store = loaded else loaded?.close()
    }

    /**
     * Runs [check], which opens the photos of a password or gives null, and calls its argument when the check erased the vault. The check
     * runs to its end even when the gallery is left meanwhile, so what it opened always reaches [keep].
     */
    fun open(check: suspend (onErased: () -> Unit) -> PhotoStore?) {
        busy = true
        refused = false
        viewModelScope.launch {
            withContext(NonCancellable) {
                val opened = check { erased = true }
                refused = opened == null && !erased
                keep(opened)
            }
            busy = false
        }
    }

    override fun onCleared() {
        cleared = true
        store?.close()
        store = null
    }
}
