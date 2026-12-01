package app.lensly.app

import android.content.Context

/** The application object of a cover app that holds the vault. It owns the [VaultGate] that the shared cover and gate use, so an open vault is shared by every screen. */
interface VaultApplication : CoverApplication {
    val vaultGate: VaultGate
}

/** The app-wide [VaultGate]. */
fun Context.vaultGate(): VaultGate = (applicationContext as VaultApplication).vaultGate
