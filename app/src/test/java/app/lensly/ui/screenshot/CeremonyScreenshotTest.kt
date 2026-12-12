package app.lensly.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.lensly.ui.wallet.CeremonyChoiceScreen
import app.lensly.ui.wallet.CeremonyResultScreen
import app.lensly.ui.wallet.DiceEntryScreen
import app.lensly.ui.wallet.EntropyMode
import app.lensly.ui.wallet.EntropyTargets
import app.lensly.ui.wallet.tileTag
import kotlinx.coroutines.awaitCancellation
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Seed ceremony: the choice with the commitment folded and open, the result, and dice or coin entry at each stage. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CeremonyScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun ceremonyChoice() = compose.snapshot("ceremony_choice") {
        CeremonyChoiceScreen(commitmentHex = COMMITMENT, onDice = {}, onCoins = {}, onSkip = {})
    }

    @Test
    fun ceremonyChoiceExpanded() = compose.snapshot("ceremony_choice_expanded") {
        CeremonyChoiceScreen(
            commitmentHex = COMMITMENT,
            onDice = {},
            onCoins = {},
            onSkip = {},
            initiallyExpanded = true,
        )
    }

    @Test
    fun ceremonyResult() = compose.snapshot("ceremony_result") {
        CeremonyResultScreen(
            commitmentHex = COMMITMENT,
            mixedHashHex = MIXED,
            checksumWord = "river",
            onConfirm = {},
        )
    }

    @Test
    fun diceEmpty() = compose.snapshot("dice_entry_empty") {
        dice(EntropyMode.Dice, count = 0)
    }

    @Test
    fun diceBelowMinimum() = compose.snapshot("dice_entry_below_minimum") {
        dice(EntropyMode.Dice, count = 20)
    }

    @Test
    fun diceMinimumReached() = compose.snapshot("dice_entry_minimum_reached") {
        dice(EntropyMode.Dice, count = 60)
    }

    @Test
    fun diceFullStrength() = compose.snapshot("dice_entry_full_strength") {
        dice(EntropyMode.Dice, count = EntropyTargets.DICE_FULL_STRENGTH)
    }

    @Test
    fun coinsEmpty() = compose.snapshot("coin_entry_empty") {
        dice(EntropyMode.Coins, count = 0)
    }

    @Test
    fun coinsMinimumReached() = compose.snapshot("coin_entry_minimum_reached") {
        dice(EntropyMode.Coins, count = 140)
    }

    /** One tap, then a second for the dim animations to settle. The wait after the tap never ends, so the tiles stay hidden. */
    @Test
    fun diceShuffling() = compose.snapshot(
        name = "dice_entry_shuffling",
        beforeCapture = {
            onNodeWithTag(tileTag(0)).performClick()
            mainClock.advanceTimeBy(1_000)
        },
    ) {
        dice(EntropyMode.Dice, count = 20)
    }

    @Test
    fun coinsShuffling() = compose.snapshot(
        name = "coin_entry_shuffling",
        beforeCapture = {
            onNodeWithTag(tileTag(0)).performClick()
            mainClock.advanceTimeBy(1_000)
        },
    ) {
        dice(EntropyMode.Coins, count = 40)
    }

    @Test
    fun ceremonyChoiceVarstress() = compose.snapshot("ceremony_choice_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        CeremonyChoiceScreen(commitmentHex = COMMITMENT, onDice = {}, onCoins = {}, onSkip = {})
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun ceremonyChoiceVarnight() = compose.snapshot("ceremony_choice_night") {
        CeremonyChoiceScreen(commitmentHex = COMMITMENT, onDice = {}, onCoins = {}, onSkip = {})
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun ceremonyChoiceVarnightstress() = compose.snapshot("ceremony_choice_night_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        CeremonyChoiceScreen(commitmentHex = COMMITMENT, onDice = {}, onCoins = {}, onSkip = {})
    }

    @Test
    fun ceremonyResultVarstress() = compose.snapshot("ceremony_result_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        CeremonyResultScreen(
            commitmentHex = COMMITMENT,
            mixedHashHex = MIXED,
            checksumWord = "river",
            onConfirm = {},
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun ceremonyResultVarnight() = compose.snapshot("ceremony_result_night") {
        CeremonyResultScreen(
            commitmentHex = COMMITMENT,
            mixedHashHex = MIXED,
            checksumWord = "river",
            onConfirm = {},
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun ceremonyResultVarnightstress() = compose.snapshot("ceremony_result_night_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        CeremonyResultScreen(
            commitmentHex = COMMITMENT,
            mixedHashHex = MIXED,
            checksumWord = "river",
            onConfirm = {},
        )
    }

    @Test
    fun diceMinimumReachedVarstress() = compose.snapshot("dice_entry_minimum_reached_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        dice(EntropyMode.Dice, count = 60)
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun diceMinimumReachedVarnight() = compose.snapshot("dice_entry_minimum_reached_night") {
        dice(EntropyMode.Dice, count = 60)
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun diceMinimumReachedVarnightstress() = compose.snapshot("dice_entry_minimum_reached_night_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        dice(EntropyMode.Dice, count = 60)
    }

    @Test
    fun coinsMinimumReachedVarstress() = compose.snapshot("coin_entry_minimum_reached_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        dice(EntropyMode.Coins, count = 140)
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun coinsMinimumReachedVarnight() = compose.snapshot("coin_entry_minimum_reached_night") {
        dice(EntropyMode.Coins, count = 140)
    }

    @Test
    @Config(qualifiers = "w720dp-h1600dp-port-night-mdpi")
    fun coinsMinimumReachedVarnightstress() = compose.snapshot("coin_entry_minimum_reached_night_stress", frame = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(360f), androidx.compose.ui.unit.Dp(800f)), fontScale = 2f, density = 2f) {
        dice(EntropyMode.Coins, count = 140)
    }
}

private val COMMITMENT = "9c1e4b7a2d8f03e5".repeat(4)
private val MIXED = "e5d4c3b2a1908f7e".repeat(4)

/** A deterministic record of [count] faces, so the golden does not change between runs. */
private fun symbols(mode: EntropyMode, count: Int): String = buildString {
    repeat(count) { append(mode.symbols[it % mode.symbols.length]) }
}

/** A tap in a capture stays hidden: the wait after it never ends, so the covered tiles are what gets recorded. */
@Composable
private fun dice(mode: EntropyMode, count: Int) {
    DiceEntryScreen(
        mode = mode,
        entered = symbols(mode, count),
        minimumCount = EntropyTargets.minimumFor(mode),
        fullStrengthCount = EntropyTargets.fullStrengthFor(mode),
        onSymbol = {},
        onBackspace = {},
        onDone = {},
        hideFor = { awaitCancellation() },
    )
}
