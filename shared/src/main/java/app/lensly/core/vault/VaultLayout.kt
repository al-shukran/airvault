package app.lensly.core.vault

import android.content.Context
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * On-disk layout under `noBackupFilesDir/data/`:
 * `header.bin`, `unlock.bin`, `failures.bin`, `failures.bak`, `spare.bin`, `wipe.bin` (only while an erase is under way), `promote.bin` (always: random bytes, or the mark of a promotion whose cleanup is pending), `setupmark.bin` (always: random bytes, or the mark of a Duress Password setup), `removed.bin` (always: random bytes, or the mark of a removed Duress Password cleanup), `setup.bin` (only while a Duress Password setup or the cleanup after a change is unfinished), `records/`
 * (records that belong to one vault as a whole, such as settings), `review-pool/` (the Review Records of every wallet, in equal-size files outside the wallet
 * folders, see [ReviewPool]), and `items/<id>/` holding the key file and the other records.
 *
 * The real vault and the decoy vault share these folders. Every file is sealed under the key of the vault that owns it,
 * so a session lists and opens only its own files (see [ownsWallet] and [VaultRecordNames]).
 *
 * The photos and videos are sealed files (see [MediaEnvelope]) under [photos] (`filesDir/photos` in the app), in the folders `0` and `1`
 * (see [photoDir]). Both exist from setup, and no file name says what a file is: its kind and capture time are sealed inside it.
 * [wipeVault] removes the whole folder, both vaults' photos with it.
 */
class VaultLayout(
    val root: File,
    val photos: File = File(root, "photos"),
    /**
     * The plain scratch file that a video is recorded into before it is sealed (`cacheDir/recording.mp4` in the app). Null in a layout that
     * has none. A recording that was interrupted leaves it behind, so [shredRecording] removes it at the start of the app, and [wipeVault] too.
     */
    val recording: File? = null,
) {
    val header = File(root, "header.bin")
    val vaultKey = File(root, "unlock.bin")
    val wallets = File(root, "items")
    val vaultRecords = File(root, "records")
    val reviewPool = File(root, "review-pool")

    /**
     * Written before the first key goes, and removed after the last file (see [wipeVault]). While it is there, the vault is no vault: an erase
     * that stopped half way is finished by [Vault.finishPendingWipe].
     */
    val wipeMarker = File(root, "wipe.bin")

    /** A vault exists once both the header and the wrapped vault key have been written, and no erase is under way (see [wipeMarker]). */
    fun exists(): Boolean = header.isFile && vaultKey.isFile && !wipeMarker.exists()

    /**
     * True when files of a vault are on disk without a whole vault: the header or the key file is missing, a wallet folder is left, or an
     * erase is under way. Creating a vault refuses them, because a new hardware key would replace the one they were sealed under.
     */
    fun isPartial(): Boolean = !exists() && (header.exists() || vaultKey.exists() || wallets.exists() || wipeMarker.exists())

    /**
     * True before the first setup: no vault, and no vault files left. Photos taken then are sealed to the pending key
     * (see [PendingPhotoKey]).
     */
    fun isBeforeSetup(): Boolean = !exists() && !isPartial()

    /**
     * Overwrites, then deletes, the plain recording file that an interrupted recording left behind. True when none is left. The folder is
     * synced after the delete, so a power cut cannot bring the entry back; a folder that cannot be synced does not fail the shred.
     *
     * One shred runs at a time in the process. The start of the app shreds in the background, and the camera calls this before it records
     * into the same file, so a new recording waits until the leftover is gone and never writes into the file being shredded.
     */
    fun shredRecording(overwrite: (File) -> Unit = ::overwriteInPlace, sync: (File) -> Unit = ::syncDirectory): Boolean {
        val file = recording ?: return true
        synchronized(shredLock) {
            val gone = shredLocked(file, overwrite, sync)
            if (gone) shredPaths += file.path
            return gone
        }
    }

    /**
     * The shred that the start of the app runs. It does nothing once another [shredRecording] has finished in this process, because the
     * camera or an erase has then taken the file, and a recording that has begun since is not a leftover and must not be shredded.
     */
    fun shredRecordingAtStartup(): Boolean {
        val file = recording ?: return true
        synchronized(shredLock) {
            return file.path in shredPaths || shredLocked(file, ::overwriteInPlace, ::syncDirectory)
        }
    }

    private fun shredLocked(file: File, overwrite: (File) -> Unit, sync: (File) -> Unit): Boolean {
        if (!shredFile(file, overwrite)) return false
        try {
            file.parentFile?.let(sync)
        } catch (e: IOException) {
            // The file is deleted. The journal commits the delete within seconds.
        }
        return true
    }

    fun walletDir(walletId: String): File = File(wallets, walletId)

    /** The key file of wallet [walletId]: its Per-Wallet Key, wrapped under the vault key that owns the wallet. */
    fun walletKeyFile(walletId: String): File = File(walletDir(walletId), WalletFolder.KEY_FILE_NAME)

    /** The file of record [name] of wallet [walletId]. See [WalletFolder.fileNameOf]. */
    fun walletRecordFile(walletId: String, name: String): File = File(walletDir(walletId), WalletFolder.fileNameOf(name))

    /** The media folder of side [side] (0 or 1). A vault keeps the side it was made on, and the other side is its twin's. The two are kept apart. */
    fun photoDir(side: Int): File = File(photos, side.toString())

    /**
     * Makes both media folders. They exist from setup, so the folder listing does not show whether a Decoy Vault was made.
     */
    fun makePhotoFolders() {
        photoDir(0).mkdirs()
        photoDir(1).mkdirs()
    }

    /**
     * The public key that the photos of side [side] are sealed to. It is a plain file beside the photo folders, so the cover can seal
     * without a session. Until the vault of the side has a key of its own, its file holds [placeholderPhotoKey] or a key nobody holds
     * any more, so the folder shows the same files whether or not a Decoy Vault exists. The key is followed by its tag, and the cover seals
     * only to a key whose tag verifies (see [PhotoKeyFile]).
     */
    fun photoKeyFile(side: Int): File = File(photos, "$side.bin")

    /**
     * Always 32 bytes, so that a file listing shows nothing of a promotion. Random bytes, refreshed by each unlock, unless a promotion is
     * pending. A pending promotion writes the HMAC, in the Keystore, of the SHA-256 of the new `unlock.bin` (see [Vault.unlock]), and the claimed
     * promotion writes the HMAC of the same digest under another label. Without the device's Keystore key the bytes are indistinguishable from
     * random. The mark is overwritten with random bytes once the old vault's files are gone. A crash between the marker and the replace is
     * recovered by the next unlock: the new file waits in a temp file beside `unlock.bin` (named `unlock.bin.<random>.tmp`), which the marker
     * is checked against, and is renamed into place, or, when the commit never got as far as the failure state, the temp file is removed.
     */
    val promotionMarker = File(root, "promote.bin")

    /**
     * Always 32 bytes, so that a file listing shows nothing of a Duress Password setup. Random bytes, refreshed by each unlock, unless a
     * setup is active; then it holds the HMAC, in the Keystore, of the SHA-256 of the `unlock.bin` that the setup started from.
     */
    val setupMarker = File(root, "setupmark.bin")

    /**
     * Always 32 bytes, so that a file listing shows nothing of a removed Duress Password. Random bytes, refreshed by each unlock, unless a
     * removal cleanup is pending; then it holds the HMAC, in the Keystore, of the SHA-256 of the new `unlock.bin`.
     */
    val removalMarker = File(root, "removed.bin")

    /**
     * The device's saved Argon2id calibration, beside the vault folder so it survives a wipe or a new setup. It holds only the parameters,
     * no vault data. A gallery try before setup and [Vault.create] both use it, so the placeholder work does not change with the load at
     * the moment of a try.
     */
    val calibrationFile = File(root.parentFile ?: root, "${root.name}.kdf")

    /**
     * The private half of the photo key pair that photos taken before the first setup are sealed to, wrapped under a Keystore key (see
     * [PendingPhotoKey]). It sits in the photo folder, so a wipe removes it with the photos.
     */
    val pendingKeyFile = File(photos, "pending.bin")

    companion object {
        private val shredLock = Any()

        /** The recording files that a [shredRecording] has finished with in this process. Guarded by [shredLock]. */
        private val shredPaths = HashSet<String>()

        /** The vault's folder under the app's no-backup files folder. Its name says nothing about what the folder holds. */
        const val DIR_NAME = "data"

        /** The file name of the recording scratch in the cache folder, see [recording]. */
        const val RECORDING_NAME = "recording.mp4"

        /** The app's layout: the vault under its no-backup files folder, and its photos under its files folder. */
        fun of(context: Context): VaultLayout {
            val app = context.applicationContext
            return VaultLayout(File(app.noBackupFilesDir, DIR_NAME), File(app.filesDir, "photos"), File(app.cacheDir, RECORDING_NAME))
        }
    }
}

/**
 * A public key whose private half is thrown away, in the place of a key file that no key of its own has filled yet. It is made as a real
 * key is, since uniform random bytes differ from one in the top bit of the last byte, which an X25519 public key never sets.
 * Used by :vault.
 */
fun placeholderPhotoKey(): ByteArray {
    val privateKey = MediaEnvelope.newPrivateKey()
    try {
        return MediaEnvelope.publicKeyOf(privateKey)
    } finally {
        privateKey.fill(0)
    }
}

/**
 * Which vault a slot holds, and on which side it sits. The role is stored inside the sealed slot, so the file does not show it. The side
 * (0 or 1) picks the vault's section of the wallet pad and its photo folder, and stays with the vault for good: when a Duress Password
 * promotes the Decoy Vault, the decoy keeps its side and becomes the real vault there, so no photo or pad data moves. A vault's decoy
 * sits on the other side. Roles 1 and 2 are the first real vault and its decoy.
 * Used by :vault.
 */
object VaultRole {
    const val REAL_SIDE_0: Byte = 1
    const val DECOY_SIDE_1: Byte = 2
    const val REAL_SIDE_1: Byte = 3
    const val DECOY_SIDE_0: Byte = 4

    fun isValid(role: Byte): Boolean = role in REAL_SIDE_0..DECOY_SIDE_0

    fun isDecoy(role: Byte): Boolean = role == DECOY_SIDE_1 || role == DECOY_SIDE_0

    /** The side of the vault that [role] names. */
    fun sideOf(role: Byte): Int = if (role == REAL_SIDE_0 || role == DECOY_SIDE_0) 0 else 1

    /** The role of the real vault on [side]. */
    fun real(side: Int): Byte = if (side == 0) REAL_SIDE_0 else REAL_SIDE_1

    /** The role of the decoy on [side]. */
    fun decoy(side: Int): Byte = if (side == 0) DECOY_SIDE_0 else DECOY_SIDE_1
}

/**
 * The vault format version. `header.bin` and `unlock.bin` both hold it after their magic, and the slot key label names it (see [Vault]).
 * A vault with a file of any other version is unverifiable, so an unlock erases it, and nothing is migrated (see [VaultFormatChangedException]).
 * Lumio also reads [LUMIO_110_VAULT_FORMAT]. Used by :vault. Format 6 (#2661): a Single Key wallet's meta record holds its address, and no older meta record is read, so a vault of
 * Lensly 1.3.0 (format 5) is erased at its first unlock, not opened with its wallets unreadable.
 */
const val VAULT_FORMAT_VERSION: Byte = 6

/**
 * The vault format of Lumio 1.1.0 (#3059). Its `header.bin` and `unlock.bin` differ from those of [VAULT_FORMAT_VERSION] only in the
 * version byte and in the labels that name the version, so Lumio reads them and its released vault keeps working after an update. A vault
 * of this format keeps it from then on: the decoy slot could be sealed again only with the Duress Password, so nothing is migrated. Lensly
 * never reads it, and a Lensly vault of format 5 is erased. Used by :vault.
 */
const val LUMIO_110_VAULT_FORMAT: Byte = 5

/**
 * Contents of `unlock.bin`, which holds one slot for the real vault and one for the decoy vault that a Duress Password
 * opens. The file is magic "LNVK" (4), version [VAULT_FORMAT_VERSION] (1), then two slots of [SLOT_BYTES] each. A slot is
 * `nonce (16) || tag (16) || sealed (89)`, where `sealed = AES-GCM_Ksw(AES-GCM_hw(vaultKey || role))`, `role` is one
 * byte (see [VaultRole]), and `tag` is the first 16 bytes of HMAC-SHA256(vaultKey, label || nonce). An open vault finds
 * its own slot by that tag, so it never needs to open the other slot to know which one is its own. While no Duress
 * Password is set, the decoy slot is random bytes of the same length. The slots are written in random order, so the
 * file shows neither which slot is the real one nor whether a decoy exists.
 * Used by :vault.
 */
object VaultKeyFile {
    private val MAGIC = "LNVK".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = VAULT_FORMAT_VERSION
    private const val PREFIX_BYTES = 4 + 1
    const val KEY_BYTES = 32
    private const val NONCE_BYTES = 16
    private const val TAG_BYTES = 16
    private const val GCM_TAG_BYTES = 16

    /** Sealed blob: software IV, hardware blob (IV, key and role, tag), software tag. */
    private const val SEALED_BYTES = Aead.IV_BYTES + (Aead.IV_BYTES + KEY_BYTES + 1 + GCM_TAG_BYTES) + GCM_TAG_BYTES

    /** One slot: nonce, tag, then the sealed blob. */
    const val SLOT_BYTES = NONCE_BYTES + TAG_BYTES + SEALED_BYTES

    /** Size of every `unlock.bin`. It does not depend on the password, the vault, or whether a decoy exists. */
    const val FILE_BYTES = PREFIX_BYTES + 2 * SLOT_BYTES

    private val TAG_LABEL = "lensly.vault.slot-tag".toByteArray(Charsets.US_ASCII)

    /** AAD of the two wrapping layers of vault [format]. It keeps the layers apart and ties each blob to its format. */
    fun softwareAad(format: Byte): ByteArray = "lensly.vault.key.sw.v$format".toByteArray(Charsets.US_ASCII)
    fun hardwareAad(format: Byte): ByteArray = "lensly.vault.key.hw.v$format".toByteArray(Charsets.US_ASCII)

    /** The AADs of [VAULT_FORMAT_VERSION]. */
    val SOFTWARE_AAD = softwareAad(VERSION)
    val HARDWARE_AAD = hardwareAad(VERSION)

    /** Whether a file of vault [format] is read: the current one, and [LUMIO_110_VAULT_FORMAT] only with [readsLumio110] (Lumio). */
    fun reads(format: Byte, readsLumio110: Boolean): Boolean = format == VERSION || (readsLumio110 && format == LUMIO_110_VAULT_FORMAT)

    /** SHA-256 of the file [bytes] in lower-case hex. The Failure Delay state holds it, so only the file last written opens (see [FailureState.keyFileDigest]). */
    fun digestOf(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** The two slots of a file, in file order. */
    class Contents internal constructor(val slots: List<ByteArray>, val format: Byte) {
        /** The sealed software blob of slot [index]. */
        fun sealedOf(index: Int): ByteArray = sealedPartOf(slots[index])
    }

    /**
     * Parses `unlock.bin`. A file of a version that is not read (see [reads]) throws [VaultFormatChangedException], and an unlock erases
     * the vault. Any other size or magic is damaged. The result carries the version as its format.
     */
    fun decode(bytes: ByteArray, readsLumio110: Boolean = false): Contents {
        val damaged = VaultException("The vault key file is damaged or not in a format this application reads.")
        if (bytes.size < PREFIX_BYTES || !bytes.copyOf(4).contentEquals(MAGIC)) throw damaged
        if (!reads(bytes[4], readsLumio110)) throw VaultFormatChangedException()
        if (bytes.size != FILE_BYTES) throw damaged
        return Contents(
            listOf(
                bytes.copyOfRange(PREFIX_BYTES, PREFIX_BYTES + SLOT_BYTES),
                bytes.copyOfRange(PREFIX_BYTES + SLOT_BYTES, FILE_BYTES),
            ),
            bytes[4],
        )
    }

    /** The file of vault [format] for two [slots], written in random order. Each slot must be [SLOT_BYTES] long. */
    fun encode(slots: List<ByteArray>, random: SecureRandom, format: Byte = VERSION): ByteArray {
        require(slots.size == 2 && slots.all { it.size == SLOT_BYTES }) { "A vault key file holds two slots." }
        require(reads(format, readsLumio110 = true)) { "A vault key file is of format $VERSION or $LUMIO_110_VAULT_FORMAT." }
        val (first, second) = if (random.nextBoolean()) slots[0] to slots[1] else slots[1] to slots[0]
        return MAGIC + byteArrayOf(format) + first + second
    }

    /** A slot that holds [sealed], the sealed blob of [vaultKey], under a fresh nonce and the tag that names the vault. */
    fun slotOf(vaultKey: ByteArray, sealed: ByteArray, random: SecureRandom): ByteArray {
        require(sealed.size == SEALED_BYTES) { "A sealed slot is $SEALED_BYTES bytes." }
        val nonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }
        return nonce + tagOf(vaultKey, nonce) + sealed
    }

    /** Random bytes of slot size. This is the decoy slot while no Duress Password is set. */
    fun randomSlot(random: SecureRandom): ByteArray = ByteArray(SLOT_BYTES).also { random.nextBytes(it) }

    /** The sealed blob inside [slot], after its nonce and tag. */
    fun sealedPartOf(slot: ByteArray): ByteArray = slot.copyOfRange(NONCE_BYTES + TAG_BYTES, slot.size)

    /** The index of the slot that [vaultKey] names, or -1 if none does. */
    fun ownerIndex(contents: Contents, vaultKey: ByteArray): Int = contents.slots.indexOfFirst { isOwnerSlot(it, vaultKey) }

    /** How many slots [vaultKey] names. Two or more means the file is damaged, and [Vault.unlockWithVaultKey] erases it. */
    fun ownerCount(contents: Contents, vaultKey: ByteArray): Int = contents.slots.count { isOwnerSlot(it, vaultKey) }

    /** Whether [slot] is one that [vaultKey] names: its tag is the one [vaultKey] makes for the slot's nonce. */
    private fun isOwnerSlot(slot: ByteArray, vaultKey: ByteArray): Boolean {
        val nonce = slot.copyOfRange(0, NONCE_BYTES)
        val tag = slot.copyOfRange(NONCE_BYTES, NONCE_BYTES + TAG_BYTES)
        return MessageDigest.isEqual(tag, tagOf(vaultKey, nonce))
    }

    private fun tagOf(vaultKey: ByteArray, nonce: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(vaultKey, "HmacSHA256")) }
        return mac.doFinal(TAG_LABEL + nonce).copyOf(TAG_BYTES)
    }
}
