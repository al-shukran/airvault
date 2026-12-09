package app.lensly.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.lensly.app.VaultGate
import app.lensly.app.testVaultGate
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FailureCapResult
import app.lensly.core.vault.FailureDelay
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.theme.LumenTheme
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Change Password and Set Duress Password: a current password that is the last wrong try the Failure Limits allow erases the vault, and the
 * flow leaves through onErased, as every other erase does, instead of staying on step 1 with no message (#3107).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class ChangePasswordFlowEraseTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val clock = FakeClock()
    private lateinit var vault: Vault
    private lateinit var gate: VaultGate
    private var erased = 0
    private var other = mutableListOf<String>()

    @Before
    fun setUp() {
        vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), clock, KDF)
        gate = testVaultGate(vault)
        runBlocking {
            assertEquals(CreateResult.Created, vault.create(APP.toCharArray()))
            gate.adopt((vault.unlock(APP.toCharArray()) as UnlockResult.Unlocked).session, gate.unlockEpoch())
            assertEquals(FailureCapResult.Saved, gate.saveFailureLimits(APP.toCharArray(), null, FailureDelay.MIN_WIPE_AFTER))
        }
    }

    @Test
    fun anEraseByTheCurrentPasswordOfTheAppPasswordChangeLeavesThroughOnErased() = assertTheEraseLeaves(ChangeCopy.APP_PASSWORD)

    @Test
    fun anEraseByTheCurrentPasswordOfTheDuressPasswordSetLeavesThroughOnErased() = assertTheEraseLeaves(ChangeCopy.DURESS_PASSWORD)

    private fun assertTheEraseLeaves(copy: ChangeCopy) {
        compose.setContent {
            LumenTheme {
                ChangePasswordFlow(
                    gate = gate,
                    copy = copy,
                    change = { error("The current password was never accepted, so no change runs.") },
                    onLeave = { other += "leave" },
                    onLocked = { other += "locked" },
                    onUnavailable = { other += "unavailable" },
                    onErased = { erased++ },
                )
            }
        }

        repeat(FailureDelay.MIN_WIPE_AFTER - 1) {
            submitWrong()
            assertEquals(0, erased, "A wrong try that erases nothing stays silent.")
        }
        submitWrong()

        compose.waitUntil(timeoutMillis = 10_000) { erased > 0 }
        assertEquals(1, erased)
        assertEquals(emptyList(), other, "The erase took no other exit.")
        assertFalse(vault.exists(), "The vault was erased.")
    }

    /** Moves the clock past any Failure Delay, types [WRONG] and presses Done, then waits until the check has ended. */
    private fun submitWrong() {
        clock.advance(FailureDelay.MAX_CAP_MS + 1)
        WRONG.forEach { compose.onNodeWithContentDescription(it.toString()).performClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(CHECKING).fetchSemanticsNodes().isEmpty()
        }
        compose.waitForIdle()
    }

    private companion object {
        const val APP = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        const val WRONG = "wrong"
        const val CHECKING = "Checking the Password"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
    }
}
