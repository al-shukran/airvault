package app.lumio.market

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CachePolicy
import java.io.File

/**
 * What the in-app browser keeps on this phone: cookies, web storage, cache, form data and the WebView folders. Locking keeps it. It goes when a
 * wallet is removed, at every erase of Lumio, and after a Duress Password erase (see [purge]).
 *
 * The folders are deleted at once while no web view has run in this process. After one has, the engine holds its files open, so the data is cleared
 * through the WebView APIs and the folders go at the next start: [pending] records that, and survives the erase of the vault.
 */
internal class WebsiteData(
    private val folders: List<File>,
    private val pending: File,
    private val clearRunning: () -> Unit,
) {
    private var webViewRan = false

    /** A web view was made after the last [clear], so the engine may hold data that the clear never saw. */
    private var writtenSinceClear = false

    /** True when there is data on disk that no earlier [clear] has already dealt with. */
    @Synchronized
    fun exists(): Boolean = (writtenSinceClear || !pending.exists()) && folders.any { it.exists() }

    /** Call before a web view is made. */
    @Synchronized
    fun webViewMade() {
        webViewRan = true
        writtenSinceClear = true
    }

    @Synchronized
    fun clear() {
        writtenSinceClear = false
        pending.parentFile?.mkdirs()
        pending.createNewFile()
        if (webViewRan) clearRunning() else deleteFolders()
    }

    /**
     * Before the first web view of the process: finishes a [clear] that left the folders. False when they could not be deleted, so no web view may
     * open over them.
     */
    @Synchronized
    fun deletePending(): Boolean {
        if (webViewRan || !pending.exists()) return true
        deleteFolders()
        return !pending.exists()
    }

    private fun deleteFolders() {
        folders.forEach { it.deleteRecursively() }
        // A folder that stays is tried again at the next start.
        if (folders.none { it.exists() }) pending.delete()
    }

    /**
     * Keeps [sealed]'s marker: the one entry, sealed under the session's key, that says the data belongs to this vault. It is written before the
     * first page loads.
     */
    suspend fun mark(sealed: Cache) = sealed.put(CachePolicy.LastKnown, MARKER, ByteArray(0))

    /**
     * Deletes the data when no marker opens under the session's key: it was written under the vault that a Duress Password unlock, a reset or a
     * wrong-password erase removed. Every unlock runs it, and so does the browser before it makes its web view.
     */
    suspend fun purge(sealed: Cache) {
        if (exists() && sealed.get(CachePolicy.LastKnown, MARKER) == null) clear()
    }

    companion object {
        private const val MARKER = "website-data"

        fun of(context: Context): WebsiteData = WebsiteData(
            folders = listOf(File(context.dataDir, "app_webview"), File(context.cacheDir, "WebView")),
            pending = File(context.noBackupFilesDir, "website-data-delete"),
            clearRunning = { onMain { clearThroughWebView(context.applicationContext) } },
        )

        private fun onMain(block: () -> Unit) {
            val main = Looper.getMainLooper()
            if (main.isCurrentThread) block() else Handler(main).post(block)
        }

        private fun clearThroughWebView(context: Context) {
            CookieManager.getInstance().apply {
                removeAllCookies(null)
                flush()
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
                WebStorageCompat.deleteBrowsingData(WebStorage.getInstance()) {}
            } else {
                WebStorage.getInstance().deleteAllData()
            }
            GeolocationPermissions.getInstance().clearAll()
            WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword()
            WebView(context).apply {
                clearCache(true)
                clearFormData()
                destroy()
            }
        }
    }
}
