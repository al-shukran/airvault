package app.lensly.core.vault

import java.io.File

/**
 * A [BiometricUnlock] over [file] with [crypto] in place of the biometric key, for a test in another module (the gate's tests). It is a
 * test fixture, so no shipped code can build one around a crypto of its own.
 */
fun testBiometricUnlock(file: File, crypto: BiometricCrypto): BiometricUnlock = BiometricUnlock(file, crypto)
