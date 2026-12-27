package app.lensly.core.registry.update

import app.lensly.core.registry.Registry
import app.lensly.core.registry.RegistryLoader
import app.lensly.core.vault.MemoryKeystore
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val USDC_ETHEREUM = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"

/**
 * A signed package may restate a network or token that the build bakes in and change its other fields, but a package that changes its name,
 * symbol or decimals is refused.
 */
class RegistryCorrectionTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val keys = TestPackages.TRUSTED
    private val keystore = MemoryKeystore()
    private val baked: Registry = RegistryLoader.load { path -> File("src/main/assets", path).takeIf { it.isFile }?.readText() }
    private val dir: File get() = folder.root.resolve("registry")

    private fun ethereum(
        name: String = "Ethereum",
        symbol: String = "ETH",
        decimals: Int = 18,
        explorer: String = "Other Explorer",
        kind: String = "LAYER_1",
        parent: String = "null",
        testnet: Boolean = false,
    ) =
        """{"chainId":1,"explorerName":"$explorer","feeModel":"L1","featured":false,"kind":"$kind","name":"$name","nativeDecimals":$decimals,"nativeSymbol":"$symbol","parentChainId":$parent,"testnet":$testnet}"""

    private fun usdc(name: String = bakedUsdc.name, symbol: String = bakedUsdc.symbol, decimals: Int = bakedUsdc.decimals) =
        """{"chainId":1,"contract":"$USDC_ETHEREUM","decimals":$decimals,"name":"$name","symbol":"$symbol"}"""

    private val bakedUsdc get() = assertNotNull(baked.token(1L, USDC_ETHEREUM))

    /** Payloads that each change one of the name, symbol and decimals of a baked network or token. */
    private val changes = mapOf(
        "network name" to TestPackages.payload(networks = ethereum(name = "Ethereum Renamed"), tokens = ""),
        "network symbol" to TestPackages.payload(networks = ethereum(symbol = "WETH"), tokens = ""),
        "network decimals" to TestPackages.payload(networks = ethereum(decimals = 17), tokens = ""),
        "token name" to TestPackages.payload(networks = "", tokens = usdc(name = "Renamed")),
        "token symbol" to TestPackages.payload(networks = "", tokens = usdc(symbol = "USDX")),
        "token decimals" to TestPackages.payload(networks = "", tokens = usdc(decimals = 7)),
    )

    private fun install(payload: String): Registry {
        RegistryUpdate.install(TestPackages.signed(payload), keys, baked, dir, keystore).getOrThrow()
        return RegistryUpdate.withInstalled(baked, dir, keys, keystore)
    }

    @Test
    fun aPackageCorrectsAnotherFieldOfABakedNetwork() {
        assertTrue(assertNotNull(baked.network(1L)).explorerName != "Other Explorer")

        val merged = install(TestPackages.payload(networks = ethereum(), tokens = ""))

        assertEquals("Other Explorer", assertNotNull(merged.network(1L)).explorerName)
        assertEquals(baked.networks().size, merged.networks().size, "a correction adds no network")
    }

    @Test
    fun aPackageThatRestatesABakedTokenIsAcceptedAndChangesNothing() {
        val merged = install(TestPackages.payload(networks = "", tokens = usdc()))

        assertFalse(merged.installedUpdateUnverified)
        assertEquals(baked.tokens(), merged.tokens())
    }

    @Test
    fun aPackageThatChangesTheNameSymbolOrDecimalsOfABakedEntryIsNotInstalled() {
        for ((what, payload) in changes) {
            val refused = RegistryUpdate.install(TestPackages.signed(payload), keys, baked, dir, keystore).exceptionOrNull()

            assertIs<RegistryUpdateException.InvalidEntry>(refused, what)
            assertTrue("cannot change" in refused.message.orEmpty(), refused.message)
            assertFalse(dir.resolve(RegistryUpdate.INSTALLED_FILE).exists(), what)
        }
    }

    @Test
    fun anInstalledPackageThatChangesABakedEntryIsNotUsed() {
        // The build that installed the package bakes neither entry, so the package adds them. This build bakes both.
        val before = Registry(baked.networks().filter { it.chainId == 56L }, emptyList())
        val tokenChain = Registry(baked.networks(), emptyList())
        for ((what, payload) in changes) {
            val store = folder.newFolder()
            val storeKeys = MemoryKeystore()
            val installer = if (what.startsWith("network")) before else tokenChain
            RegistryUpdate.install(TestPackages.signed(payload), keys, installer, store, storeKeys).getOrThrow()

            val merged = RegistryUpdate.withInstalled(baked, store, keys, storeKeys)

            assertTrue(merged.installedUpdateUnverified, what)
            assertEquals(baked.networks(), merged.networks(), what)
            assertEquals(baked.tokens(), merged.tokens(), what)
            assertNull(RegistryUpdate.installedPackage(baked, store, keys, storeKeys), what)
        }
    }

    @Test
    fun aRestatementThatOmitsTheIconKeepsTheBakedIcon() {
        val network = assertNotNull(baked.network(1L))
        assertNotNull(network.icon)
        assertNotNull(bakedUsdc.icon)

        val merged = install(TestPackages.payload(networks = ethereum(), tokens = usdc()))

        assertEquals(network.icon, assertNotNull(merged.network(1L)).icon)
        assertEquals(bakedUsdc.icon, assertNotNull(merged.token(1L, USDC_ETHEREUM)).icon)
    }

    @Test
    fun aCorrectionDoesNotTouchTheOtherBakedEntries() {
        val merged = install(TestPackages.payload(networks = ethereum(), tokens = ""))

        for (network in baked.networks().filter { it.chainId != 1L }) assertEquals(network, merged.network(network.chainId))
        assertEquals(baked.tokens(), merged.tokens())
    }

    @Test
    fun aCorrectionThatMakesALayerOneARollupIsRefusedWhileBakedRollupsSettleToIt() {
        // Optimism (10) is a baked Layer 2 that settles to Ethereum: it would be left settling to a Layer 2.
        val rollup = ethereum(kind = "LAYER_2", parent = "56")

        val refused = assertNotNull(RegistryUpdate.verify(TestPackages.signed(TestPackages.payload(networks = rollup, tokens = "")), keys, baked).exceptionOrNull())

        assertIs<RegistryUpdateException.InvalidEntry>(refused)
        assertTrue("chain 10 settles to chain 1, which is not a Layer 1" in refused.message.orEmpty(), refused.message)
    }

    @Test
    fun aCorrectionCannotTurnABakedNetworkIntoATestnet() {
        val refused = RegistryUpdate.verify(
            TestPackages.signed(TestPackages.payload(networks = ethereum(testnet = true), tokens = "")),
            keys,
            baked,
        ).exceptionOrNull()

        assertIs<RegistryUpdateException.InvalidEntry>(refused)
    }

    @Test
    fun aCorrectedEntryStillCannotAppearTwiceInOnePackage() {
        val twice = "${ethereum()},${ethereum(explorer = "Again")}"

        val refused = RegistryUpdate.verify(TestPackages.signed(TestPackages.payload(networks = twice, tokens = "")), keys, baked)

        assertIs<RegistryUpdateException.Conflict>(refused.exceptionOrNull())
    }

    @Test
    fun registryPackageEntriesReplaceTheEntryWithTheSameKeyAndAddTheOthers() {
        val corrected = assertNotNull(baked.network(1L)).copy(explorerName = "Other Explorer")
        val added = assertNotNull(baked.network(1L)).copy(chainId = 99_999L, name = "Added")

        val merged = baked.withPackageEntries(listOf(corrected, added), emptyList())

        assertEquals("Other Explorer", assertNotNull(merged.network(1L)).explorerName)
        assertEquals("Added", assertNotNull(merged.network(99_999L)).name)
        assertEquals(baked.networks().size + 1, merged.networks().size)
    }

    @Test
    fun registryPackageEntriesThatChangeABakedEntryAreNotMerged() {
        val network = assertNotNull(baked.network(1L))
        for (changed in listOf(network.copy(name = "Renamed"), network.copy(nativeSymbol = "WETH"), network.copy(nativeDecimals = 17))) {
            assertFailsWith<IllegalArgumentException> { baked.withPackageEntries(listOf(changed), emptyList()) }
        }
        for (changed in listOf(bakedUsdc.copy(name = "Renamed"), bakedUsdc.copy(symbol = "USDX"), bakedUsdc.copy(decimals = 7))) {
            assertFailsWith<IllegalArgumentException> { baked.withPackageEntries(emptyList(), listOf(changed)) }
        }
    }
}
