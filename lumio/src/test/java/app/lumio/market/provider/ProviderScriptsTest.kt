package app.lumio.market.provider

import java.io.IOException
import kotlin.test.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Both document-start scripts run in Node as one page gets them (`provider-page.js`). CI has Node; a local run without it skips these tests.
 */
class ProviderScriptsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun aListedSolanaAppGetsTheSolanaWalletAloneAndItAnswersThroughTheBridge() {
        val inputs = """{\"inputs\":[{\"account\":\"abc\",\"chain\":\"solana:mainnet\",\"transaction\":\"AH+A/w==\"}]}"""
        for (host in listOf("jup.ag", "www.jup.ag", "orca.so")) {
            assertEquals(
                """{"ethereum":false,"solana":true,"signMessage":["signMessage","abc","AGj/",[0,104,255],[1,2],4200,0],""" +
                    """"late":true,"connect":"connect true","account":"abc 1,2,3","changes":[1,0],"held":0,""" +
                    """"versions":[["legacy",0],["legacy",0]],"codes":["signTransaction 4200","signAndSendTransaction 4200","no account -32602"],""" +
                    """"signed":["signTransaction $inputs","0,127,128,255","signAndSendTransaction $inputs","0,127,128,255"]}""",
                page(host),
                host,
            )
        }
    }

    @Test
    fun everyOtherPageGetsTheEthereumProviderAlone() {
        for (host in listOf("app.aave.com", "beefy.finance", "evil.jup.ag", "jup.ag:8443", "jup.ag.")) {
            assertEquals("""{"ethereum":true,"solana":false}""", page(host), host)
        }
    }

    private fun page(host: String): String {
        val harness = tmp.root.resolve("harness.js")
        harness.writeText(checkNotNull(javaClass.getResource("/provider-page.js")).readText())
        val scripts = listOf(ProviderScript.source, SolanaProviderScript.source).mapIndexed { index, source ->
            tmp.root.resolve("script$index.js").apply { writeText(source) }.path
        }
        val node = try {
            ProcessBuilder(listOf("node", harness.path, host) + scripts).redirectErrorStream(true).start()
        } catch (e: IOException) {
            assumeTrue("Node is not installed", System.getenv("CI") != null)
            throw e
        }
        val output = node.inputStream.bufferedReader().readText()
        assertEquals(0, node.waitFor(), output)
        return output
    }
}
