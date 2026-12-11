package app.lumio

import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.chains.CachedNativeBalance
import app.lumio.chains.NativeBalanceCache
import app.lumio.data.config.DisplaySettings
import app.lumio.data.config.DisplaySettingsStore
import app.lumio.data.config.FiatCurrency
import app.lumio.data.config.PreferRpcStore
import app.lumio.data.config.ProviderConfig
import app.lumio.data.config.ProviderConfigStore
import app.lumio.data.db.LumioDatabase
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.evm.BalanceCache
import app.lumio.evm.CachedBalance
import app.lumio.evm.EvmEdits
import app.lumio.evm.EvmRpc
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.network.NetworkMode
import app.lumio.network.NetworkModeStore
import app.lumio.tokens.CachedTokenBalance
import app.lumio.tokens.CustomTokenStore
import app.lumio.tokens.Token
import app.lumio.tokens.TokenBalanceCache
import app.lumio.watchlist.WatchedAsset
import app.lumio.watchlist.Watchlist
import app.lumio.watchlist.WatchlistSort
import app.lumio.watchlist.WatchlistStore
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * #3578: a Lumio record that fails authentication reads as the safest value of its setting, or as nothing for a cache or a list, and a write replaces
 * it. Before, each read threw, and each save that read the record first threw too, so no save could ever replace it.
 */
class RecordsFailingAuthenticationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val session by lazy {
        VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 11 + 5).toByte() })
    }

    @Test
    fun theNetworkModeReadsAsMainnetAndAWriteReplacesIt() {
        NetworkModeStore.write(session, NetworkMode.TESTNET)
        session.failAuthentication(NetworkModeStore.RECORD)

        assertEquals(NetworkMode.MAINNET, NetworkModeStore.read(session))
        NetworkModeStore.write(session, NetworkMode.TESTNET)
        assertEquals(NetworkMode.TESTNET, NetworkModeStore.read(session))
    }

    @Test
    fun theEvmSettingsReadAsTheDefaultsAndAChangeReplacesThem() {
        EvmSettingsStore.write(session, EvmSettings(addressCount = 8))
        session.failAuthentication(EvmSettings.RECORD)

        assertEquals(EvmSettings(), EvmSettingsStore.read(session))
        assertNull(EvmSettingsStore.change(session, EvmRpc(allowLocalHttp = true, timeoutMs = 1_000L)) { s, _ -> EvmEdits.setAddressCount(s, 3) })
        assertEquals(EvmSettings(addressCount = 3), EvmSettingsStore.read(session))
    }

    @Test
    fun theEvmBalanceCacheReadsAsEmptyAndAWriteReplacesIt() {
        val read = CachedBalance("w1", 1L, "0xabc", "5", 1_000L)
        BalanceCache.write(session, listOf(read))
        session.failAuthentication(BalanceCache.RECORD)

        assertEquals(emptyList(), BalanceCache.read(session))
        BalanceCache.write(session, listOf(read))
        assertEquals(listOf(read), BalanceCache.read(session))
    }

    @Test
    fun theNativeBalanceCacheReadsAsEmptyAndAWriteReplacesIt() {
        val read = CachedNativeBalance("w1", NetworkId(Networks.SOL_MAINNET, testnet = false), "addr", "5", 1_000L)
        NativeBalanceCache.write(session, listOf(read))
        session.failAuthentication(NativeBalanceCache.RECORD)

        assertEquals(emptyList(), NativeBalanceCache.read(session))
        NativeBalanceCache.write(session, listOf(read))
        assertEquals(listOf(read), NativeBalanceCache.read(session))
    }

    @Test
    fun theTokenBalanceCacheReadsAsEmptyAndAWriteReplacesIt() {
        val read = CachedTokenBalance("w1", 1L, "0xabc", CONTRACT_A, "5", 1_000L)
        TokenBalanceCache.write(session, listOf(read))
        session.failAuthentication(TokenBalanceCache.RECORD)

        assertEquals(emptyList(), TokenBalanceCache.read(session))
        TokenBalanceCache.write(session, listOf(read))
        assertEquals(listOf(read), TokenBalanceCache.read(session))
    }

    @Test
    fun preferRpcReadsAsOnSoNoExplorerIsAskedAndAWriteReplacesIt() {
        PreferRpcStore.write(session, false)
        session.failAuthentication(PreferRpcStore.RECORD)

        assertTrue(PreferRpcStore.read(session))
        PreferRpcStore.write(session, false)
        assertFalse(PreferRpcStore.read(session))
    }

    @Test
    fun theDisplaySettingsShowEveryBalanceAndAWriteReplacesThem() {
        DisplaySettingsStore.write(session, DisplaySettings(showTotal = true, smallBalanceUsd = 2.5))
        session.failAuthentication(DisplaySettingsStore.RECORD)

        assertEquals(DisplaySettings.UNREADABLE, DisplaySettingsStore.read(session))
        assertEquals(0.0, DisplaySettings.UNREADABLE.smallBalanceUsd)
        DisplaySettingsStore.write(session, DisplaySettings(currency = FiatCurrency.CHF))
        assertEquals(DisplaySettings(currency = FiatCurrency.CHF), DisplaySettingsStore.read(session))
    }

    @Test
    fun theProviderSettingsLoadAsNoneAndASaveReplacesThem() {
        val store = ProviderConfigStore(session)
        store.save(mapOf("mempool" to ProviderConfig(enabled = false)))
        session.failAuthentication(ProviderConfigStore.RECORD)

        assertEquals(emptyMap(), store.load())
        store.save(mapOf("mempool" to ProviderConfig(priority = 2)))
        assertEquals(mapOf("mempool" to ProviderConfig(priority = 2)), store.load())
    }

    @Test
    fun theOwnersTokensReadAsNoneAndAnAddOrARemoveReplacesThem() {
        val a = Token(1L, CONTRACT_A, "AAA", "Token A", 6)
        val b = Token(1L, CONTRACT_B, "BBB", "Token B", 18)
        CustomTokenStore.add(session, a)
        session.failAuthentication(CustomTokenStore.RECORD)

        assertEquals(emptyList(), CustomTokenStore.read(session))
        CustomTokenStore.add(session, b)
        assertEquals(listOf(b), CustomTokenStore.read(session))

        session.failAuthentication(CustomTokenStore.RECORD)
        CustomTokenStore.remove(session, a.chainId, a.contract)
        assertEquals(emptyList(), CustomTokenStore.read(session))
    }

    @Test
    fun theWatchlistReadsAsEmptyAndAWriteReplacesIt() {
        val list = Watchlist(assets = listOf(WatchedAsset(NetworkId(Networks.BTC_MAINNET, testnet = false))), sort = WatchlistSort.CHANGE_24H)
        WatchlistStore.write(session, list)
        session.failAuthentication(WatchlistStore.RECORD)

        assertEquals(Watchlist(), WatchlistStore.read(session))
        WatchlistStore.write(session, list)
        assertEquals(list, WatchlistStore.read(session))
    }

    private companion object {
        const val CONTRACT_A = "0x1111111111111111111111111111111111111111"
        const val CONTRACT_B = "0x2222222222222222222222222222222222222222"
    }
}

/** #3578: the open vault reads its settings records as it opens, so a record that fails authentication must not stop it from opening. */
@RunWith(RobolectricTestRunner::class)
class VaultOpensOverRecordsFailingAuthenticationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun theVaultOpensWithTheSafestSettingsAndEachSaveReplacesItsRecord() {
        val session = VaultSession(VaultLayout(tmp.root), MemoryKeystore(), ByteArray(32) { (it * 13 + 7).toByte() })
        DisplaySettingsStore.write(session, DisplaySettings(showTotal = true))
        ProviderConfigStore(session).save(mapOf("mempool" to ProviderConfig(enabled = false)))
        PreferRpcStore.write(session, false)
        for (record in listOf(DisplaySettingsStore.RECORD, ProviderConfigStore.RECORD, PreferRpcStore.RECORD)) session.failAuthentication(record)
        val database = LumioDatabase.open(RuntimeEnvironment.getApplication(), File(tmp.root, "records.db"))

        val vault = LumioVault(session, database)

        assertEquals(DisplaySettings.UNREADABLE, vault.display.value)
        assertEquals(emptyMap(), vault.configs())
        assertTrue(vault.preferRpc())
        vault.updateDisplay { it.copy(showAssets = false) }
        vault.saveConfigs(mapOf("mempool" to ProviderConfig(priority = 1)))
        vault.savePreferRpc(false)
        assertEquals(DisplaySettings.UNREADABLE.copy(showAssets = false), DisplaySettingsStore.read(session))
        assertEquals(mapOf("mempool" to ProviderConfig(priority = 1)), ProviderConfigStore(session).load())
        assertFalse(PreferRpcStore.read(session))
        database.close()
        session.close()
    }
}
