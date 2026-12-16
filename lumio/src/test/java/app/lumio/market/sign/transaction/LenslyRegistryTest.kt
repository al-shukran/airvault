package app.lumio.market.sign.transaction

import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lensly.core.registry.update.RegistryCatalog
import app.lensly.core.registry.update.TrustedKeys
import app.lensly.core.vault.MemoryKeystore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The registry a site's contract call is read against (#3871): the one Lensly holds after installing the package in the APK. */
@RunWith(RobolectricTestRunner::class)
class LenslyRegistryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val assets get() = RuntimeEnvironment.getApplication().assets

    private fun bytes(path: String): ByteArray? = runCatching { assets.open(path).use { it.readBytes() } }.getOrNull()

    @Test
    fun itHoldsWhatLenslysCatalogHoldsAfterInstallingTheBundledPackage() {
        val keys = TrustedKeys.load { bytes(it)?.decodeToString() }
        val catalog = RegistryCatalog(RegistryLoader.fromAssets(assets), tmp.newFolder(), keys, MemoryKeystore())
        catalog.install(checkNotNull(bytes(BUNDLED))).getOrThrow()
        val lensly = catalog.current()
        val lumio = lenslyRegistry(assets)

        assertFalse(lensly.installedUpdateUnverified)
        assertTrue(lumio.whitelistEntries().isNotEmpty())
        assertEquals(contentOf(lensly), contentOf(lumio))
    }

    @Test
    fun aPackageThatIsAlteredOrMissingApprovesOnlyWhatTheCatalogsDo() {
        val altered = checkNotNull(bytes(BUNDLED)).also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        val catalogs = contentOf(RegistryLoader.fromAssets(assets))
        assertEquals(catalogs, contentOf(lenslyRegistry { if (it == BUNDLED) altered else bytes(it) }))
        assertEquals(catalogs, contentOf(lenslyRegistry { if (it == BUNDLED) null else bytes(it) }))
        // A debug build's catalogs approve a testnet call, and no build's approve a mainnet one.
        assertTrue(lenslyRegistry { if (it == BUNDLED) null else bytes(it) }.whitelistEntries().none { it.chainId == 1L })
    }

    private fun contentOf(registry: Registry) = listOf(
        registry.networks(),
        registry.tokens(),
        registry.whitelistEntries(),
        registry.denylistEntries(),
        registry.walletEntries(),
        registry.solanaFees,
        registry.catalogSequence,
    )

    private companion object {
        const val BUNDLED = "registry/bundled.lrp"
    }
}
