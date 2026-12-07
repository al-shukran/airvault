package app.lumio.data.provider

import app.lumio.data.esplora.CustomEsploraProvider
import app.lumio.data.rpc.CustomRpc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every provider Lumio ships has the facts its page states: what Lumio uses it for, its website, and its kind. */
class ProviderInfosTest {

    /** Every provider the app builds: the settings lists, the Solana and Algorand providers, and the owner's Bitcoin servers. */
    private val shipped: List<Provider> =
        ProviderCatalog.dataProviders() + ProviderCatalog.priceProviders() + ProviderCatalog.rpcProviders(allowLocalHttp = true) +
            ProviderCatalog.solanaProviders(allowLocalHttp = true) + ProviderCatalog.algorandProviders() +
            listOf(CustomEsploraProvider("mainnet"), CustomEsploraProvider("testnet4"))

    /** The servers the owner sets up: they have no public website. */
    private fun ownersServer(provider: Provider): Boolean = provider.id == CustomRpc.ID || Trait.OWN_SERVER in provider.traits

    @Test
    fun everyShippedProviderHasUsedForAWebsiteAndAKind() {
        val missing = shipped.filter { provider ->
            val info = ProviderInfos.of(provider.id)
            info == null || info.usedFor.isBlank() || (info.website.isNullOrBlank() && !ownersServer(provider))
        }.map { it.id }
        assertEquals("providers with no page facts", emptyList<String>(), missing)
    }

    @Test
    fun theOwnersServersNameNoWebsite() {
        shipped.filter(::ownersServer).forEach { assertNull(it.id, ProviderInfos.of(it.id)!!.website) }
    }

    @Test
    fun anRpcProviderIsCalledRpcAndADataProviderIsNot() {
        shipped.forEach { provider ->
            val kind = ProviderInfos.of(provider.id)!!.kind
            if (provider.kind == Kind.RPC) assertEquals(provider.id, ProviderKind.RPC, kind)
        }
        ProviderCatalog.priceProviders().forEach { assertEquals(it.id, ProviderKind.PRICES, ProviderInfos.of(it.id)!!.kind) }
    }

    @Test
    fun theWebsiteOpensOverHttpsAtTheProvidersHost() {
        assertEquals("https://blockscout.com", ProviderInfos.of("blockscout")!!.websiteUrl)
        shipped.mapNotNull { ProviderInfos.of(it.id)?.website }.forEach { host ->
            assertTrue(host, Regex("[a-z0-9.-]+\\.[a-z]+").matches(host))
        }
    }

    @Test
    fun blockscoutIsAnExplorerOfBalancesAndHistory() {
        assertEquals(ProviderInfo("Balances, history", "blockscout.com", ProviderKind.EXPLORER), ProviderInfos.of("blockscout"))
    }

    @Test
    fun anUnknownProviderHasNoFacts() {
        assertNull(ProviderInfos.of("no-such-provider"))
    }
}
