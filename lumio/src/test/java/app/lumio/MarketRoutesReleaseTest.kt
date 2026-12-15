package app.lumio

import java.io.File
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The marketplace routes (category, More and Position Details) are registered in debug builds only. LumioNavHost calls marketRoutes inside
 * the BuildConfig.DEBUG block, so a release build has no marketplace route to open. Unit tests run as debug, so this reads the source.
 */
class MarketRoutesReleaseTest {

    @Test
    fun marketRoutesAreRegisteredInsideTheDebugBlockOnly() {
        val lines = File(NAV_HOST).readLines()
        val call = lines.indexOfFirst { it.trim().startsWith("marketRoutes(") }
        assertTrue(call >= 0, "$NAV_HOST calls marketRoutes")
        val debugBlocks = lines.indices.filter { lines[it].trim() == "if (BuildConfig.DEBUG) {" }.map { it to blockEnd(lines, it) }
        assertTrue(debugBlocks.any { (start, end) -> call in start..end }, "marketRoutes at line ${call + 1} is outside if (BuildConfig.DEBUG), so a release build registers the marketplace routes")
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
    }
}
