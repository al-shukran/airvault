package app.lensly.ui.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.lensly.ui.flow.ShredStep
import app.lensly.ui.wallet.ShredCopy
import app.lensly.ui.wallet.ShredScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goldens of the destructive screens in the Lensly Clear look (SET-16 Erase, SET-17 Delete Wallet, SET-18 the password step; #3519): the
 * warning step with the red action, the same step while the erase runs, and the password step of Wipe. The copy is the routes' copy.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREENSHOT_QUALIFIERS)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShredScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun wipeConfirm() = compose.snapshot("shred_wipe_confirm") { Shred(WIPE, ShredStep.Confirm(busy = false)) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun wipeConfirmNight() = compose.snapshot("shred_wipe_confirm_night") { Shred(WIPE, ShredStep.Confirm(busy = false)) }

    @Test
    fun wipeConfirmBusy() = compose.snapshot("shred_wipe_confirm_busy") { Shred(WIPE, ShredStep.Confirm(busy = true)) }

    @Test
    fun wipePassword() = compose.snapshot("shred_wipe_password") { Shred(WIPE, ShredStep.Password(busy = false)) }

    @Test
    fun wipePasswordChecking() = compose.snapshot("shred_wipe_password_checking") { Shred(WIPE, ShredStep.Password(busy = true), length = 8) }

    @Test
    fun deleteWalletConfirm() = compose.snapshot("shred_delete_wallet_confirm") { Shred(DELETE_WALLET, ShredStep.Confirm(busy = false)) }

    @Test
    @Config(qualifiers = SCREENSHOT_NIGHT_QUALIFIERS)
    fun deleteWalletConfirmNight() = compose.snapshot("shred_delete_wallet_confirm_night") { Shred(DELETE_WALLET, ShredStep.Confirm(busy = false)) }

    @Composable
    private fun Shred(copy: ShredCopy, step: ShredStep, length: Int = 0) {
        ShredScreen(
            step = step,
            copy = copy,
            passwordLength = length,
            onKey = {},
            onBackspace = {},
            onSubmit = {},
            onConfirm = {},
            onBack = {},
        )
    }

    private companion object {
        val WIPE = ShredCopy(
            title = "Wipe",
            prompt = "Enter your Application Password to wipe the vault.",
            warningTitle = "Erases Everything",
            warning = "Every wallet, every account and the Application Password are erased from this device. Only the backups of " +
                "your wallets can bring them back. The application then asks for a new Application Password.",
            action = "Wipe",
        )

        val DELETE_WALLET = ShredCopy(
            title = "Delete Wallet",
            prompt = "Enter your Application Password to delete this wallet.",
            warningTitle = "Cannot Be Recovered",
            warning = "This wallet and its accounts are erased from this device. It cannot be recovered without its backup: " +
                "the recovery phrase and passphrase, or the single key. Check that the backup is safe before you delete.",
            action = "Delete Wallet",
        )
    }
}
