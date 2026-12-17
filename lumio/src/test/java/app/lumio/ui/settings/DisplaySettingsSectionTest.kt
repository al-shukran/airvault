package app.lumio.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.ui.theme.LumenTheme
import app.lumio.data.config.DisplaySettings
import app.lumio.data.config.Fiat
import app.lumio.data.config.FiatCurrency
import app.lumio.data.config.FiatRate
import app.lumio.data.config.ThemeMode
import app.lumio.ui.kit.LocalFiat
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Display settings: the two switches show their values, and a change is reported at once. There is no minimum to enter. */
@RunWith(RobolectricTestRunner::class)
class DisplaySettingsSectionTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var total: Boolean? = null
    private var assets: Boolean? = null
    private var theme: ThemeMode? = null
    private var currency: FiatCurrency? = null
    private var opened: String? = null

    private fun show(settings: DisplaySettings = DisplaySettings(), notice: String? = null, fiat: Fiat = Fiat.USD) {
        compose.setContent {
            ClearAirHarness {
                CompositionLocalProvider(LocalFiat provides fiat) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        DisplaySettingsSection(
                            settings = settings,
                            notice = notice,
                            onShowTotal = { total = it },
                            onShowAssets = { assets = it },
                            onOpenCurrency = { opened = "Currency" },
                            onOpenTheme = { opened = "Theme" },
                            onSmallBalance = {},
                        )
                    }
                }
            }
        }
    }

    private fun showPage() {
        compose.setContent {
            ClearAirHarness {
                CompositionLocalProvider(LocalFiat provides Fiat.USD) {
                    DisplaySettingsPage(
                        settings = DisplaySettings(),
                        notice = null,
                        onShowTotal = {},
                        onShowAssets = {},
                        onCurrency = { currency = it },
                        onTheme = { theme = it },
                        onSmallBalance = {},
                        offline = null,
                        onBack = {},
                        onLock = {},
                    )
                }
            }
        }
    }

    @Test
    fun theSmallBalanceThresholdIsWrittenInTheChosenCurrency() {
        show(DisplaySettings(currency = FiatCurrency.EUR, smallBalanceUsd = 1.0), fiat = Fiat.of(FiatCurrency.EUR, FiatRate(FiatCurrency.EUR, 0.5)))

        compose.onNodeWithText("€0.50").assertExists()
    }

    @Test
    fun theSmallBalanceThresholdIsInDollarsWhileNoRateIsKnown() {
        show(DisplaySettings(currency = FiatCurrency.EUR, smallBalanceUsd = 1.0), fiat = Fiat.of(FiatCurrency.EUR, null))

        compose.onNodeWithText("\$1.00").assertExists()
    }

    @Test
    fun theRowsAreTheTwoBalanceSwitchesCurrencyAndThemeWithTheirValues() {
        show()

        compose.onNodeWithText("Show Total Balance").assertExists()
        compose.onNodeWithText("Show Individual Asset Balances").assertExists()
        compose.onNodeWithText("Currency").assertExists()
        compose.onNodeWithText("USD").assertExists()
        compose.onNodeWithText("Theme").assertExists()
        compose.onNodeWithText("Follow System").assertExists()
    }

    @Test
    fun eachSwitchReportsItsOwnNewValue() {
        show()

        compose.onNodeWithText("Show Total Balance").performClick()
        assertEquals(true, total)
        assertEquals(null, assets)

        compose.onNodeWithText("Show Individual Asset Balances").performClick()
        assertEquals(false, assets)
    }

    @Test
    fun theCurrencyAndThemeRowsAskThePageToOpenTheirSheets() {
        show()

        compose.onNodeWithText("Currency").performClick()
        assertEquals("Currency", opened)
        compose.onNodeWithText("Theme").performClick()
        assertEquals("Theme", opened)
    }

    @Test
    fun aThemeChoiceAppliesAndIsReported() {
        showPage()

        compose.onNodeWithText("Theme").performClick()
        // The sheet is over the page, so its row is tapped where it shows.
        compose.onNodeWithText("Dark").performClick()

        assertEquals(ThemeMode.DARK, theme)
    }

    @Test
    fun aCurrencyChoiceAppliesAndIsReported() {
        showPage()

        compose.onNodeWithText("Currency").performClick()
        compose.onNodeWithText("Euro").performClick()

        assertEquals(FiatCurrency.EUR, currency)
    }

    @Test
    fun backClosesTheSheetWithoutChoosing() {
        showPage()

        compose.onNodeWithText("Theme").performClick()
        compose.onNodeWithText("Dark").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        compose.onNodeWithText("Dark").assertDoesNotExist()
        assertEquals(null, theme)
    }

    /** #4249: the Hide Small Balances slider speaks its stop's amount in the chosen currency, and speaks the next stop after a step. */
    @Test
    fun theSmallBalanceSliderSpeaksItsStopInTheChosenCurrencyAndFollowsAStep() {
        val eur = Fiat.of(FiatCurrency.EUR, FiatRate(FiatCurrency.EUR, 0.5))
        var threshold by mutableStateOf(1.0)
        compose.setContent {
            ClearAirHarness {
                CompositionLocalProvider(LocalFiat provides eur) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        DisplaySettingsSection(
                            settings = DisplaySettings(currency = FiatCurrency.EUR, smallBalanceUsd = threshold),
                            notice = null,
                            onShowTotal = {},
                            onShowAssets = {},
                            onOpenCurrency = {},
                            onOpenTheme = {},
                            onSmallBalance = { threshold = it },
                        )
                    }
                }
            }
        }
        val slider = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        slider.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "€0.50"))
        slider.performSemanticsAction(SemanticsActions.SetProgress) { setProgress -> setProgress(5f) }
        slider.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "€1.25"))
    }
}

/** The theme a settings page is drawn in in the app: the Clear Air theme, under the Lumen theme that wraps Lumio. */
@androidx.compose.runtime.Composable
private fun ClearAirHarness(content: @androidx.compose.runtime.Composable () -> Unit) {
    LumenTheme { app.lensly.ui.theme.ClearAirTheme(content = content) }
}
