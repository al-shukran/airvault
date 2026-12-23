package app.lensly.ui.flow

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.app.WalletKind
import app.lensly.app.WalletMeta
import app.lensly.ui.shippedRegistry
import app.lensly.ui.theme.LocalReducedMotion
import app.lensly.ui.theme.LumenTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Where the pairing wizard starts: the wallet step is shown only when the owner has a choice to make. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class PairWizardTest {

    private companion object {
        /** Text that only the wallet step shows. */
        const val WALLET_STEP_TEXT = "Choose the wallet you are pairing"
    }

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun withOneWalletTheWizardSkipsTheWalletStepAndStartsAtTheApps() {
        val only = mnemonic("w1", "Seed wallet")
        compose.setContent {
            LumenTheme {
                PairWizard(wallets = listOf(only), profiles = emptyMap(), preselected = null, onDone = {}, onLeave = {})
            }
        }

        compose.onNodeWithText("Step 2 of 4", ignoreCase = true).assertExists()
        compose.onNodeWithText("Choose the wallet you are pairing", substring = true).assertDoesNotExist()
        compose.onNodeWithText("RABBY (AIRGAP VAULT)").assertExists()
    }

    @Test
    fun withTwoWalletsTheWizardStartsWithTheWalletStep() {
        val wallets = listOf(mnemonic("w1", "Seed wallet"), mnemonic("w2", "Savings"))
        compose.setContent {
            LumenTheme {
                PairWizard(wallets = wallets, profiles = emptyMap(), preselected = null, onDone = {}, onLeave = {})
            }
        }

        compose.onNodeWithText("Step 1 of 4", ignoreCase = true).assertExists()
        compose.onNodeWithText("Seed wallet").assertExists()
        compose.onNodeWithText("Savings").assertExists()
    }

    @Test
    fun aPreselectedSingleKeyGoesStraightToTheCannotBePairedNotice() {
        val key = mnemonic("w3", "Hardware key").copy(kind = WalletKind.SINGLE_KEY, masterFingerprintHex = null)
        compose.setContent {
            LumenTheme {
                PairWizard(
                    wallets = listOf(key, mnemonic("w1", "Seed wallet")),
                    profiles = emptyMap(),
                    preselected = key,
                    onDone = {},
                    onLeave = {},
                )
            }
        }

        compose.onNodeWithText("Step 2 of 4", ignoreCase = true).assertExists()
        // The banner title is shown in capitals, so the match ignores case.
        compose.onNodeWithText("Cannot Be Paired", ignoreCase = true).assertExists()
    }

    @Test
    fun pickingAWalletShowsItsWalletEntryNoteOnTheInstructions() {
        compose.setContent {
            LumenTheme {
                PairWizard(
                    wallets = listOf(mnemonic("w1", "Seed wallet")),
                    profiles = emptyMap(),
                    preselected = null,
                    onDone = {},
                    onLeave = {},
                    walletEntries = shippedRegistry().walletEntries(),
                )
            }
        }

        compose.onNodeWithText("Wallet Entry").assertDoesNotExist()
        compose.onNodeWithText("RABBY (AIRGAP VAULT)").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Wallet Entry").assertExists()
        compose.onNodeWithText("Rabby").assertExists()
        compose.onNodeWithText("Known limitations: ", substring = true).assertExists()
    }

    @Test
    fun aWalletOutsideTheRegistryShowsNoWalletEntryNote() {
        compose.setContent {
            LumenTheme {
                PairWizard(
                    wallets = listOf(mnemonic("w1", "Seed wallet")),
                    profiles = emptyMap(),
                    preselected = null,
                    onDone = {},
                    onLeave = {},
                    walletEntries = shippedRegistry().walletEntries(),
                )
            }
        }

        // The Lumio option is not in the registry, so its steps show no note.
        compose.onNodeWithText("LUMIO (AIRVAULT COMPANION)").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Wallet Entry").assertDoesNotExist()
    }

    @Test
    fun lumioIsTheFirstOnlineWalletAndTheRecommendedOne() {
        assertEquals(PairFormat.LUMIO, PairFormat.entries.first())
        assertEquals(listOf(PairFormat.LUMIO), PairFormat.entries.filter { it.recommended })

        compose.setContent {
            LumenTheme {
                PairWizard(
                    wallets = listOf(mnemonic("w1", "Seed wallet")),
                    profiles = emptyMap(),
                    preselected = null,
                    onDone = {},
                    onLeave = {},
                )
            }
        }

        compose.onNodeWithText("Step 2 of 4", ignoreCase = true).assertExists()
        compose.onNodeWithText("LUMIO (AIRVAULT COMPANION)").assertExists()
        compose.onNodeWithText("Recommended", ignoreCase = true).assertExists()
    }

    @Test
    fun theLumioCodeIsOneCodeWithNoEthereumOrBitcoinChoice() {
        val wallet = mnemonic("w1", "Seed wallet")
        compose.setContent {
            LumenTheme {
                PairWizardScreen(
                    step = PairStep.CODE,
                    wallets = listOf(wallet),
                    profiles = emptyMap(),
                    wallet = wallet,
                    format = PairFormat.LUMIO,
                    onPickWallet = {},
                    onPickFormat = {},
                    onShowCode = {},
                    onDone = {},
                    onBack = {},
                )
            }
        }

        // The one code covers every App of the wallet, so no App is offered on its own. Its frames are still being prepared.
        compose.onNodeWithText("Ethereum", ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("Bitcoin", ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("Preparing Code", ignoreCase = true).assertExists()
    }

    @Test
    fun underReducedMotionAStepReplacesTheOneBeforeItAtOnce() {
        showStepChange(reduced = true)
        compose.onNodeWithText(WALLET_STEP_TEXT, substring = true).assertDoesNotExist()
    }

    @Test
    fun withoutReducedMotionTheOldStepStaysWhileItSlidesOut() {
        showStepChange(reduced = false)
        compose.onNodeWithText(WALLET_STEP_TEXT, substring = true).assertExists()
    }

    /** Shows the wallet step, moves on to the app step and stops two frames into the change. */
    private fun showStepChange(reduced: Boolean) {
        val wallet = mnemonic("w1", "Seed wallet")
        var step by mutableStateOf(PairStep.WALLET)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme {
                CompositionLocalProvider(LocalReducedMotion provides reduced) {
                    PairWizardScreen(
                        step = step,
                        wallets = listOf(wallet, mnemonic("w2", "Savings")),
                        profiles = emptyMap(),
                        wallet = wallet,
                        format = null,
                        onPickWallet = {},
                        onPickFormat = {},
                        onShowCode = {},
                        onDone = {},
                        onBack = {},
                    )
                }
            }
        }
        compose.onNodeWithText(WALLET_STEP_TEXT, substring = true).assertExists()
        compose.runOnIdle { step = PairStep.APP }
        compose.waitForIdle()
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
    }

    private fun mnemonic(id: String, name: String) = WalletMeta(
        id = id,
        name = name,
        createdAtMs = 0L,
        deviceGenerated = true,
        accountCount = 2,
        masterFingerprintHex = "1a2b3c4d",
        accountKeys = emptyList(),
        kind = WalletKind.MNEMONIC,
        autoNameBase = name,
    )
}
