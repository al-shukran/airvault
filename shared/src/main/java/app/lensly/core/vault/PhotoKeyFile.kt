package app.lensly.core.vault

import java.io.IOException
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * The key file of a side (see [VaultLayout.photoKeyFile]): the public photo key, then an HMAC-SHA256 tag of it and the side under the
 * Keystore key of [KeystoreBackend.photoKeyFileTagKey]. The cover has no session and seals every shot to both files, so it seals only to a
 * key whose tag verifies: a key that file access put there is not sealed to (see [app.lensly.ui.camera.PhotoStore]). Every writer goes
 * through [write], the placeholder of a side with no vault too, so both files have the same size and form with or without a Decoy Vault. The
 * tag covers the side, so the two files cannot be swapped. A wipe deletes the tag key with the files, so an old file cannot be put back.
 */
object PhotoKeyFile {
    private const val TAG_BYTES = 32

    /** The size of every key file: the public key, then its tag. */
    const val BYTES = MediaEnvelope.KEY_BYTES + TAG_BYTES

    private val LABEL = "lensly.photo-key-file".toByteArray(Charsets.US_ASCII)
    private val lock = Any()

    /**
     * Writes [publicKey] and its tag to the key file of [side]. The tag key is made first when the Keystore holds none. Throws
     * [VaultException] for a Keystore error, and [IOException] when the file cannot be written.
     */
    fun write(layout: VaultLayout, side: Int, publicKey: ByteArray, keys: KeystoreBackend) {
        require(publicKey.size == MediaEnvelope.KEY_BYTES) { "A public key is ${MediaEnvelope.KEY_BYTES} bytes." }
        val key = synchronized(lock) { keystoreCall { keys.photoKeyFileTagKey() ?: keys.createPhotoKeyFileTagKey() } }
        val file = layout.photoKeyFile(side)
        writeAtomically(file, publicKey + tag(key, side, publicKey))
        // A later write of one side's file, as a Duress Password makes, would show in its time and in its folder's time.
        file.setLastModified(0L)
        file.parentFile?.setLastModified(0L)
    }

    /**
     * The public key in the key file of [side] when its tag verifies, or null when there is no file, it is not of the form, its tag does not
     * verify, or the Keystore holds no tag key. Throws [VaultException] for a Keystore error that may pass, and [IOException] for a read
     * error, so a caller can tell either from a file the app did not write.
     */
    fun read(layout: VaultLayout, side: Int, keys: KeystoreBackend): ByteArray? {
        val file = layout.photoKeyFile(side)
        if (!file.isFile) return null
        val bytes = file.readBytes()
        if (bytes.size != BYTES) return null
        val key = keystoreCall { keys.photoKeyFileTagKey() } ?: return null
        val publicKey = bytes.copyOfRange(0, MediaEnvelope.KEY_BYTES)
        val verifies = MessageDigest.isEqual(tag(key, side, publicKey), bytes.copyOfRange(MediaEnvelope.KEY_BYTES, BYTES))
        return publicKey.takeIf { verifies }
    }

    /**
     * The public key that [bytes], a key file's content, holds, whether or not its tag verifies: the first [MediaEnvelope.KEY_BYTES] of a
     * tagged file, or the whole of a file of Lumio 1.1.0, which wrote the key with no tag. Null when it is of neither form. Nothing seals
     * to it: only a caller that checks the key another way uses it, as [PendingPhotoKey] does with the pair's own private half.
     */
    fun untaggedPublicKey(bytes: ByteArray): ByteArray? = when (bytes.size) {
        BYTES -> bytes.copyOfRange(0, MediaEnvelope.KEY_BYTES)
        MediaEnvelope.KEY_BYTES -> bytes.copyOf()
        else -> null
    }

    private fun tag(key: SecretKey, side: Int, publicKey: ByteArray): ByteArray = keystoreCall {
        Mac.getInstance("HmacSHA256").run {
            init(key)
            update(LABEL)
            update(side.toByte())
            doFinal(publicKey)
        }
    }
}
