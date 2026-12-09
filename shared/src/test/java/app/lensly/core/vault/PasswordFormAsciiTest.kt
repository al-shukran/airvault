package app.lensly.core.vault

import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/**
 * An ASCII password is NFC and NFD already, and [PasswordForm] decides that without android.icu: this plain JVM test has no Robolectric,
 * so any ICU call fails it with "not mocked" (#2913 first moved every check to ICU and broke the plain JVM unlock tests).
 */
class PasswordFormAsciiTest {
    @Test
    fun anAsciiPasswordNeedsNoIcu() {
        val password = "correct horse ~ battery 1!".toCharArray()

        assertNull(PasswordForm.nfcOrNull(password))
        assertNull(PasswordForm.nfdOrNull(password))
        assertTrue(PasswordForm.isNfc(password))
        assertTrue(PasswordForm.sameText(password, password.copyOf()))
        assertFalse(PasswordForm.sameText(password, "other".toCharArray()))
    }
}
