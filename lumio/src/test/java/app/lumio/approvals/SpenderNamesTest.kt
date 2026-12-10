package app.lumio.approvals

import app.lensly.app.plainNameOf
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bundled spender-name list (#2762 D3): every line is whole, and a list the lookup would read wrong is refused. */
class SpenderNamesTest {
    private val text = File("src/main/assets/approvals/spenders.json").readText()

    @Test
    fun everyBundledLineHasItsSourceItsCodeHashAndAPlainName() {
        val lines = SpenderNames.lines(text)
        assertTrue(lines.isNotEmpty())
        for (line in lines) {
            assertTrue(line.toString(), line.source.startsWith("https://"))
            assertTrue(line.toString(), Regex("[0-9a-f]{64}").matches(line.codeSha256))
            // Shown as stored (they are ours), so only plain text: no hidden or direction characters, within the name length.
            assertEquals(line.toString(), line.name, plainNameOf(line.name))
        }
        assertEquals(lines.size, SpenderNames.parse(text).size)
    }

    @Test
    fun theDrawnSpendersAreNamedOnEveryNetworkTheFramesShow() {
        val names = SpenderNames.parse(text)
        for (chainId in listOf(1L, 8453L, 42161L, 10L, 137L)) {
            for (name in listOf("Uniswap Permit2", "Uniswap Universal Router", "1inch Aggregation Router v6", "Aave v3 Pool")) {
                assertTrue("$name on $chainId", names.any { (key, value) -> key.first == chainId && value == name })
            }
        }
    }

    private fun list(vararg lines: String) = """{"spenders": [${lines.joinToString()}]}"""

    private fun line(address: String, name: String = "Uniswap Permit2", chainId: Long = 1) =
        """{"chainId": $chainId, "address": "$address", "name": "$name", "source": "https://example.org", "codeSha256": "0000000000000000000000000000000000000000000000000000000000000000"}"""

    @Test
    fun aListTheLookupWouldReadWrongIsRefused() {
        val permit2 = "0x000000000022d473030f116ddee9f6b43ac78ba3"
        assertThrows(IllegalArgumentException::class.java) { SpenderNames.parse(list(line(permit2.uppercase().replace("0X", "0x")))) }
        assertThrows(IllegalArgumentException::class.java) { SpenderNames.parse(list(line(permit2, name = " "))) }
        // Shown as stored, so a name that is not plain text (a direction character here) is refused where the list is read.
        assertThrows(IllegalArgumentException::class.java) { SpenderNames.parse(list(line(permit2, name = "Uniswap Permit2\u202E"))) }
        assertThrows(IllegalArgumentException::class.java) { SpenderNames.parse(list(line(permit2), line(permit2, name = "Other"))) }
        assertEquals(2, SpenderNames.parse(list(line(permit2), line(permit2, chainId = 10))).size)
    }
}
