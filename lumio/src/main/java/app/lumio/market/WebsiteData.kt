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
import app.lensly.core.vault.syncDirectory
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CachePolicy
import java.io.File
import java.io.FileOutputStream

/**
 * What the in-app browser keeps on this phone: cookies, web storage, cache, form data and the WebView folders. Locking keeps it. It goes when a
 * wallet is removed, at every erase of Lumio, and after a Duress Password erase (see [purge]).
 *
 * The folders are deleted at once while no web view has run in this process. After one has, the engine holds its files open, so the data is cleared
 * through the WebView APIs and the folders go at the next start: [pending] records that, and survives the erase of the vault.
 *
 * [unchecked] is there from the moment a password opens the vault until the purge of that unlock has compared the data with the vault. When the
 * process ends in between, the next start deletes the data, since nothing can say then whose it is.
 */
internal class WebsiteData(
    private val folders: List<File>,
    private val pending: File,
    private val unchecked: File,
    private val clearRunning: () -> Unit,
) {
    private var webViewRan = false

    /** A web view was made after the last [clear], so the engine may hold data that the clear never saw. */
    private var writtenSinceClear = false

    /** Guards [marks] and [unchecked]. It is not the lock of this object, which a [clear] holds while it deletes the folders. */
    private val markLock = Any()

    /** Counts the calls of [markUnchecked], so the purge of an earlier unlock never removes the mark of a later one. */
    private var marks = 0

    /**
     * Every unlock by password calls it, whichever password it is. It writes one empty file, deletes nothing and waits for no [clear]. The file
     * and its folder are synced, so the mark outlives a power cut. Returns the mark, for [checked].
     */
    fun markUnchecked(): Int = synchronized(markLock) {
        marks++
        val folder = unchecked.absoluteFile.parentFile!!.apply { mkdirs() }
        if (unchecked.createNewFile()) {
            FileOutputStream(unchecked).use { it.fd.sync() }
            syncDirectory(folder)
        }
        marks
    }

    /** Removes the mark once a [purge] has ended for a session that carries [mark], unless a later unlock made a new one. */
    fun checked(mark: Int): Unit = synchronized(markLock) {
        if (mark == marks) unchecked.delete()
    }

    /** At the start of the app, before any web view: deletes the data that is marked for deletion, or that no purge has checked since an unlock. */
    @Synchronized
    fun deleteAtStart() {
        if (unchecked.exists()) {
            clear()
            unchecked.delete()
        }
        deletePending()
    }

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
            unchecked = File(context.noBackupFilesDir, "website-data-unchecked"),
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
