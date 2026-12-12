package app.lumio.ui.transactions

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lensly.app.addressKeyOf
import app.lensly.ui.theme.ClearAirTheme
import app.lensly.ui.theme.ClearAirType
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.tx.LumioTx
import app.lumio.data.tx.TxAsset
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxStatus
import app.lumio.transactions.TxFeedItem
import app.lumio.ui.kit.ADDRESS_LINE_TAG
import app.lumio.ui.kit.ADDRESS_LINE_STYLE
import app.lumio.ui.kit.spokenFullAddress
import java.math.BigInteger
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** An activity row: a pending one leads its line with "Confirming", and a settled one says nothing of it. A tap opens the transaction. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActivityRowItemTest {
    @get:Rule
    val compose = createComposeRule()

    private val account = "0x" + "a1".repeat(20)
    private val friend = "0x" + "5c".repeat(20)

    private val unlistedToken = TxAsset(contract = "0x" + "ee".repeat(20), symbol = "FREE", name = "Free Token", decimals = 18)

    private fun item(status: TxStatus, asset: TxAsset = TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18), unverified: Boolean = false): TxFeedItem = TxFeedItem(
        tx = LumioTx(
            id = "tx-$status",
            network = NetworkId(Networks.evm(1), testnet = false),
            account = account,
            hash = "02".repeat(32),
            timestampMs = 1_700_000_000_000L,
            asset = asset,
            amount = BigInteger.TEN.pow(17),
            direction = TxDirection.IN,
            fee = null,
            counterparty = friend,
            status = status,
            confirmations = 0L,
            inputData = null,
            memo = null,
        ),
        chain = "Ethereum",
        unverified = unverified,
    )

    @Test
    fun aPendingRowSaysItIsConfirmingAndOpensOnTap() {
        var opened = 0
        compose.setContent {
            ClearAirTheme {
                ActivityRowItem(
                    item = item(TxStatus.PENDING),
                    names = emptyMap(),
                    zone = ZoneId.of("UTC"),
                    shown = true,
                    onClick = { opened++ },
                )
            }
        }

        compose.onNodeWithText("Confirming", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Received").performClick()

        assertEquals(1, opened)
    }

    @Test
    fun aSettledRowDoesNotSayItIsConfirming() {
        compose.setContent {
            ClearAirTheme {
                ActivityRowItem(
                    item = item(TxStatus.CONFIRMED),
                    names = emptyMap(),
                    zone = ZoneId.of("UTC"),
                    shown = true,
                    onClick = {},
                )
            }
        }

        compose.onNodeWithText("Received").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Confirming", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun anUnnamedPartyIsFromItsAddressOnALineOfItsOwn() {
        compose.setContent {
            ClearAirTheme {
                ActivityRowItem(item = item(TxStatus.CONFIRMED), names = emptyMap(), zone = ZoneId.of("UTC"), shown = true, onClick = {})
            }
        }

        compose.onNodeWithText("From").assertIsDisplayed()
        val spoken = compose.onNodeWithTag(ADDRESS_LINE_TAG, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].first().text
        assertEquals(spokenFullAddress(friend).text, spoken)
        compose.onAllNodesWithText("0x", substring = true, useUnmergedTree = true).assertCountEquals(1)
        assertTrue(compose.onNodeWithTag(ADDRESS_LINE_TAG, useUnmergedTree = true).getBoundsInRoot().top > compose.onNodeWithText("Received", useUnmergedTree = true).getBoundsInRoot().bottom)
    }

    @Test
    fun aFrameRowSetsItsAddressInTheAddressFaceAndItsLabelsInArchivo() {
        compose.setContent {
            ClearAirTheme {
                ActivityRowItem(item = item(TxStatus.CONFIRMED), names = emptyMap(), zone = ZoneId.of("UTC"), shown = true, onClick = {}, frame = true)
            }
        }

        // The address line clears its semantics to the spoken form, so its face is read from the style it is set in.
        assertEquals(ClearAirType.address.fontFamily, ADDRESS_LINE_STYLE.fontFamily)
        assertEquals(ClearAirType.caption.fontFamily, compose.onNodeWithText("From", useUnmergedTree = true).fontFamily())
        assertEquals(ClearAirType.rowTitle.fontFamily, compose.onNodeWithText("Received", useUnmergedTree = true).fontFamily())
    }

    /** #3659: the row of an unverified token says UNVERIFIED under its amount, beside the title and stacked under the detail. */
    @Test
    fun anUnverifiedTokenRowSaysUnverifiedUnderItsAmount() {
        compose.setContent {
            ClearAirTheme {
                Column {
                    for (stacked in listOf(false, true)) {
                        ActivityRowItem(item = item(TxStatus.CONFIRMED, unlistedToken, unverified = true), names = emptyMap(), zone = ZoneId.of("UTC"), shown = true, onClick = {}, stacked = stacked)
                    }
                }
            }
        }

        val tags = compose.onAllNodesWithText("UNVERIFIED", useUnmergedTree = true)
        val amounts = compose.onAllNodesWithText("+0.1 FREE", useUnmergedTree = true)
        tags.assertCountEquals(2)
        for (row in 0..1) {
            assertTrue(tags[row].getBoundsInRoot().top >= amounts[row].getBoundsInRoot().bottom, "row $row: the tag sits under the amount")
        }
    }

    /** A listed or added token, a native coin and an Algorand asset are built with no mark ([app.lumio.data.tx.TxSpam.isUnverified]): their rows say nothing of it. */
    @Test
    fun aRowThatIsNotUnverifiedHasNoTag() {
        compose.setContent {
            ClearAirTheme {
                Column {
                    for (asset in listOf(unlistedToken, TxAsset(contract = null, symbol = "ETH", name = "Ether", decimals = 18))) {
                        ActivityRowItem(item = item(TxStatus.CONFIRMED, asset), names = emptyMap(), zone = ZoneId.of("UTC"), shown = true, onClick = {})
                    }
                }
            }
        }

        assertTrue(compose.onAllNodesWithText("UNVERIFIED", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aNamedPartyHasNoAddressLine() {
        compose.setContent {
            ClearAirTheme {
                ActivityRowItem(item = item(TxStatus.CONFIRMED), names = mapOf(addressKeyOf(friend) to "Lena Park"), zone = ZoneId.of("UTC"), shown = true, onClick = {})
            }
        }

        compose.onNodeWithText("From Lena Park", substring = true).assertIsDisplayed()
        assertTrue(compose.onAllNodesWithTag(ADDRESS_LINE_TAG, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    /** The detail line of a pending row from a long party name, with its text layout at [fontScale] in a 360 dp row. */
    private fun detailLayoutAt(fontScale: Float): Pair<String, TextLayoutResult> {
        val name = "Grandmother Margaret's Savings"
        val detail = "Confirming · From $name · Ethereum"
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ClearAirTheme {
                    Box(Modifier.requiredWidth(360.dp)) {
                        ActivityRowItem(item = item(TxStatus.PENDING), names = mapOf(addressKeyOf(friend) to name), zone = ZoneId.of("UTC"), shown = true, onClick = {})
                    }
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(detail, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return detail to layouts.single()
    }

    /** A detail line longer than its column wraps between words onto as many lines as it needs, and is never cut with an ellipsis (#1759). */
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-420dpi")
    fun aLongDetailLineWrapsBetweenWordsAtLargeText() {
        val (detail, layout) = detailLayoutAt(fontScale = 1.3f)
        assertEquals(detail.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true), "\"$detail\" is cut at font scale 1.3")
        for (line in 0 until layout.lineCount - 1) {
            assertEquals(' ', detail[layout.getLineEnd(line) - 1], "line $line of \"$detail\" breaks inside a word")
        }
    }

    /**
     * A pending row's spark sits inside its line, as frame p2-08 draws it (#1428): the line starts where the title starts, its first line begins after
     * the spark's 14 dp, and a second line starts under the spark, not under the first word.
     */
    @Test
    @Config(qualifiers = "w360dp-h800dp-port-420dpi")
    fun aPendingRowsSecondLineStartsUnderTheSpark() {
        val (detail, layout) = detailLayoutAt(fontScale = 1f)
        val line = compose.onNodeWithText(detail, useUnmergedTree = true).getBoundsInRoot().left
        val title = compose.onNodeWithText("Received", useUnmergedTree = true).getBoundsInRoot().left
        assertEquals(title.value, line.value, 0.5f, "the line starts where the title starts")
        assertTrue(layout.lineCount >= 2, "\"$detail\" wraps in a 360 dp row")
        val perDp = compose.density.density
        assertEquals(14f, layout.getBoundingBox(0).left / perDp, 0.5f, "the first line starts after the spark")
        assertEquals(0f, layout.getBoundingBox(layout.getLineStart(1)).left / perDp, 0.5f, "the second line starts under the spark")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-420dpi")
    fun aLongDetailLineIsNotCutAtTheLargestText() {
        val (detail, layout) = detailLayoutAt(fontScale = 2f)
        assertEquals(detail.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true), "\"$detail\" is cut at font scale 2")
    }
}
