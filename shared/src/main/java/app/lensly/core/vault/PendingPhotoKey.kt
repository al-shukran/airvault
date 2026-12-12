package app.lensly.core.vault

import android.security.keystore.KeyPermanentlyInvalidatedException
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.AEADBadTagException

/**
 * The photo key pair of photos taken before the first setup. Until a vault exists, a shot is sealed to the public half in `0.bin`,
 * as every photo is. The private half waits in [VaultLayout.pendingKeyFile], wrapped under the Keystore key of
 * [KeystoreBackend.pendingPhotoKey], so no plain copy is on disk. When the vault is created it adopts the pair (see
 * [VaultSession.adoptPendingPhotoKey]), so those photos open through the vault's photo key from then on. A pair that cannot be verified is
 * erased with the photos sealed to it, since nothing can open them. A Keystore error that may pass erases nothing: the pair and its photos
 * stay, and the caller fails or keeps what it has. A wipe removes the pending file with the photo folder, and the Keystore key with the
 * vault's other keys. Public for :vault, which holds the app's Keystore backend; it deletes no vault key but the pending one.
 */
object PendingPhotoKey {
    private val AAD = "lensly.vault.pending-photo-key".toByteArray(Charsets.US_ASCII)
    private val lock = Any()

    /**
     * Makes the pair when no vault exists and no usable pair does. It is best effort: when no pair can be made, no public key is left to
     * seal to, so the save that follows fails, as it did before. It also makes sure the Decoy Vault's key file exists, with a placeholder,
     * because the cover saves every shot to both vaults and a save whose second copy cannot be made fails as a whole. A Keystore error
     * that may pass leaves the pair as it is, and the shot seals to its public half. Both key files are written with their tag (see
     * [PhotoKeyFile]). A pair whose `0.bin` has lost its tag, as after the tag key was deleted, gets it again: the pair's own private half
     * shows that the key is the pair's.
     */
    fun ensure(layout: VaultLayout, keys: KeystoreBackend) {
        synchronized(lock) {
            ensureDecoyPlaceholder(layout, keys)
            if (!layout.isBeforeSetup()) return
            val existing = try {
                read(layout, keys)
            } catch (e: VaultException) {
                return
            }
            if (existing != null) {
                try {
                    val publicKey = MediaEnvelope.publicKeyOf(existing)
                    if (PhotoKeyFile.read(layout, side = 0, keys)?.contentEquals(publicKey) != true) {
                        PhotoKeyFile.write(layout, side = 0, publicKey, keys)
                    }
                } catch (e: VaultException) {
                    // The tag cannot be checked or written now, so the save that follows fails.
                } catch (e: IOException) {
                    // Same as above.
                } finally {
                    existing.fill(0)
                }
                return
            }
            try {
                val privateKey = MediaEnvelope.newPrivateKey()
                try {
                    val sealed = keystoreCall { Aead.sealWithKeystore(keys.createPendingPhotoKey(), AAD, privateKey) }
                    layout.makePhotoFolders()
                    writeAtomically(layout.pendingKeyFile, sealed)
                    PhotoKeyFile.write(layout, side = 0, MediaEnvelope.publicKeyOf(privateKey), keys)
                } finally {
                    privateKey.fill(0)
                }
            } catch (e: VaultException) {
                // Nothing usable was made, so the save that follows finds no public key.
            } catch (e: IOException) {
                // Same as above.
            }
        }
    }

    /**
     * Writes a placeholder to the Decoy Vault's key file when there is none or its tag does not verify. A file whose tag does not verify was
     * not written by the app, so nothing opens what is sealed to it but whoever put it there. A Keystore or read error that may pass leaves
     * the file, and the save that follows fails.
     */
    private fun ensureDecoyPlaceholder(layout: VaultLayout, keys: KeystoreBackend) {
        try {
            if (PhotoKeyFile.read(layout, side = 1, keys) != null) return
            layout.makePhotoFolders()
            PhotoKeyFile.write(layout, side = 1, placeholderPhotoKey(), keys)
        } catch (e: IOException) {
            // The save that follows fails, as with no pair.
        } catch (e: VaultException) {
            // Same as above.
        }
    }

    /**
     * The private half of the pending pair, or null when there is none or it cannot be verified. A pair that cannot be verified is erased,
     * and so is a photo folder that has no pair to open it. The caller zeroes the result. A Keystore error that may pass throws
     * [VaultException] and erases nothing, as does an error reading the pair's files.
     */
    fun read(layout: VaultLayout, keys: KeystoreBackend): ByteArray? = synchronized(lock) {
        val privateKey = readWithoutErasing(layout, keys)
        if (privateKey == null) erase(layout, keys)
        privateKey
    }

    /**
     * The private half of the pending pair, or null when there is none or it cannot be verified. It erases nothing. A Keystore error that
     * may pass throws [VaultException], so a caller can tell it from a pair that cannot be opened. The caller zeroes the result.
     */
    fun readWithoutErasing(layout: VaultLayout, keys: KeystoreBackend): ByteArray? = synchronized(lock) {
        openPair(layout, keys)
    }

    /**
     * Erases the pending pair, the photos sealed to it, and the public half they were sealed to. Every photo is tried and the pair goes even
     * when a shred throws, which is rethrown after.
     */
    internal fun erase(layout: VaultLayout, keys: KeystoreBackend, overwrite: (File) -> Unit = ::overwriteInPlace) {
        synchronized(lock) {
            try {
                layout.photoDir(side = 0).walkTopDown().filter { it.isFile }.toList().forEachThenRethrow { shredFile(it, overwrite) }
            } finally {
                layout.photoDir(side = 0).deleteRecursively()
                layout.photoKeyFile(side = 0).delete()
                discard(layout, keys, overwrite)
            }
        }
    }

    /** Deletes the pending private half and its Keystore key. The photos sealed to the pair stay where they are. */
    internal fun discard(layout: VaultLayout, keys: KeystoreBackend, overwrite: (File) -> Unit = ::overwriteInPlace) {
        try {
            shredFile(layout.pendingKeyFile, overwrite)
        } finally {
            try {
                keystoreCall { keys.deletePendingPhotoKey() }
            } catch (e: VaultException) {
                // The private half is gone, and the Keystore key opens nothing without it.
            }
        }
    }

    /**
     * The private half when the pending pair opens and matches the public key in `0.bin`, or null when there is no pair, its Keystore key
     * is gone, or it does not open or match. The tag of `0.bin` is not needed here: the private half, under its Keystore key, shows which
     * public key is the pair's, and [ensure] writes the tag again. Throws [VaultException] for a Keystore error or a read error that may
     * pass.
     */
    private fun openPair(layout: VaultLayout, keys: KeystoreBackend): ByteArray? {
        if (!layout.pendingKeyFile.isFile) return null
        val wrapKey = keystoreCall { keys.pendingPhotoKey() } ?: return null
        val blob = readOrThrow(layout.pendingKeyFile)
        val privateKey = openedOrNull { Aead.openWithKeystore(wrapKey, AAD, blob) } ?: return null
        try {
            val publicKey = layout.photoKeyFile(side = 0)
            val matches = privateKey.size == MediaEnvelope.KEY_BYTES && publicKey.isFile &&
                MediaEnvelope.publicKeyOf(privateKey).contentEquals(PhotoKeyFile.untaggedPublicKey(readOrThrow(publicKey)))
            if (matches) return privateKey
        } catch (e: IllegalArgumentException) {
            // Not a private key of the photo key's form, so it opens nothing.
        } catch (e: Throwable) {
            privateKey.fill(0)
            throw e
        }
        privateKey.fill(0)
        return null
    }

    /**
     * Runs [open], the opening of the pending pair under its Keystore key. Null when the pair cannot be opened: the key was invalidated, the
     * blob does not open under it, or what it holds is not of the pair's form. Any other Keystore error may pass and throws [VaultException].
     */
    internal inline fun <T> openedOrNull(open: () -> T): T? = try {
        open()
    } catch (e: KeyPermanentlyInvalidatedException) {
        null
    } catch (e: AEADBadTagException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: GeneralSecurityException) {
        throw VaultException("The Keystore could not complete a key operation.", e)
    } catch (e: ProviderException) {
        throw VaultException("The Keystore could not complete a key operation.", e)
    }

    /** The bytes of [file], which exists. A read error may pass, so it throws [VaultException] and is never taken for a pair that does not open. */
    private fun readOrThrow(file: File): ByteArray = try {
        file.readBytes()
    } catch (e: IOException) {
        throw VaultException("The pending photo key could not be read.", e)
    }
}
