package app.lumio.evm

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

/**
 * Every route with a signature scan (send, cancel and revoke on each chain, and a site's request) says when the camera read a code that is not part of the reply being read,
 * with Start Scan Again (#3695). The route tests drive this on the EVM send, EVM cancel, revoke, Solana cancel and Algorand cancel routes
 * (`NotPartScan`). This check covers the rest, whose tests do not reach the scan: each route sets the line from the scan's step, hands Start Scan Again
 * to its scan page, and Start Scan Again starts a new scan with the line cleared.
 */
class SignatureScanRoutesNotPartTest {
    @Test
    fun everySignatureScanRouteShowsTheLine() {
        val routes = File("src/main/java/app/lumio").walk().filter { it.isFile && it.extension == "kt" && "SignatureScan()" in it.readText() }.toList()
        assertEquals(ROUTES, routes.map { it.name }.toSet(), "a route with a signature scan was added or removed: add it here and to a route test")
        routes.forEach { route ->
            val text = route.readText()
            assertTrue(SETS_LINE in text, "${route.name} does not set the line from the scan's step")
            assertTrue(SHOWS_BUTTON in text, "${route.name} does not hand Start Scan Again to its scan page")
            val again = text.substringAfter("fun scanAgain() {", "").substringBefore("}")
            assertTrue("scan = SignatureScan()" in again && "scanNotPart = false" in again, "${route.name}: Start Scan Again does not start a new scan with the line cleared")
        }
    }

    private companion object {
        const val SETS_LINE = "if (result != SignatureStep.Ignored) scanNotPart = result == SignatureStep.NotPart"
        const val SHOWS_BUTTON = "onStartAgain = if (scanNotPart) ({ scanAgain() }) else null,"
        val ROUTES = setOf(
            "SendRoutes.kt", "CancelRoutes.kt", "RevokeRoute.kt", "BtcSendRoutes.kt", "BtcCancelRoutes.kt",
            "SolanaSendRoute.kt", "SolanaCancelRoute.kt", "AlgorandSendRoute.kt", "AlgorandCancelRoute.kt", "SiteSignPages.kt",
        )
    }
}
