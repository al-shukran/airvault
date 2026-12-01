package app.lensly.ui.gate

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.lensly.ui.components.KeyPress
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The runtime half of FS-655 property 3b: a tap makes a [KeyPress], a press types once, and an [OwnerPassword] is read once. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class OwnerPasswordTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun tapsOnTheKeyboardTypeTheOwnerPassword() {
        val entry = OwnerPassword.Entry()
        compose.setContent {
            LumenTheme { KeyPress.Keyboard(onKey = { entry.type(it) }, onBackspace = {}, onDone = {}) }
        }
        compose.onNodeWithContentDescription("a").performClick()
        compose.onNodeWithContentDescription("b").performClick()
        compose.waitForIdle()

        assertEquals("ab", requireNotNull(entry.submit()).use { String(it) })
        assertTrue(entry.isEmpty(), "submit clears the entry")
    }

    @Test
    fun aPressTypesOnce() {
        val entry = OwnerPassword.Entry()
        val press = keyPressForTest('x')

        assertTrue(entry.type(press))
        assertFalse(entry.type(press), "a press already taken types nothing")
        assertEquals(1, entry.length)
    }

    @Test
    fun anEmptyEntrySubmitsNothing() {
        assertNull(OwnerPassword.Entry().submit())
    }

    @Test
    fun aPasswordIsReadOnceAndZeroed() {
        val password = ownerPassword("secret")
        var seen: CharArray? = null
        assertEquals("secret", password.use { seen = it; String(it) })
        assertTrue(requireNotNull(seen).all { it == '\u0000' }, "the characters are zeroed after use")

        var ran = false
        assertFailsWith<IllegalStateException> { password.use { ran = true } }
        assertFalse(ran, "a second use runs nothing")
    }

    @Test
    fun matchesComparesWithoutUsingEitherAndDiscardEndsAPassword() {
        val first = ownerPassword("same")
        val repeat = ownerPassword("same")
        assertTrue(first.matches(repeat))
        assertFalse(first.matches(ownerPassword("other")))

        repeat.discard()
        assertFalse(first.matches(repeat), "a discarded password matches nothing")
        assertFailsWith<IllegalStateException> { repeat.take() }
        assertEquals("same", first.use { String(it) }, "matches used nothing up")
    }
}
