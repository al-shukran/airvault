package app.lumio.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsProperties
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.components.typeOnKeyboard
import app.lensly.ui.flow.checkAppPassword
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.changeLumioPassword
import app.lumio.data.config.AutoLock
import app.lumio.ui.kit.typeInField
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every Settings check of the current password counts toward the erase, so each one warns of the tries left before it, in the gate's words, before
 * the last allowed try (#3657). Wrong current passwords are driven on a real vault up to its erase, and the warning is read before each try.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsEraseWarningTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    // Lazy, because the rule creates the temporary folder only after the test instance is built.
    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), clock, KDF) }
    private val gate by lazy { testVaultGate(vault) }
    private var erased = 0

    /** The checks of the current password that have ended. */
    private var checks = 0

    @Test
    fun changePasswordWarnsBeforeTheWrongTryThatErases() {
        openVault()
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    ChangePasswordSettingsPage(
                        offline = null,
                        onSubmit = { current, password, repeat -> changeLumioPassword(gate, current, password, repeat).also { checks++ } },
                        onChanged = {}, onLocked = {}, onUnavailable = {}, onErased = { erased++ }, onBack = {}, onLock = {},
                        triesLeft = { gate.triesBeforeErase() },
                    )
                }
            }
        }
        // A wrong current password keeps the three fields as typed, so they are typed once and the capsule is pressed for each try.
        compose.typeInField(0, WRONG)
        compose.typeInField(1, NEW)
        compose.typeInField(2, NEW)

        assertWarnedBeforeTheErase { compose.onNode(hasText(PasswordFormCopy.Change.button) and hasClickAction()).performClick() }
    }

    @Test
    fun theAutoLockDialogWarnsBeforeTheWrongTryThatErases() {
        openVault()
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    AutoLockPasswordDialog(
                        choice = AutoLock.IMMEDIATELY,
                        checkPassword = { checkAppPassword(gate, it).also { checks++ } },
                        triesLeft = { gate.triesBeforeErase() },
                        onClose = {},
                        onAccepted = { error("A wrong password is never accepted.") },
                        onErased = { erased++ },
                    )
                }
            }
        }

        // The dialog clears its field on each try, so each try types the wrong password again.
        assertWarnedBeforeTheErase {
            compose.typeOnKeyboard(WRONG)
            compose.onNodeWithText("Change").performClick()
        }
    }

    /**
     * Makes wrong tries with [tryOnce] until the vault erases itself, past each Failure Delay. Before each try it reads the warning the page
     * shows, and checks it says the tries left the vault holds, and that the try that erased came after "1 try left".
     */
    private fun assertWarnedBeforeTheErase(tryOnce: () -> Unit) {
        val shownBeforeEachTry = mutableListOf<String?>()
        repeat(FailureDelay.DEFAULT_WIPE_AFTER) { made ->
            if (erased > 0) return@repeat
            // The page reads the tries left after each check, a frame after the check ends: wait until it shows the count the vault holds now.
            val left = runBlocking { gate.triesBeforeErase() }
            awaitUntil { warningShown() == warningFor(left) }
            shownBeforeEachTry += warningShown()
            clock.advance(ONE_DAY_MS)
            tryOnce()
            awaitUntil { checks > made }
            settle()
        }

        assertEquals(1, erased, "the last allowed wrong try erased the vault")
        assertEquals(FailureDelay.DEFAULT_WIPE_AFTER, shownBeforeEachTry.size, "every allowed wrong try was made")
        assertEquals(LAST_TRY, shownBeforeEachTry.last(), "the try that erased the vault was warned of")
        assertEquals("2 tries left before Lumio is erased", shownBeforeEachTry[shownBeforeEachTry.size - 2])
        assertEquals("3 tries left before Lumio is erased", shownBeforeEachTry[shownBeforeEachTry.size - 3])
        assertTrue(shownBeforeEachTry.dropLast(FailureDelay.WARN_TRIES_LEFT).all { it == null }, "no warning before the last tries: $shownBeforeEachTry")
    }

    /** The tries-left line the page shows for [left] tries, or null when no warning is due. */
    private fun warningFor(left: Int?): String? = when (left) {
        null -> null
        1 -> LAST_TRY
        else -> "$left tries left before Lumio is erased"
    }

    /** The tries-left line the page shows, whole, or null. The last try's line goes on to what a cancel does. */
    private fun warningShown(): String? =
        compose.onAllNodesWithText("before Lumio is erased", substring = true).fetchSemanticsNodes()
            .flatMap { node -> node.config.getOrElse(SemanticsProperties.Text) { emptyList() } }
            .map { it.text }
            .firstOrNull { "before Lumio is erased" in it }

    private fun openVault() = runBlocking {
        assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
        gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
    }

    private fun settle() {
        Snapshot.sendApplyNotifications()
        compose.waitForIdle()
    }

    /** Idles the UI until [done] holds; gives up quietly after 10 s, so the assertion after it names the failure. */
    private fun awaitUntil(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            settle()
            if (done()) return
            Thread.sleep(5)
        }
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "wrong"
        const val NEW = "Hj3kP9wQz!Lm6Tn2Ysd"
        const val ONE_DAY_MS = 24 * 60 * 60 * 1000L
        const val LAST_TRY = "1 try left before Lumio is erased. Cancelling the screen lock erases it too."
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
