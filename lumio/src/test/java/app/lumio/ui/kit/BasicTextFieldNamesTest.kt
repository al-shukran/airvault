package app.lumio.ui.kit

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Every BasicTextField under lumio/src/main names its field: its modifier sets a contentDescription, so a screen reader reads a name for the edit box
 * (WCAG 4.1.2, #4264). The check reads the sources, because the field of a screen the tests do not render is on no screen they see.
 */
class BasicTextFieldNamesTest {

    @Test
    fun everyBasicTextFieldSetsAContentDescriptionOnItsModifier() {
        val unnamed = File("src/main").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                val text = file.readText()
                basicTextFieldCalls(text)
                    .filterNot { (_, call) -> modifierOf(call).contains("contentDescription") }
                    .map { (start, _) -> "${file.path}:${text.substring(0, start).count { it == '\n' } + 1}" }
            }
            .toList()
        assertEquals("BasicTextField calls whose modifier sets no contentDescription", emptyList<String>(), unnamed)
    }

    /** Each call of BasicTextField in [text] with its start index. A declaration, fun BasicTextField(, is not a call. */
    private fun basicTextFieldCalls(text: String): List<Pair<Int, String>> {
        val calls = mutableListOf<Pair<Int, String>>()
        var from = 0
        while (true) {
            val start = text.indexOf(CALL, from)
            if (start < 0) return calls
            from = start + CALL.length
            if (text.substring(0, start).endsWith("fun ")) continue
            calls += start to text.substring(start, closeOf(text, start + CALL.length - 1) + 1)
        }
    }

    /** The modifier argument of [call], from its name to the comma or parenthesis that ends it; empty when the call names none. */
    private fun modifierOf(call: String): String {
        var depth = 0
        var i = 0
        while (i < call.length) {
            if (depth == 1 && call.startsWith("modifier", i) && !call[i - 1].isLetterOrDigit() && call.substring(i + 8).trimStart().startsWith("=")) {
                return argumentFrom(call, i)
            }
            when (call[i]) {
                '"' -> i = endOfString(call, i)
                '(', '{', '[' -> depth++
                ')', '}', ']' -> depth--
            }
            i++
        }
        return ""
    }

    private fun argumentFrom(call: String, start: Int): String {
        var depth = 0
        var i = start
        while (i < call.length) {
            when (call[i]) {
                '"' -> i = endOfString(call, i)
                '(', '{', '[' -> depth++
                ')', '}', ']' -> if (depth == 0) break else depth--
                ',' -> if (depth == 0) break
            }
            i++
        }
        return call.substring(start, i)
    }

    /** The index of the parenthesis that closes the one at [open], skipping string literals. */
    private fun closeOf(text: String, open: Int): Int {
        var depth = 0
        var i = open
        while (i < text.length) {
            when (text[i]) {
                '"' -> i = endOfString(text, i)
                '(', '{', '[' -> depth++
                ')', '}', ']' -> if (--depth == 0) return i
            }
            i++
        }
        error("no closing parenthesis for the call at $open")
    }

    /** The index of the quote that closes the string literal opened at [open]. */
    private fun endOfString(text: String, open: Int): Int {
        var i = open + 1
        while (text[i] != '"') i += if (text[i] == '\\') 2 else 1
        return i
    }

    private companion object {
        const val CALL = "BasicTextField("
    }
}
