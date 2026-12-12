package app.lumio

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.core.app.ApplicationProvider
import app.airvault.core.model.AddressGroups
import app.lensly.app.AddressBookEntry
import app.lensly.app.export.PairingPayload
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.WalletRecordNames
import app.lensly.ui.navigation.GateOutcome
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.data.db.LumioDatabase
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairNeedsTick
import app.lumio.pair.PairedWallets
import app.lumio.ui.pair.REPAIR_CHECK
import app.lumio.ui.pair.REPAIR_HINT
import app.lumio.ui.pair.REPAIR_TICK
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A pairing code carries no signature, so an update of a paired wallet that adds accounts or Address Book entries is saved only after the owner ticks
 * the box under the listed accounts and entries; a pairing that changes nothing needs no tick (#3654). The graph is the Lumio route names with the
 * real review route.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class PairUpdateTickTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val vault by lazy { Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KDF) }
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val database by lazy { LumioDatabase.open(context, File(tmp.root, "lumio.db")) }
    private val gate by lazy { testVaultGate(vault, attach = { LumioVault(it, database) }) }
    private val draft = PairDraft()
    private lateinit var nav: NavHostController

    @Test
    fun anUpdateThatAddsAnAccountSavesNothingUntilTheBoxIsTicked() {
        pairedWallet(PAIRED)
        openReview(PAIRED_PLUS_ONE)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Update").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText(AddressGroups.group(PairFixtures.address(PairFixtures.seed, 1))).assertExists()
        compose.onNodeWithText(REPAIR_CHECK).assertExists()
        compose.onNodeWithText(REPAIR_HINT).assertExists()
        compose.onNodeWithText("Update").assertIsNotEnabled()
        compose.onNodeWithText("Update").performClick()
        compose.waitForIdle()
        assertEquals(1, evmAccounts(), "an unticked update saves nothing")

        compose.onNodeWithText(REPAIR_TICK).performScrollTo().performClick()
        compose.onNodeWithText("Update").assertIsEnabled()
        compose.onNodeWithText("Update").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { currentRoute() == LumioRoute.FIRST_SYNC }
        assertEquals(2, evmAccounts(), "the ticked update saves the added account")
    }

    @Test
    fun anUpdateThatAddsAnAddressBookEntryWaitsForTheBox() {
        pairedWallet(PAIRED)
        openReview(PAIRED.copy(addressBook = listOf(LANDLORD)))
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Update").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText(AddressGroups.group(LANDLORD.address)).assertExists()
        compose.onNodeWithText("Update").assertIsNotEnabled()

        compose.onNodeWithText(REPAIR_TICK).performScrollTo().performClick()
        compose.onNodeWithText("Update").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { currentRoute() == LumioRoute.FIRST_SYNC }
        assertEquals(listOf(LANDLORD.address), PairedWallets.list(session()).single().addressBook.map { it.address })
    }

    /** A Changed entry alone (Landlord's address under another name) waits for the box: it can redirect a payee's name to another entry (#3654). */
    @Test
    fun anUpdateThatOnlyChangesAnAddressBookEntryWaitsForTheBox() {
        pairedWallet(PAIRED.copy(addressBook = listOf(LANDLORD)))
        openReview(PAIRED.copy(addressBook = listOf(LANDLORD.copy(name = "Exchange deposit"))))
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Update").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText(REPAIR_CHECK).assertExists()
        compose.onNodeWithText("Update").assertIsNotEnabled()
        compose.onNodeWithText(REPAIR_TICK).performScrollTo().performClick()
        compose.onNodeWithText("Update").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { currentRoute() == LumioRoute.FIRST_SYNC }
        assertEquals(listOf("Exchange deposit"), PairedWallets.list(session()).single().addressBook.map { it.name })
    }

    /**
     * A paired wallet of the fingerprint whose records do not read in full is replaced by the save, so the review is an update: every account of the
     * code is listed as added, and nothing is saved until the box is ticked (#3654).
     */
    @Test
    fun anUpdateOfAWalletThatDoesNotReadInFullWaitsForTheBox() {
        pairedWallet(PAIRED)
        damageFirstAccountRecord()
        openReview(PAIRED_PLUS_ONE)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Update").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText(AddressGroups.group(PairFixtures.address(PairFixtures.seed, 0))).assertExists()
        compose.onNodeWithText(AddressGroups.group(PairFixtures.address(PairFixtures.seed, 1))).assertExists()
        compose.onNodeWithText(REPAIR_CHECK).assertExists()
        compose.onNodeWithText("Update").assertIsNotEnabled()

        compose.onNodeWithText(REPAIR_TICK).performScrollTo().performClick()
        compose.onNodeWithText("Update").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { currentRoute() == LumioRoute.FIRST_SYNC }
        assertEquals(2, evmAccounts(), "the ticked update replaces the wallet that did not read")
    }

    /**
     * The save itself refuses an update the owner did not compare, on the read it writes over, so no route can skip the box: an added account, a New
     * entry, and any account for a wallet that does not read in full. A save that adds nothing, and a first pairing, need no tick (#3654).
     */
    @Test
    fun aSaveThatIsNotComparedRefusesAnUpdateThatAddsAndWritesNothing() {
        pairedWallet(PAIRED)
        assertFailsWith<PairNeedsTick> { PairedWallets.save(session(), PAIRED_PLUS_ONE, nowMs = 200L, compared = false) }
        assertFailsWith<PairNeedsTick> { PairedWallets.save(session(), PAIRED.copy(addressBook = listOf(LANDLORD)), nowMs = 200L, compared = false) }
        assertEquals(1, evmAccounts())
        assertTrue(PairedWallets.list(session()).single().addressBook.isEmpty())
        assertEquals(false, PairedWallets.save(session(), PAIRED, nowMs = 200L, compared = false).created)

        damageFirstAccountRecord()
        assertFailsWith<PairNeedsTick> { PairedWallets.save(session(), PAIRED, nowMs = 300L, compared = false) }
        assertTrue(PairedWallets.list(session()).isEmpty(), "the refused save leaves the wallet as it was")
    }

    @Test
    fun aPairingThatChangesNothingNeedsNoTick() {
        pairedWallet(PAIRED)
        openReview(PAIRED)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Update").fetchSemanticsNodes().isNotEmpty() }

        compose.onAllNodes(isToggleable()).assertCountEquals(0)
        compose.onNodeWithText("Update").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { currentRoute() == LumioRoute.FIRST_SYNC }
    }

    /**
     * The review read no paired wallet of the fingerprint, so it offers Save Wallet with no box; by the tap a wallet of that fingerprint is paired, as
     * when the review has not read it yet. The save reads the changes again, shows the added account with the box, and saves nothing.
     */
    @Test
    fun aSaveReadsTheChangesAgainAndWaitsForTheBoxWhenTheyAddAnAccount() {
        assertEquals(GateOutcome.Opened, runBlocking { createFirstVault(gate, PASSWORD.toCharArray()) })
        openReview(PAIRED_PLUS_ONE)
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Save Wallet").fetchSemanticsNodes().isNotEmpty() }
        PairedWallets.save(session(), PAIRED, nowMs = 100L)

        compose.onNodeWithText("Save Wallet").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText(REPAIR_TICK).fetchSemanticsNodes().isNotEmpty() }

        assertEquals(LumioRoute.PAIR_REVIEW, currentRoute())
        assertEquals(1, evmAccounts(), "the save waits for the box")
        compose.onNodeWithText("Update").assertIsNotEnabled()
    }

    private fun pairedWallet(pairing: PairingPayload) {
        assertEquals(GateOutcome.Opened, runBlocking { createFirstVault(gate, PASSWORD.toCharArray()) })
        PairedWallets.save(session(), pairing, nowMs = 100L)
    }

    /** Makes the first account record of the only wallet fail to decode while it still authenticates, so the wallet does not read in full. */
    private fun damageFirstAccountRecord() {
        val session = session()
        val id = session.listWallets().single()
        val record = checkNotNull(session.getRecord(id, WalletRecordNames.account(0)))
        record[0] = (record[0] - 1).toByte()
        session.putRecords(id, mapOf(WalletRecordNames.account(0) to record), emptyList())
        assertTrue(PairedWallets.list(session).isEmpty())
    }

    private fun openReview(pairing: PairingPayload) {
        draft.pairing = pairing
        setGraph()
        compose.runOnUiThread { nav.navigate(LumioRoute.PAIR_REVIEW) }
    }

    private fun evmAccounts(): Int = PairedWallets.list(session()).single().evmAccounts.size

    private fun setGraph() {
        compose.setContent {
            ClearAirTheme {
                nav = rememberNavController()
                NavHost(navController = nav, startDestination = LumioRoute.WALLETS) {
                    composable(LumioRoute.WALLETS) { Text("Accounts root") }
                    composable(LumioRoute.PAIR_REVIEW) {
                        PairReviewRoute(navController = nav, gate = gate, draft = draft, onChanged = {}, onLock = {})
                    }
                    composable(
                        route = LumioRoute.FIRST_SYNC,
                        arguments = listOf(navArgument(LumioRoute.WALLET_ARG) { type = NavType.StringType }),
                    ) { Text("First sync root") }
                }
            }
        }
    }

    private fun session() = checkNotNull(gate.openSession())

    private fun currentRoute(): String? = nav.currentBackStackEntry?.destination?.route

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
        val KDF = KdfParams(memoryKiB = 8 * 1024, iterations = 1)
        val PAIRED = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Account 0")))
        val PAIRED_PLUS_ONE = PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Account 0"), PairFixtures.ethereumAccount(1, "Account 1")))
        val LANDLORD = AddressBookEntry("5f0c2a1e-0005", "0x8617E340B3D01FA5F11F306F4090FD50E238070D", "Landlord", null)
    }
}
