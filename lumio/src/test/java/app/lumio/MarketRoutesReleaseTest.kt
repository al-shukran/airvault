package app.lumio

import java.io.File
import kotlin.test.assertTrue
import org.junit.Test

/**
 * A release build reaches the marketplace: its routes (browser, Network, category, More and Position Details, Connected Sites) hang on the
 * MARKETPLACE switch, never on the build type. The Solana scan timing stays a debug page. Unit tests run as debug, so this reads the source.
 */
class MarketRoutesReleaseTest {

    @Test
    fun theMarketplaceRoutesHangOnTheSwitch() {
        assertInside(NAV_HOST, "marketRoutes(navController", SWITCH)
        assertInside(NAV_HOST, "lumioComposable(LumioRoute.EXPLORE_NETWORK)", SWITCH)
        assertInside(NAV_HOST, "route = LumioRoute.BROWSER,", SWITCH)
        assertInside(SETTINGS, "lumioComposable(LumioRoute.SETTINGS_SITES)", SWITCH)
    }

    @Test
    fun theSolanaTimingPageIsRegisteredInDebugBuildsOnly() {
        assertInside(NAV_HOST, "lumioComposable(LumioRoute.SOLANA_TIMING)", "if (BuildConfig.DEBUG) {")
    }

    private fun assertInside(path: String, statement: String, opening: String) {
        val lines = File(path).readLines()
        val index = lines.indexOfFirst { it.contains(statement) }
        assertTrue(index >= 0, "$path holds $statement")
        val blocks = lines.indices.filter { lines[it].trim() == opening }.map { it to blockEnd(lines, it) }
        assertTrue(blocks.any { (start, end) -> index in start..end }, "$statement at $path:${index + 1} is outside $opening")
    }

    /** The index of the line that closes the block opened on [start], by counting braces. */
    private fun blockEnd(lines: List<String>, start: Int): Int {
        var depth = 0
        for (i in start until lines.size) {
            for (c in lines[i]) {
                if (c == '{') depth++ else if (c == '}') depth--
            }
            if (depth == 0) return i
        }
        error("The block at line ${start + 1} is not closed")
    }

    private companion object {
        const val NAV_HOST = "src/main/java/app/lumio/LumioNavHost.kt"
        const val SETTINGS = "src/main/java/app/lumio/SettingsRoutes.kt"
        const val SWITCH = "if (MARKETPLACE) {"
    }
}
