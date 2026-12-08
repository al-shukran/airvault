package app.lumio

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.navigation.NavHostController
import app.lensly.app.VaultGate
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.data.config.saveFailureWords
import app.lumio.data.config.withApiKey
import app.lumio.data.config.withEnabled
import app.lumio.data.provider.ProviderCatalog
import app.lumio.data.provider.ProviderInfos
import app.lumio.data.provider.Trait
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmSettingsStore
import app.lumio.ui.home.AssetIconSpec
import app.lumio.ui.home.chainIconOf
import app.lumio.ui.settings.ProviderPage
import app.lumio.ui.settings.ProviderRow
import app.lumio.ui.settings.providerName
import app.lumio.ui.settings.providerTags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How many characters of a saved key the page shows, so the owner can tell which key is saved without seeing it. */
private const val KEY_TAIL = 4

private const val KEY_SAVE_FAILED = "The key could not be saved. Try again."

/** What the Provider page shows of one provider: its row, its tags, and the names and logos of the networks it serves in catalogue order. */
private class ProviderState(
    val row: ProviderRow,
    val tags: List<String>,
    val networks: List<String>,
    val networkIcons: List<AssetIconSpec>,
    val keyRequired: Boolean,
)

/**
 * The Provider page (B5) of the provider [id]: its status, its facts, its tags, the networks it serves, its API key and its switch. The page reads the provider the
 * way the Data providers page does, once when it opens and again after a change. Each change is written to the open vault's provider settings.
 */
@Composable
internal fun ProviderRoute(navController: NavHostController, gate: VaultGate, id: String, onLock: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as LumioApp
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    val vault = app.lumioVault() ?: return
    val state by produceState<ProviderState?>(initialValue = null, vault, version) {
        value = withContext(Dispatchers.IO) { readProvider(app, vault, id) }
    }
    val current = state ?: return
    var keyError by remember { mutableStateOf<String?>(null) }

    // Runs one write off the main thread, then reads the provider again. [onFailure] runs with the failure when the write throws.
    fun change(onFailure: (Throwable) -> Unit = {}, write: () -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) { runCatching(write).exceptionOrNull() }?.let(onFailure)
            version++
        }
    }

    ProviderPage(
        name = providerName(id),
        status = current.row.status,
        enabled = current.row.enabled,
        onEnabled = { on -> change { vault.updateConfigs { saved -> withEnabled(ProviderCatalog.withDefaults(saved), id, on) } } },
        info = ProviderInfos.of(id),
        tags = current.tags,
        networks = current.networks,
        networkIcons = current.networkIcons,
        keyed = current.row.acceptsKey,
        keyRequired = current.keyRequired,
        savedTail = current.row.apiKey?.takeIf { it.isNotBlank() }?.takeLast(KEY_TAIL),
        keyError = keyError,
        offline = rememberSettingsOffline(),
        onSaveKey = { key ->
            keyError = null
            change(onFailure = { keyError = it.saveFailureWords(KEY_SAVE_FAILED) }) {
                vault.updateConfigs { saved -> withApiKey(ProviderCatalog.withDefaults(saved), id, key, keyRequired = current.keyRequired) }
            }
        },
        onOpenWebsite = { openWebsite(context, it) },
        onBack = { navController.popBackStack() },
        onLock = onLock,
        backLabel = navController.backLabel(),
    )
}

/** Opens a provider's [url] in a browser. With no browser installed, the owner is told so. */
private fun openWebsite(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No browser is installed.", Toast.LENGTH_SHORT).show()
    }
}

/** The state of provider [id], or null when no provider has that ID. Read off the main thread. */
private suspend fun readProvider(app: LumioApp, vault: LumioVault, id: String): ProviderState? {
    val lists = readLists(app, vault)
    val row = (lists.data + lists.prices + lists.rpc).firstOrNull { it.id == id } ?: return null
    val provider = (ProviderCatalog.dataProviders() + ProviderCatalog.priceProviders() + ProviderCatalog.rpcProviders(BuildConfig.DEBUG))
        .firstOrNull { it.id == id } ?: return null
    val settings = EvmSettingsStore.read(vault.session)
    val chains = ProviderCatalog.evmChainsOf(provider, EvmCatalog.chains(app.registry, settings), owner = settings.activeRpcUrls())
    return ProviderState(
        row = row,
        tags = providerTags(id, provider.traits),
        networks = chains.map { it.name },
        networkIcons = chains.map { chainIconOf(app.registry, it.chainId, it.name) },
        keyRequired = Trait.KEY_REQUIRED in provider.traits,
    )
}
