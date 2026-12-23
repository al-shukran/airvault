package app.lensly.ui.home

import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.lensly.app.WalletKind
import app.lensly.app.WalletMeta
import app.lensly.ui.components.groupAddress
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The Ethereum account rows (#4157): with reduced motion on, a row that moves up the list is placed there at once. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class EthereumAccountRowsMotionTest {

    @get:Rule
    val compose = createComposeRule()

    private var addresses by mutableStateOf(List(3) { addressAt(it) })

    @Test
    fun aRowMovesUpAtOnceWhenReducedMotionIsOn() {
        val (moved, settled) = thirdRowTopsAfterRemovingTheRowAbove(reduced = true)
        assertEquals(settled, moved, "the row animated up the list while reduced motion is on")
    }

    @Test
    fun aRowMovesUpWithAnAnimationWithoutReducedMotion() {
        val (moved, settled) = thirdRowTopsAfterRemovingTheRowAbove(reduced = false)
        assertNotEquals(settled, moved, "the row did not animate up the list")
    }

    /** The top of the third address's row once the row above it leaves the list, and once the row has settled. */
    private fun thirdRowTopsAfterRemovingTheRowAbove(reduced: Boolean): Pair<Float, Float> {
        setAnimatorScale(if (reduced) 0f else 1f)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                EthereumAccountsScreen(
                    wallet = WalletMeta(
                        id = "w1",
                        name = "Seed wallet",
                        createdAtMs = 0L,
                        deviceGenerated = true,
                        accountCount = 3,
                        masterFingerprintHex = "1a2b3c4d",
                        accountKeys = emptyList(),
                        kind = WalletKind.MNEMONIC,
                        autoNameBase = "Seed wallet",
                    ),
                    addresses = addresses,
                    accountProfiles = emptyMap(),
                    onBack = {},
                    onAddAccount = {},
                    onBulkGenerate = {},
                    onPair = {},
                    onScan = {},
                    onEditAccount = {},
                    onExportAccounts = {},
                    onRenameAccounts = {},
                    onStyleAccounts = {},
                    onResetAccountNames = {},
                )
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { addresses = addresses.drop(1) }
        compose.waitForIdle()
        // The first frame after the change lays out the new state.
        compose.mainClock.advanceTimeByFrame()
        val moved = thirdRowTop()
        compose.mainClock.advanceTimeBy(2_000)
        return moved to thirdRowTop()
    }

    private fun thirdRowTop(): Float = compose.onNodeWithText(groupAddress(addressAt(2))).fetchSemanticsNode().positionInRoot.y

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
    }
}

private fun addressAt(index: Int): String = "0x%040X".format(0x1000 + index)
