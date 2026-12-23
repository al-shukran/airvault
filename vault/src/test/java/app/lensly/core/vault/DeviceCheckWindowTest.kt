package app.lensly.core.vault

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The device check key's authentication window against the hardware key's. A device authentication that the device check accepts must
 * still be fresh for the hardware key when the same try reaches its hardware step, or that step would ask again, and only with a vault.
 */
class DeviceCheckWindowTest {
    @Test
    fun theDeviceCheckWindowIsShorterThanTheHardwareKeysByTheMargin() {
        assertTrue(VaultKeystore.DEVICE_CHECK_AUTH_SECONDS > 0)
        assertTrue(VaultKeystore.DEVICE_CHECK_AUTH_SECONDS < VaultKeystore.HARDWARE_KEY_AUTH_SECONDS, "equal windows leave no margin")
        assertEquals(
            VaultKeystore.HARDWARE_KEY_AUTH_SECONDS,
            VaultKeystore.DEVICE_CHECK_AUTH_SECONDS + VaultKeystore.DEVICE_CHECK_MARGIN_SECONDS,
        )
    }

    @Test
    fun theMarginIsFarLongerThanThePasswordStretchesOfOneTry() {
        // A password that is not in NFC is stretched twice, each for about the calibration target.
        val stretchesMs = 2 * KdfCalibration.TARGET_MS
        assertTrue(VaultKeystore.DEVICE_CHECK_MARGIN_SECONDS * 1000L >= 5 * stretchesMs)
    }
}
