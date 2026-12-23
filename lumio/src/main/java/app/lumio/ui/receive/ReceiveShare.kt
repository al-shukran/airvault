package app.lumio.ui.receive

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import app.lensly.ui.qr.QrMatrix
import java.io.ByteArrayOutputStream
import java.io.File

/** The side of the shared code's image, in pixels: sharp enough to scan from a screen after a messenger has scaled it. */
private const val SHARE_PIXELS = 768

/** The white around the shared code, in modules: a code sent as an image needs more quiet zone than the card gives it on screen. */
private const val SHARE_MARGIN = 4

private const val PNG_QUALITY = 100

/**
 * Holds the code of [address] as a PNG in [shares], and returns the content URI that a share grants to the receiving app, or null when the vault of
 * [shares] has locked. It writes no file. It draws and compresses the code, so the caller runs it off the main thread.
 */
internal fun holdReceiveCode(context: Context, shares: ReceiveShares, address: String): Uri? {
    val pixels = QrMatrix.pixelsForCentredLogo(address, margin = SHARE_MARGIN, targetPx = SHARE_PIXELS)
    val bitmap = Bitmap.createBitmap(pixels.argb, pixels.size, pixels.size, Bitmap.Config.ARGB_8888)
    val png = ByteArrayOutputStream()
    try {
        bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, png)
    } finally {
        bitmap.recycle()
    }
    return shares.add(context, png.toByteArray())
}

/** Deletes the cache folder that released versions kept shared codes in. Nothing writes to it now, so only the start of the app does this. */
internal fun deleteReleasedShareFolder(context: Context) {
    File(context.cacheDir, "receive").deleteRecursively()
}

/** Opens the system share sheet with the code at [uri] as an image and [text] as its words. */
internal fun shareReceive(context: Context, uri: Uri, text: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(SHARE_TYPE)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_TEXT, text)
    send.clipData = ClipData.newUri(context.contentResolver, "QR code", uri)
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, null))
}
