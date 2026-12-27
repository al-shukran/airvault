package app.lensly.ui.navigation

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.lensly.app.VaultGate

/**
 * Opens a system file picker from a screen of the hidden area. It is the one way to do so: the picker's own stop does not lock the vault (see
 * [PickerStop]), and [onPicked] gets the file only once the open vault may be used. That is at once under a policy that does not lock on a stop,
 * and after the App Password under one that does ([GateRoutes.CONFIRM_PASSWORD]). The file waits in the screen's saved state meanwhile, so it is
 * dropped with the screen when the vault locks instead. A cancelled picker never reaches [onPicked]. The returned function does nothing while
 * the vault is locked or a picker is already opening, so a double tap opens one, and it throws [ActivityNotFoundException] on a device with no picker.
 */
@Composable
fun <I> rememberPickerLauncher(gate: VaultGate, contract: ActivityResultContract<I, Uri?>, onPicked: (Uri) -> Unit): (I) -> Unit {
    var picked by rememberSaveable { mutableStateOf<Uri?>(null) }
    val process by rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(contract) { uri ->
        PickerStop.disarm()
        // A cancel brings no file, and it must not drop one that still waits.
        if (uri != null) picked = uri
    }
    fun usable() = gate.openSession() != null && !gate.confirmDue()
    LaunchedEffect(picked, usable()) {
        val uri = picked
        // Read again here: the vault may have locked since the composition.
        if (uri != null && usable()) {
            picked = null
            process(uri)
        }
    }
    return { input ->
        // Read first: an idle deadline that has already passed locks here, before the launch can pause it.
        if (gate.openSession() != null && PickerStop.arm()) {
            try {
                launcher.launch(input)
            } catch (e: ActivityNotFoundException) {
                PickerStop.disarm()
                throw e
            }
        }
    }
}
