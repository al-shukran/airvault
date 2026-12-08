package app.lensly.chains

import app.airvault.core.model.ChainRegistry
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class InstalledSignersTest {
    /**
     * The four bundled apps pass spec 2.2 rule 9: ChainRegistry refuses a network whose coin type its namespace does not allow, so the
     * registry is built here from the shipped manifests, and each app is then found by every one of its networks.
     */
    @Test
    fun theBundledAppsPassRuleNine() {
        val registry = ChainRegistry(installedSigners)
        assertEquals(setOf("algorand", "bip122", "eip155", "solana"), installedSigners.flatMap { it.manifest.namespaces }.toSet())
        for (app in installedSigners) {
            for (network in app.manifest.networks) assertSame(app, registry.byChain(network.chainId), "${network.chainId}")
        }
    }
}
