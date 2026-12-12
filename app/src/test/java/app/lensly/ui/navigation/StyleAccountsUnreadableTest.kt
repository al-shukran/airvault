package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.VaultGate
import app.lensly.app.WalletRecords
import app.lensly.app.WalletStore
import app.lensly.app.installAll
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.ui.theme.CoverTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The batch account style screen never shows the internal wallet id (#3700). A wallet whose metadata cannot be read when RESET STYLE is pressed,
 * or that is no longer in the vault, leads to the notice that the wallet could not be read, as the other profile screens do, and not to a
 * refusal that quotes the vault's message with the id.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-port-mdpi")
class StyleAccountsUnreadableTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()
    private val key = ByteArray(32) { (it + 5).toByte() }
    private lateinit var session: VaultSession
    private lateinit var gate: VaultGate
    private lateinit var walletId: String
    private lateinit var nav: NavHostController

    @Before
    fun openVault() {
        session = VaultSession(VaultLayout(tmp.root), keys, key.copyOf())
        gate = testVaultGate(Vault(VaultLayout(tmp.root), keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1)))
        assertTrue(gate.adopt(session, gate.unlockEpoch()))
        val store = WalletStore(session)
        walletId = store.create(name = "Seed wallet", deviceGenerated = false, words = List(23) { "abandon" } + "art", passphrase = null, nowMs = 1L)
        store.installAll(walletId)
        store.addAccount(walletId)
    }

    @After
    fun lockVault() {
        gate.lock()
    }

    @Test
    fun metadataThatCannotBeReadLeadsToTheNotice() {
        resetStyleAfter {
            val record = VaultLayout(tmp.root).walletRecordFile(walletId, WalletRecords.META)
            val sealed = record.readBytes()
            sealed[sealed.size / 2] = (sealed[sealed.size / 2].toInt() xor 1).toByte()
            record.writeBytes(sealed)
        }
    }

    @Test
    fun aWalletNoLongerInTheVaultLeadsToTheNotice() {
        resetStyleAfter { session.deleteWallet(walletId) }
    }

    /** Opens the style of accounts 0 and 1, runs [damage] once the screen has loaded, then presses RESET STYLE. */
    private fun resetStyleAfter(damage: () -> Unit) {
        compose.setContent {
            CoverTheme {
                nav = rememberNavController()
                val controller = remember { nav }
                NavHost(navController = controller, startDestination = LenslyRoute.CAMERA) {
                    composable(LenslyRoute.CAMERA) {}
                    hiddenGraph(controller, gate)
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { nav.navigate(HiddenRoute.styleAccounts(walletId, listOf(0, 1))) }
        awaitUntil { showing("Reset Style") }
        assertTrue(showing("Reset Style"), "the style screen loaded")

        damage()
        compose.onAllNodesWithText("Reset Style", ignoreCase = true)[0].performSemanticsAction(SemanticsActions.OnClick)
        awaitUntil { nav.currentBackStackEntry?.destination?.route == HiddenRoute.UNREADABLE_WALLET }

        assertFalse(showing(walletId), "no internal wallet id is shown: " + shownTexts())
        assertEquals(HiddenRoute.UNREADABLE_WALLET, nav.currentBackStackEntry?.destination?.route, "the notice that the wallet could not be read; shown: " + shownTexts())
    }

    /** The texts on screen, for a failure message. */
    private fun shownTexts(): String = compose.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes()
        .joinToString(" | ") { node -> node.config.getOrElseNullable(SemanticsProperties.Text) { null }?.joinToString().orEmpty() }

    private fun showing(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    /** Idles the UI until [done] holds; gives up quietly after 10 s, so the assertion after it names the failure. */
    private fun awaitUntil(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            Snapshot.sendApplyNotifications()
            compose.waitForIdle()
            if (done()) return
            Thread.sleep(5)
        }
    }
}
