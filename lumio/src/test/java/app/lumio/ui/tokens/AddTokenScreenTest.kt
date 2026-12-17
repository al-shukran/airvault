package app.lumio.ui.tokens

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextInput
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.LumenTheme
import app.lumio.tokens.Token
import app.lumio.ui.home.AssetIconSpec
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The Add Token screen's behaviour: what each control reports back, and what the screen shows for each state. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h4000dp")
class AddTokenScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val usdc = Token(1L, "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", "USDC", "USD Coin", 6)
    private val dai = Token(1L, "0x6b175474e89094c44da98b954eedeac495271d0f", "DAI", "Dai Stablecoin", 18)

    /** A token a lookup might find: on neither list. */
    private val pepe = Token(1L, "0x6982508145454ce325ddbe47a25d4ec3d2311933", "PEPE", "Pepe", 18)

    private var address by mutableStateOf("")
    private var looked = 0
    private var added: Token? = null
    private var removed: Token? = null
    private var changed = 0
    private val pastes = mutableListOf<Boolean>()

    private fun show(
        defaults: List<Token> = listOf(usdc),
        custom: List<Token> = listOf(dai),
        found: Token? = null,
        holding: TokenHolding? = null,
        problem: String? = null,
        busy: Boolean = false,
        checking: Boolean = false,
    ) {
        compose.setContent {
            LumenTheme {
                ClearAirTheme {
                    AddTokenScreen(
                    chainName = "Ethereum",
                    chainIcon = AssetIconSpec.Letter("E"),
                    defaults = defaults,
                    custom = custom,
                    address = address,
                    busy = busy,
                    checking = checking,
                    found = found,
                    holding = holding,
                    problem = problem,
                    offline = null,
                    onAddress = { next, pasted ->
                        address = next
                        pastes += pasted
                    },
                    onLookUp = { looked++ },
                    onAdd = { added = it },
                    onChangeNetwork = { changed++ },
                    onRemove = { removed = it },
                    onBack = {},
                    onLock = {},
                )
                }
            }
        }
    }

    @Test
    fun theTokensOfTheChainAreListedInTheirTwoGroups() {
        show()

        compose.onNodeWithText("Default Tokens", ignoreCase = true).assertExists()
        compose.onNodeWithText("Your Tokens", ignoreCase = true).assertExists()
        compose.onNodeWithText("USDC").assertExists()
        compose.onNodeWithText("DAI").assertExists()
    }

    @Test
    fun onlyTheOwnersTokensHaveARemoveAction() {
        show()

        compose.onAllNodesWithText("Remove", ignoreCase = true).assertCountEquals(1)
        compose.onNodeWithText("Remove", ignoreCase = true).performClick()
        assertEquals(dai, removed)
    }

    @Test
    fun leavingTheAddressLooksItUp() {
        show()

        compose.onNodeWithTag("token-address").performTextReplacement("0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48")
        compose.onNodeWithTag("token-address").performImeAction()

        assertEquals(1, looked)
    }

    @Test
    fun aFoundTokenShowsItsDetailsAndAddReportsIt() {
        show(found = pepe)

        compose.onNodeWithTag("token-found").assertTextContains("Found on Ethereum", substring = true)
        compose.onNodeWithText("Pepe").assertExists()
        compose.onNodeWithTag("token-add").performClick()

        assertEquals(pepe, added)
    }

    @Test
    fun thereIsNoCancelButton() {
        show(found = pepe)

        compose.onAllNodesWithText("Cancel", ignoreCase = true).assertCountEquals(0)
    }

    @Test
    fun theOwnersHoldingOfTheFoundTokenShowsItsLabelAndAmount() {
        show(found = pepe, holding = TokenHolding("PulsarNova Holds", "1,200 PEPE"))

        compose.onNodeWithText("PulsarNova Holds").assertExists()
        compose.onNodeWithText("1,200 PEPE").assertExists()
    }

    @Test
    fun changeOpensTheNetworkChoice() {
        show()

        compose.onNodeWithText("Change").performClick()

        assertEquals(1, changed)
    }

    @Test
    fun aRefusalIsShownInItsOwnWords() {
        show(problem = "No token found at this address on Ethereum.")

        compose.onNodeWithText("No token found at this address on Ethereum.", substring = true).assertExists()
    }

    @Test
    fun whileALookupRunsALineSaysSoAndPasteAndChangeStayOpen() {
        show(checking = true)

        compose.onNodeWithTag("token-checking").assertTextContains("Checking…", substring = true)
        compose.onNodeWithTag("token-paste").assertIsEnabled()
        compose.onNodeWithText("Change").assertIsEnabled()
    }

    @Test
    fun whileALookupRunsOnlyAddIsHeld() {
        show(found = pepe, checking = true)

        compose.onNodeWithTag("token-add").assertIsNotEnabled()
    }

    @Test
    fun whileATokenIsSavedThePasteAndButtonsAreHeld() {
        show(found = pepe, busy = true)

        compose.onNodeWithTag("token-paste").assertIsNotEnabled()
        compose.onNodeWithTag("token-add").assertIsNotEnabled()
    }

    @Test
    fun pasteFillsTheAddressFromTheClipboard() {
        val clipboard = RuntimeEnvironment.getApplication().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("address", "0x6b17 5474 e890 94c4 4da9 8b95 4eed eac4 9527 1d0f"))
        show()

        compose.onNodeWithTag("token-paste").performClick()

        // The pasted groups are read without their spaces, and the field shows them in groups of four.
        assertEquals("0x6b175474e89094c44da98b954eedeac495271d0f", address)
        compose.onNodeWithTag("token-address").assertTextContains("0x6b17 5474 e890 94c4 4da9 8b95 4eed eac4 9527 1d0f")
        // Nothing is looked up until the pasted address has been seen and Done is pressed (#4174).
        assertEquals(0, looked)
        compose.onNodeWithTag("token-address").assertIsFocused().performImeAction()
        assertEquals(1, looked)
        assertNull(added)
    }

    /** #4200: a paste over the whole field is a paste, also when it differs from the old address in one character. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aPasteOverTheWholeFieldThatDiffersInOneCharacterIsAPaste() {
        show()
        val field = compose.onNodeWithTag("token-address")
        field.performTextInput("0x6b175474e89094c44da98b954eedeac495271d0")
        field.performTextInput("f")
        assertEquals(listOf(true, false), pastes)

        field.performTextInputSelection(TextRange(0, address.length))
        field.performTextInput("0x6b175474e89094c44da98b954eedeac495271d0e")

        assertEquals("0x6b175474e89094c44da98b954eedeac495271d0e", address)
        assertEquals(listOf(true, false, true), pastes)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aHardwareEnterLooksThePastedAddressUp() {
        val clipboard = RuntimeEnvironment.getApplication().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("address", "0x6b175474e89094c44da98b954eedeac495271d0f"))
        show()
        compose.onNodeWithTag("token-paste").performClick()

        compose.onNodeWithTag("token-address").performKeyInput { pressKey(Key.Enter) }

        assertEquals(1, looked)
    }
}
