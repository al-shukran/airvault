package app.lumio.market

import android.net.Uri
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import app.lensly.core.vault.CreateResult
import app.lensly.core.vault.FakeClock
import app.lensly.core.vault.KdfParams
import app.lensly.core.vault.MemoryKeystore
import app.lensly.core.vault.UnlockResult
import app.lensly.core.vault.Vault
import app.lensly.core.vault.VaultLayout
import app.lensly.core.vault.VaultSession
import app.lumio.LumioApp
import app.lumio.approvals.ApprovalCache
import app.lumio.btc.BtcStore
import app.lumio.btc.BtcUsedIndexes
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CacheKeys
import app.lumio.data.db.LumioDatabase
import app.lumio.removePairedWallet
import app.lumio.ui.market.back
import app.lumio.ui.market.browse
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The rules of the in-app browser: https only, the host from the loads, a link to another site that is not in Lumio's list held for the person, and
 * website data that stays across a lock and a restart and goes with a wallet, a reset and another vault.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LumioApp::class)
class BrowserRulesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context get() = RuntimeEnvironment.getApplication()

    private fun visit(start: String = "https://jup.ag/swap", listed: Set<String> = setOf("jup.ag")) = BrowserVisit(start) { it in listed }

    @Test
    fun onlyHttpsHasAHostAndTheHostIsWhatTheWebViewLoads() {
        assertEquals("jup.ag", hostOf("HTTPS://Jup.AG/swap?x=1#y"))
        assertEquals("jup.ag", hostOf("https://jup.ag:443/"))
        assertEquals("jup.ag:8443", hostOf("https://jup.ag:8443/"))
        assertEquals("evil.com", hostOf("https://jup.ag@evil.com/"))
        assertEquals("evil.com", hostOf("https://evil.com\\@jup.ag/"))
        assertEquals("xn--jp-xka.ag", hostOf("https://jüp.ag/"))
        assertEquals("[::1]", hostOf("https://[::1]/"))
        for (url in listOf("http://jup.ag", "ftp://jup.ag", "javascript:alert(1)", "data:text/html,x", "file:///sdcard/a", "intent://x#Intent;end", "wc:abc", "jup.ag", "https://")) {
            assertNull(hostOf(url), url)
        }
    }

    @Test
    fun aLinkToAnotherUnlistedHostIsHeldAndNeverOpensSilently() {
        val visit = visit()
        assertTrue(visit.link("https://x.com/jup"))
        assertEquals(HeldLink("https://x.com/jup", "x.com"), visit.leaving)
        assertEquals("jup.ag", visit.host, "The bar shows the page on screen, not the held one.")
        visit.stay()
        assertNull(visit.leaving)
        assertTrue(visit.link("https://x.com/jup"), "Stay gives no permission: the next link asks again.")
        assertEquals("https://x.com/jup", visit.open())
        assertFalse(visit.started("https://x.com/jup"))
        visit.committed("https://x.com/jup")
        assertEquals("x.com", visit.host)
        assertTrue(visit.unlisted)
        assertTrue(visit.link("https://y.com/"), "Permission never carries to a third site.")
    }

    @Test
    fun aListedSiteTheStartSiteAndThePageOwnLinksOpenWithoutASheet() {
        val visit = visit(listed = setOf("jup.ag", "app.aave.com"))
        assertFalse(visit.unlisted)
        assertFalse(visit.link("https://jup.ag/perps"))
        assertFalse(visit.link("https://app.aave.com/"))
        visit.committed("https://app.aave.com/")
        assertFalse(visit.unlisted)
        assertFalse(visit.link("https://jup.ag/"))
        assertNull(visit.leaving)

        val unlisted = visit(start = "https://beefy.finance", listed = emptySet())
        assertTrue(unlisted.unlisted)
        assertFalse(unlisted.link("https://beefy.finance/vaults"))
        assertTrue(unlisted.link("https://www.beefy.finance/"), "Another host, even of the same name, is another site.")
    }

    @Test
    fun aFormPostOrARedirectThatPassedNoLinkCheckIsStoppedAndHeld() {
        val visit = visit()
        assertTrue(visit.started("https://x.com/post"))
        assertEquals("x.com", visit.leaving?.host)
        assertFalse(visit.started("about:blank"))
        assertTrue(visit.started("http://jup.ag/"))
        assertTrue(visit.started("data:text/html,x"))
        visit.committed("about:blank")
        assertEquals("jup.ag", visit.host)
    }

    @Test
    fun aFormPostToASiteEnteredEarlierIsHeldAgain() {
        val visit = visit()
        visit.link("https://x.com/jup")
        visit.open()
        visit.committed("https://x.com/jup")
        visit.committed("https://jup.ag/swap")
        assertTrue(visit.started("https://x.com/collect"), "A form post passes no link check, and an earlier visit permits nothing.")
        assertEquals("x.com", visit.leaving?.host)
    }

    @Test
    fun aRedirectWithinTheOpenedSiteDoesNotAskAgain() {
        val visit = visit()
        visit.link("https://x.com/jup")
        visit.open()
        visit.committed("https://jup.ag/swap?token=1")
        assertFalse(visit.link("https://x.com/login"), "The redirect stays on the site the person opened.")
        assertTrue(visit.link("https://y.com/"), "A redirect to a third site is held.")
        visit.stay()
        assertTrue(visit.link("https://x.com/jup"), "Stay takes the permission back.")
    }

    @Test
    fun backReturnsToAnEarlierSiteWithoutASheet() {
        val visit = visit()
        visit.link("https://x.com/jup")
        visit.open()
        visit.committed("https://x.com/jup")
        visit.committed("https://jup.ag/swap")
        val web = WebView(context)
        assertFalse(web.back(visit), "With no earlier page, Back closes the browser.")
        shadowOf(web).pushEntryToHistory("https://x.com/jup")
        shadowOf(web).pushEntryToHistory("https://jup.ag/swap")
        assertTrue(web.back(visit))
        assertFalse(visit.started("https://x.com/jup"))
        assertNull(visit.leaving)
    }

    @Test
    fun clearingARunningEngineRemovesItsCookies() {
        val cookies = CookieManager.getInstance()
        cookies.setCookie("https://jup.ag", "session=1")
        // Robolectric has no geolocation store, so the call ends there; the cookies are cleared first.
        runCatching { WebsiteData.of(context).apply { webViewMade() }.clear() }
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(cookies.getCookie("https://jup.ag"))
    }

    /** A request of the document that is left is dropped. A held link loads nothing, so it drops none. */
    @Test
    fun anotherDocumentIsReportedAsLeavingThePageAndAHeldLinkIsNot() {
        var left = 0
        val visit = visit()
        val web = WebView(context).apply { browse(visit, onGone = {}, onLeft = { left++ }) }

        web.webViewClient.onPageStarted(web, "https://jup.ag/swap", null)
        assertEquals(1, left)

        web.webViewClient.onPageStarted(web, "https://x.com/jup", null)
        assertEquals("x.com", visit.leaving?.host)
        assertEquals(1, left)
    }

    @Test
    fun theWebViewTakesNoFileContentOrMixedContentAndAppliesTheRulesToTheTopFrame() {
        val visit = visit()
        val web = WebView(context).apply { browse(visit, onGone = {}) }
        with(web.settings) {
            assertTrue(javaScriptEnabled)
            assertTrue(domStorageEnabled)
            assertFalse(allowFileAccess)
            assertFalse(allowContentAccess)
            assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, mixedContentMode)
            assertFalse(supportMultipleWindows())
            assertFalse(javaScriptCanOpenWindowsAutomatically)
        }
        val client = web.webViewClient
        assertFalse(client.shouldOverrideUrlLoading(web, request("https://jup.ag/a", mainFrame = true)))
        assertTrue(client.shouldOverrideUrlLoading(web, request("http://jup.ag/a", mainFrame = true)))
        assertTrue(client.shouldOverrideUrlLoading(web, request("intent://x", mainFrame = false)))
        assertFalse(client.shouldOverrideUrlLoading(web, request("https://frame.example/", mainFrame = false)))
        assertNull(visit.leaving, "A frame inside the page is not a link from the site.")
        assertTrue(client.shouldOverrideUrlLoading(web, request("https://x.com/", mainFrame = true)))
        assertEquals("x.com", visit.leaving?.host)
    }

    private fun request(url: String, mainFrame: Boolean) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame() = mainFrame
        override fun isRedirect() = false
        override fun hasGesture() = true
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    /** Website data on disk, the record of a deletion, and how often the running engine was asked to clear. */
    private inner class Phone {
        val folder = File(tmp.root, "app_webview")
        val pending = File(tmp.root, "pending")
        val unchecked = File(tmp.root, "unchecked")
        var cleared = 0

        /** A process of Lumio on this phone: a restart is a new one. */
        fun process() = WebsiteData(listOf(folder), pending, unchecked) { cleared++ }

        fun write() = File(folder.apply { mkdirs() }, "Cookies").writeText("session")
    }

    private fun cache(seed: Int = 1): Cache = Cache(
        LumioDatabase.open(context, File(tmp.root, "lumio.db")).kv(),
        CacheKeys(ByteArray(32) { seed.toByte() }, ByteArray(32) { (seed + 1).toByte() }),
        { 1L },
    )

    @Test
    fun dataStaysAcrossALockAndARestartUnderTheSameVault() = runBlocking {
        val session = openSession()
        val phone = Phone()
        phone.process().mark(cache())
        phone.write()
        val restarted = phone.process()
        restarted.deletePending()
        restarted.purge(cache())
        assertTrue(phone.folder.exists())
        // The removals that run over the same store leave the marker.
        val store = cache()
        BtcStore(store, BtcUsedIndexes(session)).retain(emptySet())
        ApprovalCache(store).removeOwners(listOf("0x" + "ab".repeat(20)))
        restarted.purge(store)
        assertTrue(phone.folder.exists())
    }

    @Test
    fun dataOfAnotherVaultAsADuressPasswordLeavesItIsDeletedBeforeAWebViewIsMade() = runBlocking {
        val phone = Phone()
        phone.process().mark(cache(seed = 1))
        phone.write()
        phone.process().purge(cache(seed = 9))
        assertFalse(phone.folder.exists())
        assertFalse(phone.pending.exists())
    }

    @Test
    fun dataWithNoMarkerIsDeleted() = runBlocking {
        val phone = Phone()
        phone.write()
        phone.process().purge(cache())
        assertFalse(phone.folder.exists())
    }

    @Test
    fun afterAWebViewRanTheEngineClearsAtOnceAndTheFoldersGoAtTheNextStart() {
        val phone = Phone()
        phone.write()
        val running = phone.process().apply { webViewMade() }
        running.clear()
        assertEquals(1, phone.cleared)
        assertTrue(phone.folder.exists(), "The engine holds its files, so they stay until the next start.")
        assertFalse(running.exists())
        phone.process().deletePending()
        assertFalse(phone.folder.exists())
        assertFalse(phone.pending.exists())
    }

    @Test
    fun dataWrittenAfterAClearInTheSameProcessIsStillCheckedForAnotherVault() = runBlocking {
        val phone = Phone()
        val running = phone.process().apply { webViewMade() }
        phone.write()
        running.clear()
        // The person browses again under the same vault, then a Duress Password replaces it, with no restart between.
        running.mark(cache(seed = 1))
        running.webViewMade()
        running.purge(cache(seed = 9))
        assertEquals(2, phone.cleared)
    }

    @Test
    fun thePurgeOfAnEarlierUnlockLeavesTheMarkOfALaterOne() {
        val phone = Phone()
        phone.write()
        val running = phone.process()
        running.markUnchecked()
        val earlier = running.currentMark()
        running.markUnchecked()
        running.checked(earlier)
        assertTrue(phone.unchecked.exists())
        running.checked(running.currentMark())
        phone.process().deleteAtStart()
        assertTrue(phone.folder.exists(), "Checked data stays.")
    }

    @Test
    fun uncheckedDataThatARunningEngineHoldsGoesAtTheNextStart() {
        val phone = Phone()
        phone.write()
        phone.process().apply { webViewMade() }.markUnchecked()
        assertTrue(phone.folder.exists())
        phone.process().deleteAtStart()
        assertFalse(phone.folder.exists())
        assertFalse(phone.unchecked.exists() || phone.pending.exists())
    }

    @Test
    fun removingAWalletDeletesWebsiteData() = runBlocking {
        val phone = Phone()
        phone.write()
        val session = openSession()
        removePairedWallet(session, session.createWallet(), phone.process()::clear)
        assertFalse(phone.folder.exists())
    }

    @Test
    fun resetLumioDeletesWebsiteData() {
        val app = context as LumioApp
        val folder = File(app.dataDir, "app_webview").apply { mkdirs() }
        // The vault's own erase needs a Keystore that a JVM lacks; the stores outside the vault are erased all the same.
        runCatching { app.eraseLumio() }
        assertFalse(folder.exists())
    }

    private suspend fun openSession(): VaultSession {
        val vault = Vault(VaultLayout(File(tmp.root, "vault")), MemoryKeystore(), FakeClock(), KdfParams(memoryKiB = 8 * 1024, iterations = 1))
        assertEquals(CreateResult.Created, vault.create(PASSWORD.toCharArray()))
        val unlocked = vault.unlock(PASSWORD.toCharArray())
        assertIs<UnlockResult.Unlocked>(unlocked)
        return unlocked.session
    }

    private companion object {
        const val PASSWORD = "q7Vn!2Lx#Rb9Tm4Wc8Zp"
    }
}
