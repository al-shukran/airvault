package app.lumio.ui.receive

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import app.lumio.LumioApp
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

/** The type of a shared code's image. */
internal const val SHARE_TYPE = "image/png"

/**
 * The codes shared from one open vault, as PNG bytes in memory and in no file. Each share has a random URI of its own, so the URI that an earlier share
 * granted never names a later code (#3679). [app.lumio.LumioVault] holds them and closes them when the vault locks, so a locked Lumio serves no code.
 */
internal class ReceiveShares {
    /** Null once the vault has locked, so a share that was still being drawn at the lock is not kept. */
    private var codes: MutableMap<Uri, ByteArray>? = HashMap()

    /** Keeps [png] and returns the URI that [ReceiveShareProvider] serves it at, or null when the vault has locked. */
    @Synchronized
    fun add(context: Context, png: ByteArray): Uri? {
        val open = codes ?: return null
        val uri = Uri.Builder()
            .scheme(ContentResolver.SCHEME_CONTENT)
            .authority("${context.packageName}.receive")
            .appendPath("receive-qr-${UUID.randomUUID()}.png")
            .build()
        open[uri] = png
        return uri
    }

    @Synchronized
    operator fun get(uri: Uri): ByteArray? = codes?.get(uri)

    @Synchronized
    fun clear() {
        codes?.clear()
    }

    @Synchronized
    fun close() {
        codes = null
    }

    companion object {
        /** The codes of the vault that is open now, or null while Lumio is locked. */
        fun ofOpenVault(context: Context): ReceiveShares? = (context.applicationContext as LumioApp).lumioVault()?.receiveShares
    }
}

/** Serves the codes of [ReceiveShares], read only. The manifest does not export it, so an app reaches a code only through the URI that a share granted it. */
internal class ReceiveShareProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = SHARE_TYPE

    /** The name and the size of the code at [uri], which a receiving app shows or checks before it reads. No row when the code is gone. */
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val png = codeAt(uri)
        val columns = (projection ?: COLUMNS).filter { it in COLUMNS }
        val cursor = MatrixCursor(columns.toTypedArray(), 1)
        if (png != null) cursor.addRow(columns.map { if (it == OpenableColumns.SIZE) png.size.toLong() else uri.lastPathSegment })
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("A shared code is read only.")
        val png = codeAt(uri) ?: throw FileNotFoundException("The shared code is gone.")
        return openPipeHelper<Any>(uri, SHARE_TYPE, null, null) { pipe, _, _, _, _ ->
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe).use { it.write(png) }
            } catch (_: IOException) {
                // The receiving app closed its end before it read the whole code.
            }
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException()

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    private fun codeAt(uri: Uri): ByteArray? = context?.let { ReceiveShares.ofOpenVault(it) }?.get(uri)

    private companion object {
        val COLUMNS = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
    }
}
