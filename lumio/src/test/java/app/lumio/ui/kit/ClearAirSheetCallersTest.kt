package app.lumio.ui.kit

import java.io.File
import kotlin.test.assertEquals
import org.junit.Test

/**
 * Every ClearAirSheet caller under lumio/src/main is listed here (#4239). A sheet hides its page only in a sheet slot or under
 * LocalOpenSheets (ClearAirSheet.kt:117-134), so a sheet placed anywhere else counts for nothing. A new caller fails this test until it is
 * placed in a sheet slot or a LocalOpenSheets provider (or beside a page that takes overlayOpen) and added to LISTED. The scan checks the
 * list, not the placement: ClearAirSheetHidesPageTest and the page tests check that.
 */
class ClearAirSheetCallersTest {

    @Test
    fun everyClearAirSheetCallerIsListed() {
        val root = File("src/main/java")
        val callers = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { CALL.containsMatchIn(codeOf(it.readText())) }
            .map { it.relativeTo(root).invariantSeparatorsPath }
            .toSet()
        assertEquals(emptyList<String>(), (callers - LISTED).sorted(), "ClearAirSheet callers that are not listed in ClearAirSheetCallersTest.LISTED")
        assertEquals(emptyList<String>(), (LISTED - callers).sorted(), "Files listed in ClearAirSheetCallersTest.LISTED that no longer call ClearAirSheet")
    }

    /** The text of [text] without its comment lines, so a KDoc that names a sheet is not a call. */
    private fun codeOf(text: String): String =
        text.lineSequence().filterNot { line -> line.trimStart().let { it.startsWith("*") || it.startsWith("//") } }.joinToString("\n")
}

/** A call of ClearAirSheet( with a word boundary before it; its declaration, fun ClearAirSheet(, is not a call. */
private val CALL = Regex("""(?<!fun )(?<![A-Za-z0-9_])ClearAirSheet\(""")

/** The files under lumio/src/main/java that call ClearAirSheet. Each one is placed in a sheet slot or a LocalOpenSheets provider. */
private val LISTED = setOf(
    "app/lumio/TokenRoutes.kt",
    "app/lumio/ui/asset/AssetPage.kt",
    "app/lumio/ui/home/WatchlistSortSheet.kt",
    "app/lumio/ui/market/ApprovalSheet.kt",
    "app/lumio/ui/market/BrowserScreen.kt",
    "app/lumio/ui/market/ConnectSheet.kt",
    "app/lumio/ui/market/ConnectedSitesPage.kt",
    "app/lumio/ui/market/NetworkSheets.kt",
    "app/lumio/ui/market/PositionOptionsSheet.kt",
    "app/lumio/ui/market/SiteSignSheets.kt",
    "app/lumio/ui/market/SiteTransactionSheet.kt",
    "app/lumio/ui/market/SolanaSignSheets.kt",
    "app/lumio/ui/portfolio/PortfolioScreen.kt",
    "app/lumio/ui/receive/ReceiveFlowSheet.kt",
    "app/lumio/ui/send/AlgorandLeaseSheet.kt",
    "app/lumio/ui/send/FeeRateSheet.kt",
    "app/lumio/ui/send/NetworkFeeSheet.kt",
    "app/lumio/ui/send/SendPages.kt",
    "app/lumio/ui/send/SolanaFeeSheet.kt",
    "app/lumio/ui/settings/AutoLockRow.kt",
    "app/lumio/ui/settings/DisplaySettingsSection.kt",
    "app/lumio/ui/shell/LumioScaffolds.kt",
    "app/lumio/ui/transactions/ActivityScreen.kt",
    "app/lumio/ui/transactions/AddressInfoSheet.kt",
)
