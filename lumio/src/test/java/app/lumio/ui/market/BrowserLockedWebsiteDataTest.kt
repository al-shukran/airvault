package app.lumio.ui.market

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.ui.theme.ClearAirTheme
import app.lumio.BrowserRoute
import app.lumio.LumioApp
import app.lumio.LumioVault
import app.lumio.NetworkSelection
import app.lumio.data.db.LumioDatabase
import app.lumio.pair.PairFixtures
import app.lumio.pair.PairedWallets
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private const val SITE = "https://app.aave.com/"
private const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"

/**
 * The browser opens on a vault whose keys the lock has wiped, before the session closes: the website data cannot be checked, so the page stays
 * empty under the lock cover and nothing fails.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class, qualifiers = "w360dp-h740dp-mdpi")
class BrowserLockedWebsiteDataTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun lock() {
        app.vaultGate.lock()
    }

    @Test
    fun aBrowserOpenedOverAWipedVaultStaysEmptyAndFailsNothing() {
        openVault()
        checkNotNull(app.lumioVault()).wipe()

        // The side is read already, so the route reaches the browser, where the website data decides whether a web view opens.
        val selection = NetworkSelection().also { it.sideReadFor = app.vaultGate.openSession() }
        compose.setContent { ClearAirTheme { BrowserRoute(SITE, selection, onClose = {}, onLock = {}, onLocked = {}) } }
        try {
            compose.waitUntil(timeoutMillis = 2_000) { false }
        } catch (expected: ComposeTimeoutException) {
            // The website data had its time to run.
        }

        assertNull(webView(), "A web view opened over a vault whose keys were wiped.")
    }

    @Test
    fun websiteDataIsNotReadyForAVaultThatIsNoLongerTheOpenOne() = runBlocking {
        openVault()
        val open = checkNotNull(app.lumioVault())
        assertTrue(app.openWebsiteData(open), "The website data of the open vault was not ready.")
        // Live keys but not the attached vault: what a lock leaves after the last key use, while the marker is written.
        val detached = LumioVault(checkNotNull(app.vaultGate.openSession()), LumioDatabase.open(app, File(tmp.root, "detached.db")))

        assertFalse(app.openWebsiteData(detached), "The website data was ready for a vault the lock had detached.")
    }

    private val app: LumioApp get() = RuntimeEnvironment.getApplication() as LumioApp

    private fun openVault() = runBlocking {
        val vault = Vault(VaultLayout(File(tmp.root, "lumio-vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
        val opened = vault.unlock(PASSWORD.toCharArray()) as UnlockResult.Unlocked
        PairedWallets.save(opened.session, PairFixtures.payloadOf(listOf(PairFixtures.ethereumAccount(0, "Main"))), nowMs = 100L)
        assertTrue(app.vaultGate.adopt(opened.session, app.vaultGate.unlockEpoch()))
    }

    private fun webView(): WebView? = compose.runOnIdle { find(compose.activity.window.decorView) }

    private fun find(view: View): WebView? = view as? WebView
        ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
}
