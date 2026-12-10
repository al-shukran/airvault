package app.lumio.approvals

import app.lensly.app.export.PairingCodec
import app.lensly.app.export.PairingPayload
import app.lensly.core.registry.RegistryLoader
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.data.cache.CachePolicy
import app.lumio.data.db.LumioDatabase
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairImport
import app.lumio.pair.PairedWallets
import app.lumio.removeWalletHistory
import app.lumio.tokens.Token
import com.sparrowwallet.hummingbird.UR
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The approvals scan's cache (#2762 T4): one sealed entry per chain and owner, gone with the wallet; and the tokens a check reads. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class ApprovalCacheTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val other = "0x" + "2b".repeat(20)
    private val usdc = "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"

    private fun entry(chainId: Long, owner: String) =
        ApprovalEntry(ApprovalCache.KIND, chainId, owner.lowercase(), 100L, ApprovalCache.tokensHash(listOf(usdc)), listOf(ApprovalCandidate(usdc, other)))

    @Test
    fun removingAWalletDeletesItsEntriesOnEveryChainAndNothingElse() {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 7 + 3).toByte() })
        val database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "approvals.db"))
        val vault = LumioVault(session, database)
        PairedWallets.save(session, pairing(), nowMs = 100L)
        val wallet = PairedWallets.list(session).single()
        val mine = wallet.evmAddresses.single()
        val cache = ApprovalCache(vault.cache)
        val price = byteArrayOf(1, 2, 3)
        runBlocking {
            cache.write(entry(1L, mine))
            cache.write(entry(8453L, mine))
            cache.write(entry(1L, other))
            vault.cache.put(CachePolicy.LastKnown, "price/eth", price)
            assertEquals(entry(1L, mine), cache.read(1L, mine.uppercase().replace("0X", "0x")))

            removeWalletHistory(vault, wallet)

            assertNull(cache.read(1L, mine))
            assertNull(cache.read(8453L, mine))
            assertEquals(entry(1L, other), cache.read(1L, other))
            assertArrayEquals(price, vault.cache.get(CachePolicy.LastKnown, "price/eth")!!.value)
        }
        database.close()
        session.close()
    }

    @Test
    fun theTokenHashChangesWithTheSetOnly() {
        assertEquals(ApprovalCache.tokensHash(listOf(usdc, other)), ApprovalCache.tokensHash(listOf(other.uppercase().replace("0X", "0x"), usdc, usdc)))
        assertTrue(ApprovalCache.tokensHash(listOf(usdc)) != ApprovalCache.tokensHash(listOf(usdc, other)))
    }

    /** The registry's tokens come from the catalog in the Lumio APK, with the bundled defaults and the owner's tokens of the chain, each once. */
    @Test
    fun theTokensOfAChainAreTheRegistrysTheDefaultsAndTheOwnersEachOnce() {
        val registry = RegistryLoader.fromAssets(RuntimeEnvironment.getApplication().assets)
        val fromRegistry = registry.tokens().filter { it.chainId == 1L }.map { it.contract.lowercase() }.toSet()
        assertTrue(fromRegistry.size > 10)
        assertTrue(usdc in fromRegistry)
        val added = Token(1L, "0x" + "AB".repeat(20), "MINE", "Mine", 18)
        val onBase = Token(8453L, "0x" + "cd".repeat(20), "B", "B", 18)
        val defaults = listOf(Token(1L, usdc.uppercase().replace("0X", "0x"), "USDC", "USD Coin", 6))

        val tokens = ApprovalTokens.onChain(registry, defaults, listOf(added, onBase), 1L)

        assertEquals(fromRegistry + added.contract.lowercase(), tokens.toSet())
        assertEquals(tokens.distinct().sorted(), tokens)
        assertNotNull(tokens.single { it == usdc })
    }

    private fun pairing(): PairingPayload {
        val payload = PairingPayload(
            fingerprint = PairFixtures.fingerprint(PairFixtures.seed).toLong() and 0xFFFFFFFFL,
            name = "Demo",
            autoNameBase = "Demo",
            accounts = listOf(PairFixtures.ethereumAccount(0, "Main", seed = PairFixtures.seed)),
        )
        return PairImport.of(UR(PairingCodec.UR_TYPE, PairingCodec.encode(payload, null)))
    }
}
