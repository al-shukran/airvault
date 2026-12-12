package app.lumio

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

/**
 * Lumio's password pages hold each typed password in a zeroable buffer, never in a String, which the JVM cannot zero (#3720): Change Password,
 * the Duress Password set in Settings, the first run's Create Password and Duress Password steps, and the Auto-Lock dialog. The check reads the
 * types the pages and their submits use, and the sources of the pages for String password state.
 */
class PasswordPagesHoldNoStringTest {
    @Test
    fun theFieldsOfAPasswordPageAreNoStrings() {
        val getters = PasswordWork::class.java.methods.filter { it.name in FIELD_GETTERS }
        assertEquals(FIELD_GETTERS, getters.map { it.name }.toSet(), "PasswordWork lost one of its fields")
        getters.forEach { assertTrue(!CharSequence::class.java.isAssignableFrom(it.returnType), "PasswordWork.${it.name} returns a ${it.returnType.simpleName}") }
    }

    @Test
    fun theChecksAndSubmitsOfAPasswordTakeNoStrings() {
        CHECKS.forEach { (facade, names) ->
            val methods = Class.forName(facade).methods.filter { it.name in names }
            assertEquals(names, methods.map { it.name }.toSet(), "$facade lost one of $names")
            methods.forEach { method ->
                assertTrue(method.parameterTypes.none { it == String::class.java }, "${method.name} takes a password as a String")
            }
        }
    }

    @Test
    fun thePasswordPagesKeepNoStringPasswordState() {
        PAGES.forEach { path ->
            val text = File(path).readText()
            FORBIDDEN.forEach { pattern ->
                val found = pattern.find(text)
                assertTrue(found == null, "$path holds a password as a String: '${found?.value}'")
            }
        }
    }

    @Test
    fun onlyAShownFieldDrawsItsCharacters() {
        val text = File(FIELD).readText()
        val field = text.substring(text.indexOf("fun ClearAirKeyboardField("))
            .let { it.substring(0, it.indexOf("\n@Composable").takeIf { end -> end > 0 } ?: it.length) }
        val reads = Regex("""\.read\s*\{|concatToString\(|\bString\(""").findAll(field).map { it.value }.toList()
        assertEquals(listOf(".read {", "concatToString("), reads, "$FIELD makes the password's characters into text more than once")
        assertTrue(Regex("""\n\s*else -> value\.read \{ it\.concatToString\(\) \}""").containsMatchIn(field), "$FIELD draws the characters of a field not shown")
        assertTrue(Regex("""\n\s*masked -> MASK_DOT\.toString\(\)\.repeat\(value\.length\)""").containsMatchIn(field), "$FIELD draws a masked field from more than its length")
    }

    private companion object {
        /** The field that draws a typed password: only a field the owner chose to show makes its characters into a String (#3720). */
        const val FIELD = "src/main/java/app/lumio/ui/kit/ClearAirField.kt"

        val FIELD_GETTERS = setOf("getCurrent", "getPassword", "getRepeat")

        val CHECKS = mapOf(
            "app.lumio.PasswordChangeKt" to setOf("changeLumioPassword"),
            "app.lumio.DuressPasswordKt" to setOf("setLumioDuressPassword"),
            "app.lumio.ui.firstrun.FirstRunPasswordScreenKt" to setOf("newPasswordProblem", "strengthSegments"),
        )

        val PAGES = listOf(
            "src/main/java/app/lumio/PasswordWork.kt",
            "src/main/java/app/lumio/PasswordChange.kt",
            "src/main/java/app/lumio/DuressPassword.kt",
            "src/main/java/app/lumio/FirstRunRoutes.kt",
            "src/main/java/app/lumio/ui/firstrun/FirstRunPasswordScreen.kt",
            "src/main/java/app/lumio/ui/settings/ChangePasswordSettingsPage.kt",
            "src/main/java/app/lumio/ui/settings/AutoLockRow.kt",
        )

        /** A String parameter or state for a password, a key edit that builds a new String, or a String made from the characters. */
        val FORBIDDEN = listOf(
            Regex("""\b(current|password|repeat|entered)\s*:\s*String\b"""),
            Regex("""\(String\)\s*->\s*String"""),
            Regex("""(password|current|repeat)\s+by\s+(remember\s*\{\s*)?mutableStateOf\((""|current|password|repeat)\)"""),
            Regex("""\.dropLast\("""),
            Regex("""concatToString\(|String\(chars|String\(password"""),
        )
    }
}
