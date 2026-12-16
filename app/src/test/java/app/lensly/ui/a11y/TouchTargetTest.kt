package app.lensly.ui.a11y

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.lensly.app.sign.ReviewKind
import app.lensly.app.sign.ReviewOutcome
import app.lensly.app.sign.ReviewRecord
import app.lensly.core.wallet.BulkCap
import app.lensly.core.wallet.Mnemonic
import app.lensly.ui.camera.ViewfinderOverlay
import app.lensly.ui.components.LenslySegmentedControl
import app.lensly.ui.components.pressOutset
import app.lensly.ui.flow.RevealPart
import app.lensly.ui.flow.RevealStep
import app.lensly.ui.flow.RevealedSecret
import app.lensly.ui.home.ActivityChartSection
import app.lensly.ui.home.BulkGenerateScreen
import app.lensly.ui.home.ChartBreakdown
import app.lensly.ui.home.ChartWindow
import app.lensly.ui.home.DEFAULT_BITCOIN
import app.lensly.ui.home.RecentActivitySection
import app.lensly.ui.home.SelectionBar
import app.lensly.ui.home.WalletHomeScreen
import app.lensly.ui.home.WalletListSection
import app.lensly.ui.theme.LenslyClearTheme
import app.lensly.ui.theme.LumenTheme
import app.lensly.ui.wallet.FlowOutlineButton
import app.lensly.ui.wallet.RestoreEntryScreen
import app.lensly.ui.wallet.RestoreState
import app.lensly.ui.wallet.ShowSecretScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val clickTarget = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)

/** Touch targets of Lensly controls are at least 48 dp, and an outset press area leaves the layout where it was. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-port-mdpi")
class TouchTargetTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun pressOutsetGivesA48DpTargetAndLeavesTheLayoutAlone() {
        compose.setContent {
            LumenTheme {
                Row {
                    Box(Modifier.pressOutset(Modifier.clickable {}, horizontal = 12.dp, vertical = 12.dp).size(24.dp))
                    Spacer(Modifier.size(10.dp).testTag("after"))
                }
            }
        }
        compose.onNode(clickTarget).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("after").assertLeftPositionInRootIsEqualTo(24.dp)
    }

    @Test
    fun flowOutlineButtonIsAtLeast48Dp() {
        compose.setContent { LenslyClearTheme { FlowOutlineButton(text = "Skip", onClick = {}) } }
        compose.onNode(clickTarget).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun selectionDoneIsAtLeast48Dp() {
        compose.setContent { LenslyClearTheme { SelectionBar(count = 2, onDone = {}) } }
        compose.onNode(clickTarget).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun restoreSuggestionPillsAndFilledSlotsAreAtLeast48Dp() {
        compose.setContent {
            LumenTheme {
                RestoreEntryScreen(
                    state = RestoreState(words = listOf("abandon"), activeIndex = 1, prefix = "ab", suggestions = listOf("ability")),
                    onKey = {},
                    onBackspace = {},
                    onPickSuggestion = {},
                    onEditWord = {},
                    onSubmit = {},
                )
            }
        }
        assertTarget(hasText("ability"))
        assertTarget(hasContentDescription("Word 1 of 24"))
    }

    @Test
    fun showSecretPartsAreAtLeast48Dp() {
        val secret = RevealedSecret.ofMnemonic(Mnemonic.of(List(23) { "abandon" } + "art"), "two words")
        compose.setContent {
            LumenTheme {
                ShowSecretScreen(
                    step = RevealStep.Revealed(secret, RevealPart.WORDS, index = 0, secondsLeft = 30),
                    passwordLength = 0,
                    onKey = {},
                    onBackspace = {},
                    onSubmit = {},
                    onShow = {},
                    onMove = {},
                    onSelect = {},
                    onDone = {},
                )
            }
        }
        assertTarget(hasText("Words"))
        assertTarget(hasText("Passphrase"))
    }

    @Test
    fun seeAllLinkIsAtLeast48Dp() {
        compose.setContent { LenslyClearTheme { RecentActivitySection(records = emptyList(), walletNames = emptyMap(), nowMs = 0L, onSeeAll = {}) } }
        assertTarget(hasText("See All"))
    }

    @Test
    fun allWalletsLinkIsAtLeast48Dp() {
        compose.setContent {
            LenslyClearTheme {
                WalletListSection(wallets = emptyList(), profiles = emptyMap(), accounts = emptyMap(), onOpen = {}, onLongPress = {}, onAllWallets = {})
            }
        }
        assertTarget(hasText("All Wallets"))
    }

    @Test
    fun chartWindowAndBreakdownTogglesAreAtLeast48Dp() {
        compose.setContent {
            LenslyClearTheme { ActivityChartSection(records = listOf(record()), nowMs = NOW_MS, onOpen = {}) }
        }
        val toggles = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        val count = toggles.fetchSemanticsNodes().size
        assertTrue("both toggles are on the page", count >= ChartWindow.entries.size + ChartBreakdown.entries.size)
        for (index in 0 until count) toggles[index].assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun bulkNetworkSelectorIsAtLeast48Dp() {
        compose.setContent {
            LumenTheme {
                BulkGenerateScreen(
                    existingAccounts = 0,
                    autoNameBase = "Seed wallet",
                    cap = BulkCap.HUNDRED,
                    digits = "3",
                    running = false,
                    derived = 0,
                    failure = null,
                    onDigits = {},
                    onGenerate = {},
                    onBack = {},
                    chain = DEFAULT_BITCOIN,
                )
            }
        }
        assertTarget(hasText("Mainnet"))
        assertTarget(hasText("Testnet"))
    }

    @Test
    fun emptyVaultRestoreActionIsAtLeast48Dp() {
        compose.setContent {
            LumenTheme {
                WalletHomeScreen(
                    wallets = emptyList(), recent = emptyList(), readiness = null, nowMs = NOW_MS,
                    onOpen = {}, onEdit = {}, onPair = {}, onCreate = {}, onRestore = {}, onScan = {}, onActivity = {}, onWallets = {},
                    onSettings = {}, onLock = {}, onStartPairing = {}, onNetworks = {}, onTokens = {}, onCatalog = {}, onLockout = {},
                    onBackup = {}, notice = null,
                )
            }
        }
        assertTarget(hasText("Restore"))
    }

    @Test
    fun segmentedControlSegmentsAreAtLeast48Dp() {
        val segments = listOf("All", "Mainnets", "Testnets")
        compose.setContent { LenslyClearTheme { LenslySegmentedControl(options = segments, selected = "All", label = { it }, onSelect = {}) } }
        segments.forEach { assertTarget(hasText(it)) }
    }

    @Test
    fun clearCameraFlashAndModeSwitchAreAtLeast48Dp() {
        compose.setContent { LenslyClearTheme { Viewfinder() } }
        assertTarget(hasContentDescription("Flash off"))
        assertTarget(hasText("Photo"))
        assertTarget(hasText("Video"))
    }

    @Test
    fun coverCameraModeSwitchIsAtLeast48Dp() {
        compose.setContent { LumenTheme { Viewfinder() } }
        assertTarget(hasText("PHOTO"))
        assertTarget(hasText("VIDEO"))
    }

    @Composable
    private fun Viewfinder() = ViewfinderOverlay(
        flashAvailable = true,
        flashOn = false,
        onToggleFlash = {},
        showCaptureFailure = false,
        onOpenGallery = {},
        onShutter = {},
        onFlip = {},
    )

    private fun assertTarget(matcher: SemanticsMatcher) {
        compose.onNode(clickTarget and matcher).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    private fun record() = ReviewRecord(
        atMs = NOW_MS - 3_600_000L,
        outcome = ReviewOutcome.SIGNED,
        kind = ReviewKind.TRANSACTION,
        networkName = "Ethereum",
        accountIndex = 0,
        address = "0x00000000000000000000000000000000000000AA",
        function = "Send",
        to = null,
        amount = null,
        tokenContract = null,
        fee = emptyList(),
        params = emptyList(),
        origin = null,
        refusal = null,
        dataHash = "00",
    )

    private companion object {
        const val NOW_MS = 1_800_000_000_000L
    }
}
