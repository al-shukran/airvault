package app.lensly.core.vault

import java.security.KeyStoreException
import java.security.ProviderException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/** The Keystore probe tells a Keystore error from a Keystore that is not hardware-backed (#3482). */
class VaultProbeTest {
    @Test
    fun aKeystoreErrorIsAFailedProbeNotASoftwareKeystore() {
        listOf(KeyStoreException("The Keystore is busy."), ProviderException("The Keystore is busy.")).forEach { error ->
            val security = VaultKeystore.probed(strongBox = true) { throw error }
            assertTrue(security.probeFailed, "${error::class.simpleName} was read as an answer")
            assertFalse(security.hardwareBacked)
        }
    }

    @Test
    fun aProbeThatRanReportsWhatItFound() {
        assertEquals(DeviceSecurity(strongBox = false, hardwareBacked = false), VaultKeystore.probed(strongBox = false) { false })
        assertEquals(DeviceSecurity(strongBox = true, hardwareBacked = true), VaultKeystore.probed(strongBox = true) { true })
    }
}
