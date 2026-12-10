package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.SessionReads
import app.lensly.app.VaultGate
import app.lensly.app.WalletApp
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
import app.lensly.core.vault.WalletRecordNames
import app.lensly.core.wallet.BulkCap
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A wallet whose Bitcoin, Solana or Algorand record cannot be read (#3045): its wallet page keeps the App's row with "Could not be read", the
 * row opens the App's page, Set Up Again erases only that record and makes the App again, and Delete Wallet opens today's Delete Wallet flow.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-port-mdpi")
class AppUnreadableRoutesTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()
    private val key = ByteArray(32) { (it + 9).toByte() }
    private val words = List(23) { "abandon" } + "art"
    private lateinit var session: VaultSession
    private lateinit var store: WalletStore
    private lateinit var gate: VaultGate

    @Before
    fun openVault() {
        session = VaultSession(VaultLayout(tmp.root), keys, key.copyOf())
        store = WalletStore(session)
        gate = testVaultGate(Vault(VaultLayout(tmp.root), keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))) { SessionReads(it) }
        check(gate.adopt(session, gate.unlockEpoch()))
    }

    @After
    fun lockVault() {
        gate.lock()
    }

    @Test
    fun setUpBitcoinAgainFromTheWalletPage() = setUpAgainFromTheWalletPage(WalletApp.BITCOIN, WalletRecords.BITCOIN)

    @Test
    fun setUpSolanaAgainFromTheWalletPage() = setUpAgainFromTheWalletPage(WalletApp.SOLANA, WalletRecordNames.SOLANA)

    @Test
    fun setUpAlgorandAgainFromTheWalletPage() = setUpAgainFromTheWalletPage(WalletApp.ALGORAND, WalletRecordNames.ALGORAND)

    @Test
    fun deleteWalletOnTheAppPageOpensDeleteWallet() {
        val id = walletWithTwoOfEach()
        damage(id, WalletRecords.BITCOIN)
        val nav = show(HiddenRoute.appUnreadable(id, WalletApp.BITCOIN))
        waitForText("This App Could Not Be Read")

        compose.onAllNodesWithText("Delete Wallet").onLast().performClick()

        compose.waitUntil(timeoutMillis = 5_000) { nav.currentBackStackEntry?.destination?.route == HiddenRoute.DELETE_WALLET }
        assertEquals(listOf(id), store.list().map { it.id }, "nothing is deleted before the App Password")
    }

    private fun setUpAgainFromTheWalletPage(app: WalletApp, name: String) {
        val id = walletWithTwoOfEach()
        damage(id, name)
        val otherRecords = listOf(WalletRecords.BITCOIN, WalletRecordNames.SOLANA, WalletRecordNames.ALGORAND).filter { it != name }
            .associateWith { VaultLayout(tmp.root).walletRecordFile(id, it).readBytes() }
        val nav = show(HiddenRoute.detail(id))
        waitForText("Could not be read")

        compose.onNodeWithText(app.label).performClick()
        compose.waitUntil(timeoutMillis = 5_000) { nav.currentBackStackEntry?.destination?.route == HiddenRoute.APP_UNREADABLE }
        waitForText("This App Could Not Be Read")
        waitForText("The wallet's other Apps are not affected.")

        // The option's title and the button share the text: the button is the last.
        compose.onAllNodesWithText("Set Up ${app.label} Again").onLast().performClick()

        compose.waitUntil(timeoutMillis = 10_000) { nav.currentBackStackEntry?.destination?.route == HiddenRoute.DETAIL }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("1 account").fetchSemanticsNodes().size == 1 &&
                compose.onAllNodesWithText("Could not be read").fetchSemanticsNodes().isEmpty()
        }
        assertEquals(emptySet(), store.meta(id)?.unreadableApps)
        assertEquals(1, store.accountCounts(id).getValue(app))
        otherRecords.forEach { (record, bytes) ->
            assertContentEquals(bytes, VaultLayout(tmp.root).walletRecordFile(id, record).readBytes(), "$record is not touched")
        }
    }

    /** A wallet with two accounts of each App, so "1 account" on its page names only an App set up again. */
    private fun walletWithTwoOfEach(): String {
        val id = store.create(name = "Seed wallet", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)
        store.installAll(id)
        store.addAccount(id)
        val cap = BulkCap.DEFAULT.accounts
        store.addBitcoinAccounts(id, ScriptType.NATIVE_SEGWIT, BtcNetwork.MAINNET, 1, cap)
        store.addSolanaAccounts(id, 1, cap)
        store.addAlgorandAccounts(id, 1, cap)
        return id
    }

    /** Changes one byte of the sealed file of record [name] of wallet [id], so it no longer opens. */
    private fun damage(id: String, name: String) {
        val file = VaultLayout(tmp.root).walletRecordFile(id, name)
        val sealed = file.readBytes()
        sealed[sealed.size / 2] = (sealed[sealed.size / 2].toInt() xor 1).toByte()
        file.writeBytes(sealed)
    }

    /** Shows the hidden graph over the camera and opens [route] in it. Returns the controller, for the back stack. */
    private fun show(route: String): NavHostController {
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            val controller = remember { nav }
            NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                composable(LenslyRoute.CAMERA) {}
                hiddenGraph(controller, gate)
            }
        }
        compose.runOnUiThread { nav.navigate(route) }
        return nav
    }

    private fun waitForText(text: String) = compose.waitUntil(timeoutMillis = 5_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }
}
