package app.lensly.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.AddressBookEntry
import app.lensly.app.AddressBookStore
import app.lensly.app.SessionReads
import app.lensly.app.VaultGate
import app.lensly.app.WalletRecords
import app.lensly.app.WalletStore
import app.lensly.app.installAll
import app.lensly.app.testVaultGate
import app.lensly.core.btc.BtcNetwork
import app.lensly.core.btc.ScriptType
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.wallet.BulkCap
import app.lensly.ui.camera.EntryGesture
import app.lensly.ui.theme.CoverTheme
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every Lensly route draws the approved Lensly look (#3517, #3606): each route of the hidden graph, opened for real, draws its page in the Lensly
 * Clear ink colour of the dark theme. A route that leaves out LenslyClearTheme draws the Lumen night page (#0A0C10) and its screen keeps the earlier look.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp-port-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HiddenRoutesThemeTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()
    private val key = ByteArray(32) { (it + 5).toByte() }
    private lateinit var gate: VaultGate
    private lateinit var walletId: String
    private lateinit var damagedWalletId: String

    @Before
    fun openVault() {
        val session = VaultSession(VaultLayout(tmp.root), keys, key.copyOf())
        gate = testVaultGate(Vault(VaultLayout(tmp.root), keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))) { SessionReads(it) }
        assertTrue(gate.adopt(session, gate.unlockEpoch()))
        // A route for a wallet, an account or an entry that does not exist leads away from itself, so the wallets and the entry are real.
        val store = WalletStore(session)
        val words = List(23) { "abandon" } + "art"
        walletId = store.create(name = "Seed wallet", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installAll(walletId)
        store.addAccount(walletId)
        val cap = BulkCap.DEFAULT.accounts
        store.addBitcoinAccounts(walletId, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap)
        damagedWalletId = store.create(name = "Damaged wallet", deviceGenerated = false, words = words, passphrase = "x", nowMs = 2L)
        store.installAll(damagedWalletId)
        val record = VaultLayout(tmp.root).walletRecordFile(damagedWalletId, WalletRecords.BITCOIN)
        val sealed = record.readBytes()
        sealed[sealed.size / 2] = (sealed[sealed.size / 2].toInt() xor 1).toByte()
        record.writeBytes(sealed)
        AddressBookStore(session).put(AddressBookEntry(id = ENTRY_ID, address = "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed", name = "Sample", label = null))
    }

    @After
    fun lockVault() {
        gate.lock()
    }

    /**
     * Every route of [HiddenRoute], found by reflection so that a route added later is checked too. A route that needs an argument gets a sample one
     * of a wallet, an account or an entry that exists, since a route for one that does not exist leads away from itself. Each route is opened in a
     * new NavHost, so the page read is its own and not the one left by the route before (#3611). The failures are listed together.
     */
    @Test fun everyHiddenRouteDrawsTheClearPage() {
        val routes = HiddenRoute::class.java.declaredFields
            .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == String::class.java && it.name !in NOT_PAGES }
            .map { it.isAccessible = true; it.get(null) as String }
            // The App Password asked again shows while the vault is open, as these pages do, and follows the system theme like them.
            .plus(GateRoutes.CONFIRM_PASSWORD)
            .sorted()
        assertTrue(routes.size > 40, "only ${routes.size} routes found")
        var current by mutableStateOf("")
        lateinit var nav: NavHostController
        compose.setContent {
            // A new NavHost for every route, so the page read is the route's own and not the one left by the route before.
            // The gate is drawn under the cover's theme, as in the app, and each of its pages sets the Lensly look itself.
            CoverTheme {
                key(current) {
                    nav = rememberNavController()
                    val controller = remember { nav }
                    NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                        composable(LenslyRoute.CAMERA) { Box(Modifier.fillMaxSize().background(Color.Magenta)) }
                        hiddenGraph(controller, gate)
                    }
                }
            }
        }
        val failures = routes.mapNotNull { pattern ->
            compose.runOnUiThread { current = pattern }
            compose.waitForIdle()
            compose.runOnUiThread { nav.navigate(sample(pattern)) }
            compose.waitUntil(timeoutMillis = 5_000) { nav.currentBackStackEntry?.destination?.route == pattern }
            compose.waitForIdle()
            compose.waitUntil(timeoutMillis = 5_000) { runCatching { compose.onRoot().fetchSemanticsNode().size.width > 0 }.getOrDefault(false) }
            val page = drawnPageColour()
            if (close(page, CLEAR_INK)) null else "$pattern draws its page in #${Integer.toHexString(page.toArgb())}"
        }
        assertTrue(failures.isEmpty(), "These routes do not draw the Lensly Clear ink colour (#151317):\n" + failures.joinToString("\n"))
    }

    /**
     * The password gate pages draw the gate's own look, always dark (the approved foundation, 2026-12-11): the page colour is the dark Lensly Clear ink
     * whatever the system theme. They are in the hidden graph but are not [HiddenRoute] constants, so they are listed here. The gate route itself decides where to go and draws no page.
     */
    @Test fun everyGatePageDrawsTheClearPage() {
        gate.lock()
        val routes = listOf(GateRoutes.CREATE_PASSWORD, GateRoutes.UNLOCK, GateRoutes.UNAVAILABLE, GateRoutes.DAMAGED, GateRoutes.NO_SCREEN_LOCK)
        var current by mutableStateOf("")
        lateinit var nav: NavHostController
        compose.setContent {
            key(current) {
                nav = rememberNavController()
                val controller = remember { nav }
                NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                    composable(LenslyRoute.CAMERA) { Box(Modifier.fillMaxSize().background(Color.Magenta)) }
                    hiddenGraph(controller, gate)
                }
            }
        }
        val failures = routes.mapNotNull { route ->
            compose.runOnUiThread { current = route }
            compose.waitForIdle()
            compose.runOnUiThread { nav.navigate(route) }
            compose.waitUntil(timeoutMillis = 5_000) { nav.currentBackStackEntry?.destination?.route == route }
            compose.waitForIdle()
            val page = drawnPageColour()
            if (close(page, CLEAR_INK)) null else "$route draws its page in #${Integer.toHexString(page.toArgb())}"
        }
        assertTrue(failures.isEmpty(), "These gate pages do not draw the Lensly Clear ink colour (#151317):\n" + failures.joinToString("\n"))
    }

    /** [pattern] with a sample value for each argument. */
    private fun sample(pattern: String): String = pattern
        .replace("{walletId}", if (pattern.startsWith("app-unreadable")) damagedWalletId else walletId)
        .replace("{app}", if (pattern.startsWith("app-unreadable")) "bitcoin" else "ethereum")
        .replace("{index}", "0")
        .replace("{indices}", "0")
        .replace("{entryId}", ENTRY_ID)
        .replace("{address}", "")
        .replace("{gestureId}", EntryGesture.entries.last { it != EntryGesture.DEFAULT }.storedId.toString())

    /**
     * The colour of the page at its left edge, halfway down, once the page shows the Clear ink or 5 s have passed. A route can draw the
     * outer theme's backdrop first: BulkRoute reads its wallet on Dispatchers.IO before it draws its screen, and waitForIdle does not wait for
     * that read. A page that never shows the Clear ink is read as it is, so the test reports its colour.
     */
    private fun drawnPageColour(): Color {
        runCatching { compose.waitUntil(timeoutMillis = 5_000) { runCatching { close(pageColour(), CLEAR_INK) }.getOrDefault(false) } }
        return pageColour()
    }

    private fun pageColour(): Color {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        return pixels[1, pixels.height / 2]
    }

    private fun close(a: Color, b: Color): Boolean =
        abs(a.red - b.red) < TOLERANCE && abs(a.green - b.green) < TOLERANCE && abs(a.blue - b.blue) < TOLERANCE

    private companion object {
        /** The page colour of the dark Lensly Clear theme (ClearAirInkPalette.background); Lumen night draws #0A0C10. */
        val CLEAR_INK = Color(0xFF151317)
        const val ENTRY_ID = "e1"
        const val TOLERANCE = 2f / 255f

        /** Constants of HiddenRoute that are not pages: the argument names, the notice key and the gate routes the hidden area draws itself. */
        val NOT_PAGES = setOf("GATE", "CREATE_PASSWORD", "UNLOCK", "UNAVAILABLE", "NOTICE", "WALLET_ID_ARG", "ACCOUNT_INDEX_ARG", "ACCOUNT_INDICES_ARG", "APP_ARG", "ADDRESS_ARG", "ENTRY_ID_ARG", "GESTURE_ID_ARG", "INSTANCE")
    }
}
