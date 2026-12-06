package app.lensly.ui.flow

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.lensly.app.export.AccountExportView
import app.lensly.ui.qr.CENTRE_LOGO_TAG
import app.lensly.ui.theme.LumenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The account export code carries the Ethereum logo at its centre, for a Mnemonic account and for a Single Key. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h1600dp-port-mdpi")
class AccountExportCentreLogoTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aMnemonicAccountExportHasACentreLogo() = showExport(
        AccountExportView(
            address = "0xF278cF59F82eDcf871d630F28EcC8056f25C1cdb",
            derivationPath = "m/44'/60'/1'/0/0",
            parts = listOf("UR:CRYPTO-HDKEY/1-1/AAAA"),
            fields = emptyList(),
        ),
    )

    @Test
    fun aSingleKeyExportHasACentreLogo() = showExport(
        AccountExportView(
            address = "0x2c7536E3605D9C16a7a3D7b1898e529396a65c23",
            derivationPath = null,
            parts = listOf("0x2c7536E3605D9C16a7a3D7b1898e529396a65c23"),
            fields = emptyList(),
        ),
    )

    private fun showExport(account: AccountExportView) {
        compose.setContent {
            LumenTheme {
                AccountExportScreen(accounts = listOf(account), onDone = {}, onBack = {})
            }
        }
        compose.onNodeWithTag(CENTRE_LOGO_TAG).assertExists()
    }
}
