package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lensly.app.AccountProfile
import app.lensly.app.SessionReads
import app.lensly.app.UnreadableSecret
import app.lensly.app.UnreadableWallet
import app.lensly.app.VaultGate
import app.lensly.app.WalletApp
import app.lensly.app.WalletRecords
import app.lensly.app.WalletStore
import app.lensly.app.AppNotInstalled
import app.lensly.app.secretReadSeam
import app.lensly.app.testVaultGate
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lensly.core.vault.WalletRecordNames
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Every hidden screen that reads a wallet's seed, with a wallet whose stored secret cannot be read: a raw 00 byte in its passphrase (a form
 * writeUTF never writes), a sealed file that does not open, or twelve words that make no seed. Each one leads to the notice that the wallet
 * could not be read, derives nothing and saves nothing, and the app does not crash (#2996). So does Add Account on a wallet whose Solana or
 * Algorand record stopped decoding while its list was open (#3043); a Bitcoin record that stopped decoding refuses only Bitcoin (#3045). An
 * account profile record that does not open is never shown or saved over with a default: the Ethereum account list and the account editor
 * lead to the same notice (#3187).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp-port-mdpi")
class UnreadableSecretRoutesTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = MemoryKeystore()
    private val key = ByteArray(32) { (it + 5).toByte() }
    private val words = List(23) { "abandon" } + "art"
    private lateinit var session: VaultSession
    private lateinit var store: WalletStore
    private lateinit var gate: VaultGate

    @Before
    fun openVault() {
        session = VaultSession(VaultLayout(tmp.root), keys, key.copyOf())
        store = WalletStore(session)
        gate = testVaultGate(Vault(VaultLayout(tmp.root), keys, FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))) { SessionReads(it) }
        assertTrue(gate.adopt(session, gate.unlockEpoch()))
    }

    @After
    fun lockVault() {
        gate.lock()
    }

    @Test
    fun addingASolanaAccountLeadsToTheUnreadableWalletNotice() {
        val id = walletWith(WalletApp.SOLANA)
        val nav = show(HiddenRoute.app(id, WalletApp.SOLANA))
        waitForText("Solana Accounts")
        makeSecretUnreadable(id)

        compose.onNodeWithText("Add Account").performClick()

        assertUnreadable(nav)
        assertEquals(1, store.solanaKeys(id).size, "nothing is saved")
    }

    @Test
    fun addingAnAlgorandAccountLeadsToTheUnreadableWalletNotice() {
        val id = walletWith(WalletApp.ALGORAND)
        val nav = show(HiddenRoute.app(id, WalletApp.ALGORAND))
        waitForText("Algorand Accounts")
        makeSecretUnreadable(id)

        compose.onNodeWithText("Add Account").performClick()

        assertUnreadable(nav)
        assertEquals(1, store.algorandKeys(id).size, "nothing is saved")
    }

    @Test
    fun addingAnEthereumAccountLeadsToTheUnreadableWalletNotice() {
        val id = walletWith(WalletApp.ETHEREUM)
        val nav = show(HiddenRoute.app(id, WalletApp.ETHEREUM))
        waitForText("Ethereum Accounts")
        makeSecretUnreadable(id)

        compose.onNodeWithText("Add Account").performClick()

        assertUnreadable(nav)
        assertEquals(1, store.meta(id)?.accountCount, "nothing is saved")
    }

    /** The install reads the seed for the App's first account. A secret that cannot be read is not a failed save. */
    @Test
    fun installingAnAppLeadsToTheUnreadableWalletNoticeAndNotToAFailedSave() {
        val id = newWallet()
        makeSecretUnreadable(id)
        val nav = show(HiddenRoute.apps(id))
        waitForText("Install")

        compose.onAllNodesWithText("Install").onFirst().performClick()

        assertUnreadable(nav)
        compose.onNodeWithText("The change could not be saved. Try again.").assertDoesNotExist()
        assertEquals(setOf(WalletApp.BITCOIN), store.installedApps(id), "nothing is installed")
    }

    /** A bulk run reads the seed. A secret that cannot be read is not shown as a failed run. */
    @Test
    fun aBulkRunLeadsToTheUnreadableWalletNotice() {
        val id = walletWith(WalletApp.SOLANA)
        makeSecretUnreadable(id)
        val nav = show(HiddenRoute.bulk(id, WalletApp.SOLANA))
        waitForText("Bulk Generate")

        compose.onNode(hasSetTextAction()).performTextInput("2")
        compose.onNodeWithText("Generate 2 Accounts").performClick()

        assertUnreadable(nav)
        compose.onNodeWithText("Run failed. Nothing was saved").assertDoesNotExist()
        assertEquals(1, store.solanaKeys(id).size, "nothing is saved")
    }

    /** The secret file is there but does not open, so the store reads no secret from it. That is an unreadable wallet, not a missing one. */
    @Test
    fun addingAnAccountOfAWalletWhoseSecretFileDoesNotOpenLeadsToTheUnreadableWalletNotice() {
        val id = walletWith(WalletApp.SOLANA)
        val nav = show(HiddenRoute.app(id, WalletApp.SOLANA))
        waitForText("Solana Accounts")
        damageSealedSecret(id)

        compose.onNodeWithText("Add Account").performClick()

        assertUnreadable(nav)
        assertEquals(1, store.solanaKeys(id).size, "nothing is saved")
    }

    /** Twelve words decode, but they make no seed. */
    @Test
    fun addingAnAccountOfAWalletWhoseSecretMakesNoSeedLeadsToTheUnreadableWalletNotice() {
        val id = walletWith(WalletApp.SOLANA)
        val nav = show(HiddenRoute.app(id, WalletApp.SOLANA))
        waitForText("Solana Accounts")
        storeTwelveWords(id)

        compose.onNodeWithText("Add Account").performClick()

        assertUnreadable(nav)
        assertEquals(1, store.solanaKeys(id).size, "nothing is saved")
    }

    /** Twelve words make no seed, so the install cannot add the App's first account. That is not a wallet whose Apps cannot change. */
    @Test
    fun installingAnAppOfAWalletWhoseSecretMakesNoSeedLeadsToTheUnreadableWalletNotice() {
        val id = newWallet()
        storeTwelveWords(id)
        val nav = show(HiddenRoute.apps(id))
        waitForText("Install")

        compose.onAllNodesWithText("Install").onFirst().performClick()

        assertUnreadable(nav)
        compose.onNodeWithText("This wallet's Apps cannot be changed.").assertDoesNotExist()
        assertEquals(setOf(WalletApp.BITCOIN), store.installedApps(id), "nothing is installed")
    }

    /** A Bitcoin record that stopped decoding refuses only Bitcoin (#3045): Add Account on Ethereum saves, and the Bitcoin record is kept. */
    @Test
    fun addingAnEthereumAccountWhenTheBitcoinRecordCannotBeReadSavesItAndKeepsTheBitcoinRecord() {
        val id = walletWith(WalletApp.ETHEREUM)
        show(HiddenRoute.app(id, WalletApp.ETHEREUM))
        waitForText("Ethereum Accounts")
        val damaged = requireNotNull(session.getRecord(id, WalletRecords.BITCOIN)).copyOf(3)
        session.putRecord(id, WalletRecords.BITCOIN, damaged)

        compose.onNodeWithText("Add Account").performClick()

        compose.waitUntil(timeoutMillis = 5_000) { store.meta(id)?.accountCount == 2 }
        assertEquals(setOf(WalletApp.BITCOIN), store.meta(id)?.unreadableApps)
        assertContentEquals(damaged, session.getRecord(id, WalletRecords.BITCOIN), "the Bitcoin record is kept")
    }

    @Test
    fun addingASolanaAccountWhenTheSolanaRecordCannotBeReadLeadsToTheUnreadableWalletNotice() {
        addingAnAccountWhenARecordCannotBeReadLeadsToTheNotice(WalletApp.SOLANA, "Solana Accounts", WalletRecordNames.SOLANA)
    }

    @Test
    fun addingAnAlgorandAccountWhenTheAlgorandRecordCannotBeReadLeadsToTheUnreadableWalletNotice() {
        addingAnAccountWhenARecordCannotBeReadLeadsToTheNotice(WalletApp.ALGORAND, "Algorand Accounts", WalletRecordNames.ALGORAND)
    }

    /** Opens the account list of [app], cuts record [name] short so it no longer decodes, and taps Add Account. Nothing is saved. */
    private fun addingAnAccountWhenARecordCannotBeReadLeadsToTheNotice(app: WalletApp, title: String, name: String) {
        val id = walletWith(app)
        val nav = show(HiddenRoute.app(id, app))
        waitForText(title)
        val damaged = requireNotNull(session.getRecord(id, name)).copyOf(3)
        session.putRecord(id, name, damaged)

        compose.onNodeWithText("Add Account").performClick()

        assertUnreadable(nav)
        assertContentEquals(damaged, session.getRecord(id, name), "nothing is saved")
    }

    /** The Ethereum account list reads every account's profile, so one whose record does not open is not listed with a default (#3187). */
    @Test
    fun openingTheEthereumAccountsWithAnAccountProfileThatDoesNotOpenLeadsToTheUnreadableWalletNotice() {
        val id = walletWith(WalletApp.ETHEREUM)
        store.saveAccountProfile(id, 0, AccountProfile(name = "Main"))
        val damaged = damageSealedRecord(id, WalletRecords.accountRecord(0))

        val nav = show(HiddenRoute.app(id, WalletApp.ETHEREUM))

        assertUnreadable(nav)
        assertContentEquals(damaged, VaultLayout(tmp.root).walletRecordFile(id, WalletRecords.accountRecord(0)).readBytes(), "nothing is saved")
    }

    /** The account's profile record stops opening while its editor is open: Save leads to the notice, not to a refusal in the editor (#3187). */
    @Test
    fun savingAnAccountProfileWhoseRecordStoppedOpeningLeadsToTheUnreadableWalletNotice() {
        val id = walletWith(WalletApp.ETHEREUM)
        store.saveAccountProfile(id, 0, AccountProfile(name = "Main"))
        val nav = show(HiddenRoute.editAccount(id, 0))
        waitForText("Main")
        val damaged = damageSealedRecord(id, WalletRecords.accountRecord(0))

        compose.onNodeWithText("Save", ignoreCase = true).performClick()

        assertUnreadable(nav)
        assertContentEquals(damaged, VaultLayout(tmp.root).walletRecordFile(id, WalletRecords.accountRecord(0)).readBytes(), "nothing is saved")
    }

    /** One wallet cannot be read, so Close leaves the notice for the wallet list and the vault stays open (#3026). */
    @Test
    fun closingTheUnreadableWalletNoticeReturnsToTheWalletListWithTheVaultOpen() {
        val nav = reachTheNotice()

        compose.onNodeWithText("Close", ignoreCase = true).performClick()

        assertBackOnTheWalletList(nav)
    }

    /** Back on the notice does what Close does (#3026). */
    @Test
    fun backOnTheUnreadableWalletNoticeReturnsToTheWalletListWithTheVaultOpen() {
        val nav = reachTheNotice()

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

        assertBackOnTheWalletList(nav)
    }

    /**
     * A read that fails after its screen left, as one that meets a locked vault once the activity is destroyed, does not navigate or lock
     * (#4086). The controller has no graph, so any navigation fails the test.
     */
    @Test
    fun aReadThatFailsAfterItsScreenLeftDoesNotNavigate() {
        val failures = listOf(IllegalStateException(), UnreadableSecret(), UnreadableWallet("test"))
        val nav = NavHostController(compose.activity)

        failures.forEach { failure ->
            runBlocking {
                launch {
                    whileUnlocked(nav, gate) {
                        currentCoroutineContext().job.cancel()
                        throw failure
                    }
                }.join()
            }
        }

        assertNotNull(gate.openSession(), "the vault stays open")
    }

    /** Set Up Again whose write fails after its screen left does not pop the screen that is shown now (#4236). */
    @Test
    fun setUpAgainWhoseWriteFailsWithAnIoErrorAfterTheScreenLeftDoesNotPop() = setUpAgainFailsAfterLeaving(java.io.IOException("disk"))

    @Test
    fun setUpAgainWhoseWriteIsRefusedAfterTheScreenLeftDoesNotPop() = setUpAgainFailsAfterLeaving(IllegalArgumentException("set up first"))

    private fun setUpAgainFailsAfterLeaving(failure: Exception) {
        val id = newWallet()
        store.installApp(id, WalletApp.SOLANA)
        damageSealedRecord(id, WalletRecordNames.SOLANA)
        val nav = show(HiddenRoute.appUnreadable(id, WalletApp.SOLANA))
        waitForText("This App Could Not Be Read")

        assertNoNavigationAfterLeaving(nav, failure, HiddenRoute.APP_UNREADABLE, "This App Could Not Be Read") {
            compose.onAllNodesWithText("Set Up Solana Again").onLast().performClick()
        }
    }

    /** The write fails while the screen is still composed through its exit transition: the screen shown now is not popped (#4300 review). */
    @Test
    fun setUpAgainWhoseWriteFailsDuringTheExitDoesNotPop() {
        val id = newWallet()
        store.installApp(id, WalletApp.SOLANA)
        damageSealedRecord(id, WalletRecordNames.SOLANA)
        val nav = show(HiddenRoute.appUnreadable(id, WalletApp.SOLANA))
        waitForText("This App Could Not Be Read")

        assertNoNavigationAfterLeaving(nav, IOException("disk"), HiddenRoute.APP_UNREADABLE, "This App Could Not Be Read", releaseAtOnce = true) {
            compose.onAllNodesWithText("Set Up Solana Again").onLast().performClick()
        }
    }

    @Test
    fun addAccountWhoseWriteFailsDuringTheExitDoesNotOpenTheAppsScreen() {
        val id = walletWith(WalletApp.ETHEREUM)
        val nav = show(HiddenRoute.app(id, WalletApp.ETHEREUM))
        waitForText("Ethereum Accounts")

        assertNoNavigationAfterLeaving(nav, AppNotInstalled(WalletApp.ETHEREUM), HiddenRoute.APP, "Ethereum Accounts", releaseAtOnce = true) {
            compose.onNodeWithText("Add Account").performClick()
        }
    }

    /** Add Account whose write fails with AppNotInstalled after its screen left does not open the Apps screen (#4236). */
    @Test
    fun addAccountWhoseWriteFailsAfterTheScreenLeftDoesNotOpenTheAppsScreen() {
        val id = walletWith(WalletApp.ETHEREUM)
        val nav = show(HiddenRoute.app(id, WalletApp.ETHEREUM))
        waitForText("Ethereum Accounts")

        assertNoNavigationAfterLeaving(nav, AppNotInstalled(WalletApp.ETHEREUM), HiddenRoute.APP, "Ethereum Accounts") {
            compose.onNodeWithText("Add Account").performClick()
        }
    }

    /**
     * Runs [tap], holds the write that reads the secret, leaves for the wallet list, then lets the write throw [failure]. The back stack
     * must end where the leave put it.
     */
    private fun assertNoNavigationAfterLeaving(
        nav: NavHostController,
        failure: Exception,
        leaving: String,
        gone: String,
        releaseAtOnce: Boolean = false,
        tap: () -> Unit,
    ) {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        secretReadSeam = {
            entered.countDown()
            release.await()
            throw failure
        }
        try {
            tap()
            assertTrue(entered.await(10, TimeUnit.SECONDS), "the write started")
            compose.runOnUiThread { nav.navigate(HiddenRoute.HOME) { popUpTo(leaving) { inclusive = true } } }
            // At once, the write fails while the screen is still composed through its exit transition (#4300 review).
            if (releaseAtOnce) release.countDown()
            compose.waitUntil(timeoutMillis = 5_000) { nav.currentBackStackEntry?.destination?.route == HiddenRoute.HOME }
            compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithText(gone).fetchSemanticsNodes().isEmpty() }
            val left = nav.currentBackStack.value.map { it.destination.route }
            release.countDown()
            Thread.sleep(500)
            compose.waitForIdle()
            assertEquals(left, nav.currentBackStack.value.map { it.destination.route }, "the failed write does not navigate")
        } finally {
            release.countDown()
            secretReadSeam = null
        }
    }

    /** Adds a Solana account to a wallet whose secret cannot be read, which shows the notice. */
    private fun reachTheNotice(): NavHostController {
        val id = walletWith(WalletApp.SOLANA)
        val nav = show(HiddenRoute.app(id, WalletApp.SOLANA))
        waitForText("Solana Accounts")
        makeSecretUnreadable(id)
        compose.onNodeWithText("Add Account").performClick()
        assertUnreadable(nav)
        return nav
    }

    private fun assertBackOnTheWalletList(nav: NavHostController) {
        compose.waitUntil(timeoutMillis = 5_000) { nav.currentBackStackEntry?.destination?.route == HiddenRoute.HOME }
        assertNotNull(gate.openSession(), "the vault stays open")
        compose.waitForIdle()
        assertEquals(HiddenRoute.HOME, nav.currentBackStackEntry?.destination?.route, "the gate does not take over")
    }

    /** A wallet with its Bitcoin account and the first account of [app]. */
    private fun walletWith(app: WalletApp): String = newWallet().also { store.installApp(it, app) }

    /** A wallet with its Bitcoin account only, as [WalletStore.create] leaves it. */
    private fun newWallet(): String = store.create(name = "FIRST", deviceGenerated = false, words = words, passphrase = null, nowMs = 1L)

    /** Overwrites the stored secret of wallet [id] with one whose passphrase holds a raw 00 byte, a form writeUTF never writes. */
    private fun makeSecretUnreadable(id: String) {
        val head = WalletRecords.encodeSecret(words, null).dropLast(1) // the last byte is the "no passphrase" flag
        val passphrase = listOf(0x61.toByte(), 0x00.toByte())
        session.putRecord(id, WalletRecords.SECRET, (head + 1.toByte() + 0.toByte() + passphrase.size.toByte() + passphrase).toByteArray())
    }

    /** Changes one byte of the sealed secret file of wallet [id], so it no longer opens. */
    private fun damageSealedSecret(id: String) {
        val file = VaultLayout(tmp.root).walletRecordFile(id, WalletRecords.SECRET)
        val sealed = file.readBytes()
        sealed[sealed.size / 2] = (sealed[sealed.size / 2].toInt() xor 1).toByte()
        file.writeBytes(sealed)
    }

    /** Changes one byte of the sealed file of record [name] of wallet [id], so it no longer opens. Returns the changed file. */
    private fun damageSealedRecord(id: String, name: String): ByteArray {
        val file = VaultLayout(tmp.root).walletRecordFile(id, name)
        val sealed = file.readBytes()
        sealed[sealed.size / 2] = (sealed[sealed.size / 2].toInt() xor 1).toByte()
        file.writeBytes(sealed)
        return sealed
    }

    /** Overwrites the stored secret of wallet [id] with twelve words, which decode but make no seed. */
    private fun storeTwelveWords(id: String) {
        session.putRecord(id, WalletRecords.SECRET, WalletRecords.encodeSecret(words.take(12), null))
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

    /** The unavailable notice with the line about the wallet, not the line about the device. */
    private fun assertUnreadable(nav: NavHostController) {
        compose.waitUntil(timeoutMillis = 5_000) { nav.currentBackStackEntry?.destination?.route == HiddenRoute.UNREADABLE_WALLET }
        waitForText("This wallet could not be read.")
        compose.onNodeWithText("Not Available", ignoreCase = true).assertExists()
        compose.onNodeWithText("Lensly cannot open on this device.").assertDoesNotExist()
    }
}
