package app.lumio.ui.wallets

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.airvault.core.model.AccountId
import app.airvault.core.model.ChainId
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.net.Networks
import app.lumio.ui.kit.ADDRESS_LINE_TAG
import app.lumio.ui.kit.addressLineText
import app.lumio.wallets.WalletAccount
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.web3j.crypto.Keys

/**
 * Tapping the address of an account copies the address the header shows (#1800): the same canonical form, which is the EIP-55 checksum for an EVM
 * address and the address as stored for every other chain, with the display spacing taken out.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccountAddressCopyTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val evmChecksum = Keys.toChecksumAddress("0xf278cf59f5d0e2a6d0c3c2f4a9d2a3d9f25c1cdb")

    /** The checksum address with one lowercase letter made a capital: mixed case that no checksum matches, as a stored record can hold. */
    private val evmWrongChecksum = evmChecksum.let { checksum ->
        val body = checksum.substring(2)
        val at = body.indexOfFirst { it in 'a'..'f' }
        "0x" + body.substring(0, at) + body[at].uppercaseChar() + body.substring(at + 1)
    }

    @Test
    fun anEvmAccountWithAWrongChecksumCopiesTheChecksumAddressTheHeaderShows() {
        assertNotEquals(evmChecksum, evmWrongChecksum)

        assertCopyMatchesHeader(Networks.evm(1L), evmWrongChecksum, expected = evmChecksum)
    }

    @Test
    fun aBitcoinAccountCopiesTheAddressTheHeaderShows() {
        assertCopyMatchesHeader(Networks.BTC_MAINNET, "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq", expected = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq")
    }

    @Test
    fun aSolanaAccountCopiesTheAddressTheHeaderShows() {
        assertCopyMatchesHeader(Networks.SOL_MAINNET, "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v", expected = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v")
    }

    @Test
    fun anAlgorandAccountCopiesTheAddressTheHeaderShows() {
        assertCopyMatchesHeader(Networks.ALGO_MAINNET, "VCMJKWOY5P5P7SKMZFFOCEROPJCZOTIJMNIYNUCKH7LRO45JMJP6UYBIJA", expected = "VCMJKWOY5P5P7SKMZFFOCEROPJCZOTIJMNIYNUCKH7LRO45JMJP6UYBIJA")
    }

    /** Renders the account, taps its address and checks the clipboard: it holds [expected], and its start and end are the ones the header shows. */
    private fun assertCopyMatchesHeader(chain: ChainId, stored: String, expected: String) {
        val account = WalletAccount(
            walletId = "wallet-demo",
            id = AccountId.of(chain, stored),
            index = 0,
            networkName = "Demo",
            coin = null,
            balance = null,
        )
        compose.setContent {
            ClearAirTheme {
                AccountScreen(walletName = "Air 1", account = account, showBalance = true, onSend = {}, onReceive = {})
            }
        }

        compose.onNodeWithTag(ADDRESS_LINE_TAG, useUnmergedTree = true).performClick()

        val copied = context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals(expected, copied)
        // The header shows the start and the end of the address in groups, with an ellipsis between: the copy has the same start and end.
        val (head, tail) = addressLineText(stored).replace(' ', ' ').split("…").map { it.replace(" ", "") }
        assertTrue(expected.startsWith(head) && expected.endsWith(tail), "the copy starts and ends as the header shows, $head … $tail")
    }
}
