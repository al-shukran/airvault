package app.lensly.ui.home

import android.provider.Settings
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.app.BitcoinAccountRecord
import app.lensly.app.WalletKind
import app.lensly.app.WalletMeta
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.ui.components.groupAddress
import app.lensly.ui.screenshot.SCREENSHOT_QUALIFIERS
import app.lensly.ui.theme.LumenTheme
import fr.acinq.bitcoin.ByteVector
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The Bitcoin account rows (#4157): with reduced motion on, a row that moves up the list is placed there at once. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
class BitcoinAccountRowsMotionTest {

    @get:Rule
    val compose = createComposeRule()

    private val key = ByteVector(ByteArray(65))
    private val legacy = BitcoinAccountRecord(BtcNetwork.MAINNET, ScriptType.LEGACY, 0, key, "1LegacyTestAddress0000000000000000")
    private val nativeMainnet = BitcoinAccountRecord(BtcNetwork.MAINNET, ScriptType.NATIVE_SEGWIT, 0, key, "bc1qnativemainnettestaddress000000000")
    private val taproot = BitcoinAccountRecord(BtcNetwork.MAINNET, ScriptType.TAPROOT, 0, key, "bc1ptaprootmainnettestaddress0000000000000000000")

    @Test
    fun aRowMovesUpAtOnceWhenReducedMotionIsOn() {
        val (moved, settled) = taprootTopsAfterFiltering(reduced = true)
        assertEquals(settled, moved, "the row animated up the list while reduced motion is on")
    }

    @Test
    fun aRowMovesUpWithAnAnimationWithoutReducedMotion() {
        val (moved, settled) = taprootTopsAfterFiltering(reduced = false)
        assertNotEquals(settled, moved, "the row did not animate up the list")
    }

    /** The top of the Taproot row once the filter keeps only its type, and once the row has settled. */
    private fun taprootTopsAfterFiltering(reduced: Boolean): Pair<Float, Float> {
        setAnimatorScale(if (reduced) 0f else 1f)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                BitcoinAccountsScreen(
                    wallet = WalletMeta(
                        id = "w1",
                        name = "Seed wallet",
                        createdAtMs = 0L,
                        deviceGenerated = true,
                        accountCount = 1,
                        masterFingerprintHex = "1a2b3c4d",
                        accountKeys = emptyList(),
                        kind = WalletKind.MNEMONIC,
                        autoNameBase = "Seed wallet",
                    ),
                    accounts = listOf(legacy, nativeMainnet, taproot),
                    onBack = {},
                    onGenerate = {},
                    onPair = {},
                    onScan = {},
                    onEditAccount = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Taproot BIP86").performClick()
        compose.waitForIdle()
        // The first frame after the change lays out the new state.
        compose.mainClock.advanceTimeByFrame()
        val moved = taprootTop()
        compose.mainClock.advanceTimeBy(2_000)
        return moved to taprootTop()
    }

    private fun taprootTop(): Float = compose.onNodeWithText(groupAddress(taproot.firstReceiveAddress)).fetchSemanticsNode().positionInRoot.y

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
    }
}
