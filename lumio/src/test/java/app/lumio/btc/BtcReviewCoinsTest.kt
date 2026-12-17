package app.lumio.btc

import app.lumio.ui.kit.spokenMintName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import app.lensly.core.btc.BtcAccount
import app.lensly.core.btc.BtcCoin
import app.lensly.core.btc.BtcFixtures
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.COINS_HINT
import app.lumio.COINS_TICK
import app.lumio.btcMayShow
import app.lumio.btcRows
import app.lensly.ui.components.groupAddress
import app.lumio.coinsConfirm
import app.lumio.pair.PairFixtures
import app.lumio.ui.send.SendReviewPage
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The review of a Bitcoin send that spends a held coin, marked or unchecked: the Coins row, the warning, and the tick that Show to Lensly waits for
 * (issue #1924). A send of plain coins shows none of them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class BtcReviewCoinsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT)
    private val watch = account.watchOnly()
    private val other = BtcAccount.fromSeed(PairFixtures.seed, BtcNetwork.TESTNET4, ScriptType.NATIVE_SEGWIT, accountIndex = 1).receiveAddress(5)

    private fun coin(sats: Long, index: Int, marked: Boolean = false): BtcCoin =
        BtcCoin(BtcFixtures.funding(account, 0, index, sats, salt = index + 1), 0, 0, index, riskMarked = marked)

    private fun spendableOf(states: Map<BtcCoin, OrdState>): BtcSpendable =
        BtcSpendable(states.keys.toList(), nextChangeIndex = 0, states = states.mapKeys { (coin, _) -> coin.previous.txid.toString() to coin.vout })

    private val plain = coin(20_000, 0)
    private val unchecked = coin(40_000, 1)
    private val marked = coin(50_000, 2, marked = true)
    private val secondMarked = coin(45_000, 3, marked = true)
    private val spendable = spendableOf(
        mapOf(plain to OrdState.PLAIN, unchecked to OrdState.UNCHECKED, marked to OrdState.MARKED, secondMarked to OrdState.MARKED),
    )

    private fun rowsOf(plan: BtcSendPlan) = btcRows(plan, "Native SegWit", "m/84'/1'/0'")

    /** #4171: the From row shows the sending account's full address under its script type and path. */
    @Test
    fun theFromRowShowsTheAccountsFullAddress() {
        val row = rowsOf(BtcSend.plan(watch, spendable, other, 10_000, 1.0)).single { it.label == "From" }

        assertEquals("Native SegWit, m/84'/1'/0'", row.value)
        assertEquals(groupAddress(account.receiveAddress(0)), row.detail)
        assertEquals("Native SegWit, m/84'/1'/0', " + spokenMintName(groupAddress(account.receiveAddress(0)))!!.text, row.spoken!!.text)
        assertTrue(!row.spoken!!.text.endsWith(groupAddress(account.receiveAddress(0))))
    }

    @Test
    fun aSendOfPlainCoinsShowsNoCoinsRow() {
        val plan = BtcSend.plan(watch, spendable, other, 10_000, 1.0)

        assertEquals(listOf(plain), plan.coins)
        assertTrue(rowsOf(plan).none { it.label == "Coins" })
        assertNull(coinsConfirm(plan, tickedFor = null) {}, "no warning and no tick for plain coins")
        assertTrue(btcMayShow(plan, tickedFor = null))
    }

    @Test
    fun anUncheckedCoinNeedsTheTick() {
        val plan = BtcSend.plan(watch, spendable, other, 50_000, 1.0)

        assertEquals(listOf(plain, unchecked), plan.coins)
        val labels = rowsOf(plan).map { it.label }
        assertEquals(labels.indexOf("Spends") + 1, labels.indexOf("Coins"), "the Coins row comes right after Spends")
        assertEquals("1 Unchecked", rowsOf(plan).single { it.label == "Coins" }.value)
        val confirm = assertNotNull(coinsConfirm(plan, tickedFor = null) {})
        assertEquals(
            "This send spends 1 coin that could not be checked. Inscriptions or runes on these coins can leave your wallet with this send.",
            confirm.text,
        )
        assertEquals("I accept spending these coins.", confirm.tick)
        assertFalse(confirm.ticked)
        assertFalse(btcMayShow(plan, tickedFor = null))
    }

    @Test
    fun markedAndUncheckedCoinsAreCountedInTheRow() {
        val plan = BtcSend.plan(watch, spendable, other, 140_000, 1.0)

        assertEquals(4, plan.coins.size)
        assertEquals("2 Marked, 1 Unchecked", rowsOf(plan).single { it.label == "Coins" }.value)
        assertEquals(
            "This send spends 2 coins with inscriptions or runes and 1 coin that could not be checked. " +
                "Inscriptions or runes on these coins can leave your wallet with this send.",
            assertNotNull(coinsConfirm(plan, tickedFor = null) {}).text,
        )
        assertFalse(btcMayShow(plan, tickedFor = null))
    }

    @Test
    fun aHeldCoinChosenByHandNeedsTheTick() {
        // The plain coin alone would cover the amount, but the owner ticked a marked coin in coin control.
        val plan = BtcSend.plan(watch, spendable, other, 10_000, 1.0, chosen = listOf(marked))

        assertEquals(listOf(marked), plan.coins)
        assertEquals("1 Marked", rowsOf(plan).single { it.label == "Coins" }.value)
        assertEquals(
            "This send spends 1 coin with an inscription or rune. Inscriptions or runes on these coins can leave your wallet with this send.",
            assertNotNull(coinsConfirm(plan, tickedFor = null) {}).text,
        )
        assertFalse(btcMayShow(plan, tickedFor = null))
    }

    @Test
    fun theReviewIsHeldUntilTheCoinsAreTicked() {
        val plan = BtcSend.plan(watch, spendable, other, 50_000, 1.0)
        var shown = 0
        compose.setContent {
            var tickedFor by remember { mutableStateOf<BtcSendPlan?>(null) }
            ClearAirTheme {
                SendReviewPage(
                    heading = AnnotatedString("Send 0.0005 BTC from Native SegWit to $other?"),
                    toTitle = other,
                    toDetail = "",
                    toAddress = other,
                    validLine = "Address is valid on Bitcoin Testnet4",
                    firstTime = null,
                    rows = rowsOf(plan),
                    warnings = emptyList(),
                    notice = null,
                    onShow = { if (btcMayShow(plan, tickedFor)) shown++ },
                    onEdit = {},
                    backLabel = "Amount",
                    offline = null,
                    onBack = {},
                    onLock = {},
                    confirms = listOfNotNull(coinsConfirm(plan, tickedFor) { ticked -> tickedFor = if (ticked) plan else null }),
                )
            }
        }

        compose.onNodeWithText("Show to Lensly").assertIsNotEnabled()
        compose.onNodeWithText(COINS_HINT).assertExists()
        compose.onNodeWithText("Tick the box to show this send.").assertExists()

        compose.onNodeWithText(COINS_TICK).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Show to Lensly").assertIsEnabled()
        compose.onNodeWithText(COINS_HINT).assertDoesNotExist()
        compose.onNodeWithText("Show to Lensly").performClick()
        compose.waitForIdle()
        assertEquals(1, shown)

        compose.onNodeWithText(COINS_TICK).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Show to Lensly").assertIsNotEnabled()
        compose.onNodeWithText(COINS_HINT).assertExists()
    }

    @Test
    fun aChangedPlanClearsTheTick() {
        val ticked = BtcSend.plan(watch, spendable, other, 50_000, 1.0)
        assertTrue(assertNotNull(coinsConfirm(ticked, tickedFor = ticked) {}).ticked)
        assertTrue(btcMayShow(ticked, tickedFor = ticked))

        val newFee = BtcSend.plan(watch, spendable, other, 50_000, 2.0)
        assertFalse(assertNotNull(coinsConfirm(newFee, tickedFor = ticked) {}).ticked, "a new fee clears the tick")
        assertFalse(btcMayShow(newFee, tickedFor = ticked))

        val newCoins = BtcSend.plan(watch, spendable, other, 50_000, 1.0, chosen = listOf(plain, unchecked, marked))
        assertFalse(assertNotNull(coinsConfirm(newCoins, tickedFor = ticked) {}).ticked, "a new coin choice clears the tick")
        assertFalse(btcMayShow(newCoins, tickedFor = ticked))

        // The same coins and fee planned again are a new plan too, so the tick is never carried over.
        val again = BtcSend.plan(watch, spendable, other, 50_000, 1.0)
        assertFalse(btcMayShow(again, tickedFor = ticked))
    }
}
