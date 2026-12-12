package app.lumio.ui.kit

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.Test

/** A [TypedPassword] leaves no copy of the password behind: the copy [TypedPassword.read] lends and the array it starts from are zeroed (#3720). */
class TypedPasswordTest {
    @Test
    fun readZeroesTheCopyItLends() {
        val password = TypedPassword("secret one".toCharArray())
        var lent = CharArray(0)
        val read = password.read { chars ->
            lent = chars
            chars.concatToString()
        }
        assertEquals("secret one", read)
        assertZeroed(lent)
    }

    @Test
    fun readZeroesTheCopyWhenTheBlockThrows() {
        val password = TypedPassword("secret one".toCharArray())
        var lent = CharArray(0)
        assertFailsWith<IllegalStateException> {
            password.read { chars ->
                lent = chars
                error("the check failed")
            }
        }
        assertZeroed(lent)
    }

    @Test
    fun theArrayItStartsFromIsZeroed() {
        val initial = "secret one".toCharArray()
        val password = TypedPassword(initial)
        assertEquals("secret one", password.text())
        assertZeroed(initial)
    }

    private fun assertZeroed(chars: CharArray) {
        assertTrue(chars.isNotEmpty(), "nothing was lent")
        assertTrue(chars.all { it == Char(0) }, "a copy still holds the password")
    }
}
