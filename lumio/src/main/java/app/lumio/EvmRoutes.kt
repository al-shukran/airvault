package app.lumio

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
import androidx.navigation.NavHostController
import app.lensly.app.VaultGate
import app.lensly.ui.navigation.GateRoutes
import app.lensly.ui.navigation.openHidden
import app.lumio.data.config.ProviderConfig
import app.lumio.data.config.configOf
import app.lumio.data.config.withOrderWithin
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.ProviderCatalog
import app.lumio.data.rpc.CustomRpc
import app.lumio.data.rpc.RpcPlugins
import app.lumio.evm.ChainRpcs
import app.lumio.evm.EvmCatalog
import app.lumio.evm.EvmChain
import app.lumio.evm.EvmEdits
import app.lumio.evm.EvmReads
import app.lumio.evm.EvmRpc
import app.lumio.evm.EvmSettings
import app.lumio.evm.EvmSettingsStore
import app.lumio.ui.settings.EvmSettingsSection
import app.lumio.ui.settings.NetworkPage
import app.lumio.ui.settings.ProviderRow
import app.lumio.ui.settings.ProviderStatus
import app.lumio.ui.settings.ReadFailedContent
import app.lumio.ui.settings.SettingsFrame
import app.lumio.ui.settings.providerStatus
import app.lumio.ui.settings.rpcInUseLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/** The settings and the chains they list, read from the open vault. */
internal class SettingsState(val settings: EvmSettings, val chains: List<EvmChain>)

/** The chains Lumio reads: every registry network and custom chain, in the order the catalog gives. */
private fun catalogOf(app: LumioApp, settings: EvmSettings): List<EvmChain> = EvmCatalog.chains(app.registry, settings)

/**
 * The networks of the Networks page: which chains are read, how many addresses each wallet shows, and the custom chains. A chain's row opens its Network
 * page, and the Bitcoin row opens the Bitcoin servers. Each change is written to the vault when it is valid. A change that needs the endpoint waits for
 * it, and the section says why it failed.
 */
@Composable
internal fun EvmSettingsRoute(
    navController: NavHostController,
    gate: VaultGate,
    readSettings: (suspend () -> SettingsState)? = null,
) {
    val app = LocalContext.current.applicationContext as LumioApp
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val state by produceState<Result<SettingsState>?>(initialValue = null, session, version) {
        value = if (session == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    readSettings?.invoke() ?: run {
                        val settings = EvmSettingsStore.read(session)
                        SettingsState(settings, catalogOf(app, settings))
                    }
                }
            }
        }
    }
    val loaded = state ?: return
    val current = loaded.getOrNull()
    if (current == null) {
        // A read that fails keeps the page: its message and Retry sit inside the frame, under the title and the back label.
        ReadFailedContent(text = "The network settings could not be read. Try again.", onRetry = { version++ })
        return
    }

    // Runs [transform] on the stored settings off the main thread, writes the result, and reports the owner's words, or null on success.
    fun change(transform: (EvmSettings, EvmRpc) -> EvmSettings, onDone: (String?) -> Unit = { notice = it }) {
        if (session == null) {
            onDone("The vault is locked.")
            return
        }
        if (busy) {
            onDone("Wait for the last change to finish.")
            return
        }
        busy = true
        scope.launch {
            // A refused change is not written, so the stored settings, and an RPC address that did not check, stay as they were.
            val error = withContext(Dispatchers.IO) { EvmSettingsStore.change(session, app.evmRpc, transform) }
            busy = false
            if (error == null) version++
            onDone(error)
        }
    }

    val logos = remember(app) { app.registry.networks().associateBy { it.chainId } }
    EvmSettingsSection(
        settings = current.settings,
        chains = current.chains,
        logos = logos,
        busy = busy,
        notice = notice,
        onAddressCount = { count -> change({ s, _ -> EvmEdits.setAddressCount(s, count) }) },
        onEnabled = { chainId, on -> change({ s, _ -> EvmEdits.setEnabled(s, chainId, on) }) },
        onNetwork = { chainId -> navController.navigate(LumioRoute.network(chainId)) },
        onAddNetwork = { navController.navigate(LumioRoute.SETTINGS_ADD_NETWORK) },
        onBitcoin = { navController.navigate(LumioRoute.SETTINGS_BITCOIN) },
    )
}

/**
 * What the Network page shows of one chain: the settings, the chain, the data providers that serve it in the order they are asked, the address the
 * built-in RPC reads from, and the status of the owner's RPC addresses.
 */
private class NetworkState(
    val settings: EvmSettings,
    val chain: EvmChain,
    val providers: List<ProviderRow>,
    val builtInUrl: String?,
)

/** The in-use line of the owner's address when its status could not be read. */
private const val STATUS_READ_FAILED = "The network's status could not be read."

/** The status of the owner's own address on [chainId], from the health of that chain's scheduler alone, as the Data providers rows read it. */
internal suspend fun customRpcStatus(reads: EvmReads, saved: Map<String, ProviderConfig>, chainId: Long): ProviderStatus =
    providerStatus(
        traits = emptySet(),
        config = configOf(ProviderCatalog.withDefaults(saved), CustomRpc.ID),
        health = reads.customStatusOf(chainId),
    )

/**
 * The Network page (B4) of chain [chainId]: its built-in RPC address, the custom addresses the owner set with the one in use, and the order of the data
 * providers that serve the chain. A change of address is checked against the endpoint before it is saved, and a refusal shows under the field, with the
 * stored addresses kept as they were.
 */
@Composable
internal fun EvmNetworkRoute(
    navController: NavHostController,
    gate: VaultGate,
    chainId: Long,
    onLock: () -> Unit,
    readSettings: (suspend () -> EvmSettings)? = null,
    readStatus: (suspend () -> ProviderStatus)? = null,
) {
    val app = LocalContext.current.applicationContext as LumioApp
    val session = gate.openSession()
    LaunchedEffect(session == null) {
        if (session == null) navController.openHidden(GateRoutes.GATE)
    }
    val scope = rememberCoroutineScope()
    val vault = app.lumioVault()
    val dataIds = remember { ProviderCatalog.dataProviders().map { it.id } }
    var version by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val state by produceState<Result<NetworkState?>?>(initialValue = null, session, vault, version) {
        value = if (session == null || vault == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val settings = readSettings?.invoke() ?: EvmSettingsStore.read(session)
                    val chain = catalogOf(app, settings).firstOrNull { it.chainId == chainId }
                    chain?.let {
                        NetworkState(
                            settings = settings,
                            chain = it,
                            providers = readChainProviders(app, vault, it),
                            builtInUrl = RpcPlugins.builtInEndpoint(NetworkId(Networks.evm(chainId), it.testnet)),
                        )
                    }
                }
            }
        }
    }
    // The status of this chain's custom address is read again every few seconds, so a failure that opens its circuit shows without a new visit.
    // A read that fails stays a failure, so the in-use line says that the status could not be read.
    val rpcStatus by produceState<Result<ProviderStatus>?>(initialValue = null, session, vault) {
        if (session == null || vault == null) return@produceState
        polled(STATUS_POLL_MS) {
            withContext(Dispatchers.IO) {
                runCatching { readStatus?.invoke() ?: customRpcStatus(app.evmReadsFor(vault.session), vault.configs(), chainId) }
            }
        }
            .collect { value = it }
    }
    val loaded = state ?: return
    if (loaded.isFailure) {
        // A read that fails keeps the page: its title and back label stay, and the message and Retry sit inside the frame.
        SettingsFrame(
            title = "Network",
            offline = rememberSettingsOffline(),
            onBack = { navController.popBackStack() },
            onLock = onLock,
            backLabel = "Networks",
        ) {
            ReadFailedContent(text = "This network's settings could not be read. Try again.", onRetry = { version++ })
        }
        return
    }
    val current = loaded.getOrNull() ?: return
    val status = rpcStatus ?: return
    val writable = vault ?: return

    fun change(onSaved: () -> Unit = {}, transform: (EvmSettings, EvmRpc) -> EvmSettings) {
        if (session == null || busy) return
        busy = true
        notice = null
        scope.launch {
            val error = withContext(Dispatchers.IO) { EvmSettingsStore.change(session, app.evmRpc, transform) }
            busy = false
            notice = error
            if (error == null) {
                version++
                onSaved()
            }
        }
    }

    // The order is written to the data providers' settings, for every chain, so the other chains keep the places they hold.
    fun reorderProviders(order: List<String>) {
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { writable.updateConfigs { saved -> withOrderWithin(ProviderCatalog.withDefaults(saved), dataIds, order) } }
            }
            version++
        }
    }

    val rpcs = current.settings.rpc[chainId] ?: ChainRpcs()
    NetworkPage(
        chainName = current.chain.name,
        chainLine = "Chain ${current.chain.chainId} · ${current.chain.symbol}${if (current.chain.testnet) " · Testnet" else ""}",
        builtInUrl = current.builtInUrl,
        custom = rpcs.custom,
        active = rpcs.active,
        inUseLine = status.fold(onSuccess = { rpcInUseLine(it, rpcs.activeSince) }, onFailure = { STATUS_READ_FAILED }),
        providers = current.providers,
        busy = busy,
        notice = notice,
        offline = rememberSettingsOffline(),
        onUseBuiltIn = { change { s, _ -> EvmEdits.resetRpc(s, chainId) } },
        onUseCustom = { url -> change { s, _ -> EvmEdits.useRpc(s, chainId, url, System.currentTimeMillis()) } },
        onRemoveCustom = { url -> change { s, _ -> EvmEdits.removeRpc(s, chainId, url) } },
        onAddCustom = { raw -> change { s, rpc -> EvmEdits.setRpc(s, chainId, raw, rpc, System.currentTimeMillis()) } },
        onReorder = ::reorderProviders,
        onBack = { navController.popBackStack() },
        onLock = onLock,
        onTokens = { navController.navigate(LumioRoute.tokens(chainId)) },
        onRemoveNetwork = if (current.settings.custom.any { it.chainId == chainId }) {
            { change(onSaved = { navController.popBackStack() }) { s, _ -> EvmEdits.removeCustom(s, chainId) } }
        } else {
            null
        },
    )
}
