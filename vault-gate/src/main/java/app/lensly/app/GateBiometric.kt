package app.lensly.app

import android.content.Context
import app.lensly.core.vault.BiometricUnlock

/**
 * Lumio's opt-in Biometric Unlock, as an app holds it. An app reads and turns off the setting here; the seal and the unlock run only inside
 * this module ([app.lensly.ui.flow.BiometricEnableAppPorts] and the hidden area's unlock screen), so no app names [BiometricUnlock]
 * (FS-655 property 3).
 */
class GateBiometric internal constructor(internal val unlock: BiometricUnlock) {
    constructor(context: Context) : this(BiometricUnlock(context))

    /** True while biometric unlock is on, as [BiometricUnlock.isOn] says. */
    fun isOn(): Boolean = unlock.isOn()

    /** True when the device has a strong biometric enrolled, as [BiometricUnlock.canEnable] says. */
    fun canEnable(): Boolean = unlock.canEnable()

    /** Turns biometric unlock off, as [BiometricUnlock.disable] does. */
    suspend fun disable() = unlock.disable()
}
