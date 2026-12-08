package app.airvault.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The refusal that each island verdict names, as [manifestRefusal] and [sharedRefusal] give it. The island never returns MALFORMED for a
 * valid manifest, so the malformed path is fed in directly, and the location it carries is never read. Both functions are the refusal
 * logic that ChainRegistry calls with the island's verdict, so these tests need no native library.
 */
class ChainRegistryRefusalTest {
    private val manifest = ChainManifest(
        id = AppId("gen-test"),
        displayName = "Generated",
        apiVersion = AIRVAULT_API_VERSION,
        appVersion = "1.0.0",
        namespaces = setOf("eip155"),
        networks = listOf(
            NetworkSpec(
                chainId = ChainId("eip155:1"),
                name = "Generated network",
                testnet = true,
                nativeAsset = AssetSpec.Native(AssetId("eip155:1/slip44:60"), ChainId("eip155:1"), symbol = "TST", decimals = 6),
                slip44 = 60,
            ),
        ),
        keys = emptyList(),
        capabilities = emptySet(),
        requestTypes = emptyList(),
        responseTypes = emptyList(),
        fields = emptyList(),
        sharesKeysWith = emptySet(),
    )

    @Test
    fun aMalformedManifestVerdictIsRefusedWithoutReadingItsLocation() {
        val refusal = assertNotNull(manifestRefusal(manifest, MALFORMED, LongArray(4) { -1L }))
        assertTrue(refusal.message.orEmpty().contains("malformed"), refusal.message)
    }

    @Test
    fun aMalformedSetVerdictIsRefusedWithoutReadingItsLocation() {
        val refusal = assertNotNull(sharedRefusal(listOf(manifest), MALFORMED, LongArray(4) { -1L }))
        assertTrue(refusal.message.orEmpty().contains("malformed"), refusal.message)
    }

    @Test
    fun anAcceptedVerdictGivesNoRefusal() {
        assertNull(manifestRefusal(manifest, ACCEPTED, LongArray(4) { -1L }))
        assertNull(sharedRefusal(listOf(manifest), ACCEPTED, LongArray(4) { -1L }))
    }

    @Test
    fun aRuleNineVerdictNamesTheNetworkAndIsADefectForAnAllowedCoinType() {
        val foreign = manifest.copy(networks = manifest.networks.map { it.copy(slip44 = 501) })
        assertEquals(
            "gen-test: network eip155:1 has coin type 501, which namespace eip155 does not allow; it allows [60] (spec 2.2 rule 9)",
            manifestRefusal(foreign, 9, longArrayOf(-1L, 0L, -1L, -1L))?.message,
        )
        assertFailsWith<IllegalStateException> { manifestRefusal(manifest, 9, longArrayOf(-1L, 0L, -1L, -1L)) }
    }

    @Test
    fun theRegistryHoldsAtMostSixteenChainAppsAndSaysSo() {
        assertEquals(
            "The registry holds at most 16 chain apps",
            sharedRefusal(listOf(manifest), CAPACITY_APPS, LongArray(4) { -1L })?.message,
        )
    }

    @Test
    fun aChainAppHoldsAtMostEightNetworksAndSaysSo() {
        assertEquals(
            "gen-test: a chain app holds at most 8 networks",
            manifestRefusal(manifest, CAPACITY_NETWORKS, LongArray(4) { -1L })?.message,
        )
    }

    @Test
    fun aChainAppHoldsAtMostFourKeyScopesAndSaysSo() {
        assertEquals(
            "gen-test: a chain app holds at most 4 key scopes",
            manifestRefusal(manifest, CAPACITY_SCOPES, LongArray(4) { -1L })?.message,
        )
    }

    @Test
    fun aKeyScopeHoldsAtMostSixteenKeyPathsAndSaysSo() {
        assertEquals(
            "gen-test: a key scope holds at most 16 key paths",
            manifestRefusal(manifest, CAPACITY_PREFIXES, LongArray(4) { -1L })?.message,
        )
    }

    @Test
    fun aKeyPathHoldsAtMostEightLevelsAndSaysSo() {
        assertEquals(
            "gen-test: a key path holds at most 8 levels",
            manifestRefusal(manifest, CAPACITY_LEVELS, LongArray(4) { -1L })?.message,
        )
    }
}
