package app.lumio

import android.content.Intent
import android.util.Log
import java.util.UUID
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import app.airvault.core.islands.PairedSignature
import app.airvault.core.islands.Verdict
import app.airvault.core.model.AccountId
import app.lensly.app.export.PairingPayload
import app.lensly.app.vaultGate
import app.lumio.btc.networkId
import app.lumio.data.net.NetworkId
import app.lumio.data.net.Networks
import app.lumio.data.provider.Provider
import app.lumio.data.tx.TxDirection
import app.lumio.data.tx.TxQuery
import app.lumio.demo.DemoContext
import app.lumio.demo.DemoFixtures
import app.lumio.demo.DemoProfile
import app.lumio.demo.DemoProvider
import app.lumio.demo.DemoScreen
import app.lumio.demo.DemoScreens
import app.lumio.network.NetworkMode
import app.lumio.send.SubmitFailure
import app.lumio.send.SubmitMachine
import java.io.IOException
import app.lumio.pair.PairedWallets
import app.lensly.core.btc.ScriptType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Debug-only demo data mode. `adb shell am start -n app.lumio/.DebugDemoActivity --ez debugDemoData true --es debugScreen p1-00` swaps every network
 * source for the fixtures of the approved mockups (see [DemoProvider]) and opens the mockup frame `p1-00` directly. The extra `debugProfile`
 * (`full`, `empty`, `offline`, `error`, `slow`) changes how the sources answer. It works on an emulator only, as [DebugDemoSeed] does.
 *
 * This file lives in the debug source set only. The release and benchmark source sets have stubs that change nothing, so release builds never
 * contain the extras' names or the fixtures.
 */
internal object DebugDemoData {
    private const val TAG = "DebugDemoData"
    private const val EXTRA_DATA = "debugDemoData"
    private const val EXTRA_SCREEN = "debugScreen"
    private const val EXTRA_PROFILE = "debugProfile"
    private const val EXTRA_TOKEN = "debugDemoToken"
    private const val EXTRA_BROWSER = "debugBrowser"
    private const val EXTRA_BROWSER_LISTED = "debugBrowserListed"
    private const val EXTRA_BROWSER_SOLANA = "debugBrowserSolana"

    /** The in-app browser route that a launch asked for, until it opens. */
    private var browser by mutableStateOf<String?>(null)

    @Volatile
    private var enabled = false

    @Volatile
    private var screen: DemoScreen? = null

    @Volatile
    private var profile = DemoProfile.FULL

    /** The token that the shell's launches of the demo carry. A new one for each shell launch of the demo entry. */
    private var launchToken: String? = null

    /** The profile the launch asked for. It takes effect when [settle] runs, so the seed always reads the full demo values first. */
    private var requested = DemoProfile.FULL

    private val provider = DemoProvider { profile }

    val active: Boolean get() = enabled

    val mode: NetworkMode? get() = if (enabled) screen?.mode ?: NetworkMode.MAINNET else null

    /** Reads the demo extras of [intent]. A launch with none leaves the mode as it was. */
    fun offer(intent: Intent) {
        launchToken = UUID.randomUUID().toString()
        browser = intent.getStringExtra(EXTRA_BROWSER)?.let { url ->
            LumioRoute.browser(url, intent.getBooleanExtra(EXTRA_BROWSER_LISTED, false), intent.getBooleanExtra(EXTRA_BROWSER_SOLANA, false))
        }
        val id = intent.getStringExtra(EXTRA_SCREEN)
        if (!intent.getBooleanExtra(EXTRA_DATA, false) && id == null) return
        enabled = true
        screen = DemoScreens.byId(id)
        requested = intent.getStringExtra(EXTRA_PROFILE)?.let { name -> DemoProfile.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }
            ?: screen?.profile ?: DemoProfile.FULL
        profile = DemoProfile.FULL
    }

    /**
     * Ends the seeded demo unless [intent] carries the token of the shell's launch. Any other launch of the activity ends it, so no app's
     * intent reuses the demo state (#1987).
     */
    fun claim(intent: Intent) {
        val token = launchToken
        if (token != null && intent.getStringExtra(EXTRA_TOKEN) == token) return
        enabled = false
        screen = null
        browser = null
    }

    /** Puts the token of the shell's launch on [intent], so that the activity keeps the seeded demo for it. */
    fun tokenFor(intent: Intent): Intent = intent.putExtra(EXTRA_TOKEN, launchToken)

    /** Applies the requested profile. The seed calls it once the demo balances are read. */
    fun settle() {
        profile = requested
    }

    /** The demo provider in place of [real] while the mode is on. */
    fun providers(real: List<Provider>): List<Provider> = if (enabled) listOf(provider) else real

    /** The logo of a demo coin, a `demo:{id}` URL of the demo market, from the debug resources. Null outside demo mode or for any other URL. */
    fun coinImage(url: String): ByteArray? {
        if (!enabled || !url.startsWith(DEMO_IMAGE)) return null
        return DebugDemoData::class.java.getResourceAsStream("/demo/logos/${url.removePrefix(DEMO_IMAGE)}.png")?.use { it.readBytes() }
    }

    private const val DEMO_IMAGE = "demo:"

    /** True when the open frame asks for [key], a sheet or a state of its screen. */
    fun flag(key: String): Boolean = screen?.flags?.contains(key) == true

    /** The text a frame prefills for the field [key], so the secure keyboard is never typed. Empty when there is none. */
    fun text(key: String): String = if (flag("prefill")) DebugDemoSeed.SEED_UNLOCK else ""

    /** The pairing that a Pair Review frame shows before any scan: the wallet again for a re-pair, else another wallet. Null for any other frame. */
    fun pairing(): PairingPayload? = if (!flag("pair:review")) null else DemoFixtures.payload().let { demo ->
        if (flag("pair:repair")) demo else demo.copy(fingerprint = NEW_FINGERPRINT, name = "Air 2", autoNameBase = "Air 2")
    }

    /** The step of the send that the open frame asks for: the part of its `send:` flag after the colon, or null. */
    fun sendStage(): String? = screen?.flags?.lastOrNull { it.startsWith("send:") }?.removePrefix("send:")?.let { stage ->
        // A fee sheet frame opens the amount step with its sheet.
        if (stage == "amount" && flag("fee:advanced")) "feeAdvanced" else stage
    } ?: if (screen?.id == "p1-10") "recipient" else null

    /** A signed send of the demo: its broadcast answers with the transaction's hash, or fails as a refused one does. */
    fun signedMachine(failed: Boolean): SubmitMachine<PairedSignature<ByteArray>, String> = SubmitMachine(
        signed = demoSignature(),
        broadcast = { signed -> if (failed) throw IOException("The demo network refused the transaction.") else "0x" + signed.value.joinToString("") { "%02x".format(it) }.padEnd(64, 'a') },
        describe = { _, _ -> SubmitFailure("The transaction could not be sent. Check the balance, then try again.") },
    )

    /** The demo's signature, with the island's acceptance. Its facts are all true, so the island accepts them. */
    private fun demoSignature(): PairedSignature<ByteArray> {
        val verdict = PairedSignature.decide(answersThisRequest = true, signatureVerifies = true, signerIsPairedAccount = true) { ByteArray(1) }
        return (verdict as Verdict.Accepted<PairedSignature<ByteArray>>).acceptance
    }

    /** The Last Chance countdown: held long while the frame is Last Chance, so the page can be captured, and one second for the frames after it, which send when it ends (zero would wait for Send Now). */
    fun lastChanceSeconds(seconds: Int, stage: String?): Int = when (stage) {
        "signed" -> HOLD_SECONDS
        "sent", "failed" -> 1
        else -> seconds
    }

    /** Opens the frame's route over Home once the seed has finished, and selects its side. */
    @Composable
    fun Entry(controller: NavHostController, selection: NetworkSelection, request: Int) {
        BrowserEntry(controller)
        val target = screen ?: return
        if (!enabled || request == 0) return
        val app = LocalContext.current.applicationContext as LumioApp
        val gate = LocalContext.current.vaultGate()
        val entry by controller.currentBackStackEntryAsState()
        val atHome = entry?.destination?.route in LumioRoute.TAB_ROOTS
        val opened = remember(request) { booleanArrayOf(false) }
        LaunchedEffect(request, atHome) {
            if (!atHome || opened[0]) return@LaunchedEffect
            opened[0] = true
            selection.mode = target.mode
            val context = withContext(Dispatchers.IO) { contextOf(app, gate, target.mode) } ?: return@LaunchedEffect
            controller.navigate(target.route(context)) { launchSingleTop = true }
            Log.i(TAG, "opened ${target.id}")
        }
    }

    /** Opens the in-app browser that a launch asked for, once the hidden area shows a tab. It needs no demo mode, so it works on a phone. */
    @Composable
    private fun BrowserEntry(controller: NavHostController) {
        val route = browser ?: return
        val entry by controller.currentBackStackEntryAsState()
        if (entry?.destination?.route !in LumioRoute.TAB_ROOTS) return
        LaunchedEffect(route) {
            browser = null
            controller.navigate(route) { launchSingleTop = true }
        }
    }

    /** What the routes need from the seeded vault. The history of the demo account is read first, so a transaction page has rows to open. */
    private suspend fun contextOf(app: LumioApp, gate: app.lensly.app.VaultGate, mode: NetworkMode): DemoContext? {
        val session = gate.openSession() ?: return null
        val wallet = PairedWallets.list(session).firstOrNull { it.name == DemoFixtures.WALLET_NAME } ?: return null
        val chain = if (mode == NetworkMode.TESTNET) DemoFixtures.MONAD_TESTNET else DemoFixtures.ETHEREUM
        val evm = wallet.evmAccounts.map { AccountId.of(Networks.evm(chain), it.address) }
        val btc = wallet.bitcoin.first { it.network == mode.btcNetwork() && it.scriptType == ScriptType.NATIVE_SEGWIT }
        val btcId = AccountId.of(btc.network.networkId().chain, btc.receiveAddress(0))
        var sent: String? = null
        var token: String? = null
        val vault = app.lumioVault()
        if (vault != null && wallet.evmAccounts.isNotEmpty()) {
            val main = NetworkId(Networks.evm(DemoFixtures.ETHEREUM), testnet = false)
            runCatching { app.txHistory(vault).refresh(main, wallet.evmAccounts[0].address) }
            repeat(HISTORY_TRIES) {
                val rows = vault.txs.page(TxQuery(), 0, HISTORY_PAGE)
                sent = rows.firstOrNull { it.direction == TxDirection.OUT && it.asset.contract == null }?.let { "${it.account}|${it.id}" }
                token = rows.firstOrNull { it.direction == TxDirection.IN && it.asset.contract != null }?.let { "${it.account}|${it.id}" }
                if (sent != null && token != null) return@repeat
                delay(HISTORY_WAIT_MS)
            }
        }
        return DemoContext(wallet.id, mode, evm, btcId, sent, token)
    }

    private const val HOLD_SECONDS = 600
    private const val NEW_FINGERPRINT = 0x1A2B3C4DL
    private const val HISTORY_TRIES = 6
    private const val HISTORY_PAGE = 100
    private const val HISTORY_WAIT_MS = 500L
}
