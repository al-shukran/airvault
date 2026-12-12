package app.lumio

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import app.lensly.core.ur.framesOf
import app.lumio.ui.scan.NOT_PART_TEXT
import app.lumio.ui.scan.START_SCAN_AGAIN
import com.sparrowwallet.hummingbird.UR
import kotlin.test.assertEquals

/**
 * A route's signature scan reads a code that is not part of the reply being read (#3695). [REPLY], handed to the route through the debug fixture, is the
 * first part of one animated code and then a part of another.
 */
internal object NotPartScan {
    val REPLY: String = listOf(
        framesOf(UR("crypto-seed", ByteArray(400) { 1 }), maxFragment = 52).first(),
        framesOf(UR("crypto-seed", ByteArray(100) { 2 }), maxFragment = 52).first(),
    ).joinToString(" ")

    private const val READING = "Reading Lensly's reply · 1 of"
    private const val SCAN_PAGE = "Point at Lensly's Reply"

    /** The scan page shows the line and Start Scan Again with the part already read; the button clears all three and keeps the scan page. */
    fun assertStartScanAgain(compose: ComposeTestRule) {
        compose.waitUntil(timeoutMillis = 10_000) { count(compose, NOT_PART_TEXT) > 0 }
        assertEquals(1, count(compose, START_SCAN_AGAIN), "Start Scan Again is not under the line")
        assertEquals(1, count(compose, READING), "the part read before the other code is not shown")

        compose.onNodeWithText(START_SCAN_AGAIN).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(timeoutMillis = 10_000) { count(compose, NOT_PART_TEXT) == 0 }
        assertEquals(0, count(compose, START_SCAN_AGAIN), "Start Scan Again stayed")
        assertEquals(0, count(compose, READING), "Start Scan Again kept the part read before")
        assertEquals(1, count(compose, SCAN_PAGE), "Start Scan Again left the scan page")
    }

    private fun count(compose: ComposeTestRule, text: String): Int = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size
}
