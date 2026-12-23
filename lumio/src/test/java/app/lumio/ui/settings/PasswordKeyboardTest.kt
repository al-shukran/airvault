package app.lumio.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSession
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.ui.components.typeOnKeyboard
import app.lensly.ui.flow.PasswordCheck
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.PasswordChange
import app.lumio.data.config.AutoLock
import app.lumio.ui.firstrun.FirstRunPasswordCopy
import app.lumio.ui.firstrun.FirstRunPasswordScreen
import app.lumio.ui.kit.KEYBOARD_FIELD_TAG
import app.lumio.ui.kit.TypedPassword
import app.lumio.ui.kit.text
import app.lumio.ui.kit.typeInField
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The App Password and the Duress Password are typed on Lumio's own keyboard everywhere, as at the gate, never on the system keyboard (#3658):
 * first run, Change Password, Set Duress Password and the Auto-Lock dialog. A tap on each password field starts no input method, no node of the
 * page takes text from one, and what the in-app keys type is what the page submits.
 */
@RunWith(RobolectricTestRunner::class)
class PasswordKeyboardTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** Each input method a field of the page asked the system for. */
    private var inputStarts = 0

    @Test
    fun changePasswordTypesOnTheInAppKeyboard() = assertThreeFieldPage(PasswordFormCopy.Change)

    @Test
    fun setDuressPasswordTypesOnTheInAppKeyboard() = assertThreeFieldPage(PasswordFormCopy.Duress)

    @Test
    fun theAutoLockDialogTypesOnTheInAppKeyboard() {
        var checked: String? = null
        show {
            AutoLockPasswordDialog(
                choice = AutoLock.IMMEDIATELY,
                checkPassword = { checked = it.concatToString(); PasswordCheck.Accepted },
                triesLeft = { null },
                onClose = {},
                onAccepted = {},
                onErased = {},
            )
        }

        tapEveryField()
        assertNoSystemInput()
        compose.typeOnKeyboard(PASSWORD)
        compose.onNodeWithText("Change").performClick()
        compose.waitForIdle()

        assertEquals(PASSWORD, checked)
        assertNoSystemInput()
    }

    @Test
    fun theFirstRunPasswordTypesOnTheInAppKeyboard() {
        var next = 0
        val password = TypedPassword()
        val repeat = TypedPassword()
        show {
            FirstRunPasswordScreen(
                password = password,
                repeat = repeat,
                shown = false,
                problem = null,
                busy = false,
                onEdit = {},
                onToggleShown = {},
                onNext = { next++ },
                copy = FirstRunPasswordCopy.Create,
            )
        }

        tapEveryField()
        assertNoSystemInput()
        compose.typeInField(0, NEW_PASSWORD)
        compose.typeInField(1, NEW_PASSWORD)

        assertEquals(NEW_PASSWORD to NEW_PASSWORD, password.text() to repeat.text())
        assertNoSystemInput()
        compose.onNode(hasText(FirstRunPasswordCopy.Create.button) and hasClickAction()).performClick()
        assertEquals(1, next)
    }

    private fun assertThreeFieldPage(copy: PasswordFormCopy) {
        var submitted: Triple<String, String, String>? = null
        val handed = mutableListOf<CharArray>()
        show {
            ChangePasswordSettingsPage(
                offline = null,
                onSubmit = { current, password, repeat ->
                    submitted = Triple(current.concatToString(), password.concatToString(), repeat.concatToString())
                    handed += listOf(current, password, repeat)
                    PasswordChange.WrongCurrent
                },
                onChanged = {}, onLocked = {}, onUnavailable = {}, onErased = {}, onBack = {}, onLock = {}, triesLeft = { null },
                copy = copy,
            )
        }

        tapEveryField()
        assertNoSystemInput()
        compose.typeInField(0, PASSWORD)
        compose.typeInField(1, NEW_PASSWORD)
        compose.typeInField(2, NEW_PASSWORD)
        compose.onNode(hasText(copy.button) and hasClickAction()).performClick()
        compose.waitForIdle()

        assertEquals(Triple(PASSWORD, NEW_PASSWORD, NEW_PASSWORD), submitted)
        // The copies the submit was handed are zeroed once it returns (#3720).
        assertEquals(3, handed.size)
        handed.forEach { copy -> assertEquals(true, copy.all { it == Char(0) }, "a copy of a password handed to the submit was not zeroed") }
        assertNoSystemInput()
    }

    /** Taps each password field of the page, as the owner does before typing. */
    private fun tapEveryField() {
        val count = passwordFields().fetchSemanticsNodes().size
        assertEquals(true, count > 0, "the page shows its password fields")
        repeat(count) { passwordFields()[it].performSemanticsAction(SemanticsActions.OnClick) }
        compose.waitForIdle()
    }

    private fun passwordFields(): SemanticsNodeInteractionCollection = compose.onAllNodesWithTag(KEYBOARD_FIELD_TAG)

    private fun assertNoSystemInput() {
        compose.waitForIdle()
        assertEquals(0, inputStarts, "a password field started the system keyboard")
        assertEquals(0, compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size, "a node of the page takes text from the system keyboard")
    }

    /** Shows [content] in Lumio's theme, with every input method start of its fields counted in [inputStarts]. */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun show(content: @Composable () -> Unit) {
        val counter = object : PlatformTextInputInterceptor {
            override suspend fun interceptStartInputMethod(request: PlatformTextInputMethodRequest, nextHandler: PlatformTextInputSession): Nothing {
                inputStarts++
                nextHandler.startInputMethod(request)
            }
        }
        compose.setContent {
            LumenTheme { ClearAirTheme { InterceptPlatformTextInput(interceptor = counter, content = content) } }
        }
        compose.waitForIdle()
    }

    private companion object {
        const val PASSWORD = "the current password"
        const val NEW_PASSWORD = "Vk8#Rw2!Lq6Zn4Tp9Xb"
    }
}
