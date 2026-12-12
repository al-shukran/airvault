package app.lumio.evm

import java.io.File
import kotlin.test.assertTrue
import org.junit.Test

/**
 * Every route with a signature scan (send, cancel and revoke on each chain) says when the camera read a code that is not part of the reply being read,
 * with Start Scan Again (#3695): it handles [SignatureStep.NotPart] and hands Start Scan Again to its scan page while the line shows.
 */
class SignatureScanRoutesNotPartTest {
    @Test
    fun everySignatureScanRouteShowsTheLine() {
        val routes = File("src/main/java/app/lumio").walk().filter { it.isFile && it.extension == "kt" && "SignatureScan()" in it.readText() }.toList()
        assertTrue(routes.size >= 9, "found only ${routes.map { it.name }}")
        routes.forEach { route ->
            val text = route.readText()
            assertTrue("SignatureStep.NotPart" in text, "${route.name} does not handle a code that is not part of the reply")
            assertTrue("onStartAgain = if (scanNotPart)" in text, "${route.name} does not show Start Scan Again")
        }
    }
}
