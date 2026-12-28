package app.lensly.core.vault

import android.content.Context
import android.provider.Settings
import app.lensly.shared.BuildConfig
import app.lensly.ui.camera.PhotoStore
import app.lensly.ui.isEmulator
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.ProviderException
import java.security.SecureRandom
import java.util.Arrays
import java.util.UUID
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKey
import kotlin.random.asKotlinRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Outcome of [Vault.create] and [Vault.rekey]. */
sealed interface CreateResult {
    /** The vault now exists (create), or it accepts the new password (rekey). */
    data object Created : CreateResult

    /** The password failed [PasswordPolicy]. Nothing was written. */
    data class PolicyRejected(val reason: PolicyReason) : CreateResult

    /**
     * The device's Keystore could not create the vault's keys, or its key is software-only in a release build. Nothing
     * was written.
     */
    data object DeviceUnsupported : CreateResult

    /** The packaged app allows Android to back up its data, so this build never creates a vault. Nothing was written. */
    data object BackupAllowed : CreateResult
}

/** Outcome of [Vault.unlock] and [Vault.verify]. */
sealed interface UnlockResult {
    data class Unlocked(val session: VaultSession) : UnlockResult

    /**
     * The password was wrong, a failure delay is running, or the try could not be counted. Every case returns this same value, and it
     * carries no timing or remaining-delay information.
     */
    data object Rejected : UnlockResult

    /**
     * The password was wrong, and that try was the last one the owner allows, so the vault was erased. A right password erases it too when
     * the claim of a promotion cannot be recorded on disk (see [Vault.unlock]). Nothing is left to open, and the caller leaves the vault
     * as it would after a wipe.
     */
    data object Erased : UnlockResult
}

/** What the promotion marker records for a `unlock.bin`: nothing pending, a promotion pending, or one pending and claimed. */
private enum class PromotionMarker { NONE, PENDING, CLAIMED }

/** The promotion's new `unlock.bin` could not be put in place after the state named it. The next unlock does it (see [Vault.recoverPromotionLocked]). */
private class PromotionUnfinishedException(cause: Throwable) : VaultException("The promoted vault key file is not in place yet.", cause)

/** The promotion that a cleanup began with is over, so the files on disk are no longer the old vault's (see [Vault.finishPromotion]). */
private class PromotionOverException : VaultException("The promotion is no longer pending.")

/** True for a throw that ends a promotion cleanup as a whole: a later unlock took it over, its session closed, or the promotion is over. */
internal fun endsCleanup(e: Throwable): Boolean = e is CancellationException || e is VaultSessionClosed || e is PromotionOverException

/**
 * The App Password vault, and its optional Duress Password.
 *
 * The Vault Key is protected by three keys, and all are needed to recover it:
 * 1. Slot: a non-exportable Keystore HMAC-SHA256 key (`k2`) binds every guess to this device.
 * 2. Software: `K_sw = HKDF-SHA256(Argon2id(password, salt) || HMAC(slot key, Argon2id(password, salt)), info = "lensly-vault-slot-v6")`,
 *    ("v5" in a vault of [LUMIO_110_VAULT_FORMAT]), used with AES-256-GCM to wrap the hardware blob. The Keystore sees the stretched password, so each guess needs the full Argon2
 *    work and this device's slot key, and nothing stored lets a copy of the vault files be tested without both.
 * 3. Hardware: a non-exportable Keystore AES-256-GCM key (`k1`) wraps the Vault Key.
 *
 * `unlock.bin` holds two slots: one for the real vault and one for the Decoy Vault that a Duress Password opens. Its size
 * never changes (see [VaultKeyFile]). [unlock] derives `K_sw` once and tries it on both slots, so the Duress Password
 * costs what the App Password costs. A wrong password pays the same stretch and runs the same hardware step, on random bytes, at
 * every password check, the unlock included, so it asks for device authentication whenever a real or decoy password does. On the last
 * allowed try, a step cut short (a cancelled prompt included) erases the vault, whichever password was typed, the App Password too.
 *
 * Unlocking with the Duress Password erases the real vault and promotes the decoy to be the vault: [unlock] commits a new `unlock.bin`
 * that holds the decoy's key under the same password in a real slot and random bytes in the other, so the old vault key is gone from that
 * commit on, and the session that opens is an ordinary real session. The old vault's files are removed afterwards, in the background (see
 * [VaultLayout.promotionMarker]). The promoted vault holds no Duress Password, and the next one makes an ordinary decoy, so a vault is
 * never marked as a former decoy and the Duress Password can be used again and again. Every other password check ([verify],
 * [setFailureLimits]) treats the Duress Password as a wrong password and never promotes.
 *
 * [unlock] rate-limits password checks with [FailureDelay], and both passwords share that delay. The cap is stored in the
 * failure state, so it is the same for both. While a delay runs, [unlock] returns [UnlockResult.Rejected] without checking
 * the password. It still spends the same Argon2 time as a real check, so the delay cannot be seen from timing. The same count
 * erases the vault after the owner's number of wrong tries in a row, with the same wipe as [wipe]. The erasing try returns
 * [UnlockResult.Erased], and both vaults go, since the wrong tries do not say which one was meant. When no copy of the failure state
 * verifies, the next attempt erases the vault before the password is checked, since the count is unknown (see [FailureDelay]).
 * Each try is counted before its password is checked, and a try whose count cannot be saved is refused without a verdict (see
 * [checkPasswordLocked]).
 *
 * `unlock.bin` is bound to the Failure Delay state, which holds its SHA-256 and is updated by every write of the file (see
 * [FailureState.keyFileDigest]). An older copy put back no longer matches, so it is unverifiable and the vault is erased.
 *
 * The header (`header.bin`) is MACed under the header key. A header that does not verify is unverifiable, so [unlock] erases the vault
 * before it checks any password, as it does for an unverifiable failure state (see [VaultHeader]). The verified header names the vault
 * format, and a key file of another format is unverifiable too.
 *
 * Argon2 runs on [Dispatchers.Default]. File and Keystore work runs on [Dispatchers.IO]. The password arrays passed to
 * [create], [unlock], [rekey], [setDuress] and [setFailureLimits] are zeroed before those calls return.
 *
 * @param clock time source for the failure delay. Tests can inject a clock they control.
 */
class Vault constructor(
    private val layout: VaultLayout,
    private val keys: VaultKeys,
    private val clock: Clock,
    private val kdfOverride: KdfParams?,
    /** True when the packaged app allows backup. Such a build refuses to create a vault, see [refusal]. */
    private val backupAllowed: Boolean = false,
    private val readBootCount: () -> Int? = { null },
    /** Asks the owner for a device authentication when the hardware key needs one. True when they pass. */
    private val authorize: suspend () -> Boolean = { false },
    /**
     * Runs after the vault erases itself, on the owner's last allowed wrong try or on an unverifiable file (see [unlock]), once the erase is
     * recorded (see [eraseLocked]). An explicit [wipe] does not run it, since its caller already knows the vault is gone. An exception it
     * throws is dropped: the erase is still reported.
     */
    private val onErased: () -> Unit = {},
    private val random: SecureRandom = SecureRandom(),
    /** Stretches a password into a key. The tests count its calls, so a try that is refused before the password is checked derives nothing. */
    private val argon2: (CharArray, ByteArray, KdfParams) -> ByteArray = Argon2Kdf::derive,
    /**
     * True for Lumio, whose released 1.1.0 wrote the version 7 failure state (#2229) and vault format [LUMIO_110_VAULT_FORMAT] (#3059), which
     * this vault then reads. A vault of that format keeps it: every file this vault writes for it is of that format.
     */
    private val readsLumio110: Boolean = false,
    /**
     * Runs in every [unlock] whose password opens the vault, whichever password it is, before a promotion and before the session opens. The
     * failure state of the try is written by then. An app notes with it that its own data is not yet checked against the vault that opens.
     * Sessions carry what it returned last (see [VaultSession.openMark]). An exception it throws is dropped, so it never stops an unlock.
     */
    private val beforeOpen: () -> Int = { 0 },
) {
    constructor(
        context: Context,
        clock: Clock = RealClock,
        onErased: () -> Unit = {},
        readsLumio110: Boolean = false,
        beforeOpen: () -> Int = { 0 },
    ) : this(context, clock, null, hardwareKeyUserAuth = true, onErased = onErased, readsLumio110 = readsLumio110, beforeOpen = beforeOpen)

    constructor(context: Context, clock: Clock, kdfOverride: KdfParams?, onErased: () -> Unit = {}) :
        this(context, clock, kdfOverride, hardwareKeyUserAuth = true, onErased = onErased)

    /**
     * [hardwareKeyUserAuth] is false only for [app.lensly.core.vault.instrumentedVault]. Android refuses to make a key that needs a
     * screen lock on a device without one, and the emulators that run the instrumented tests have none. The app passes true.
     */
    internal constructor(
        context: Context,
        clock: Clock,
        kdfOverride: KdfParams?,
        hardwareKeyUserAuth: Boolean,
        onErased: () -> Unit = {},
        readsLumio110: Boolean = false,
        beforeOpen: () -> Int = { 0 },
    ) : this(
        layout = VaultLayout.of(context),
        keys = AndroidKeystoreBackend(context.applicationContext, hardwareKeyUserAuth),
        clock = clock,
        kdfOverride = kdfOverride,
        readBootCount = { bootCountOf(context.applicationContext) },
        backupAllowed = BackupExclusion.allowsBackup(context.applicationInfo.flags),
        authorize = { confirmDeviceCredential(context.applicationContext) },
        onErased = onErased,
        readsLumio110 = readsLumio110,
        beforeOpen = beforeOpen,
    )

    private val mutex = Mutex()

    /** What [beforeOpen] returned last. Read and changed under the vault's lock. */
    private var openMark = 0

    /** Runs the cleanup that follows a promotion (see [startPromotionCleanup]). */
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** A cleanup that follows a promotion: its [job], and the [session] it runs for. */
    private class Cleanup(val session: VaultSession, val job: Job)

    /** The cleanup that the last unlock started. An earlier one that still runs ends at its next step. Changed under the vault's lock. */
    @Volatile
    private var cleanup: Cleanup? = null

    /** When true, an unlock starts no cleanup after a promotion, as if the process died right after the commit. For tests only. */
    @Volatile
    internal var skipCleanupForTesting = false

    /** Overwrites the old `unlock.bin` of a promotion. Tests swap it to fail, or to die at a step. */
    internal var overwriteKeyFile: (File) -> Unit = ::overwriteInPlace

    /** Syncs the folder of the vault before a promotion overwrites the old `unlock.bin`. Tests swap it to fail, or to see the order. */
    internal var syncPromotionFolder: (File) -> Unit = ::syncDirectory

    /** Syncs the folder after the promotion marker is renamed, the claimed mark included. Tests swap it to fail, or to see the order. */
    internal var syncMarkerFolder: (File) -> Unit = ::syncDirectory

    /** Runs right after a promotion's commit, before the sealed key of biometric unlock is sealed again. Tests swap it to die there. */
    internal var promotionCommitted: () -> Unit = {}

    /** Runs after [removeDuress] commits its new `unlock.bin`, before its cleanup. Tests swap it to model a kill there. */
    @Volatile
    internal var duressRemovalCommittedForTesting: (() -> Unit)? = null

    /** Runs after [setDuress] commits its new `unlock.bin`, before its cleanup. Tests swap it to model a kill there. */
    @Volatile
    internal var duressSetupCommittedForTesting: (() -> Unit)? = null

    /** Runs after a failed [setDuress] drops its committed decoy, before the setup journal is cleared. Tests swap it to die there. */
    @Volatile
    internal var duressSetupDroppedForTesting: (() -> Unit)? = null

    /** Runs right after a failed [setDuress] commits the drop of its decoy, before the cleanup of that drop. Tests swap it to die there. */
    @Volatile
    internal var duressDropCommittedForTesting: (() -> Unit)? = null

    /**
     * Waits for the cleanup that the last unlock started, for a caller that reads the vault's files right after a promotion, such as a test
     * or a benchmark. A caller that opens a session only to read from it hands the session to [closeAfterCleanup] instead, since the cleanup
     * needs that session (see [startPromotionCleanup]).
     */
    suspend fun awaitCleanup() {
        cleanup?.job?.join()
    }

    /**
     * Closes [session] once the cleanup that its unlock started has ended, or at once when none was started or it has ended. A later [unlock]
     * takes the cleanup over, and then the cleanup of [session] has ended too. A caller that opens a session only to read from it calls this
     * instead of waiting in [awaitCleanup], so it returns as soon as the unlock has, for every password, while the cleanup still has the
     * session it needs (see [startPromotionCleanup]). A cleanup that fails still closes the session.
     */
    fun closeAfterCleanup(session: VaultSession) {
        val close = {
            session.close()
            sessionClosedForTesting?.invoke(session)
        }
        val own = cleanup?.takeIf { it.session === session }
        if (own == null) close() else own.job.invokeOnCompletion { close() }
    }

    /** Runs at the start of a promotion cleanup, under the vault's lock. Tests hold the cleanup open with it, or make it fail. For tests only. */
    @Volatile
    var cleanupStartForTesting: (() -> Unit)? = null

    /** Runs after [closeAfterCleanup] has closed a session, with that session. For tests only. */
    @Volatile
    var sessionClosedForTesting: ((VaultSession) -> Unit)? = null

    /** The job that clears the mark of the last Duress Password set's photo copies (see [clearMarkAfter]). */
    @Volatile
    private var markClear: Job? = null

    /** The job that clears the cleanup marker of a removed Duress Password once its photo folder is dropped (see [scheduleRemovalMarkerClear]). */
    @Volatile
    private var removalClear: Job? = null

    /**
     * Waits for the photo copies that [setDuress] and [removeDuress] queue, and for the clearing of the mark that says they are pending.
     * They end by themselves, so the app never calls this; a caller that reads the photo folders right after one of them does, such as a
     * test or a benchmark. Never call it while holding a vault lock.
     */
    suspend fun awaitPhotoCopies() {
        withContext(Dispatchers.IO) { while (photoCopiesRunning.get() > 0) PhotoStore.whileNoSaveRuns {} }
        markClear?.join()
        removalClear?.join()
    }

    /** True once a vault has been created and not wiped. An erase under way counts as a wipe (see [VaultLayout.exists]). */
    fun exists(): Boolean = layout.exists()

    /**
     * True when vault files are left without a whole vault, or an erase stopped half way. The gate then shows [VAULT_DAMAGED], and [create]
     * refuses. [finishPendingWipe] runs first at the gate, so only an erase that fails again reaches it.
     */
    fun isPartial(): Boolean = layout.isPartial()

    /** True before the first setup, when there is no vault and no vault file. See [VaultLayout.isBeforeSetup]. */
    fun isBeforeSetup(): Boolean = layout.isBeforeSetup()

    /**
     * True when this device may create a vault, under [KeystorePolicy], and this build may create one, which it may not when it allows backup.
     * The answer comes from the same probe as [deviceSecurity], so it is meaningful only while no vault exists.
     */
    fun canCreate(): Boolean =
        !backupAllowed &&
            KeystorePolicy.verdict(deviceSecurity().hardwareBacked, BuildConfig.DEBUG, deviceIsEmulator()) !=
            KeystoreVerdict.Refused

    /**
     * Why this build may not create a vault, or null when it may. A build whose packaged manifest allows backup is refused, because
     * its vault could leave the device. The text names [appName], and holds no secret (see [BackupExclusion.refusal]).
     */
    /**
     * True only when this device is known never to create a vault: this build allows backup, or a probe that ran to its end found a
     * Keystore that [KeystorePolicy] refuses. A probe that stopped on a Keystore error proves nothing, so it gives false. Like [canCreate],
     * it is meaningful only while no vault exists.
     */
    fun canNeverCreate(): Boolean {
        if (backupAllowed) return true
        val security = deviceSecurity()
        return !security.probeFailed &&
            KeystorePolicy.verdict(security.hardwareBacked, BuildConfig.DEBUG, deviceIsEmulator()) == KeystoreVerdict.Refused
    }

    /**
     * The private half of the photo key pair of photos taken before the first setup, or null. It only reads: a pair that cannot be verified,
     * as after a Keystore error, stays on disk with its photos (see [PendingPhotoKey.readWithoutErasing]). The caller zeroes the result.
     */
    fun readPendingPhotoKey(): ByteArray? = try {
        PendingPhotoKey.readWithoutErasing(layout, keys)
    } catch (e: VaultException) {
        null
    }

    fun refusal(appName: String): String? = if (backupAllowed) BackupExclusion.refusal(appName) else null

    /**
     * Creates a vault protected by [password], which must pass [PasswordPolicy]. The decoy slot starts as random bytes.
     * Argon2 parameters are calibrated for this device, unless the vault was built with fixed test parameters. In a
     * release build the vault key must be hardware-backed, or the result is [CreateResult.DeviceUnsupported]. A build that allows
     * backup gets [CreateResult.BackupAllowed] before anything is checked or written.
     *
     * @throws IllegalStateException if a vault already exists, or vault files are left without one (see [isPartial]). Call [wipe] first.
     */
    suspend fun create(password: CharArray): CreateResult =
        withContext(Dispatchers.IO) { mutex.withLock { createLocked(password) } }

    /**
     * Unlocks the vault with [password]. The App Password opens the vault. The Duress Password erases the vault and promotes the Decoy Vault
     * to be the vault: a new `unlock.bin` is committed first, and the result is the session of the promoted vault. When the commit fails, the
     * unlock is refused and nothing changes. Use [verify] to check a password without this effect.
     *
     * Returns [UnlockResult.Rejected] for a password that opens neither, and for any attempt made during a failure delay.
     * A delay attempt does not check the password, does not add to the failure count and asks for no device authentication, but it
     * spends the same Argon2 time as a real check and then uses the device check key. A wrong try that is the owner's last allowed one erases the vault and returns [UnlockResult.Erased], once the
     * erase is recorded; an erase that left no record returns [UnlockResult.Rejected], and the next try runs it again (see [eraseLocked]).
     * A try whose count cannot be saved is refused the same way, before its password is checked.
     *
     * Every password that is checked runs the hardware step, a wrong one too, so each asks for device authentication when the hardware
     * key needs one. A prompt the owner declines ends the try with [VaultAuthRequiredException] for every password, and the try stays
     * counted. On the last allowed try, a hardware step that does not finish (a declined prompt, a Keystore failure) erases the vault for
     * every password, the App Password too, and the result is [UnlockResult.Erased].
     *
     * @throws VaultAuthRequiredException if the owner declines the device authentication, whichever password was typed.
     * @throws VaultException if the stored state is damaged or the Keystore refuses the hardware step.
     */
    suspend fun unlock(password: CharArray): UnlockResult =
        withContext(Dispatchers.IO) { mutex.withLock { unlockLocked(password, promote = true) } }

    /**
     * Checks [password] as [unlock] does, with the same Failure Delay, the same count and the same work, but never promotes: the Duress
     * Password is a wrong password here, so it is refused and counted as a wrong try, and it erases nothing but at the owner's last allowed
     * try. For every caller that only needs to know whether a password is the App Password, such as a confirmation. The
     * result holds the vault's session when the password is right, and the caller closes it.
     */
    suspend fun verify(password: CharArray): UnlockResult =
        withContext(Dispatchers.IO) { mutex.withLock { unlockLocked(password, promote = false) } }

    /**
     * The device check of the cover gallery's gate, which runs before the gate looks at a password or at the vault. It uses the device
     * check key (see [VaultKeys.useDeviceCheckKey]), which needs a device authentication whenever the hardware key does and a little
     * sooner, and asks the owner for one when the Keystore refuses for want of it, as the hardware step of [unlock] would. An
     * authentication that passes this check is still fresh for the hardware key while the same try reaches its hardware step within
     * [VaultKeystore.DEVICE_CHECK_MARGIN_SECONDS], so that step does not ask again; a try that takes longer, or a check that could not
     * run, leaves the hardware step to ask by itself. False when the owner declines; the
     * gate then ends the try. True when the key needed no authentication or the owner gave one, and also when the key cannot be made or
     * used for any other reason, such as a device with no screen lock: the gate then goes on without the check. It reads no vault file and
     * no password, and it counts and erases nothing, so it runs the same before setup, with a vault and after an erase.
     */
    suspend fun deviceCheck(): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    keystore(DEVICE_CHECK_FAILURE) { keys.useDeviceCheckKey() }
                    true
                } catch (e: VaultAuthRequiredException) {
                    authorize()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    true
                }
            }
        }

    /**
     * Calls the device check key again, with no prompt, for the cover gallery's gate when there is no vault: a refused try on a vault
     * calls a hardware-backed key after its stretch, so a try with no vault calls one there as often (see [useDeviceCheckKeyQuietly]).
     * Every failure is ignored, and nothing is read, counted or erased.
     */
    suspend fun spendDeviceCheckKeyUse() {
        withContext(Dispatchers.IO) { mutex.withLock { useDeviceCheckKeyQuietly() } }
    }

    /**
     * Calls of the device check key that only stand in for the [HARDWARE_STEP_USES] uses of the hardware key in a [hardwareStep]: no prompt,
     * and every failure is ignored. Each is a full operation while the key's window ([VaultKeystore.DEVICE_CHECK_AUTH_SECONDS]) is open.
     * After it the Keystore refuses the call.
     */
    private fun useDeviceCheckKeyQuietly() {
        repeat(HARDWARE_STEP_USES) {
            try {
                keys.useDeviceCheckKey()
            } catch (e: Exception) {
                // Nothing depends on the result.
            }
        }
    }

    /**
     * Opens the real vault from its Vault Key, for Lumio's biometric unlock, which keeps that key sealed under a biometric key (see
     * [BiometricUnlock]), and the [side] it was made on (see [VaultSession.side]). The key must name a slot of this vault's key file, or nothing opens and the result is null. A key file that names the key in both of its slots is damaged, and it is erased. No password is
     * checked, so no try is counted. An open leaves the count of wrong passwords and any tamper lock as they are: only a right App
     * Password clears them, and so does a Duress Password unlock, which promotes the decoy and records that success (see [unlock]).
     * The session takes its own copy of [vaultKey], and the caller zeroes its own.
     */
    suspend fun unlockWithVaultKey(vaultKey: ByteArray, side: Int): VaultSession? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                // An erase that left no record runs again before the key is looked at, as it does before a password is checked.
                if (eraseOwed) {
                    eraseLocked()
                    return@withLock null
                }
                // Biometric tries do not count toward the failure delay or erase count: the OS BIOMETRIC_STRONG lockout already limits them.
                if (!layout.exists()) return@withLock null
                // An unverifiable header is erased before the key is looked at, as it is before a password is checked.
                val header = verifiedHeader() ?: run {
                    eraseLocked()
                    return@withLock null
                }
                val store = failureStore()
                // A state that cannot be read is left for the next password try too, so the key file is checked without its digest.
                val state = try {
                    store.load(clock)
                } catch (e: VaultDeviceLockedException) {
                    throw e
                } catch (e: VaultKeystoreUnavailableException) {
                    throw e
                } catch (e: VaultException) {
                    null
                } catch (e: IOException) {
                    null
                }
                // A count above the erase count is an erase that is owed, here or before a restart: it runs again.
                if (state != null && !FailureDelay.unverified(state) && FailureDelay.eraseOwed(state)) {
                    eraseLocked()
                    return@withLock null
                }
                state?.let { recoverPromotionLocked(it.keyFileDigest) }
                sweepRootTempsLocked()
                val contents = verifiedKeyFile(state, header.format) ?: run {
                    eraseLocked()
                    return@withLock null
                }
                if (VaultKeyFile.ownerIndex(contents, vaultKey) < 0) return@withLock null
                // Two slots that name the vault key are a damaged file, which is unverifiable, so the vault is erased, as two slots that open
                // under one password are.
                if (VaultKeyFile.ownerCount(contents, vaultKey) > 1) {
                    eraseLocked()
                    return@withLock null
                }
                openSessionLocked(OpenGate.KeyOnly(vaultKey, side), finishPromotion = false)
            }
        }

    /**
     * True when a promotion marker is present once this vault's own recovery of a promotion that a stop cut short has run (see
     * [recoverPromotionLocked]): the marker is pending or claimed for the `unlock.bin` in place or for a temp file beside it, or it cannot be
     * read. The sealed Vault Key of biometric unlock may then still be the one sealed before the promotion, so [BiometricUnlock.unlock] deletes
     * it unopened. A promotion that never committed is undone by the recovery, so it answers false and biometric unlock stays on. So does one
     * whose cleanup runs now: the unlock that started the cleanup sealed the key again, or dropped it, before that.
     */
    internal suspend fun promotionMarkerPresent(): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!layout.exists() || cleanup?.job?.isActive == true) return@withLock false
                try {
                    val state = try {
                        failureStore().load(clock)
                    } catch (e: VaultDeviceLockedException) {
                        throw e
                    } catch (e: VaultKeystoreUnavailableException) {
                        throw e
                    } catch (e: VaultException) {
                        null
                    } catch (e: IOException) {
                        null
                    }
                    state?.let { recoverPromotionLocked(it.keyFileDigest) }
                    markerState(inPlaceDigest()) != PromotionMarker.NONE ||
                        keyFileTemps().any { markerState(VaultKeyFile.digestOf(it.readBytes())) != PromotionMarker.NONE }
                } catch (e: VaultDeviceLockedException) {
                    throw e
                } catch (e: VaultKeystoreUnavailableException) {
                    throw e
                } catch (e: VaultException) {
                    true
                } catch (e: IOException) {
                    true
                }
            }
        }

    /**
     * Saves the Failure Delay cap, [capMs] in milliseconds within [FailureDelay.MIN_CAP_MS] to [FailureDelay.MAX_CAP_MS] or null
     * for Default, and the erase count [wipeAfter] (within [FailureDelay.MIN_WIPE_AFTER] to [FailureDelay.MAX_WIPE_AFTER]), or the
     * saved erase count when [wipeAfter] is null. The password is checked exactly as [verify] checks it, so a running delay refuses
     * the change and a wrong password counts as a failure. A right one resets the failure count. The limits live in the failure
     * store, which both vaults share. The Duress Password is not this vault's own, so it is a wrong password here and never promotes
     * (see [verify]). The limits apply before unlock. [password] is zeroed before this returns.
     *
     * @throws IllegalArgumentException if [capMs] or [wipeAfter] is outside the offered range.
     */
    suspend fun setFailureLimits(password: CharArray, capMs: Long?, wipeAfter: Int? = null): FailureCapResult =
        withContext(Dispatchers.IO) { mutex.withLock { setFailureLimitsLocked(password, capMs, wipeAfter) } }

    /**
     * The saved Failure Delay cap in milliseconds. Null means Default, and it is also the answer when no vault exists, so
     * callers check [exists] first when that difference matters.
     */
    suspend fun failureDelayCapMs(): Long? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!layout.exists()) return@withLock null
                try {
                    failureStore().load(clock).capMs
                } catch (e: VaultKeystoreUnavailableException) {
                    null
                }
            }
        }

    /** The saved erase count, which is [FailureDelay.DEFAULT_WIPE_AFTER] when no vault exists. */
    suspend fun failureEraseAfter(): Int =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!layout.exists()) return@withLock FailureDelay.DEFAULT_WIPE_AFTER
                try {
                    failureStore().load(clock).wipeAfter
                } catch (e: VaultKeystoreUnavailableException) {
                    FailureDelay.DEFAULT_WIPE_AFTER
                }
            }
        }

    /**
     * The tries left before this vault is erased, when that is [FailureDelay.WARN_TRIES_LEFT] or fewer, and null otherwise. Null when
     * no vault exists, and after a right password until the next wrong try.
     */
    suspend fun triesBeforeErase(): Int? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!layout.exists()) return@withLock null
                try {
                    FailureDelay.triesLeftToWarn(failureStore().load(clock))
                } catch (e: VaultDeviceLockedException) {
                    null
                } catch (e: VaultKeystoreUnavailableException) {
                    null
                }
            }
        }

    /**
     * The Failure Delay still to run, in milliseconds, or 0 when none runs. It only reads the stored state: it counts no try, serves no
     * wait, saves nothing and moves no counter, so it can be asked any number of times. Only [unlock] checks the password and enforces the
     * delay.
     */
    suspend fun waitRemainingMs(): Long =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!layout.exists()) return@withLock 0L
                val header = try {
                    verifiedHeader()
                } catch (e: VaultException) {
                    null
                } ?: return@withLock 0L
                try {
                    failureStore().remainingWaitMs(clock, header.createdAtWallMs)
                } catch (e: VaultDeviceLockedException) {
                    0L
                } catch (e: VaultKeystoreUnavailableException) {
                    0L
                }
            }
        }

    /**
     * Replaces the App Password of an unlocked vault. Only the vault's own slot in `unlock.bin` changes, so wallet data is
     * untouched, and the other slot is kept byte for byte. The new file is written to a temp file, read back and checked,
     * and only then renamed into place.
     *
     * The new password may not open the decoy slot. It is refused with the reason of a weak password.
     */
    suspend fun rekey(session: VaultSession, newPassword: CharArray): CreateResult =
        withContext(Dispatchers.IO) {
            // A cleanup that still runs ends first, in its own steps, so an unlock that comes meanwhile does not wait for all of it.
            awaitCleanup()
            mutex.withLock { rekeyLocked(session, newPassword) }
        }

    /**
     * Sets the Duress Password of the real vault, and creates the Decoy Vault it opens. A Duress Password that is already set
     * is replaced, and the old Decoy Vault is removed.
     *
     * [populate] receives the new, empty decoy session, and creates the decoy's wallets there. The decoy must hold at least
     * one wallet before the Duress Password takes effect, or the result is [DuressResult.DecoyEmpty]. Nothing is written until
     * the new decoy is complete. A failure removes what [populate] wrote, so the vault is as it was. [populate] must not use
     * the real session. Call this from a non-cancellable context, so that a cancelled call cannot leave decoy wallets behind.
     *
     * [fillRecords] receives a decoy session once the decoy owns its record files and they hold no value (a record of
     * [VaultRecordNames.KEPT_WHEN_UNREADABLE] cannot be read until it is written), and writes the decoy's
     * records there: a record that [populate] writes is reset before the setup ends. A [fillRecords] that throws fails the setup, and
     * the decoy is dropped. [fillRecords] must not use the real session.
     *
     * A setup that ends with an exception after the new decoy's slot was written drops that decoy first, as a failed setup does, so the
     * Duress Password opens nothing.
     *
     * A drop of a written decoy whose records are half made, when it fails, erases the vault, and the result is then [DuressResult.Erased],
     * never [DuressResult.Failed] or the exception. Before the first record is touched, and once all are written, a drop that fails keeps
     * the vault: the setup fails, and the next unlock runs the drop again. A device that locks erases nothing either: a
     * [VaultDeviceLockedException] reaches the caller, and the written slot stays in place, as after a killed process (#3812). In both cases
     * [duressUnfinished] is then true (#3820).
     *
     * The hardware key seals the new decoy's slot, and it can ask for a device authentication. It asks before the slot is written, never after
     * it. A declined prompt drops the new decoy and gives [DuressResult.Declined], so an earlier Duress Password and its decoy stay (#4341).
     *
     * Unlocking with the Duress Password promotes the Decoy Vault to be the vault (see [unlock]). A promoted vault holds no Duress
     * Password, so setting one makes an ordinary decoy.
     */
    suspend fun setDuress(
        session: VaultSession,
        duressPassword: CharArray,
        populate: (VaultSession) -> Unit,
        fillRecords: (VaultSession) -> Unit,
    ): DuressResult =
        withContext(Dispatchers.IO) {
            // As in [rekey].
            awaitCleanup()
            mutex.withLock { setDuressLocked(session, duressPassword, populate, fillRecords) }
        }

    /**
     * Like [setDuress], with no record written into the decoy: each of its records holds no value, except a record of
     * [VaultRecordNames.KEPT_WHEN_UNREADABLE], which cannot be read.
     */
    suspend fun setDuress(session: VaultSession, duressPassword: CharArray, populate: (VaultSession) -> Unit): DuressResult =
        setDuress(session, duressPassword, populate) {}

    /**
     * Removes the Duress Password. The decoy slot becomes random bytes again, so the Duress Password opens nothing from then on,
     * and the Decoy Vault's wallets and records are deleted. The real vault's files are never touched. Without a Duress
     * Password this changes nothing visible, and the vault cannot tell the difference, so the owner may call it either way.
     *
     * @throws VaultException if the new vault key file cannot be written, in which case nothing changed.
     */
    suspend fun removeDuress(session: VaultSession): Unit =
        withContext(Dispatchers.IO) {
            // As in [rekey].
            awaitCleanup()
            mutex.withLock { removeDuressLocked(session) }
        }

    /**
     * Deletes the vault: its Keystore keys first, then every file, the real vault and the decoy vault alike. Call this on an
     * explicit user command, or from the erase that follows the owner's last allowed wrong try (see [unlock]). It runs under the
     * vault's lock, like every other operation of this class, so a background cleanup job, a password check or a promotion cannot write
     * a file or make a key again beside the erase (#4344). If it throws after its marker was written, [finishPendingWipe] completes the
     * erase at the next gate.
     */
    suspend fun wipe(): Unit =
        withContext(Dispatchers.IO) {
            // A photo copy already queued may write after the files are erased unless it stops at its next task, before the lock is waited for.
            photoCopyGeneration.incrementAndGet()
            mutex.withLock { wipeLocked() }
        }

    /** [wipe] for a caller that already holds the vault's lock (see [eraseLocked]). */
    private fun wipeLocked() {
        // First: a wipe that throws after the files are gone must not leave the notice for the next vault (#3820).
        duressUnfinished = false
        // A cleanup of a session that nobody has closed could write a file or make a key again after the erase, so it ends first.
        cleanup?.session?.stopCleanup()
        wipeVault(layout) { keys.deleteAll() }
        // Nothing is left on disk, so no erase is owed.
        eraseOwed = false
    }

    /**
     * True when the last erase of this process left no durable record of itself (see [eraseLocked]): the vault may still be on disk, so every
     * later gate runs the erase again before it looks at a password or a key, and nothing opens until an erase is recorded. A [wipe] that
     * finishes and a [create] clear it, since neither leaves anything that owes an erase. A new process reads the owed count instead.
     */
    private var eraseOwed = false

    /**
     * The digest of the `unlock.bin` whose decoy a failed setup could not drop, so the next unlock drops it (see [finishOwedDrop]). The setup
     * journal says the same for a new process, when it could be written.
     */
    private var owedDrop: String? = null

    /**
     * True when the decoy of a failed setup could not be dropped and the vault was kept, so its slot is still in the key file and the Duress
     * Password may be set (#3820). Held in this process only: a saved mark would show that a Duress setup happened. Cleared once the slot is
     * replaced, by a Duress Password unlock, by an erase, or by [dismissDuressUnfinished].
     */
    @Volatile
    var duressUnfinished = false
        private set

    /** The owner has read what [duressUnfinished] says. */
    fun dismissDuressUnfinished() {
        duressUnfinished = false
    }

    /**
     * Finishes an erase that stopped half way, which [wipeVault] left a marker for, and erases vault files that are left without a whole
     * vault (see [isPartial]): they cannot be verified, so they go like any other unverifiable state. Then it runs [onErased], so the stores
     * outside the vault go even when the process died before its caller erased them. The gate calls it before it looks at the vault, so a
     * vault that a reset has started to erase is never unlocked. Returns false while vault files are still there, when some file could not
     * be removed: the vault then stays hidden, and the next gate tries again.
     */
    suspend fun finishPendingWipe(): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (layout.isPartial()) eraseLocked()
                !layout.isPartial()
            }
        }

    /**
     * The Keystore capabilities recorded when the vault was created. Without a vault, the device is probed. A header that does not verify
     * throws [VaultException], because the recorded capabilities cannot be trusted.
     */
    fun deviceSecurity(): DeviceSecurity {
        if (layout.exists()) {
            val header = verifiedHeaderOrThrow()
            return DeviceSecurity(strongBox = header.strongBox, hardwareBacked = header.hardwareBacked)
        }
        return keys.probe()
    }

    /** The failure count as currently stored. For tests only. */
    fun failureCountForTesting(): Int = failureStore().load(clock).failures

    private suspend fun createLocked(password: CharArray): CreateResult {
        var pendingKey: ByteArray? = null
        try {
            if (backupAllowed) return CreateResult.BackupAllowed
            val policy = PasswordPolicy.check(password)
            if (policy is PolicyResult.Refused) return CreateResult.PolicyRejected(policy.reason)
            check(!layout.exists()) { "A vault already exists. Call wipe() before creating another." }
            check(!layout.isPartial()) { "Vault files are left without a vault. Call wipe() before creating one." }

            val hardwareKey = keystoreOrNull { keys.createHardwareKey() } ?: return CreateResult.DeviceUnsupported
            val securityLevel = keystoreOrNull { keys.securityLevel(hardwareKey) } ?: UNKNOWN_SECURITY_LEVEL
            val verdict = KeystorePolicy.verdict(
                hardwareBacked = VaultKeystore.isHardwareBacked(securityLevel),
                isDebugBuild = BuildConfig.DEBUG,
                isEmulator = deviceIsEmulator(),
            )
            if (verdict == KeystoreVerdict.Refused) {
                // Nothing else has been written yet, so the keys just made are removed and no vault is created. The pending photo key
                // stays: it opens the photos taken before setup.
                keystoreOrNull { keys.deleteAllButPendingPhotoKey() }
                return CreateResult.DeviceUnsupported
            }
            // Every guess runs through the slot key, and the header is MACed under the header key, so no vault is made without both.
            if (keystoreOrNull { keys.createSlotKey() } == null || keystoreOrNull { keys.createHeaderKey() } == null) {
                keystoreOrNull { keys.deleteAllButPendingPhotoKey() }
                return CreateResult.DeviceUnsupported
            }

            val salt = ByteArray(VaultHeader.SALT_BYTES).also { random.nextBytes(it) }
            val vaultKey = ByteArray(KEY_BYTES).also { random.nextBytes(it) }
            try {
                // The same saved device parameters the cover gallery's no-vault stretch uses, calibrated once and reused.
                val kdf = withContext(Dispatchers.Default) { placeholderKdfParams }
                val softKey = withContext(Dispatchers.Default) { deriveStoredKey(password, salt, kdf, VAULT_FORMAT_VERSION) }
                try {
                    val realSlot = withHardwareAuth {
                        sealSlot(softKey, keystore(HARDWARE_FAILURE) { keys.hardwareKey() }, vaultKey, VaultRole.REAL_SIDE_0, VAULT_FORMAT_VERSION)
                    }
                    val decoySlot = VaultKeyFile.randomSlot(random)
                    val keyFile = VaultKeyFile.encode(listOf(realSlot, decoySlot), random)
                    layout.root.mkdirs()
                    // The vault files of this create all sit under the vault root, from the first one written on; the device calibration
                    // record is beside the root. A failure after that removes the root, so a failed create leaves no partial vault or
                    // vault file behind.
                    var committed = false
                    try {
                        if (!createFailureState(VaultKeyFile.digestOf(keyFile))) {
                            // The hardware key was made a moment ago, and the directory may hold the first Delay State copies.
                            // Both go, so a refused creation leaves nothing behind but the pending photo key. The directory is removed in
                            // the finally below.
                            keystoreOrNull { keys.deleteAllButPendingPhotoKey() }
                            return CreateResult.DeviceUnsupported
                        }
                        writeAtomically(layout.vaultKey, keyFile)
                        // The markers are random from the start, so a vault that never had a Duress Password holds them like any other.
                        overwritePromotionMarker()
                        overwriteSetupMarker()
                        overwriteRemovalMarker()
                        // The record folder starts with its full set of files, so a Decoy Vault never adds one.
                        writeRecordPlaceholders(vaultKey)
                        // The store starts with its full set of wallet folders, so it never shows an empty one.
                        withPadOf(vaultKey, 0) { it.padTo(WALLET_SLOT_STEP) }
                        // The Review Record pool starts with its first batch, so an empty vault shows the same pool as one with records.
                        ReviewPool(layout.reviewPool, vaultKey).use { it.ensureFirstBatch() }
                        // The header goes last. Its presence is what makes exists() true, so a crash earlier leaves no vault.
                        val header = VaultHeader(
                            kdf = kdf,
                            salt = salt,
                            createdAtWallMs = clock.wallMillis(),
                            strongBox = keys.strongBox(),
                            hardwareBacked = VaultKeystore.isHardwareBacked(securityLevel),
                            keySecurityLevel = securityLevel,
                        )
                        writeAtomically(layout.header, header.encodeFile { input -> headerMacOf(input) })
                        // With vault files on disk no shot makes a pending pair (see VaultLayout.isBeforeSetup), so this read sees the last
                        // one. A Keystore error that may pass undoes the create and erases nothing, so the create can be retried.
                        pendingKey = try {
                            PendingPhotoKey.readWithoutErasing(layout, keys)
                        } catch (e: VaultException) {
                            return CreateResult.DeviceUnsupported
                        }
                        // The pair becomes this vault's photo key before the commit, so a store that fails undoes the create and the
                        // photos taken before setup stay with their pair.
                        pendingKey?.let { privateKey ->
                            val session = VaultSession(layout, keys, vaultKey.copyOf())
                            try {
                                session.putVaultRecord(VaultRecordNames.PHOTO_KEY, privateKey)
                            } finally {
                                session.close()
                            }
                        }
                        committed = true
                    } finally {
                        if (!committed) {
                            // The Keystore keys made here stay until the next create replaces them. deleteAll would also remove the pending
                            // photo key, which opens the photos taken before setup.
                            // Each file is overwritten first, as in a wipe, so the wrapped vault key does not survive in the storage.
                            try {
                                overwriteFiles(layout.root)
                            } finally {
                                FailureStore.forget(layout.root)
                                layout.root.deleteRecursively()
                            }
                        }
                    }
                    // The photo key is made now, so the cover can seal its first photo before anyone unlocks the vault.
                    bestEffort {
                        val session = VaultSession(
                            layout,
                            keys,
                            vaultKey,
                            pad = WalletPad(layout, keys, vaultKey, 0),
                        )
                        try {
                            // A photo key pair made before the first setup becomes this vault's own, so those photos open through it.
                            session.adoptPendingPhotoKey(stored = pendingKey != null)
                            session.ensurePhotoKey()
                        } finally {
                            session.close()
                        }
                    }
                    // A vault made now owes no erase.
                    eraseOwed = false
                    return CreateResult.Created
                } finally {
                    Arrays.fill(softKey, 0)
                }
            } finally {
                Arrays.fill(vaultKey, 0)
            }
        } finally {
            pendingKey?.fill(0)
            Arrays.fill(password, '\u0000')
        }
    }

    private suspend fun unlockLocked(password: CharArray, promote: Boolean): UnlockResult {
        try {
            val opened = when (val checked = checkPasswordLocked(password, promote)) {
                is Checked.Opened -> checked.slot
                Checked.Refused -> return UnlockResult.Rejected
                Checked.Erased -> return UnlockResult.Erased
            }
            try {
                if (promote) {
                    try {
                        openMark = beforeOpen()
                    } catch (e: Exception) {
                        // The unlock goes on, see [beforeOpen].
                    }
                }
                // Only [promote] lets a decoy slot through the check. Its vault becomes the vault, on the side it already has.
                if (VaultRole.isDecoy(opened.role)) {
                    // A promotion that commits nothing leaves [duressUnfinished] as it was (#3820).
                    if (!promoteLocked(opened)) return UnlockResult.Rejected
                    // Whoever typed the Duress Password knows that it is set, and the vault that opens now must say nothing of it.
                    duressUnfinished = false
                }
                // A null session is an erase (see [openSessionLocked]): it is reported only once it is recorded.
                val session = openSessionLocked(OpenGate.Password(opened), finishPromotion = promote)
                    ?: return if (eraseOwed) UnlockResult.Rejected else UnlockResult.Erased
                return UnlockResult.Unlocked(session)
            } finally {
                opened.close()
            }
        } finally {
            Arrays.fill(password, '\u0000')
        }
    }

    /**
     * Commits the new `unlock.bin` that makes the decoy [opened] the vault: its key under the same password in a real slot, and random bytes
     * in the other. The check that opened the slot has sealed the real one already ([OpenedSlot.realSlot]), so nothing here uses the hardware
     * key or asks for a device authentication. From that commit on the old vault key is unrecoverable. The failure count is cleared as for any right password, after
     * the commit. The cleanup of the old vault's files is left for the session that opens (see [startPromotionCleanup]). Returns false when
     * the commit failed, and then nothing changed, or when only its last step failed, which the next unlock finishes (see
     * [recoverPromotionLocked]).
     *
     * The old `unlock.bin` wraps the real vault's key under the old password, `k1`, `k2` and the Keystore, none of which a promotion can
     * rotate, so its bytes must not outlive the commit. They are overwritten in place before the new file replaces it (see
     * [rollForwardKeyFile]), and a crash at any step is recovered to the same end, so no moment leaves the old bytes behind.
     */
    private fun promoteLocked(opened: OpenedSlot): Boolean {
        try {
            commitKeyFile(listOf(opened.realSlot, VaultKeyFile.randomSlot(random)), opened.format, onDigest = ::writePromotionMarker, promotion = true)
        } catch (e: PromotionUnfinishedException) {
            // The commit stands and the marker and the new file are kept: the next unlock puts the file in place. That unlock opens the
            // promoted vault as the real one, so the notice of an unfinished setup goes now (#3820).
            duressUnfinished = false
            return false
        } catch (e: VaultDeviceLockedException) {
            // Nothing changed, and it is no wrong password, so it is not reported as one (#3812).
            dropPromotionMarker()
            throw e
        } catch (e: VaultException) {
            dropPromotionMarker()
            return false
        } catch (e: IOException) {
            dropPromotionMarker()
            return false
        }
        promotionCommitted()
        // The sealed Vault Key of biometric unlock holds the old vault's key, which the commit has made useless. It is sealed again for the
        // promoted vault now, before anything drops the marker, so a marker on disk always means the sealed key may be stale: a stop before
        // this line is repaired by the next password unlock (see [openSessionLocked]), and biometric unlock deletes it unopened meanwhile
        // (see [promotionMarkerPresent]).
        resealBiometricUnlock(opened.vaultKey, VaultRole.sideOf(opened.role))
        // The state is written even when it cannot be read back: the commit stands, and a count that stays is the stricter one.
        bestEffort { opened.store.recordSuccess(opened.store.load(clock), clock) }
        return true
    }

    /**
     * Writes the promotion marker for the new `unlock.bin` with [digest] and makes its rename and the new file's directory entry durable. The
     * commit writes it before anything changes, so a crash is found by the next unlock (see [recoverPromotionLocked] and
     * [VaultLayout.promotionMarker]). A failure here stops the commit before the old file is touched. The claim writes the claimed marker
     * for the same digest (see [markClaimed]).
     */
    private fun writePromotionMarker(digest: String) = writeMarker(markerMac("pending", digest))

    /** Writes [bytes] as the promotion marker, and makes the rename durable. */
    private fun writeMarker(bytes: ByteArray) {
        writeAtomically(layout.promotionMarker, bytes)
        syncMarkerFolder(layout.root)
    }

    /** Writes [bytes] as [file], and makes the rename durable. */
    private fun writeMarkerFile(file: File, bytes: ByteArray) {
        writeAtomically(file, bytes)
        syncDirectory(layout.root)
    }

    private fun randomMarker(): ByteArray = ByteArray(MARKER_BYTES).also { random.nextBytes(it) }

    /**
     * Overwrites the promotion marker with fresh random bytes, durably, so that no promotion is pending. A file that is only ever overwritten
     * never shows whether a promotion happened. Throws when the write fails, and then the marker stays as it was.
     */
    private fun overwritePromotionMarker() = writeMarker(randomMarker())

    /** Overwrites the setup marker with fresh random bytes, durably, so no setup is pending. */
    private fun overwriteSetupMarker() = writeMarkerFile(layout.setupMarker, randomMarker())

    /** Overwrites the removal marker with fresh random bytes, durably, so no removed-Duress cleanup is pending. */
    private fun overwriteRemovalMarker() = writeMarkerFile(layout.removalMarker, randomMarker())

    /** Writes the HMAC mark of a Duress Password setup that started from the `unlock.bin` with [oldDigest]. */
    private fun writeSetupMarker(oldDigest: String) = writeMarkerFile(layout.setupMarker, markerMac("duress-setup", oldDigest))

    /** Writes the HMAC mark of a removed Duress Password whose cleanup names the new `unlock.bin` with [newDigest]. */
    private fun writeRemovalMarker(newDigest: String) = writeMarkerFile(layout.removalMarker, markerMac("duress-removed", newDigest))

    /**
     * Records in the marker that the promoted vault's records are claimed, durably, so no later unlock resets one. Returns false when the
     * mark cannot be written or made durable, and then the caller erases the vault.
     */
    private fun markClaimed(): Boolean {
        val marker = layout.promotionMarker
        val committedAt = marker.lastModified()
        val written = try {
            writeMarker(markerMac("claimed", inPlaceDigest()))
            true
        } catch (e: IOException) {
            false
        } catch (e: VaultDeviceLockedException) {
            // Not a mark that cannot be written: the caller must not erase.
            throw e
        } catch (e: VaultException) {
            false
        }
        if (written) marker.setLastModified(committedAt)
        return written
    }

    /**
     * Overwrites the marker of a promotion commit that did not happen. Nothing is removed: the `unlock.bin` in place is still the vault's.
     * A failed overwrite is left to the next unlock, which finds the marker naming a temp file that is gone, and that matches nothing.
     * The setup and removal markers have their own files, so this cannot clear a pending Duress cleanup.
     */
    private fun dropPromotionMarker() = bestEffort { overwritePromotionMarker() }

    /**
     * The marker's content for [digest] under [label]: an HMAC in the Keystore of a domain-separated input, so the marker is random bytes to
     * anyone without this device's key. A Keystore fault throws [VaultException].
     */
    private fun markerMac(label: String, digest: String): ByteArray {
        val input = "lensly-promote-v1|$label|$digest".toByteArray(Charsets.US_ASCII)
        return try {
            keystore(MARKER_UNCHECKED) { keys.slotMac(input) }
        } catch (e: VaultKeystoreUnavailableException) {
            // A transient Keystore fault while the marker MAC is made is not a MAC that does not match: try once more.
            keystore(MARKER_UNCHECKED) { keys.slotMac(input) }
        }
    }

    /** True when the removal marker holds the cleanup mark of a removed Duress Password for the `unlock.bin` with [digest]. */
    private fun removalMarkerMatches(digest: String): Boolean {
        val marker = layout.removalMarker
        if (!marker.isFile) return false
        val expected = markerMac("duress-removed", digest)
        return MessageDigest.isEqual(readVaultFile(marker), expected)
    }

    /**
     * Finishes the cleanup that [removeDuressLocked] started after its commit, or resumes it at the next unlock: the old decoy's pending
     * photo mark goes, its wallet folders go back to the real vault's unused slots and its record files become spares, and its photo folder
     * is dropped. [purgeUnowned] and [dropSidePhotos] are each safe to run again. The marker is cleared only once the dropped side's photo
     * run ends, so a kill during the run resumes the drop at the next unlock; a failure leaves the marker for the next unlock.
     */
    private fun finishDuressRemovalCleanupLocked(session: VaultSession, vaultKey: ByteArray, digest: String) {
        var failed = false
        try {
            if (hasPhotoCopiesMark(session)) session.setPhotoCopiesPending(null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
        try {
            purgeUnowned(listOf(vaultKey), session.side)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
        if (failed) return
        try {
            dropSidePhotos(layout, 1 - session.side, keys, onEnd = { completed ->
                if (completed) scheduleRemovalMarkerClear(digest)
            })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The marker stays, and the next unlock purges again.
        }
    }

    /** Clears the removed-Duress marker in the background after [dropSidePhotos] ended, if [digest] is still the `unlock.bin` in place. */
    private fun scheduleRemovalMarkerClear(digest: String) {
        removalClear = cleanupScope.launch {
            try {
                mutex.withLock {
                    if (layout.vaultKey.isFile && inPlaceDigest() == digest && removalMarkerMatches(digest)) {
                        overwriteRemovalMarker()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The marker stays, and the next unlock runs the cleanup again.
            }
        }
    }

    /**
     * A Duress Password setup in progress (see [installDecoy]). [newDigest] is the committed setup's file; [dropDigest] is the file that
     * dropping that setup wrote before it was abandoned. With a [dropDigest] and the file of [newDigest] still in place, the drop is owed (see
     * [finishOwedDrop]). [candidates] are the wallet folders the new decoy may use. [staleFolders] and [stalePoolFiles] were there before it and
     * are not its own, so once the setup is committed those that the real vault does not own belong to no vault. [slotsShared] is true for a
     * journal of version 2, whose [candidates] were kept in the real vault's unused list as well.
     */
    private class PendingSetup(
        val oldDigest: String,
        val newDigest: String?,
        val dropDigest: String?,
        val candidates: Set<String>,
        val staleFolders: Set<String>,
        val stalePoolFiles: Set<String>,
        val slotsShared: Boolean = false,
    )

    /**
     * A cleanup that is still to be done (see [finishOwedCleanup]). [decoyless] holds the digests of `unlock.bin` files known to hold no decoy:
     * under one of them, everything that the real vault does not own goes. With [removed], the photo folder of a removed Duress Password goes
     * too. [folders] and [poolFiles] belong to no live Decoy Vault, so those that the real vault does not own go under any `unlock.bin`.
     */
    private class OwedCleanup(
        val decoyless: Set<String> = emptySet(),
        val removed: Boolean = false,
        val folders: Set<String> = emptySet(),
        val poolFiles: Set<String> = emptySet(),
    ) {
        fun isEmpty(): Boolean = decoyless.isEmpty() && folders.isEmpty() && poolFiles.isEmpty()
    }

    /** The durable record that lets a later unlock clean up after a setup that a kill cut short, and finish a cleanup that failed. */
    private class SetupJournal(val setup: PendingSetup?, val owed: OwedCleanup) {
        /** What there is to clean up while the `unlock.bin` with [digest] is in place. No decoy that is live under it is ever part of it. */
        fun owedUnder(digest: String): OwedCleanup {
            if (setup != null && digest == setup.newDigest) return OwedCleanup(folders = setup.staleFolders, poolFiles = setup.stalePoolFiles)
            if (setup != null && digest == setup.dropDigest) return OwedCleanup(setOf(digest), owed.removed, setup.candidates)
            val decoyless = owed.decoyless.filter { it == digest }.toSet()
            val candidates = if (digest == setup?.oldDigest) setup.candidates else emptySet()
            return OwedCleanup(decoyless, owed.removed && decoyless.isNotEmpty(), owed.folders + candidates, owed.poolFiles)
        }
    }

    private fun setupJournalFile(): File = File(layout.root, SETUP_JOURNAL_NAME)

    /** True when the setup marker holds the setup mark for the `unlock.bin` with [digest]. */
    private fun setupMarkerMatches(digest: String): Boolean {
        val marker = layout.setupMarker
        if (!marker.isFile) return false
        val expected = markerMac("duress-setup", digest)
        return MessageDigest.isEqual(readVaultFile(marker), expected)
    }

    private fun writeSetupJournal(vaultKey: ByteArray, journal: SetupJournal) {
        val plain = ByteArrayOutputStream()
        DataOutputStream(plain).use { out ->
            out.write(SETUP_JOURNAL_MAGIC)
            out.writeByte(SETUP_JOURNAL_VERSION.toInt())
            out.writeBoolean(journal.setup != null)
            journal.setup?.let { setup ->
                out.writeUTF(setup.oldDigest)
                out.writeStrings(setOfNotNull(setup.newDigest))
                out.writeStrings(setOfNotNull(setup.dropDigest))
                out.writeStrings(setup.candidates)
                out.writeStrings(setup.staleFolders)
                out.writeStrings(setup.stalePoolFiles)
            }
            out.writeStrings(journal.owed.decoyless)
            out.writeBoolean(journal.owed.removed)
            out.writeStrings(journal.owed.folders)
            out.writeStrings(journal.owed.poolFiles)
        }
        val bytes = try {
            Aead.seal(vaultKey, SETUP_JOURNAL_AAD, plain.toByteArray())
        } finally {
            plain.reset()
        }
        layout.root.mkdirs()
        writeAtomically(setupJournalFile(), bytes)
        bestEffort { syncDirectory(layout.root) }
    }

    private fun DataOutputStream.writeStrings(values: Set<String>) {
        writeInt(values.size)
        values.sorted().forEach { writeUTF(it) }
    }

    private fun DataInputStream.readStrings(): Set<String> {
        val values = linkedSetOf<String>()
        repeat(readInt()) { values += readUTF() }
        return values
    }

    /** The setup in a journal of version 2, which Lensly 2.0.2 and Lumio 2.1.1 write. */
    private fun DataInputStream.readSetupOfVersion2() = PendingSetup(
        oldDigest = readUTF(),
        newDigest = if (readBoolean()) readUTF() else null,
        dropDigest = if (readBoolean()) readUTF() else null,
        candidates = readStrings(),
        staleFolders = emptySet(),
        stalePoolFiles = emptySet(),
        slotsShared = true,
    )

    /** The journal sealed under [vaultKey], or null when the file is missing or does not open under this vault's key. */
    private fun readSetupJournal(vaultKey: ByteArray): SetupJournal? {
        val file = setupJournalFile()
        if (!file.isFile) return null
        val bytes = try {
            file.readBytes()
        } catch (e: IOException) {
            throw VaultException("The Duress setup journal could not be read.", e)
        }
        val plain = try {
            Aead.open(vaultKey, SETUP_JOURNAL_AAD, bytes)
        } catch (e: AEADBadTagException) {
            return null
        } catch (e: GeneralSecurityException) {
            return null
        } catch (e: IllegalArgumentException) {
            return null
        }
        return try {
            DataInputStream(ByteArrayInputStream(plain)).use { input ->
                val magic = ByteArray(SETUP_JOURNAL_MAGIC.size).also { input.readFully(it) }
                val version = input.readByte()
                if (!magic.contentEquals(SETUP_JOURNAL_MAGIC)) return null
                if (version == SETUP_JOURNAL_VERSION_2) return SetupJournal(input.readSetupOfVersion2(), OwedCleanup())
                if (version != SETUP_JOURNAL_VERSION) return null
                val setup = if (input.readBoolean()) {
                    PendingSetup(
                        oldDigest = input.readUTF(),
                        newDigest = input.readStrings().singleOrNull(),
                        dropDigest = input.readStrings().singleOrNull(),
                        candidates = input.readStrings(),
                        staleFolders = input.readStrings(),
                        stalePoolFiles = input.readStrings(),
                    )
                } else {
                    null
                }
                SetupJournal(setup, OwedCleanup(input.readStrings(), input.readBoolean(), input.readStrings(), input.readStrings()))
            }
        } catch (e: IOException) {
            null
        } finally {
            plain.fill(0)
        }
    }

    /**
     * Ends the setup in the journal: it then holds only what is still [owed], and with nothing owed it goes. Clears the setup marker for
     * [oldDigest], if it is still the setup marker.
     */
    private fun clearSetupState(vaultKey: ByteArray, oldDigest: String, owed: OwedCleanup) {
        bestEffort { if (owed.isEmpty()) setupJournalFile().delete() else writeSetupJournal(vaultKey, SetupJournal(null, owed)) }
        bestEffort { if (setupMarkerMatches(oldDigest)) overwriteSetupMarker() }
        bestEffort { syncDirectory(layout.root) }
    }

    /**
     * Runs the cleanup [owed] under the `unlock.bin` in place, whose digest is [digest]. A step that fails stops neither the others nor the
     * caller. Safe to run again. Returns true only when everything was done; otherwise the caller keeps the journal, so the next unlock runs
     * this again. The rest of a removal's cleanup is left to its marker, which is written again for [digest] (see [finishDuressRemovalCleanupLocked]).
     */
    private fun finishOwedCleanup(vaultKey: ByteArray, side: Int, owed: OwedCleanup, digest: String): Boolean {
        val listed = try {
            listOf<() -> Unit>({ releaseFolders(vaultKey, side, owed.folders) }, { overwritePoolFiles(vaultKey, owed.poolFiles) })
                .forEachThenRethrow { it() }
            true
        } catch (e: Exception) {
            false
        }
        val purged = when {
            digest !in owed.decoyless -> true
            !owed.removed -> cleanUpDroppedDecoy(vaultKey, side)
            else -> try {
                writeRemovalMarker(digest)
                true
            } catch (e: Exception) {
                false
            }
        }
        return listed && purged
    }

    /**
     * Turns those of the wallet folders [ids] that the vault of [vaultKey] on [side] neither owns nor lists as unused into its unused slots,
     * and trims the store.
     */
    private fun releaseFolders(vaultKey: ByteArray, side: Int, ids: Set<String>) {
        if (ids.isEmpty()) return
        withPadOf(vaultKey, side) { pad ->
            WalletPad.underPadLock {
                val free = pad.freeSlots()
                pad.releaseNotOwned(ids.filter { it !in free && layout.walletDir(it).isDirectory })
                pad.trim()
            }
        }
    }

    /** Overwrites those of the pool files [names] that the vault of [vaultKey] does not own. */
    private fun overwritePoolFiles(vaultKey: ByteArray, names: Set<String>) {
        if (names.isEmpty()) return
        ReviewPool.underPoolLock {
            poolFilesNotOwned(vaultKey).filter { it in names }.forEachThenRethrow { shredOverwrite(File(layout.reviewPool, it)) }
        }
    }

    /** The names of the pool files that the vault of [vaultKey] does not own. */
    private fun poolFilesNotOwned(vaultKey: ByteArray): Set<String> = ReviewPool.underPoolLock {
        val owned = ReviewPool(layout.reviewPool, vaultKey).use { it.ownedNames() }
        layout.reviewPool.list().orEmpty().toSet() - owned
    }

    /**
     * Tries once more to finish what the journal holds, before a change that replaces `unlock.bin`, and returns what is left of it. An unfinished
     * removal is part of it, since its marker names only the file in place. Nothing that fails here stops the change.
     */
    private fun owedBeforeChange(session: VaultSession): OwedCleanup {
        val journal = try {
            recoverDuressSetupLocked(session)
            session.withKeyLocked { readSetupJournal(it) }
        } catch (e: Exception) {
            null
        }
        val digest = inPlaceDigest()
        val owed = journal?.owedUnder(digest) ?: OwedCleanup()
        val removalPending = try {
            removalMarkerMatches(digest)
        } catch (e: Exception) {
            false
        }
        return if (removalPending) OwedCleanup(setOf(digest), removed = true, owed.folders, owed.poolFiles) else owed
    }

    /**
     * Records what is still [owed] before a change replaces `unlock.bin` with the file of [newDigest], which holds no decoy when the file in place
     * holds none. The record names both files, so a stop on either side of the change keeps it. A record that cannot be written does not stop the change.
     */
    private fun carryOwedCleanup(vaultKey: ByteArray, owed: OwedCleanup, newDigest: String) {
        if (owed.isEmpty()) return
        val decoyless = if (owed.decoyless.isEmpty()) emptySet() else owed.decoyless + newDigest
        try {
            writeSetupJournal(vaultKey, SetupJournal(null, OwedCleanup(decoyless, owed.removed, owed.folders, owed.poolFiles)))
        } catch (e: Exception) {
            // The files stay until the next setup or removal cleans them up.
        }
    }

    /**
     * Finishes or undoes a Duress Password setup that a kill cut short, and runs the cleanup that an earlier change left, before the wallet
     * folders are brought to the layout. The journal names every slot the new decoy could have written, its old [unlock.bin] digest and, once a
     * commit began, the new one. If the file in place is the new one the setup committed: the slots stay with the committed decoy until it is
     * promoted or removed, and what was there before it and has no owner goes. Otherwise the setup did not commit: every candidate folder
     * becomes an unused slot again and the store is trimmed to its size. The marker and journal go last. Returns true when a journal was read.
     *
     * The cleanup never stops the unlock: when it fails, the marker and journal stay, and the next unlock runs it again (see
     * [finishOwedCleanup]). A journal that cannot be read does stop it, and so does a setup of version 2 that may be committed and whose
     * slots cannot leave the real vault's unused list.
     *
     * A drop that failed after the commit is owed, and is run again here (see [finishOwedDrop]).
     *
     * A live Decoy Vault is not touched: no slot is in both its unused list and the real vault's, and the journal names none of its files as
     * left over (see [SetupJournal.owedUnder]). Once a drop is committed no Decoy Vault is live, so the rest of that drop's cleanup runs too
     * (see [cleanUpDroppedDecoy]). The journal is sealed with the vault key, so a stale one under an earlier key is discarded.
     */
    private fun recoverDuressSetupLocked(session: VaultSession): Boolean {
        val file = setupJournalFile()
        if (!file.isFile) return false
        val vaultKey = session.copyOfVaultKey()
        try {
            var journal = readSetupJournal(vaultKey)
            if (journal == null) {
                // A journal sealed under another vault key (a promotion since it was written) or a damaged one: it can direct no cleanup.
                bestEffort { file.delete() }
                return false
            }
            // The journal is authenticated under this vault's key, so its own digests decide the cleanup. A promotion marker that a failed
            // Duress try overwrote, or any other marker change, does not discard a valid setup journal.
            var inPlace = inPlaceDigest()
            val setup = journal.setup
            if (setup != null && inPlace == setup.newDigest && (setup.dropDigest != null || inPlace == owedDrop)) {
                journal = finishOwedDrop(vaultKey, setup, journal.owed) ?: return true
                inPlace = inPlaceDigest()
            }
            if (setup != null && setup.slotsShared) {
                try {
                    withPadOf(vaultKey, session.side) { it.removeFree(setup.candidates) }
                } catch (e: Exception) {
                    // The slots of a committed decoy must leave the list, or its wallets could be taken for unused slots. Only the old file and
                    // the file of a drop are known to hold no such decoy. A password change since the setup leaves a file that the journal does not name.
                    if (inPlace != setup.oldDigest && inPlace != journal.setup?.dropDigest) {
                        throw e as? VaultException ?: VaultException("The wallet slots could not be saved.", e)
                    }
                }
                // Under a file that the journal does not name, the slots are then not in the real vault's list and not recorded: its key cannot tell
                // the decoy's wallets from the slots it did not use. The next setup or removal lists the unused ones again (see [purgeUnowned]).
            }
            if (!finishOwedCleanup(vaultKey, session.side, journal.owedUnder(inPlace), inPlace)) return true
            bestEffort { file.delete() }
            // The setup marker is its own file, so clearing it never needs a Keystore MAC and cannot fail on a Keystore fault.
            bestEffort { overwriteSetupMarker() }
            bestEffort { syncDirectory(layout.root) }
            return true
        } finally {
            Arrays.fill(vaultKey, 0)
        }
    }

    /**
     * Runs the drop again that a failed setup owes (see [dropDecoyAfterFailedClaim]): the decoy slot becomes random bytes. Returns the journal
     * that directs the rest of the cleanup. A failure never stops the unlock: the result is then null, the drop stays owed, and the next
     * unlock runs it again.
     */
    private fun finishOwedDrop(vaultKey: ByteArray, setup: PendingSetup, owed: OwedCleanup): SetupJournal? {
        var dropped: SetupJournal? = null
        try {
            val contents = VaultKeyFile.decode(readVaultFile(layout.vaultKey), readsLumio110)
            val realSlot = contents.slots[realSlotOf(contents, vaultKey)]
            commitKeyFile(listOf(realSlot, VaultKeyFile.randomSlot(random)), contents.format, onDigest = { digest ->
                dropped = SetupJournal(
                    PendingSetup(setup.oldDigest, setup.newDigest, digest, setup.candidates, setup.staleFolders, setup.stalePoolFiles),
                    owed,
                ).also { writeSetupJournal(vaultKey, it) }
            })
        } catch (e: Exception) {
            owedDrop = setup.newDigest
            duressUnfinished = true
            return null
        }
        duressUnfinished = false
        return dropped
    }

    /**
     * What the marker says about the `unlock.bin` with [digest]: a promotion pending for it, a pending promotion that is claimed, or
     * neither. A missing marker says neither. The comparison is constant time.
     */
    private fun markerState(digest: String): PromotionMarker {
        val marker = layout.promotionMarker
        if (!marker.isFile) return PromotionMarker.NONE
        val bytes = readVaultFile(marker)
        return when {
            MessageDigest.isEqual(bytes, markerMac("pending", digest)) -> PromotionMarker.PENDING
            MessageDigest.isEqual(bytes, markerMac("claimed", digest)) -> PromotionMarker.CLAIMED
            else -> PromotionMarker.NONE
        }
    }

    /** The SHA-256 of the `unlock.bin` in place. */
    private fun inPlaceDigest(): String = VaultKeyFile.digestOf(readVaultFile(layout.vaultKey))

    /** Overwrites and deletes the sealed Vault Key of biometric unlock, and deletes its Keystore key. Safe to run again. */
    private fun dropBiometricUnlock() {
        val sealedKey = File(layout.root, BiometricUnlock.BLOB_FILE_NAME)
        if (sealedKey.exists()) shredFile(sealedKey)
        keystoreOrNull { keys.deleteBiometricKey() }
    }

    /**
     * Seals the promoted [vaultKey] and its [side] in place of the old vault's sealed key, when there is one. A sealed key of the Lumio 1.1.0
     * form, read from the file's length (see [BiometricUnlock.isReleasedForm]), has only the 1.1.0 biometric key: the current key is created
     * for the new seal. After every write the 1.1.0 key is deleted if the Keystore lets it; a key it keeps, or any failure of that delete,
     * leaves the new file in place, since that key opens nothing. A seal that fails before the write, with any exception, drops the old file
     * and its keys instead, so no sealed key of the old vault is left. Nothing is written when biometric unlock is off.
     */
    private fun resealBiometricUnlock(vaultKey: ByteArray, side: Int) {
        val sealedKey = File(layout.root, BiometricUnlock.BLOB_FILE_NAME)
        if (!sealedKey.exists()) return
        val plain = vaultKey + side.toByte()
        try {
            if (BiometricUnlock.isReleasedForm(sealedKey.length())) keys.createBiometricKey()
            val sealed = keys.biometricSeal(plain)
            if (sealed != null) {
                // The old vault's sealed key still opens under the enrolled biometric key, so it is overwritten in place, not only renamed over.
                replaceOverwritingOld(sealedKey, sealed)
                try {
                    keys.deleteReleasedBiometricKey()
                } catch (e: Exception) {
                    // A Lumio 1.1.0 key the Keystore keeps opens nothing: the file is read by its length (see BiometricUnlock.isReleasedForm).
                }
                return
            }
        } catch (e: Exception) {
            // Dropped below, as a seal that fails is.
        } finally {
            Arrays.fill(plain, 0.toByte())
        }
        bestEffort { dropBiometricUnlock() }
    }

    /**
     * What opens a session: the Vault Key and side of a biometric unlock, or the slot that a right password opened. Only [openSessionLocked]
     * takes one. A password opens a session only through an [OpenedSlot], which holds the [FailureChecked] token of a try that is counted and
     * saved (FS-655). [KeyOnly] is built in one place, [unlockWithVaultKey], as `scripts/ci/check-unlock-stretch.sh` checks.
     */
    private sealed interface OpenGate {
        val vaultKey: ByteArray
        val side: Int

        /** The Vault Key of a biometric unlock, and the side it was made on (see [unlockWithVaultKey]). */
        class KeyOnly(override val vaultKey: ByteArray, override val side: Int) : OpenGate

        /** The slot that a right password opened (see [unlockLocked]). */
        class Password(val opened: OpenedSlot) : OpenGate {
            override val vaultKey: ByteArray = opened.vaultKey
            override val side: Int = VaultRole.sideOf(opened.role)
        }
    }

    /**
     * The session of the vault that [gate] opens. The session takes its own copy of the key. The steps that bring the files to
     * the layout run here, and a step that fails is run again by the next unlock. Only an [unlock] ([finishPromotion]) finishes the cleanup
     * of a promotion: a password check, or a biometric unlock, opens a session that touches nothing of the kind. A claim that fails at any
     * step, or whose mark cannot be written, is not run again: the vault is erased and null is returned (see [markClaimed]).
     */
    private fun openSessionLocked(gate: OpenGate, finishPromotion: Boolean): VaultSession? {
        val vaultKey = gate.vaultKey
        val side = gate.side
        val session = VaultSession(layout, keys, vaultKey.copyOf(), side = side, pad = WalletPad(layout, keys, vaultKey, side))
        session.openMark = openMark
        var unmarked = false
        // Null when the marker cannot be read, and then the marker is left as it is.
        val state = try {
            promotionOf(session)
        } catch (e: IOException) {
            null
        } catch (e: VaultDeviceLockedException) {
            // Not a marker that cannot be read: nothing opens on a locked device.
            session.close()
            throw e
        } catch (e: VaultException) {
            null
        }
        // A promoted decoy that a kill left without record files takes spares over before anything writes a record, so none is added.
        val promoted = finishPromotion && state != null && state != PromotionMarker.NONE
        if (promoted) {
            session.promotionPending = { promotionPendingFor(session) }
            // A stop between the commit and the seal of [promoteLocked] left the sealed key of the old vault. It is sealed again for this
            // vault, or dropped, before anything clears the marker.
            resealBiometricUnlock(vaultKey, side)
            // Only the first unlock after the commit claims and resets. A marker that outlives it is not a reason to patch a record
            // that has been damaged since: that record is unverifiable, as in any other vault.
            // A claim that throws at any step stays unmarked, because [bestEffort] swallows the throw before [markClaimed] runs.
            if (state == PromotionMarker.PENDING) {
                unmarked = true
                var locked: VaultDeviceLockedException? = null
                bestEffort {
                    session.withKeyLocked { claimMissingRecords(it) }
                    try {
                        unmarked = !markClaimed()
                    } catch (e: VaultDeviceLockedException) {
                        locked = e
                    }
                }
                // A lock here stops the unlock as a killed process would: the marker stays pending, and the next unlock claims again.
                locked?.let {
                    session.close()
                    throw it
                }
            }
        }
        // Left unmarked, the next unlock would claim again over a record damaged since, so the vault is erased instead, as an unverifiable
        // one is. That covers a claim that failed at any step. Nothing opens. The erase runs outside [bestEffort], which would otherwise
        // swallow its failure and return the session.
        if (unmarked) {
            session.close()
            eraseLocked()
            return null
        }
        // A removed Duress Password whose cleanup did not end leaves its marker naming the new `unlock.bin`: run the cleanup before
        // anything touches the folders, and keep the marker until the photo folder is dropped too (see [finishDuressRemovalCleanupLocked]).
        // The same runs when the marker could not be read: a setup journal still has to leave the real vault's unused list before the
        // folders are padded, or a committed decoy wallet could be taken for a free slot. A throw closes the session before it surfaces.
        var removalPending = false
        var removalChecked = false
        var setupRecovered = false
        if (state == null || state == PromotionMarker.NONE) {
            try {
                // Check the removal marker first, before a setup recovery writes anything; a Keystore fault here fails closed with the
                // setup journal still in place for the next unlock.
                var inPlace = inPlaceDigest()
                var removalMatches = removalMarkerMatches(inPlace)
                setupRecovered = recoverDuressSetupLocked(session)
                if (setupRecovered) {
                    // The recovery may replace the file, and it writes the marker again for a removal whose cleanup a later change left.
                    inPlace = inPlaceDigest()
                    removalMatches = removalMarkerMatches(inPlace)
                }
                removalChecked = true
                if (removalMatches) {
                    removalPending = true
                    if (finishPromotion) {
                        val key = session.copyOfVaultKey()
                        try {
                            finishDuressRemovalCleanupLocked(session, key, inPlace)
                        } finally {
                            Arrays.fill(key, 0)
                        }
                    }
                }
                if (state == null && !setupRecovered && setupJournalFile().isFile) {
                    throw VaultKeystoreUnavailableException(SETUP_UNCHECKED)
                }
            } catch (e: Throwable) {
                session.close()
                throw e
            }
        }
        // Every unlock with no pending obligation refreshes the markers, so their age says nothing about the last change.
        if (state == PromotionMarker.NONE) bestEffort { overwritePromotionMarker() }
        if (!setupJournalFile().isFile) bestEffort { overwriteSetupMarker() }
        if (removalChecked && !removalPending) bestEffort { overwriteRemovalMarker() }
        // The Review Record pool gets its first batch back when it is missing.
        bestEffort { session.ensureReviewPool() }
        // The wallet folders and the free-slot list are brought to the layout on every unlock.
        bestEffort { session.ensurePadded() }
        // Each vault's photo key is made on its first unlock, so a vault from before photos were sealed gets one.
        bestEffort { session.ensurePhotoKey() }
        // A kill during a wallet, pool, record or pad write leaves a temp file that nothing else lists (#4304, #4305, #4306).
        bestEffort { sweepStoreTempsLocked(session) }
        // A kill leaves temp files or a photo without its twin, either of which would show that a Duress Password was set. Queued, never awaited:
        // the sealer may be busy with a video, and an unlock must not wait for it.
        PhotoStore.sealer.execute { bestEffort { repairPhotoFolders(layout) } }
        // The copies of a Duress Password that a kill cut short are made again, here and not at the decoy's unlock, which has no key for them.
        if (finishPromotion) bestEffort { resumePhotoCopies(session) }
        if (promoted) startPromotionCleanup(session)
        return session
    }

    /**
     * Makes the photo copies again that a kill left pending: the real photo key record holds the decoy's public key while the copies of the
     * last Duress Password set are not all made (see [VaultSession.photoCopiesPending]). Only the real vault can read the mark, so the decoy
     * side shows nothing of it. The copies are queued on the sealer and never awaited here. Nothing is done when a copy run is under way in
     * this process: it clears the mark itself. A mark or a key that cannot be read leaves things as they are.
     */
    private fun resumePhotoCopies(session: VaultSession) {
        if (photoCopiesRunning.get() > 0) return
        val decoyPublicKey = session.photoCopiesPending() ?: return
        val realPhotoKey = session.photoPrivateKey()?.tracked() ?: return
        val onEnd = clearMarkAfter(session.copyOfVaultKey().tracked(), session.side, decoyPublicKey)
        val decoySide = 1 - session.side
        val generation = photoCopyGeneration.incrementAndGet()
        try {
            PhotoStore.sealer.execute {
                try {
                    startPhotoCopies(layout, decoySide, keys, decoyPublicKey, realPhotoKey, generation, onEnd)
                } catch (e: Exception) {
                    // The mark stays and the next unlock tries again. The keys were zeroed.
                }
            }
        } catch (e: RejectedExecutionException) {
            // The task never ran, so nothing else zeroes the keys. The mark stays and the next unlock tries again.
            Arrays.fill(realPhotoKey, 0)
            onEnd(false)
        }
    }

    /**
     * What a run of photo copies does when it ends, as the argument of [dropSidePhotos]: when every copy was made, it clears the mark of
     * [decoyPublicKey] in the real vault of [vaultKey] and then zeroes [vaultKey]. A run that a later Duress Password set or removal replaced
     * leaves the mark to that one. The clearing takes the vault's lock in the background, never on the sealer, which the lock's holders wait for.
     * A mark that cannot be cleared stays, and the next unlock makes the copies again.
     */
    private fun clearMarkAfter(vaultKey: ByteArray, side: Int, decoyPublicKey: ByteArray): (Boolean) -> Unit = { completed ->
        if (completed) {
            markClear = cleanupScope.launch {
                try {
                    mutex.withLock { clearMarkLocked(vaultKey, side, decoyPublicKey) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The mark stays.
                } finally {
                    Arrays.fill(vaultKey, 0)
                }
            }
        } else {
            Arrays.fill(vaultKey, 0)
        }
    }

    /** Clears the mark when [vaultKey] still opens a slot of the key file: a promotion or a wipe since the copies began leaves it alone. */
    private fun clearMarkLocked(vaultKey: ByteArray, side: Int, decoyPublicKey: ByteArray) {
        if (VaultKeyFile.ownerIndex(VaultKeyFile.decode(readVaultFile(layout.vaultKey), readsLumio110), vaultKey) < 0) return
        val session = VaultSession(layout, keys, vaultKey.copyOf(), side = side)
        try {
            session.clearPhotoCopiesPending(decoyPublicKey)
        } finally {
            session.close()
        }
    }

    /**
     * Starts the cleanup of a promotion that left its marker, in the background. The job takes the vault's lock for one step at a time, and the
     * lock serves its callers in order, so an unlock or a password check that comes meanwhile waits for the step under way and no more. It
     * holds the session's lock only to read, so a call on the promoted vault waits for an overwrite only as [VaultSession.cleanupStep] says.
     * Only one job runs steps: the one for the session that the last [unlock] opened, since an earlier session may be closed at any time.
     * [verify] and [unlockWithVaultKey] start no cleanup and take none over. A job that fails, or that finds the session closed, leaves the
     * marker for the next [unlock].
     */
    private fun startPromotionCleanup(session: VaultSession) {
        if (skipCleanupForTesting) return
        val job = cleanupScope.launch {
            try {
                mutex.withLock { cleanupStartForTesting?.invoke() }
                finishPromotion(session) { step ->
                    mutex.withLock {
                        if (cleanup?.session !== session) throw CancellationException("A later unlock has taken the cleanup over.")
                        session.cleanupStep(step)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The marker stays, and the next [unlock] runs the cleanup again.
            }
        }
        cleanup = Cleanup(session, job)
    }

    /**
     * Finishes the promotion that [VaultLayout.promotionMarker] records, for the vault of [session]: everything that the promoted key does not
     * own is turned into what a vault that never had a Duress Password holds, and then the marker is overwritten with random bytes. A marker
     * that is not pending for the `unlock.bin` in place is from a commit that never happened, and nothing is done. Every step can be run
     * again after a crash, and the marker is overwritten last.
     *
     * The old vault's wallets are released into the promoted vault's free-slot list, wallet by wallet, and their Keystore keys go. Its record
     * files become spares, and the photo copies of the old vault that no promoted photo has a twin for are shredded. Its review pool files are overwritten and deleted, since the promoted vault has a pool batch of its
     * own. The list of what to remove is made under the session's lock, so a wallet or a record that the session writes meanwhile is never
     * taken for the old vault's. The overwrites run outside it.
     *
     * Each step (one wallet folder, one file, or the removal of the spare folders) goes through [locked], which holds the vault's lock for it.
     * The lock may be free between two steps, so each one first checks that the marker is still the one the cleanup began with. A change that
     * finished the promotion itself, or an erase, has replaced it, and what is on disk then is no longer the old vault's. That ends the
     * cleanup at once, and so does a later unlock or a closed session (see [endsCleanup]). A folder or a file that fails does not.
     *
     * @throws IOException or [VaultException] when a step fails, and then the marker stays.
     */
    internal suspend fun finishPromotion(session: VaultSession, locked: suspend (step: () -> Unit) -> Unit) {
        var marker: ByteArray? = null
        locked { if (promotionOf(session) != PromotionMarker.NONE) marker = readVaultFile(layout.promotionMarker) }
        if (marker == null) return
        val step: suspend (() -> Unit) -> Unit = { work ->
            locked {
                if (!readVaultFile(layout.promotionMarker).contentEquals(marker)) throw PromotionOverException()
                work()
            }
        }
        purgeOldVault(session, step)
        step { session.trimPad() }
        shredTwinlessPhotos(layout, session.side) { step { shredPhotoFile(it) } }
        // A journal of the old vault has nothing left to direct.
        step { setupJournalFile().delete() }
        step { overwritePromotionMarker() }
    }

    /** Whether the promotion that [session] was opened for is still pending. False when the files that say so cannot be read. */
    private fun promotionPendingFor(session: VaultSession): Boolean = try {
        promotionOf(session) != PromotionMarker.NONE
    } catch (e: VaultException) {
        false
    }

    /**
     * The promotion that the marker records for the vault of [session]: [PromotionMarker.PENDING] or [PromotionMarker.CLAIMED] when the
     * marker holds the mark of the `unlock.bin` in place and the session owns that key, and [PromotionMarker.NONE] otherwise. Only the vault
     * that the promotion made opens the file, so no other key's files are ever taken for the old vault's.
     */
    private fun promotionOf(session: VaultSession): PromotionMarker {
        val keyFile = readVaultFile(layout.vaultKey)
        val state = markerState(VaultKeyFile.digestOf(keyFile))
        if (state == PromotionMarker.NONE) return state
        val owned = session.withKeyLocked { key -> VaultKeyFile.ownerIndex(VaultKeyFile.decode(keyFile, readsLumio110), key) >= 0 }
        return if (owned) state else PromotionMarker.NONE
    }

    /**
     * Removes what the key of [session] does not own: wallet folders that hold a key file, vault record files and review pool files. Each
     * wallet folder is checked on its own (see [VaultSession.releaseOldFolder]), and the lists of record files and pool files are made under the
     * session's lock. A pool file is checked again before it goes. Each folder and each file is then one [step] (see [finishPromotion]). A folder without a
     * key file is still being written, so it is left alone. The folders become unused slots in the promoted vault's pad, so the
     * folder count stays the same, and the record files become spares again. The pool files are overwritten and deleted, since the promoted
     * vault has a pool batch of its own and the pool must not grow with every promotion.
     */
    private suspend fun purgeOldVault(session: VaultSession, step: suspend (() -> Unit) -> Unit) {
        // The promoted vault's own unused slots are left alone, since releasing one again would only churn its Keystore key. This relies on the
        // lend-back in [installDecoy]: no slot is free in both the real and the decoy list, so a free slot here never holds an old wallet.
        // A folder or a file that fails stops neither the others nor the steps after them: the first failure is rethrown at the end (#2956).
        val wallets: suspend () -> Unit = {
            layout.wallets.list().orEmpty().toList().forEachUnlessEnded(::endsCleanup) { id -> step { session.releaseOldFolder(id) } }
        }
        val records: suspend () -> Unit = {
            var files = emptyList<File>()
            step { files = session.withKeyLocked { key -> spareRecordFiles(listOf(key)) } }
            files.forEachUnlessEnded(::endsCleanup) { file ->
                // A record write of the session holds the session's lock while it waits for the folder's, so this lets it go before the next file.
                session.withKeyLocked {}
                step { retireRecordFiles(listOf(file).filter { it.isFile }) }
            }
        }
        val pool: suspend () -> Unit = {
            var files = emptyList<File>()
            step {
                files = session.withKeyLocked { key ->
                    val owned = ReviewPool(layout.reviewPool, key).use { it.ownedNames() }
                    layout.reviewPool.listFiles()?.filter { it.isFile && it.name !in owned }.orEmpty()
                }
            }
            files.forEachUnlessEnded(::endsCleanup) { file ->
                step {
                    // Another session of this vault may have made the file its own since the list was made, so that is asked again under the
                    // lock its writes hold (#4364). The key is copied first, since a writer takes the session's lock before the pool's.
                    val key = session.copyOfVaultKey()
                    try {
                        ReviewPool.underPoolLock {
                            val owned = ReviewPool(layout.reviewPool, key).use { it.ownedNames() }
                            if (file.name !in owned) shredFile(file, ::shredOverwrite)
                        }
                    } finally {
                        Arrays.fill(key, 0)
                    }
                }
            }
        }
        listOf(wallets, records, pool).forEachUnlessEnded(::endsCleanup) { it() }
    }

    /** [finishPromotion] before a change that rewrites `unlock.bin`, so a marker is never left naming a file that is gone. The caller holds the vault's lock. */
    private suspend fun finishPendingPromotion(session: VaultSession) {
        try {
            finishPromotion(session) { step -> session.cleanupStep(step) }
        } catch (e: IOException) {
            throw VaultException("The cleanup of the promoted vault could not be finished.", e)
        }
    }

    /**
     * Runs [block], which obtains the hardware key and uses it. When the Keystore refuses for want of a device authentication, the
     * owner is asked once, and [block] runs again. The password is not asked for again, so the retry is cheap. A cancel rethrows.
     * One password step holds every use of the hardware key it needs in one [block], so an authentication that ends between two uses
     * starts the block again and asks no second time.
     */
    private suspend inline fun <T> withHardwareAuth(block: () -> T): T = try {
        block()
    } catch (e: VaultAuthRequiredException) {        if (!authorize()) throw e
        block()
    }

    /**
     * Runs one unlock step that moves or pads stored files. A step that fails is run again by the next unlock, so its failure must not
     * fail this one: the password is right, and the vault opens.
     */
    private inline fun bestEffort(step: () -> Unit) {
        try {
            step()
        } catch (e: IOException) {
            // The next unlock runs the step again.
        } catch (e: VaultException) {
            // The next unlock runs the step again.
        }
    }

    private suspend fun setFailureLimitsLocked(password: CharArray, capMs: Long?, wipeAfter: Int?): FailureCapResult {
        try {
            if (capMs != null) {
                require(capMs in FailureDelay.MIN_CAP_MS..FailureDelay.MAX_CAP_MS) { "cap must be between 10 s and 1 h" }
            }
            if (wipeAfter != null) {
                require(wipeAfter in FailureDelay.MIN_WIPE_AFTER..FailureDelay.MAX_WIPE_AFTER) { "erase count must be between 3 and 20" }
            }
            // The Duress Password is a wrong password here: it must never promote.
            val opened = when (val checked = checkPasswordLocked(password, promote = false)) {
                is Checked.Opened -> checked.slot
                Checked.Refused -> return FailureCapResult.Rejected
                Checked.Erased -> return FailureCapResult.Erased
            }
            try {
                opened.store.recordLimits(opened.state, capMs, wipeAfter ?: opened.state.wipeAfter, clock)
                return FailureCapResult.Saved
            } finally {
                opened.close()
            }
        } finally {
            Arrays.fill(password, '\u0000')
        }
    }

    /** What one password check found. [Erased] is the check whose wrong try was the owner's last allowed one. */
    private sealed interface Checked {
        /** The password opened [slot]. The caller closes it. */
        class Opened(val slot: OpenedSlot) : Checked

        /** The password opened neither slot, a Failure Delay refused it, or the try could not be counted. Nothing was erased. */
        data object Refused : Checked

        /** The vault was erased, and the erase is recorded (see [eraseLocked]). Nothing is left to open. */
        data object Erased : Checked
    }

    /**
     * A password that opened one slot: its Vault Key and role (see [VaultRole]), the software key, and [realSlot], the slot that
     * [promoteLocked] commits (see [hardwareStep]). The caller closes it. The [token] of the check is what lets it open, so a slot opens only
     * after the try is counted and saved.
     */
    private class OpenedSlot(
        token: FailureChecked,
        val softKey: ByteArray,
        val vaultKey: ByteArray,
        val role: Byte,
        val realSlot: ByteArray,
        val state: FailureState,
    ) {
        val store: FailureStore = token.store

        /** The vault format of the files the slot was read from. A file written for it keeps that format. */
        val format: Byte = token.contents.format

        /** Zeroes the keys this slot holds. */
        fun close() {
            Arrays.fill(softKey, 0)
            Arrays.fill(vaultKey, 0)
        }
    }

    /**
     * The proof that the saved state was checked (see [checkFailureStateLocked]): the header and the key file verify, no erase is due, and the
     * try is counted and saved. The password is stretched only with one ([unlockSoftKey]), so no unlock stretch can come before the count is
     * saved (FS-655). The constructor is private to this class, so [count] is the only way to make one, and [checkFailureStateLocked] is its only
     * caller.
     */
    private class FailureChecked private constructor(
        val header: VaultHeader,
        val contents: VaultKeyFile.Contents,
        val store: FailureStore,
        val counted: FailureState,
    ) {
        companion object {
            /** Counts the try, saves the count and makes the token. Only [checkFailureStateLocked] calls it. */
            fun count(
                header: VaultHeader,
                contents: VaultKeyFile.Contents,
                store: FailureStore,
                state: FailureState,
                clock: Clock,
            ): FailureChecked = FailureChecked(header, contents, store, store.recordFailure(state, clock))
        }
    }

    /** What [checkFailureStateLocked] found. Only [Counted] lets a password be stretched for an unlock. */
    private sealed interface FailureCheck {
        /** The state verifies and the try is counted and saved. */
        class Counted(val token: FailureChecked) : FailureCheck

        /** A Failure Delay refuses the try, or its count cannot be saved. The password is not checked, and nothing is erased. */
        class Refused(val header: VaultHeader) : FailureCheck

        /** The state does not verify, or its count owes an erase, so the vault was erased before any password was stretched. */
        data object Erased : FailureCheck

        /** As [Erased], but the erase left no record (see [eraseLocked]), so it is still owed. Nothing opens, and the try is refused. */
        data object EraseOwed : FailureCheck
    }

    /**
     * Checks [password] against the Failure Delay and against both slots. A password that opens the decoy slot is a wrong password unless
     * [promote], which only [unlock] sets: then the result holds the decoy slot, and the caller promotes it. The result is [Checked.Refused]
     * when the attempt is refused:
     * during a delay, which is not checked and not counted, or when the try cannot be counted, which is found before the password is
     * checked. Otherwise the try is counted first, so a try that a restart or an error cuts short still counts. A password that opens
     * neither slot is a wrong try, and it is [Checked.Refused] too, unless it is the owner's last allowed wrong try: that erases the
     * vault instead, and the result is [Checked.Erased]. Otherwise the result holds the slot the password opened, and the caller closes
     * it. Both slots are tried with the one derivation, of the NFC form of [password], so the decoy costs what the real vault costs. Every
     * password that is checked runs the same hardware step, at the unlock as at a check that never promotes: a wrong password runs it on random bytes, so it asks for
     * device authentication whenever an App or Duress Password does, and a step that throws ends the try alike for all three. On the last
     * allowed try a step that does not finish (a cancelled prompt, a Keystore failure) erases the vault, for every password, the App
     * Password too.
     */
    private suspend fun checkPasswordLocked(password: CharArray, promote: Boolean): Checked {
        // An erase that left no record runs again before anything else, and no password is tried until it is recorded.
        if (eraseOwed) return erasedCheck()
        if (!layout.exists()) return Checked.Refused
        // The saved state is checked, and the try counted, before any password is stretched. Only that check makes the token the stretch
        // takes (see [FailureChecked]), so a stretch cannot come first.
        val token = when (val check = checkFailureStateLocked()) {
            is FailureCheck.Counted -> check.token
            // During a delay the password is not checked, so it counts as neither a pass nor a failure. The KDF still runs
            // once, on a fixed input, so a refused attempt takes as long as a real one.
            is FailureCheck.Refused -> return refusedAfterSpendingKdfTime(check)
            FailureCheck.Erased -> return Checked.Erased
            FailureCheck.EraseOwed -> return Checked.Refused
        }
        val contents = token.contents
        val store = token.store
        val counted = token.counted

        // A slot key that is gone for good, as a hardware key is, leaves a vault that no password opens: it is erased.
        val softKey = try {
            withContext(Dispatchers.Default) { unlockSoftKey(token, password) }
        } catch (e: VaultKeyInvalidatedException) {
            return erasedCheck()
        }
        var handedOver = false
        try {
            val opened = slotsOpenedBy(softKey, contents)
            if (opened.size > 1) {
                // Two slots opening under one password is a damaged file, which is unverifiable, so the vault is erased.
                return erasedCheck()
            }
            // A wrong password goes on to the hardware step too, on random bytes, at every check: an App or Duress Password runs that
            // step, so all three ask for device authentication alike (#4165).
            // For a password whose software layer authenticated, which vault it opened is known only from the hardware step, so the
            // success is recorded after that step. A right password whose hardware step is cut short keeps its counted try (FailureDelay
            // threat 15). The decoy's password clears the count after its promotion is committed, not here (see [promoteLocked]).
            // A hardware key that is gone for good, or a slot that holds no vault key and role, cannot be repaired: the vault is erased.
            // The last allowed try: a wrong password must erase even when this step is cut short, and so must a Duress Password at a
            // check that never promotes. No password is told from another before the step ends, so every password is treated alike. A
            // process that ends under the prompt leaves the count at the erase count, which gets one more verdict (FailureDelay threat 19).
            val lastTry = FailureDelay.erases(counted)
            val step = try {
                withHardwareAuth { hardwareStep(softKey, opened.singleOrNull()?.second, contents.format) }
            } catch (e: Exception) {
                if (!lastTry) throw e
                val erased = erasedCheck()
                if (e is CancellationException) throw e
                return erased
            }
            if (opened.isEmpty()) return wrongTry(counted)
            val (vaultKey, role) = step.unwrapped ?: return erasedCheck()
            if (VaultRole.isDecoy(role) && !promote) {
                // Not this vault's password: it is a wrong try, and it promotes nothing.
                Arrays.fill(vaultKey, 0)
                return wrongTry(counted)
            }
            val success = if (VaultRole.isDecoy(role)) counted else store.recordSuccess(counted, clock)
            handedOver = true
            return Checked.Opened(OpenedSlot(token, softKey, vaultKey, role, step.realSlot, success))
        } catch (e: VaultKeyInvalidatedException) {
            // A key that is gone for good, whichever step finds it, leaves a vault that no password opens.
            return erasedCheck()
        } finally {
            if (!handedOver) Arrays.fill(softKey, 0)
        }
    }

    /** What a [hardwareStep] gives: the Vault Key and role it unwrapped, or null when nothing opened, and the real slot it sealed for them. */
    private class HardwareStep(val unwrapped: Pair<ByteArray, Byte>?, val realSlot: ByteArray)

    /**
     * The hardware step of a password check, with every use of the hardware key that any password can need: the unwrap of [wrapped], then the
     * seal and the check of the slot that a promotion commits (see [promoteLocked]). Every password runs all [HARDWARE_STEP_USES] uses, a
     * wrong one, whose [wrapped] is null, on random bytes, so the step asks, ends and costs alike for all of them. Only the slot of a
     * promotion is ever written; the others are dropped. The caller runs it in one [withHardwareAuth] and zeroes the unwrapped key.
     */
    private fun hardwareStep(softKey: ByteArray, wrapped: ByteArray?, format: Byte): HardwareStep {
        val key = keystore(HARDWARE_FAILURE) { keys.hardwareKey() }
        val unwrapped = unwrapOpened(key, wrapped ?: randomBytes(WRAPPED_KEY_BYTES), format)
        val (vaultKey, role) = unwrapped ?: (randomBytes(KEY_BYTES) to VaultRole.REAL_SIDE_0)
        try {
            return HardwareStep(unwrapped, sealCheckedSlot(softKey, key, vaultKey, VaultRole.real(VaultRole.sideOf(role)), format))
        } catch (e: Exception) {
            Arrays.fill(vaultKey, 0)
            throw e
        }
    }

    private fun randomBytes(size: Int): ByteArray = ByteArray(size).also { random.nextBytes(it) }

    /**
     * The step that checks the saved state and counts the try, before any password is stretched. A header, a failure state or a key file that
     * does not verify erases the vault, and a Failure Delay refuses the try without counting it. Otherwise the try is counted and saved, and
     * only then is the [FailureChecked] token made. Nothing else makes one, so an unlock stretch comes only after the count is saved (FS-655).
     */
    private fun checkFailureStateLocked(): FailureCheck {
        // A header that does not verify is unverifiable, so the vault is erased before the password is checked, as an unverifiable failure
        // state is (see [FailureDelay]). A header of another format version does not verify either (see [VaultHeader.decodeFile]).
        // The island decides on the facts known so far. Only the header is read here, so the key file and the count pass as verified and
        // are checked at their own steps. The null test narrows the type, and it erases too: no password is checked without a header.
        val header = verifiedHeader()
        val eraseOnHeader = FailureDelay.erasesBeforePassword(headerVerified = header != null, keyFileVerified = true, failures = 0)
        if (eraseOnHeader || header == null) return erasedFailureCheck()
        val store = failureStore()
        // The Failure Delay check. While the wait runs, the time it has served is saved, so a reboot continues the wait.
        val check = store.checkDelay(clock, header.createdAtWallMs)
        // No copy of the failure state verifies, so the count is unknown and the erase threshold counts as reached. The vault is
        // erased before the password is checked (FailureDelay threat 15). A vault that does not exist returned above, so a fresh
        // install is not erased.
        if (FailureDelay.unverified(check.state)) return erasedFailureCheck()
        // A count above the erase count is an erase that is owed, saved before it started (see [eraseLocked]). It runs again before any
        // password is tried, and before a delay could refuse the try. A count at the erase count is not owed: it gets one verdict below.
        if (FailureDelay.eraseOwed(check.state)) return erasedFailureCheck()
        // A promotion that a crash cut short is finished or undone before the key file is read (see [recoverPromotionLocked]).
        recoverPromotionLocked(check.state.keyFileDigest)
        sweepRootTempsLocked()
        // A key file that is not the one last written, that cannot be read as a key file, or whose format is not the header's, is unverifiable
        // too (see [verifiedKeyFile]).
        // With the key file read, every fact is known, and the island decides on all of them. The null test narrows the type, as at the header.
        val contents = verifiedKeyFile(check.state, header.format)
        val eraseOnKeyFile = FailureDelay.erasesBeforePassword(
            headerVerified = true,
            keyFileVerified = contents != null,
            failures = check.state.failures,
        )
        if (eraseOnKeyFile || contents == null) return erasedFailureCheck()
        // A refused try is not counted, so it makes no token.
        if (check.blocked) return FailureCheck.Refused(header)
        // The try is counted before the KDF and the verdict, so a try that a restart or an error cuts short still counts (FailureDelay
        // threat 15). A count that cannot be saved gives no verdict: the password is not checked, and the try is refused (threat 11).
        val token = try {
            FailureChecked.count(header, contents, store, check.state, clock)
        } catch (e: VaultDeviceLockedException) {
            // Nothing is counted and no password is checked. A refusal would read as a wrong password.
            throw e
        } catch (e: VaultException) {
            return FailureCheck.Refused(header)
        } catch (e: IOException) {
            return FailureCheck.Refused(header)
        }
        return FailureCheck.Counted(token)
    }

    /** The wrong try that [counted] holds: the owner's last allowed one erases the vault, and any other is refused. */
    private fun wrongTry(counted: FailureState): Checked {
        if (FailureDelay.erases(counted)) return erasedCheck()
        return Checked.Refused
    }

    /** [eraseLocked], as the result of a password check: [Checked.Erased] once the erase is recorded, and a refusal until then. */
    private fun erasedCheck(): Checked = if (eraseLocked()) Checked.Erased else Checked.Refused

    /** [eraseLocked], as the result of the failure check: [FailureCheck.Erased] once the erase is recorded, [FailureCheck.EraseOwed] until then. */
    private fun erasedFailureCheck(): FailureCheck = if (eraseLocked()) FailureCheck.Erased else FailureCheck.EraseOwed

    /** The slots [softKey] opens, as their index and hardware-wrapped blob. One key opens at most one. */
    private fun slotsOpenedBy(softKey: ByteArray, contents: VaultKeyFile.Contents): List<Pair<Int, ByteArray>> =
        contents.slots.indices.mapNotNull { index -> openSoftLayer(softKey, contents, index)?.let { index to it } }

    /**
     * Erases the vault after the owner's last allowed wrong try: the same wipe as [wipe], then [onErased], so the app can remove what the
     * wipe does not reach. Returns true when the erase is recorded for good: the erase marker is there ([VaultLayout.wipeMarker]), or the key
     * file is gone, without which nothing opens. Only then does [onErased] run, and only then may a caller report the vault as erased. A file
     * that could not be deleted, such as the plain recording, is not kept silently: the marker stays, so the next gate finishes the erase
     * (see [finishPendingWipe]), and the app start shreds the recording. Before the wipe, the erase is saved as owed: the failure count goes
     * above the erase count (see [FailureStore.recordEraseOwed]), so a new process erases before any password or key is tried (see
     * [checkFailureStateLocked] and [unlockWithVaultKey]). An erase that left neither record is owed in this process too ([eraseOwed]):
     * every later gate runs it again before it tries a password or a key.
     */
    private fun eraseLocked(): Boolean {
        // The erase is saved as owed before it starts, so a new process erases first even when the erase below leaves no record. Any failure
        // of that save, not only a Keystore or storage one, still lets the erase run.
        if (layout.exists()) {
            try {
                failureStore().recordEraseOwed(clock)
            } catch (e: Exception) {
                // The erase runs below whatever happened; this process keeps it owed if it leaves no record.
            }
        }
        try {
            wipeLocked()
        } catch (e: VaultException) {
            // The wipe went as far as it could. The files are removed even when a key is not. What it left is read below.
        }
        val recorded = layout.wipeMarker.exists() || !layout.vaultKey.exists()
        eraseOwed = !recorded
        if (recorded) {
            // The erase is recorded, so it is the outcome whatever the app's own erase does: a hook that throws must not turn it into a
            // throw, which a caller would report as a lock or a failure while the wallets are gone (#3106).
            try {
                onErased()
            } catch (e: Exception) {
                // What the hook could not remove stays behind; the vault is erased either way.
            }
        }
        return recorded
    }

    private suspend fun rekeyLocked(session: VaultSession, newPassword: CharArray): CreateResult {
        try {
            val policy = PasswordPolicy.check(newPassword)
            if (policy is PolicyResult.Refused) return CreateResult.PolicyRejected(policy.reason)
            check(layout.exists()) { "There is no vault to rekey." }

            val header = verifiedHeaderOrThrow()
            finishPendingPromotion(session)
            val owed = owedBeforeChange(session)
            if (owedDrop == inPlaceDigest()) throw VaultException(DROP_OWED)
            val vaultKey = session.copyOfVaultKey()
            val role = VaultRole.real(session.side)
            try {
                val softKey = withContext(Dispatchers.Default) { deriveStoredKey(newPassword, header.salt, header.kdf, header.format) }
                try {
                    val contents = keyFileOf(header)
                    val real = realSlotOf(contents, vaultKey)
                    val decoy = 1 - real
                    // A new App Password that opens the decoy slot would open both vaults. It is refused as a weak one is.
                    if (openSoftLayer(softKey, contents, decoy) != null) {
                        return CreateResult.PolicyRejected(PolicyReason.WEAK_SCORE)
                    }
                    val realSlot = withHardwareAuth {
                        sealCheckedSlot(softKey, keystore(HARDWARE_FAILURE) { keys.hardwareKey() }, vaultKey, role, header.format)
                    }
                    commitKeyFile(listOf(realSlot, contents.slots[decoy]), header.format, onDigest = { carryOwedCleanup(vaultKey, owed, it) })
                    return CreateResult.Created
                } finally {
                    Arrays.fill(softKey, 0)
                }
            } finally {
                Arrays.fill(vaultKey, 0)
            }
        } finally {
            Arrays.fill(newPassword, '\u0000')
        }
    }

    private suspend fun setDuressLocked(
        session: VaultSession,
        duressPassword: CharArray,
        populate: (VaultSession) -> Unit,
        fillRecords: (VaultSession) -> Unit,
    ): DuressResult {
        try {
            val policy = PasswordPolicy.check(duressPassword)
            if (policy is PolicyResult.Refused) return DuressResult.PolicyRejected(policy.reason)
            check(layout.exists()) { "There is no vault to protect." }

            val header = verifiedHeaderOrThrow()
            finishPendingPromotion(session)
            val owed = owedBeforeChange(session)
            if (owedDrop == inPlaceDigest()) throw VaultException(DROP_OWED)
            val vaultKey = session.copyOfVaultKey()
            val decoyKey = ByteArray(KEY_BYTES).also { random.nextBytes(it) }
            try {
                val contents = keyFileOf(header)
                val own = realSlotOf(contents, vaultKey)
                val softKey = withContext(Dispatchers.Default) { deriveStoredKey(duressPassword, header.salt, header.kdf, header.format) }
                try {
                    // The Duress Password may not open the slot of the session that sets it: one password must never open both vaults.
                    if (openSoftLayer(softKey, contents, own) != null) return DuressResult.SameAsAppPassword
                    return installDecoy(vaultKey, session.side, decoyKey, softKey, contents, own, owed, populate, fillRecords)
                } finally {
                    Arrays.fill(softKey, 0)
                }
            } catch (e: VaultDeviceLockedException) {
                // Not [DuressResult.Failed]: a lock during the drop of a written decoy leaves its slot, as a killed process does.
                throw e
            } catch (e: VaultException) {
                return DuressResult.Failed
            } finally {
                Arrays.fill(vaultKey, 0)
                Arrays.fill(decoyKey, 0)
            }
        } finally {
            Arrays.fill(duressPassword, '\u0000')
        }
    }

    /**
     * Makes the new decoy with [populate], then commits its slot in place of the old one. The decoy sits on the side that the vault on
     * [side] does not use. Nothing is committed unless the decoy holds a wallet, and a failure deletes the new decoy's files and nothing
     * else. After a commit, the decoy's record files are claimed and reset, and [fillRecords] writes its records. Then the old decoy's
     * files are purged, since no password opens them any longer. [owed] is the cleanup that an earlier change left (see [owedBeforeChange]).
     */
    private suspend fun installDecoy(
        vaultKey: ByteArray,
        side: Int,
        decoyKey: ByteArray,
        softKey: ByteArray,
        contents: VaultKeyFile.Contents,
        real: Int,
        owed: OwedCleanup,
        populate: (VaultSession) -> Unit,
        fillRecords: (VaultSession) -> Unit,
    ): DuressResult {
        // The new decoy starts with unused slots that the real vault gives it, so no slot is ever in both unused lists, and a wallet that the
        // real vault makes meanwhile takes another one. Every slot the decoy may use (given or grown) is in a sealed setup journal first, and
        // so are the folders and pool files that were there before it. A kill before the commit therefore leaves the journal to turn the new folders back into
        // unused slots; the journal is sealed under the real vault key, so it never needs the old decoy's key and leaves an older live Decoy
        // Vault alone. A kill after it leaves the journal to remove the old decoy's folders and pool files.
        val decoySide = 1 - side
        val oldDigest = VaultKeyFile.digestOf(readVaultFile(layout.vaultKey))
        val candidates = linkedSetOf<String>()
        var newDigest: String? = null
        var dropDigest: String? = null
        var staleFolders = emptySet<String>()
        var stalePoolFiles = emptySet<String>()
        val realPad = WalletPad(layout, keys, vaultKey.copyOf(), side)
        // A slot that an owed cleanup names may be one of the new decoy's now, so the setup takes it over.
        fun saveJournal() = writeSetupJournal(
            vaultKey,
            SetupJournal(
                PendingSetup(oldDigest, newDigest, dropDigest, candidates.toSet(), staleFolders, stalePoolFiles),
                OwedCleanup(owed.decoyless, owed.removed, owed.folders - candidates, owed.poolFiles),
            ),
        )
        fun saveDropDigest(digest: String) {
            dropDigest = digest
            saveJournal()
        }
        var cleaned = true
        // The journal says that the drop is owed, and this process keeps it owed when the journal cannot be written.
        fun oweDrop() {
            cleaned = false
            owedDrop = newDigest
            bestEffort { saveDropDigest(dropDigest ?: checkNotNull(newDigest)) }
        }
        // [keepVault] when no record of the vault or of the decoy is half made: a drop that fails is then owed, and nothing is erased.
        fun drop(keepVault: Boolean): DuressResult = dropDecoyAfterFailedClaim(
            vaultKey, side, contents.slots[real], contents.format, ::saveDropDigest, if (keepVault) ::oweDrop else null,
        ) { cleaned = it && !owed.removed }
        // After a drop that is owed, or a committed setup or drop whose cleanup did not succeed, the journal and marker stay, so the next unlock
        // runs it again. So does the photo step of an owed removal after a drop.
        fun clearSetup() {
            if (cleaned) clearSetupState(vaultKey, oldDigest, OwedCleanup())
        }
        fun abandon() {
            discard(decoyKey, decoySide, realPad)
            // A new slot whose making failed is in no unused list yet.
            releaseFolders(vaultKey, side, candidates)
            clearSetupState(vaultKey, oldDigest, owed)
        }
        try {
            val decoyPad = WalletPad(layout, keys, decoyKey, decoySide, growSlots = { count ->
                val added = List(count) { UUID.randomUUID().toString() }.toCollection(linkedSetOf())
                candidates += added
                // Record the slots before they exist.
                saveJournal()
                added.forEach { id -> WalletFolder.makeUnused(layout.walletDir(id), keys) }
                added
            })
            try {
                stalePoolFiles = poolFilesNotOwned(vaultKey)
                realPad.lend(decoyPad, WALLET_SLOT_STEP) { given ->
                    candidates += given
                    staleFolders = layout.wallets.list().orEmpty().toSet() - realPad.freeSlots()
                    saveJournal()
                }
                writeSetupMarker(oldDigest)
            } catch (e: Exception) {
                try {
                    abandon()
                } catch (failure: Exception) {
                    // The journal stays, and the next unlock gives the slots back.
                    e.addSuppressed(failure)
                }
                if (e is VaultException) throw e
                throw VaultException("The Duress setup could not be recorded.", e)
            }
            val decoy = VaultSession(layout, keys, decoyKey.copyOf(), side = decoySide, pad = decoyPad)
            try {
                populate(decoy)
                if (decoy.listWallets().isEmpty()) {
                    abandon()
                    return DuressResult.DecoyEmpty
                }
            } catch (e: VaultDeviceLockedException) {
                // A lock is no failed setup: the caller leaves as for any lock (#3820).
                abandon()
                throw e
            } catch (e: Exception) {
                abandon()
                return DuressResult.Failed
            } finally {
                decoy.close()
            }

            val committed = try {
                val decoySlot = withHardwareAuth {
                    sealCheckedSlot(softKey, keystore(HARDWARE_FAILURE) { keys.hardwareKey() }, decoyKey, VaultRole.decoy(decoySide), contents.format)
                }
                commitKeyFile(listOf(contents.slots[real], decoySlot), contents.format, onDigest = { digest ->
                    newDigest = digest
                    saveJournal()
                })
                true
            } catch (e: VaultDeviceLockedException) {
                abandon()
                throw e
            } catch (e: VaultAuthRequiredException) {
                // Only the seal and its check ask for a device authentication, and they run before the commit, so no slot was written (#4341).
                abandon()
                return DuressResult.Declined
            } catch (e: VaultException) {
                false
            } catch (e: IOException) {
                false
            }
            if (!committed) {
                abandon()
                return DuressResult.Failed
            }
            duressSetupCommittedForTesting?.invoke()
            // The new decoy is committed. Its slots left the real vault's unused list when they were given. One that a lost write put back goes
            // again before anything reads the list, or its live wallet would be taken for an unused slot. The unused ones go back below.
            try {
                realPad.removeFree(candidates)
            } catch (e: Exception) {
                // Leave the journal and marker so the next unlock finishes this; drop the committed decoy. No record file was touched yet.
                val dropped = drop(keepVault = true)
                duressSetupDroppedForTesting?.invoke()
                clearSetup()
                return dropped
            }
            // The decoy takes the spare record files over only now, so a try that fails touches no record file of the old decoy, and writing a
            // record never adds one. They start with no value under its key, except a record of [VaultRecordNames.KEPT_WHEN_UNREADABLE], which keeps the
            // spare's random bytes until [fillRecords] writes it. No unlock can repeat this (it holds one key, and the spares are
            // told by the real key), so a decoy that lacks a record file is not kept: its slot goes, and the setup fails. The decoy's records are
            // written only after the reset, which would clear them; a decoy whose records cannot be written is not kept either.
            var setupFails = false
            var recordsFilled = false
            try {
                try {
                    claimSpareRecords(vaultKey, decoyKey)
                    resetDecoyRecords(decoyKey)
                    val filling = VaultSession(layout, keys, decoyKey.copyOf(), side = decoySide)
                    try {
                        fillRecords(filling)
                    } finally {
                        filling.close()
                    }
                    recordsFilled = true
                } catch (e: VaultDeviceLockedException) {
                    // The catch below drops the decoy and passes the lock on (#3820).
                    throw e
                } catch (e: Exception) {
                    val dropped = drop(keepVault = false)
                    duressSetupDroppedForTesting?.invoke()
                    clearSetup()
                    return dropped
                }
                // The decoy is whole unless its photo key, photo mark or photo copies cannot be made (see below). A purge that fails never drops it:
                // the journal stays, and the next unlock removes the old decoy's files.
                try {
                    // The slots that the decoy did not use go back to the real vault, so none is free in both lists and the real vault keeps its
                    // spares. Without that the purge would list them for the real vault too, so it does not run then.
                    withPadOf(decoyKey, decoySide) { spare -> withPadOf(vaultKey, side) { spare.lend(it, Int.MAX_VALUE) } }
                    purgeUnowned(listOf(vaultKey, decoyKey), side)
                } catch (e: Exception) {
                    cleaned = false
                }
                bestEffort {
                    // The old decoy's photos go too, and the new decoy side holds a twin of each photo. The decoy's own photo key is made now, not
                    // at its first unlock, which is the promotion: a cover photo saved from here on is then readable by the decoy after it.
                    // Without that key the decoy could never open its photos, so the setup fails without one.
                    val decoySession = VaultSession(layout, keys, decoyKey.copyOf(), side = decoySide)
                    val photoKey: ByteArray? = try {
                        decoySession.ensurePhotoKeyRecord()
                    } catch (e: IOException) {
                        null
                    } catch (e: GeneralSecurityException) {
                        null
                    } catch (e: VaultException) {
                        null
                    } finally {
                        decoySession.close()
                    }
                    // The photos taken so far are sealed on the decoy side to a key nobody holds. They are sealed again to the decoy's key from
                    // the real side's copy, which the real photo key opens now, while this session is the real vault's.
                    val realSession = VaultSession(layout, keys, vaultKey.copyOf(), side = side)
                    // The copies are only in the sealer's queue, which a kill empties. The real vault holds a mark first, which the last copy clears
                    // and the next unlock finds (see [resumePhotoCopies]). Without a mark the setup waits for the copies, as it would for a file it
                    // must not lose. The mark of an earlier Duress Password must not outlive this decoy, so when the new mark is not written, that
                    // one is cleared first, and when it cannot be cleared the setup fails. A real photo key that cannot be read, whatever the
                    // failure, fails the setup too: the copies could not be made. The mark step runs after the read for every outcome of it.
                    var marked = false
                    // The copy of the real photo key is zeroed on every exit of this step, whatever it throws, unless [dropSidePhotos] has taken it over.
                    var realPhotoKey: ByteArray? = null
                    try {
                        try {
                            realPhotoKey = try {
                                realSession.photoPrivateKey()?.tracked()
                            } catch (e: Exception) {
                                setupFails = true
                                null
                            }
                            marked = realPhotoKey != null && photoKey != null && setPhotoCopiesMark(realSession, photoKey)
                            if (!marked && hasPhotoCopiesMark(realSession) && !setPhotoCopiesMark(realSession, null)) setupFails = true
                        } finally {
                            realSession.close()
                        }
                        // No copy is queued when the setup fails: the decoy is dropped below.
                        if (photoKey == null || setupFails) {
                            setupFails = true
                            return@bestEffort
                        }
                        val copyKey = realPhotoKey
                        realPhotoKey = null
                        try {
                            dropSidePhotos(layout, decoySide, keys, photoKey, copyKey, if (marked) clearMarkAfter(vaultKey.copyOf().tracked(), side, photoKey) else { _ -> })
                        } catch (e: RejectedExecutionException) {
                            // The sealer refused the run, so no copy is made now, and the keys are zeroed. With a mark, the next unlock of the real vault
                            // makes the copies, so the decoy is kept. Without one, nothing would ever make them, so the setup fails.
                            if (!marked) setupFails = true
                        }
                        if (copyKey != null && !marked) while (photoCopiesRunning.get() > 0) PhotoStore.whileNoSaveRuns {}
                    } finally {
                        realPhotoKey?.fill(0)
                    }
                }
            } catch (e: Throwable) {
                // A setup that ends with an exception (an Error included, which the claim's catch lets through) must not keep the decoy it
                // committed: the Duress Password then opens nothing new. The exception still reaches the caller, unless the drop erased the
                // vault: then the erase is the outcome, since the exception would read as a lock or a failure while the wallets are gone.
                val dropped = try {
                    drop(keepVault = recordsFilled)
                } catch (failure: Throwable) {
                    e.addSuppressed(failure)
                    null
                }
                duressSetupDroppedForTesting?.invoke()
                clearSetup()
                if (dropped == DuressResult.Erased) return DuressResult.Erased
                throw e
            }
            if (setupFails) {
                val dropped = drop(keepVault = true)
                duressSetupDroppedForTesting?.invoke()
                clearSetup()
                return dropped
            }
            clearSetup()
            duressUnfinished = false
            return DuressResult.Enabled
        } finally {
            realPad.close()
        }
    }

    /**
     * Sets the photo copies mark of the real vault to [decoyPublicKey], or clears it for null (see [VaultSession.setPhotoCopiesPending]).
     * False when the record cannot be written.
     */
    private fun setPhotoCopiesMark(session: VaultSession, decoyPublicKey: ByteArray?): Boolean = try {
        session.setPhotoCopiesPending(decoyPublicKey)
        true
    } catch (e: IOException) {
        false
    } catch (e: GeneralSecurityException) {
        false
    } catch (e: VaultException) {
        false
    }

    /** Whether the real vault holds a photo copies mark. True when the mark cannot be read, so the caller clears it or fails. */
    private fun hasPhotoCopiesMark(session: VaultSession): Boolean = try {
        session.photoCopiesPending()?.also { it.fill(0) } != null
    } catch (e: Exception) {
        true
    }

    /**
     * Undoes a committed decoy whose record files, photo key, photo mark or photo copies could not be made or cleared: the decoy slot
     * becomes random bytes, in a key file of vault [format], and the files that no key owns turn back into spares. The result is [DuressResult.Failed].
     *
     * When the slot cannot be replaced and [onOwed] is given, the vault is kept: [onOwed] records the drop as owed, the result is
     * [DuressResult.Failed], and the next unlock runs the drop again (see [finishOwedDrop]). Without [onOwed] the decoy's records are half
     * made and cannot be verified, so the vault is erased (see [eraseLocked]) instead of kept, and the result is [DuressResult.Erased] once
     * the erase is recorded ([DuressResult.Failed] while it is only owed).
     *
     * [onCleaned] gets false when a locked device refuses the drop. Once the drop is committed it gets false too, and then the result of the
     * cleanup that follows (see [cleanUpDroppedDecoy]), so a cleanup that throws counts as not done.
     */
    private fun dropDecoyAfterFailedClaim(
        vaultKey: ByteArray,
        side: Int,
        realSlot: ByteArray,
        format: Byte,
        onDigest: (String) -> Unit,
        onOwed: (() -> Unit)?,
        onCleaned: (Boolean) -> Unit,
    ): DuressResult {
        try {
            commitKeyFile(listOf(realSlot, VaultKeyFile.randomSlot(random)), format, onDigest = onDigest)
        } catch (e: VaultDeviceLockedException) {
            onCleaned(false)
            onOwed?.invoke()
            duressUnfinished = true
            throw e
        } catch (e: Exception) {
            if (onOwed == null) return if (eraseLocked()) DuressResult.Erased else DuressResult.Failed
            onOwed()
            duressUnfinished = true
            return DuressResult.Failed
        }
        duressUnfinished = false
        onCleaned(false)
        duressDropCommittedForTesting?.invoke()
        onCleaned(cleanUpDroppedDecoy(vaultKey, side))
        return DuressResult.Failed
    }

    /**
     * Cleans up after a committed drop of a decoy, at the drop or at the next unlock (see [recoverDuressSetupLocked]). Safe to run again.
     * Returns false when files that no key owns could not be turned back into spares.
     *
     * No slot opens the decoy's key any longer, so the photo copies mark of the real vault is cleared too: the next unlock would otherwise
     * make copies for that key. A clear that fails is tried once more with a fresh session. One that fails again leaves the vault as it
     * is: the next unlock makes one round of copies for the dead key, and that round clears the mark (see [resumePhotoCopies]).
     */
    private fun cleanUpDroppedDecoy(vaultKey: ByteArray, side: Int): Boolean {
        if (!clearPhotoCopiesMark(vaultKey, side)) clearPhotoCopiesMark(vaultKey, side)
        return try {
            purgeUnowned(listOf(vaultKey), side)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Clears the photo copies mark of the real vault of [vaultKey] in a session of its own. True when no mark is left. */
    private fun clearPhotoCopiesMark(vaultKey: ByteArray, side: Int): Boolean = try {
        val session = VaultSession(layout, keys, vaultKey.copyOf(), side = side)
        try {
            !hasPhotoCopiesMark(session) || setPhotoCopiesMark(session, null)
        } finally {
            session.close()
        }
    } catch (e: Exception) {
        false
    }

    private suspend fun removeDuressLocked(session: VaultSession) {
        check(layout.exists()) { "There is no vault to change." }
        finishPendingPromotion(session)
        // A drop that is still owed is no obstacle: the removal replaces the same slot.
        val owed = owedBeforeChange(session)
        val vaultKey = session.copyOfVaultKey()
        try {
            val keyFile = layout.vaultKey.readBytes()
            val oldDigest = VaultKeyFile.digestOf(keyFile)
            val pendingRemoval = removalMarkerMatches(oldDigest)
            // The marker is about to name the new file, so the journal keeps the earlier removal until that file is in place.
            if (pendingRemoval) carryOwedCleanup(vaultKey, owed, oldDigest)
            val contents = VaultKeyFile.decode(keyFile, readsLumio110)
            val real = realSlotOf(contents, vaultKey)
            // The decoy slot becomes random bytes first, so the Duress Password opens nothing from this write on. The cleanup marker names
            // the new file before anything changes, so a kill after the commit resumes the purge and the dropped photo folder at the next
            // unlock; a failure before the commit clears the marker it wrote and keeps any earlier removal obligation.
            var digest: String? = null
            try {
                commitKeyFile(listOf(contents.slots[real], VaultKeyFile.randomSlot(random)), contents.format, onDigest = { newDigest ->
                    writeRemovalMarker(newDigest)
                    digest = newDigest
                })
            } catch (e: Exception) {
                val written = digest
                bestEffort {
                    when {
                        pendingRemoval -> writeRemovalMarker(oldDigest)
                        written != null && removalMarkerMatches(written) -> overwriteRemovalMarker()
                    }
                }
                if (e is IOException) throw VaultException("The vault key file could not be changed.", e)
                throw e
            }
            duressUnfinished = false
            duressRemovalCommittedForTesting?.invoke()
            // The marker's cleanup removes everything that the real vault does not own, so it covers what the journal names.
            bestEffort { setupJournalFile().delete() }
            finishDuressRemovalCleanupLocked(session, vaultKey, checkNotNull(digest))
        } finally {
            Arrays.fill(vaultKey, 0)
        }
    }

    /**
     * The Argon2id parameters a vault created on this device stores, calibrated once: [kdfOverride] when a test sets one, else the saved
     * device [KdfCalibration] record, else a calibration by [KdfCalibration] on [argon2] alone that is saved for later processes. A no-vault
     * try and [create] both use the saved parameters, so before setup a placeholder stretch has the size of a vault's wrong try and neither
     * recalibrates with the load at the moment of the try.
     */
    private val placeholderKdfParams: KdfParams by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        kdfOverride ?: KdfCalibration.readRecord(layout.calibrationFile) ?: KdfCalibration.calibrate { params ->
            val probe = CALIBRATION_PASSWORD.toCharArray()
            val salt = ByteArray(VaultHeader.SALT_BYTES).also { random.nextBytes(it) }
            val started = System.nanoTime()
            val out = argon2(probe, salt, params)
            val elapsedMs = (System.nanoTime() - started) / 1_000_000L
            Arrays.fill(probe, '\u0000')
            Arrays.fill(out, 0)
            elapsedMs
        }.also { params ->
            bestEffort { KdfCalibration.writeRecord(layout.calibrationFile, params) }
        }
    }

    /**
     * True when the no-vault placeholder parameters are fixed without a calibration: a test override. Otherwise the gate warms them off
     * the main thread, loading the saved device record or calibrating once.
     */
    fun hasNoVaultCalibration(): Boolean = kdfOverride != null

    /**
     * Calibrates [placeholderKdfParams] while no vault exists, including a partial vault state, and saves the device calibration, so the
     * first gallery try with no vault does not carry calibration and [create] uses the same parameters. Does nothing when a vault exists
     * and counts nothing.
     */
    suspend fun warmNoVaultStretchKdf() = withContext(Dispatchers.Default) {
        if (!layout.exists()) placeholderKdfParams
    }

    /**
     * One placeholder Argon2id stretch for a gallery try with no vault: [argon2] on a fixed input that is not secret, with the saved
     * device parameters [create] uses on this device. The result is discarded. The first call without a saved calibration calibrates and
     * saves the device record; otherwise it reads nothing of a vault, counts or erases nothing, and stretches no password.
     */
    suspend fun spendNoVaultStretch() = withContext(Dispatchers.Default) {
        val params = placeholderKdfParams
        val input = NO_VAULT_STRETCH_INPUT.toCharArray()
        try {
            Arrays.fill(argon2(input, ByteArray(VaultHeader.SALT_BYTES), params), 0)
        } finally {
            input.fill('\u0000')
        }
    }

    /**
     * [spendKdfTime], then the uses of the device check key, then the refusal. A try that is checked runs one [hardwareStep] after
     * its stretch, so a refused try calls a hardware-backed key there as often, with no prompt (see [useDeviceCheckKeyQuietly]). A slot
     * key that is gone for good leaves a vault no password opens, so that is erased instead.
     */
    private suspend fun refusedAfterSpendingKdfTime(refused: FailureCheck.Refused): Checked = try {
        spendKdfTime(refused)
        useDeviceCheckKeyQuietly()
        Checked.Refused
    } catch (e: VaultKeyInvalidatedException) {
        erasedCheck()
    }

    /**
     * The one stretch of a refused try, through [unlockSoftKey] on its fixed input, which is not secret. The result is discarded. Runs on
     * [Dispatchers.Default].
     */
    private suspend fun spendKdfTime(refused: FailureCheck.Refused) {
        val out = withContext(Dispatchers.Default) { unlockSoftKey(refused) }
        Arrays.fill(out, 0)
    }

    /**
     * The hardware-wrapped blob of slot [index] if [softKey] opens its software layer, or null. The attempt costs the same
     * whether or not it succeeds, and it never reports which slot a password is for.
     */
    private fun openSoftLayer(softKey: ByteArray, contents: VaultKeyFile.Contents, index: Int): ByteArray? = try {
        Aead.open(softKey, VaultKeyFile.softwareAad(contents.format), contents.sealedOf(index))
    } catch (e: AEADBadTagException) {
        null
    }

    /**
     * The Vault Key and role inside a hardware-wrapped blob of vault [format], or null when the blob does not open or holds no key and role. The
     * caller zeroes the key.
     */
    private fun unwrapOpened(hardwareKey: SecretKey, hardwareWrapped: ByteArray, format: Byte): Pair<ByteArray, Byte>? {
        // A hardware layer that does not authenticate under a software layer that did holds no vault key: the vault is erased.
        val plain = keystore(HARDWARE_FAILURE) {
            try {
                Aead.openWithKeystore(hardwareKey, VaultKeyFile.hardwareAad(format), hardwareWrapped)
            } catch (e: AEADBadTagException) {
                return null
            }
        }
        try {
            if (plain.size != KEY_BYTES + 1) return null
            val role = plain[KEY_BYTES]
            if (!VaultRole.isValid(role)) return null
            return plain.copyOf(KEY_BYTES) to role
        } finally {
            Arrays.fill(plain, 0)
        }
    }

    /**
     * True when [slot], of vault [format], opens under [softKey] and the hardware key to exactly [vaultKey] followed by [role]. The two are
     * compared in place, so no copy of the Vault Key is made that this function could not zero. A Keystore refusal is thrown as for any
     * other use of the hardware key, so a missing device authentication is a [VaultAuthRequiredException] and never a slot that is wrong.
     */
    internal fun unwrapsTo(
        softKey: ByteArray,
        hardwareKey: SecretKey,
        slot: ByteArray,
        vaultKey: ByteArray,
        role: Byte,
        format: Byte = VAULT_FORMAT_VERSION,
    ): Boolean {
        val plain = keystore(HARDWARE_FAILURE) {
            try {
                val hardwareWrapped = Aead.open(softKey, VaultKeyFile.softwareAad(format), VaultKeyFile.sealedPartOf(slot))
                Aead.openWithKeystore(hardwareKey, VaultKeyFile.hardwareAad(format), hardwareWrapped)
            } catch (e: AEADBadTagException) {
                return false
            }
        }
        try {
            var difference = plain.size xor (vaultKey.size + 1)
            for (i in vaultKey.indices) difference = difference or (plain.getOrElse(i) { 0 }.toInt() xor vaultKey[i].toInt())
            difference = difference or (plain.getOrElse(vaultKey.size) { 0 }.toInt() xor role.toInt())
            return difference == 0
        } finally {
            Arrays.fill(plain, 0)
        }
    }

    /** The slot of vault [format] for [role]: [vaultKey] and the role, sealed under both layers, in a slot that names the vault. */
    private fun sealSlot(softKey: ByteArray, hardwareKey: SecretKey, vaultKey: ByteArray, role: Byte, format: Byte): ByteArray {
        val plain = vaultKey + role
        try {
            val hardwareWrapped = keystore(HARDWARE_FAILURE) {
                Aead.sealWithKeystore(hardwareKey, VaultKeyFile.hardwareAad(format), plain)
            }
            return VaultKeyFile.slotOf(vaultKey, Aead.seal(softKey, VaultKeyFile.softwareAad(format), hardwareWrapped), random)
        } finally {
            Arrays.fill(plain, 0)
        }
    }

    /**
     * [sealSlot], and the check that the new slot opens to what was sealed ([unwrapsTo]). Both use the hardware key, so a caller runs this in
     * one [withHardwareAuth], before it writes anything: the write itself then needs no hardware key and no device authentication.
     */
    private fun sealCheckedSlot(softKey: ByteArray, hardwareKey: SecretKey, vaultKey: ByteArray, role: Byte, format: Byte): ByteArray {
        val slot = sealSlot(softKey, hardwareKey, vaultKey, role, format)
        if (!unwrapsTo(softKey, hardwareKey, slot, vaultKey, role, format)) throw VaultException("The new vault key slot did not verify.")
        return slot
    }

    /**
     * Writes [slots] as the new `unlock.bin` of vault [format], after reading it back. The file is committed only if every slot in [slots] is in it
     * byte for byte. Otherwise the temp file is removed and nothing changes. [onDigest] gets the digest of the verified
     * new file before anything is replaced, and a failure in it stops the change. A [promotion] retires the old file by overwriting it in place
     * before the new one replaces it (see [rollForwardKeyFile]): from the moment the state names the new file the change only goes forward, and a
     * step that fails then throws [PromotionUnfinishedException], with the temp file kept for [recoverPromotionLocked].
     */
    private fun commitKeyFile(
        slots: List<ByteArray>,
        format: Byte,
        onDigest: (String) -> Unit = {},
        promotion: Boolean = false,
    ) {
        // The file in place must be the one last written. An older copy put back while the vault is open would have its other slot carried
        // into the new file, and the swap recorded as the owner's. The change is refused, and the next unlock erases the vault.
        val store = failureStore()
        val previous = store.load(clock)
        if (VaultKeyFile.digestOf(readVaultFile(layout.vaultKey)) != previous.keyFileDigest) {
            throw VaultException("The vault key file is not the one last written, so the vault was not changed.")
        }
        val temp = writeTemp(layout.vaultKey, VaultKeyFile.encode(slots, random, format))
        var digest = ""
        val intact = try {
            val bytes = temp.readBytes()
            val contents = VaultKeyFile.decode(bytes, readsLumio110)
            digest = VaultKeyFile.digestOf(bytes)
            contents.format == format && slots.all { wanted -> contents.slots.any { it.contentEquals(wanted) } }
        } catch (e: VaultException) {
            false
        } catch (e: IOException) {
            false
        }
        if (!intact) {
            temp.delete()
            throw VaultException("The new vault key file did not verify, so the vault was not changed.")
        }
        try {
            onDigest(digest)
        } catch (e: Exception) {
            // Whatever the failure, the new file was never put in place, so no temp copy of it stays behind.
            temp.delete()
            if (e is IOException) throw VaultException("The new vault key file could not be announced, so the vault was not changed.", e)
            throw e
        }
        // The failure state names the new file before the file replaces the old one, so an older copy put back later does not match. A
        // failed save or replace names the old file again, as far as it can: a save that wrote one copy leaves the new name behind. A crash
        // between the two leaves them apart, and the next unlock erases the vault.
        val nameOldFileAgain = { bestEffort { store.recordKeyFile(store.load(clock), previous.keyFileDigest, clock) } }
        try {
            store.recordKeyFile(previous, digest, clock)
        } catch (e: VaultDeviceLockedException) {
            // Passed on as it is: wrapped, it would read as a failed change, and a failed drop of a decoy erases (#3812).
            temp.delete()
            nameOldFileAgain()
            throw e
        } catch (e: VaultException) {
            temp.delete()
            nameOldFileAgain()
            throw VaultException("The new vault key file could not be recorded, so the vault was not changed.", e)
        } catch (e: IOException) {
            temp.delete()
            nameOldFileAgain()
            throw VaultException("The new vault key file could not be recorded, so the vault was not changed.", e)
        }
        if (promotion) {
            try {
                rollForwardKeyFile(temp)
            } catch (e: IOException) {
                throw PromotionUnfinishedException(e)
            }
            return
        }
        try {
            commitTemp(temp, layout.vaultKey)
        } catch (e: Exception) {
            nameOldFileAgain()
            throw e
        }
        // The failure state names the new file already, so a power cut must not lose the rename. The file is in place, so a failed sync
        // neither fails the change nor names the old file again.
        bestEffort { syncDirectory(layout.root) }
    }

    /**
     * Puts the new `unlock.bin` in [temp] in place of the old one, once the failure state and the marker name it. The old file is overwritten
     * first, in place and for its full length, and then the rename replaces it, so there is no moment at which the old bytes are unreachable
     * but not overwritten. A crash anywhere in here is finished by [recoverPromotionLocked], which calls this again, so every step is safe to
     * repeat.
     *
     * An overwrite that fails, with any exception, does not stop the replace: the state names the new file already and the old file may be
     * half written, so the only vault that can still be opened is the promoted one. A failed overwrite is a failing disk, and the replace is
     * what makes the old vault key unrecoverable by this app. A failed replace throws [IOException], with [temp] kept.
     *
     * The folder is synced first, and a failure of that sync stops the roll forward before anything is overwritten: the failure state was
     * saved without a folder sync (see [FailureStore]), so a power cut could leave the old state beside the overwritten file, which the next
     * unlock would erase the promoted vault for. The sync throws [IOException], and the next unlock does the roll forward again.
     */
    private fun rollForwardKeyFile(temp: File) {
        syncPromotionFolder(layout.root)
        overwriteBestEffort(layout.vaultKey, overwriteKeyFile)
        Files.move(temp.toPath(), layout.vaultKey.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        bestEffort { syncDirectory(layout.root) }
    }

    /**
     * Finishes or undoes a promotion commit that a crash cut short, before `unlock.bin` is read or any stray file is removed. The marker
     * names the new `unlock.bin` ([stateDigest] is the digest that the failure state names). With a marker and another file in place:
     *  - the state names the new file and a temp file holds it: the crash came after the state was recorded, so the commit rolls forward
     *    ([rollForwardKeyFile]), and the vault is the promoted one;
     *  - the state names the file in place: the crash came before the state was recorded, nothing was overwritten, and the marker and the
     *    temp file go, so the vault is the old one;
     *  - anything else (the state names the new file and no temp file holds it, or it names a third file) is unverifiable, and the check
     *    that follows erases the vault, as for any unverifiable file.
     * A crash cannot make the first half of the last case: the temp file is synced, then the marker and the directory are synced, then
     * the state is recorded, and only then is anything overwritten or renamed. So a state that names the new file always has a durable
     * temp file behind it, until the rename that is the last step.
     *
     * @throws VaultException when the roll forward fails: the next unlock tries again, and nothing is erased meanwhile.
     */
    private fun recoverPromotionLocked(stateDigest: String) {
        // Only a temp file is left to finish or undo. Without one the marker is not read, so a password check makes no Keystore call.
        val temps = keyFileTemps()
        if (temps.isEmpty()) return
        val inPlace = inPlaceDigest()
        if (markerState(inPlace) != PromotionMarker.NONE) return
        // The marker holds no digest, so the temp file it names is the one whose digest the marker marks as pending.
        val (temp, named) = temps.asSequence()
            .mapNotNull { file ->
                try {
                    file to VaultKeyFile.digestOf(file.readBytes())
                } catch (e: IOException) {
                    null
                }
            }
            .firstOrNull { (_, digest) -> markerState(digest) != PromotionMarker.NONE }
            ?: return
        if (stateDigest == named) {
            try {
                rollForwardKeyFile(temp)
            } catch (e: IOException) {
                throw VaultException("The promotion could not be finished yet.", e)
            }
        } else if (stateDigest == inPlace) {
            dropPromotionMarker()
            temp.delete()
        }
    }

    /**
     * Shreds the temp files that a kill left beside the atomic files of the vault's root (`<name>.<random>.tmp`, see [AtomicFile]): after
     * the recovery above and under the vault lock, so no write of these files is half way (`spare.bin` is not swept: an open session writes it under the wallet pad's own lock, not this one, so the sweep could shred a live write). An `unlock.bin` temp that the marker still names is kept; it
     * holds a complete sealed key file. Only `.tmp` files of the known names go, never the files themselves. A failure is left to the next unlock.
     */
    private fun sweepRootTempsLocked() = bestEffort {
        val targets = listOf(
            layout.vaultKey, layout.header, layout.promotionMarker, layout.setupMarker, layout.removalMarker, layout.wipeMarker,
            setupJournalFile(), File(layout.root, FailureStore.PRIMARY_FILE_NAME), File(layout.root, FailureStore.BACKUP_FILE_NAME),
        )
        val files = layout.root.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".tmp") }
        files.filter { file -> targets.any { file.name.startsWith("${it.name}.") } }
            .filterNot { file -> file.name.startsWith("${layout.vaultKey.name}.") && markerState(VaultKeyFile.digestOf(readVaultFile(file))) != PromotionMarker.NONE }
            .forEachThenRethrow(::shredPhotoFile)
    }

    /**
     * Shreds the temp files (`<name>.<random>.tmp`, see [AtomicFile]) that a kill left in the wallet folders (the layout's file names only),
     * the Review Pool, the records folder (under its folder lock) and the wallet pad's `spare.bin` (under the pad's own lock). Runs on unlock
     * under the vault lock, before the session is handed out, so no write of this vault is half way. Only `.tmp` files go. A failure is left
     * to the next unlock. The temps of the photo key files go with [repairPhotoFolders] (#4304, #4305, #4306).
     */
    internal fun sweepStoreTempsLocked(session: VaultSession) {
        val layoutNames = WalletFolder.NAMES.map { WalletFolder.fileNameOf(it) } + WalletFolder.KEY_FILE_NAME
        fun File.temps(match: (String) -> Boolean = { true }) = listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".tmp") && match(it.name) }
        try {
            // Listed and shredded while no atomic write is half way: an open session (a password check opens a second one) may be writing.
            whileNoAtomicWrite {
                val strays = layout.wallets.listFiles().orEmpty().filter { it.isDirectory }.flatMap { dir -> dir.temps { n -> layoutNames.any { n.startsWith("$it.") } } } +
                    layout.reviewPool.temps()
                strays.forEachThenRethrow(::shredPhotoFile)
            }
        } finally {
            try {
                VaultRecordNames.underFolderLock { whileNoAtomicWrite { layout.vaultRecords.temps().forEachThenRethrow(::shredPhotoFile) } }
            } finally {
                session.sweepPadTemps(::shredPhotoFile)
            }
        }
    }

    /** The temp files that a commit of `unlock.bin` leaves beside it until its rename. */
    private fun keyFileTemps(): List<File> {
        val prefix = "${layout.vaultKey.name}."
        return layout.root.listFiles().orEmpty().filter { file -> file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".tmp") }
    }

    /**
     * The software key of a slot of vault [format]: `K_sw = HKDF-SHA256(Argon2id(password, salt) || HMAC(slot key, Argon2id(password, salt)),
     * info = slotInfo(format))`.
     * The HMAC runs in the device's Keystore on the stretched password, so each guess needs the full Argon2 work and this device. The call
     * blocks, so a caller runs it on [Dispatchers.Default]. The caller zeroes the result. An unlock does not call it: it stretches through
     * [unlockSoftKey], which takes the [FailureChecked] token.
     */
    private fun deriveSoftKey(password: CharArray, salt: ByteArray, kdf: KdfParams, format: Byte): ByteArray {
        val stretched = argon2(password, salt, kdf)
        try {
            val bound = keystore(HARDWARE_FAILURE) { keys.slotMac(stretched) }
            val ikm = stretched + bound
            try {
                return hkdfSha256(ikm, salt = null, info = slotInfo(format), length = KEY_BYTES)
            } finally {
                Arrays.fill(bound, 0)
                Arrays.fill(ikm, 0)
            }
        } finally {
            Arrays.fill(stretched, 0)
        }
    }

    /**
     * The stretch of an unlock: the NFC form of [password], under the header that [token] verified. It takes the [FailureChecked] token, which only
     * [checkFailureStateLocked] makes after the count is saved, so an unlock cannot stretch a password before the check. Runs like [deriveSoftKey].
     */
    private fun unlockSoftKey(token: FailureChecked, password: CharArray): ByteArray {
        val nfc = PasswordForm.nfcOrNull(password)
        try {
            return deriveSoftKey(nfc ?: password, token.header.salt, token.header.kdf, token.header.format)
        } finally {
            nfc?.fill('\u0000')
        }
    }

    /**
     * The stretch of a refused try: [CALIBRATION_PASSWORD], a fixed input that is not secret, under the header that [refused] verified. It spends
     * the time of a real attempt and never stretches a password. Only [checkFailureStateLocked] makes a [FailureCheck.Refused], so the spend comes
     * after the erase decisions. Runs like [deriveSoftKey].
     */
    private fun unlockSoftKey(refused: FailureCheck.Refused): ByteArray {
        val fixedInput = CALIBRATION_PASSWORD.toCharArray()
        try {
            return deriveSoftKey(fixedInput, refused.header.salt, refused.header.kdf, refused.header.format)
        } finally {
            Arrays.fill(fixedInput, '\u0000')
        }
    }

    /** [deriveSoftKey] of the NFC form of [password], the form every new or changed password is stored from. */
    private fun deriveStoredKey(password: CharArray, salt: ByteArray, kdf: KdfParams, format: Byte): ByteArray {
        val nfc = PasswordForm.nfcOrNull(password)
        try {
            return deriveSoftKey(nfc ?: password, salt, kdf, format)
        } finally {
            nfc?.fill('\u0000')
        }
    }

    /** The index of the slot that holds the real vault. A file that names no slot for [vaultKey] is damaged. */
    private fun realSlotOf(contents: VaultKeyFile.Contents, vaultKey: ByteArray): Int {
        val index = VaultKeyFile.ownerIndex(contents, vaultKey)
        if (index < 0) throw VaultException("The vault key file does not hold this vault's key.")
        return index
    }

    /**
     * Deletes the wallets and vault records that [key] owns. This drops a decoy that was being set up on [decoySide]. Its pool files are
     * overwritten, and its folders go to [pad] as unused slots, which keeps the folder count. The record files stay as spares, so that folder's file count never
     * changes (see [VaultRecordNames]).
     */
    private fun discard(key: ByteArray, decoySide: Int, pad: WalletPad) {
        // The slots that were lent and not used go back too, or the real vault's next wallet would grow the store.
        withPadOf(key, decoySide) { it.lend(pad, Int.MAX_VALUE) }
        val owned = layout.wallets.list()?.filter { ownsWallet(keys, layout, key, it) }.orEmpty()
        // A file or a step that fails stops none of the others: the first failure is rethrown at the end (#2956).
        listOf<() -> Unit>(
            { ReviewPool(layout.reviewPool, key).use { pool -> pool.ownedNames().toList().forEachThenRethrow { overwriteInPlace(File(layout.reviewPool, it)) } } },
            { pad.release(owned) },
            { pad.trim() },
            { retireRecordFiles(VaultRecordNames.KNOWN.map { File(layout.vaultRecords, VaultRecordNames.fileName(key, it)) }.filter { it.isFile }) },
        ).forEachThenRethrow { it() }
    }

    /**
     * Gives the folder of vault records its fixed set of files: one for each known name of the real vault, and as many spares under
     * random names, in the same size class as the name's record (see [VaultRecordNames]). A Decoy Vault takes the spares over (see
     * [claimSpareRecords]), so it never adds a file. No name is computable without a key, and every file is sealed or random bytes.
     */
    private fun writeRecordPlaceholders(vaultKey: ByteArray) {
        layout.vaultRecords.mkdirs()
        VaultRecordNames.underFolderLock {
            VaultRecordNames.KNOWN.forEach { name ->
                writeAtomically(File(layout.vaultRecords, VaultRecordNames.fileName(vaultKey, name)), VaultRecordNames.sealedUnset(vaultKey, name))
                writeAtomically(File(layout.vaultRecords, VaultRecordNames.randomFileName(random)), randomRecordFile(VaultRecordNames.fileBytesOf(name)))
            }
            VaultRecordNames.rewriteAll(layout.vaultRecords)
        }
    }

    /** The record files that [keys] name, as a set of file names. */
    private fun recordNamesOf(keys: List<ByteArray>): Set<String> =
        keys.flatMap { key -> VaultRecordNames.KNOWN.map { VaultRecordNames.fileName(key, it) } }.toSet()

    /** The record files that none of [keys] names: the spares, and the files of a Decoy Vault that is gone. */
    private fun spareRecordFiles(keys: List<ByteArray>): List<File> {
        val named = recordNamesOf(keys)
        return layout.vaultRecords.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".bin") && it.name !in named }
    }

    /**
     * Renames the spare record files to the names that [decoyKey] gives the known records, the largest spare to the record with the largest
     * size class and so on, so each record keeps the class of its placeholder. A rename keeps a file's size and time.
     */
    private fun claimSpareRecords(vaultKey: ByteArray, decoyKey: ByteArray) = VaultRecordNames.underFolderLock {
        val spares = spareRecordFiles(listOf(vaultKey))
        if (spares.size < VaultRecordNames.KNOWN.size) throw VaultException("The folder of vault records lacks spare files.")
        claimSpares(spares, decoyKey, VaultRecordNames.KNOWN)
    }

    /** Renames the largest of [spares], in random order among equals, to the names that [key] gives [names], the largest name first. */
    private fun claimSpares(spares: List<File>, key: ByteArray, names: List<String>) {
        val sorted = spares.shuffled(random.asKotlinRandom()).sortedByDescending { it.length() }
        names.sortedByDescending { VaultRecordNames.fileBytesOf(it) }.zip(sorted).forEach { (name, spare) ->
            if (!spare.renameTo(File(layout.vaultRecords, VaultRecordNames.fileName(key, name)))) {
                throw VaultException("A spare record file could not be renamed.")
            }
        }
    }

    /**
     * Gives [key] a valid file for each record name it has none of, or has a file for that [key] does not open. A decoy that a kill left
     * before its claim (see [installDecoy]) has no file, and a promotion would otherwise add one for each record the first time it is
     * written. A kill between the claim and the reset leaves the spare's random bytes under the decoy's name, which would fail
     * authentication on every read, so such a file is reset in place: its value is lost, as that of any record the vault cannot verify.
     * A record of [VaultRecordNames.KEPT_WHEN_UNREADABLE] is kept instead, so it still reads as one that cannot be read, never as one
     * that was never saved (#3554). Such a record that has no file gets a spare and keeps the spare's random bytes, so it reads as one
     * that cannot be read too: its file was deleted, or a kill left the decoy without it (#3561).
     * Only the vault that a promotion made takes files, since the other files of a vault with a Decoy Vault are the decoy's.
     */
    private fun claimMissingRecords(key: ByteArray) = VaultRecordNames.underFolderLock {
        val absent = VaultRecordNames.KNOWN.filter { !File(layout.vaultRecords, VaultRecordNames.fileName(key, it)).isFile }
        val broken = (VaultRecordNames.KNOWN - absent.toSet() - VaultRecordNames.KEPT_WHEN_UNREADABLE).filter { !opensRecord(key, it) }
        if (absent.isEmpty() && broken.isEmpty()) return@underFolderLock
        if (absent.isNotEmpty()) claimSpares(spareRecordFiles(listOf(key)), key, absent)
        resetRecords(key, (absent - VaultRecordNames.KEPT_WHEN_UNREADABLE) + broken)
    }

    /** Whether the record file of [name] under [key] authenticates. Only a bad tag or a damaged blob says no, an I/O error is thrown. */
    private fun opensRecord(key: ByteArray, name: String): Boolean = try {
        val file = File(layout.vaultRecords, VaultRecordNames.fileName(key, name))
        Arrays.fill(Aead.open(key, VaultRecordNames.aad(name), decodeBlob(file.readBytes())), 0)
        true
    } catch (e: AEADBadTagException) {
        false
    } catch (e: VaultException) {
        false
    }

    /**
     * Each decoy record file, rewritten to hold no value under [decoyKey]. The files keep their names and sizes. A record of
     * [VaultRecordNames.KEPT_WHEN_UNREADABLE] keeps the spare's random bytes until the decoy's records are written, so a kill before that
     * leaves it as one that cannot be read, never as one that was never saved (#3565).
     */
    private fun resetDecoyRecords(decoyKey: ByteArray) =
        VaultRecordNames.underFolderLock { resetRecords(decoyKey, VaultRecordNames.KNOWN - VaultRecordNames.KEPT_WHEN_UNREADABLE) }

    private fun resetRecords(key: ByteArray, names: List<String>) {
        names.forEach { name ->
            val file = File(layout.vaultRecords, VaultRecordNames.fileName(key, name))
            if (file.isFile) writeAtomically(file, VaultRecordNames.sealedUnset(key, name, sizeOf(file)))
        }
        VaultRecordNames.rewriteAll(layout.vaultRecords)
    }

    /**
     * Turns [files] back into spares: random bytes of the same size under fresh random names, so nothing shows that a Decoy Vault
     * was there. The file count stays the same.
     */
    private fun retireRecordFiles(files: List<File>) {
        if (files.isEmpty()) return
        VaultRecordNames.underFolderLock {
            files.forEach { file ->
                writeAtomically(File(layout.vaultRecords, VaultRecordNames.randomFileName(random)), randomRecordFile(sizeOf(file)))
                // Overwritten in place before the delete, so the old record does not stay in freed storage (#3669).
                shredFile(file)
            }
            VaultRecordNames.rewriteAll(layout.vaultRecords)
        }
    }

    /** The size class of [file]: a record file is always one, so this is its length. */
    private fun sizeOf(file: File): Int = VaultRecordNames.classFor(file.length().coerceAtMost(Int.MAX_VALUE.toLong()).toInt())

    /** Random bytes that start with the version byte, so a spare file reads like a sealed record (see [WalletFolder]'s unused files). */
    private fun randomRecordFile(size: Int): ByteArray = ByteArray(size).also {
        random.nextBytes(it)
        it[0] = BLOB_VERSION
    }

    /**
     * Deletes what neither key in [keep] owns: wallet folders that hold a key file, vault record files, and pool files. A folder
     * without a key file is still being written, so it is left alone. This is how a dropped Decoy Vault's files go, and how a promotion
     * removes the old vault. A padded store keeps each dropped folder as an unused slot, so the folder count stays the same, and the pad of
     * the first key in [keep], the real vault's, on [side] takes them over, except the ones it already lists as free. A pool file that no kept key owns is overwritten and kept, so
     * the pool keeps its size. The record files that no kept key names become spares again.
     */
    private fun purgeUnowned(keep: List<ByteArray>, side: Int) {
        // A step that fails stops none of the others: the first failure is rethrown at the end (#2956).
        listOf<() -> Unit>(
            {
                withPadOf(keep.first(), side) { pad ->
                    // One lock for the list and the release, as for the pool files below.
                    WalletPad.underPadLock {
                        val listed = pad.freeSlots()
                        val dropped = layout.wallets.list()?.filter { id ->
                            id !in listed && layout.walletKeyFile(id).isFile && keep.none { ownsWallet(keys, layout, it, id) }
                        }.orEmpty()
                        pad.release(dropped)
                        pad.trim()
                    }
                }
            },
            // The files that no kept key names, a gone decoy's or a failed one's, become spares again, so the file count stays the same.
            { retireRecordFiles(spareRecordFiles(keep)) },
            {
                // One lock for the list and the overwrites, so no file of a batch that an open session is writing is taken (#4364).
                ReviewPool.underPoolLock {
                    val owned = keep.flatMap { key -> ReviewPool(layout.reviewPool, key).use { it.ownedNames() } }.toSet()
                    ReviewPool.shredExcept(layout.reviewPool, owned, ::shredOverwrite)
                }
            },
        ).forEachThenRethrow { it() }
    }

    /** The pad of the vault whose key is [vaultKey], on side [side], for the duration of [block]. Its key is zeroed afterwards. */
    private inline fun <T> withPadOf(vaultKey: ByteArray, side: Int, block: (WalletPad) -> T): T {
        val pad = WalletPad(layout, keys, vaultKey, side)
        try {
            return block(pad)
        } finally {
            pad.close()
        }
    }

    private fun failureStore(): FailureStore = FailureStore(layout.root, keys, readBootCount, readsLumio110 = readsLumio110)

    /**
     * The header in `header.bin`, when its MAC verifies under the header key. Null means unverifiable: the caller erases the vault, or refuses
     * its change, before any password is checked. A header of another format version, a missing header key and a MAC mismatch are definitive
     * verdicts, so the caller erases the vault. A transient Keystore exception is not a verdict: after one retry it throws
     * [VaultKeystoreUnavailableException], so the vault is kept and the owner can try again (see [headerMacForCheck]). A locked device throws
     * [VaultDeviceLockedException], which erases nothing either. A file that cannot be read throws [VaultException], as before.
     */
    private fun verifiedHeader(): VaultHeader? {
        val file = readVaultFile(layout.header)
        return try {
            VaultHeader.decodeFile(file, readsLumio110) { input -> headerMacForCheck(input) }
        } catch (e: VaultDeviceLockedException) {
            // Not a header that fails to verify: nothing is erased.
            throw e
        } catch (e: VaultKeystoreUnavailableException) {
            // A Keystore fault is no verdict on the header: the vault is kept and the try is not counted.
            throw e
        } catch (e: VaultException) {
            null
        }
    }

    /**
     * The header MAC for a check. A transient Keystore exception while the MAC is made is not a MAC that does not match, so the MAC is made
     * once more before the fault surfaces as [VaultKeystoreUnavailableException]. A MAC that does not match is not made again:
     * [VaultHeader.decodeFile] rejects it at once. A missing or invalidated header key is definitive and is not retried.
     */
    private fun headerMacForCheck(input: ByteArray): ByteArray = try {
        headerMacOf(input)
    } catch (e: VaultKeystoreUnavailableException) {
        headerMacOf(input)
    }

    /**
     * The contents of `unlock.bin`, or null when it is unverifiable, so the caller erases the vault: its digest is not the one in [state]
     * (an older copy was put back, or the file was edited), or it is not a key file of vault [format], the verified header's (another
     * version, a wrong size or magic). A null [state], one that could not be read, skips the digest check. A file that cannot be read throws
     * [VaultException], which is not a verdict on the file.
     */
    private fun verifiedKeyFile(state: FailureState?, format: Byte): VaultKeyFile.Contents? {
        val bytes = readVaultFile(layout.vaultKey)
        if (state != null && VaultKeyFile.digestOf(bytes) != state.keyFileDigest) return null
        return try {
            VaultKeyFile.decode(bytes, readsLumio110).takeIf { it.format == format }
        } catch (e: VaultException) {
            null
        }
    }

    /** The contents of `unlock.bin` for a change under the verified [header]. A key file of another format is refused, and nothing is written. */
    private fun keyFileOf(header: VaultHeader): VaultKeyFile.Contents {
        val contents = VaultKeyFile.decode(layout.vaultKey.readBytes(), readsLumio110)
        if (contents.format != header.format) throw VaultException("The vault key file is not of the header's format, so the vault was not changed.")
        return contents
    }

    /** [verifiedHeader] for a change that needs the header. Without a verified header nothing is written, and the next unlock erases the vault. */
    private fun verifiedHeaderOrThrow(): VaultHeader = verifiedHeader() ?: throw VaultException(HEADER_UNVERIFIED)

    /** The MAC of [input] under the header key. A Keystore fault throws [VaultException]. */
    private fun headerMacOf(input: ByteArray): ByteArray = keystore(HEADER_UNVERIFIED) { keys.headerMac(input) }

    /** The bytes of a vault file. A file that cannot be read is damage to the vault, reported as the documented [VaultException]. */
    private fun readVaultFile(file: File): ByteArray = try {
        file.readBytes()
    } catch (e: IOException) {
        throw VaultException("The vault file ${file.name} could not be read.", e)
    }

    /**
     * Starts the Failure Delay state. Its first Keystore key is made here, so a device whose Keystore refuses it gets no vault.
     * Returns false in that case, and also when the first state cannot be saved.
     */
    private fun createFailureState(keyFileDigest: String): Boolean = try {
        failureStore().initialize(clock, keyFileDigest)
        true
    } catch (e: VaultDeviceLockedException) {
        throw e
    } catch (e: VaultException) {
        false
    } catch (e: IOException) {
        false
    }

    private companion object {
        const val KEY_BYTES = VaultKeyFile.KEY_BYTES
        const val UNKNOWN_SECURITY_LEVEL = -1
        const val HARDWARE_FAILURE = "The vault's hardware key cannot unwrap the vault key."
        const val HEADER_UNVERIFIED = "The vault header does not verify."
        const val DEVICE_CHECK_FAILURE = "The device check key cannot be used."
        const val MARKER_BYTES = 32

        /** The size of a hardware-wrapped blob: the IV, the Vault Key, its role byte and the 16-byte tag. */
        const val WRAPPED_KEY_BYTES = Aead.IV_BYTES + KEY_BYTES + 1 + 16
        const val MARKER_UNCHECKED = "The promotion marker cannot be checked."
        const val DROP_OWED = "The failed Duress setup could not be undone, so the vault was not changed."
        const val SETUP_UNCHECKED = "The Duress setup could not be checked."
        const val CALIBRATION_PASSWORD = "lensly calibration"
        const val NO_VAULT_STRETCH_INPUT = "lensly.gallery.no-vault"
        const val SETUP_JOURNAL_NAME = "setup.bin"
        val SETUP_JOURNAL_MAGIC = "LNSJ".toByteArray(Charsets.US_ASCII)
        const val SETUP_JOURNAL_VERSION: Byte = 3
        const val SETUP_JOURNAL_VERSION_2: Byte = 2
        val SETUP_JOURNAL_AAD = "lensly.vault.duress-setup.v1".toByteArray(Charsets.US_ASCII)

        /** The uses of the hardware key in one [hardwareStep]: the unwrap, the seal of the real slot, and the check of that seal. */
        const val HARDWARE_STEP_USES = 3

        /** The HKDF info of a slot's software key in vault [format]. It names the format, so a key of one format opens no slot of another. */
        fun slotInfo(format: Byte): ByteArray = "lensly-vault-slot-v$format".toByteArray(Charsets.US_ASCII)

        inline fun <T> keystoreOrNull(block: () -> T): T? = try {
            block()
        } catch (e: GeneralSecurityException) {
            null
        } catch (e: ProviderException) {
            null
        }

        inline fun <T> keystore(message: String, block: () -> T): T = try {
            block()
        } catch (e: GeneralSecurityException) {
            throw keystoreFailure(message, e)
        } catch (e: ProviderException) {
            throw VaultKeystoreUnavailableException(message, e)
        }
    }
}

/**
 * `Settings.Global.BOOT_COUNT`, or null when the device does not report it. The count goes up by one at each reboot, so the
 * Failure Delay can tell a reboot, where the monotonic clock restarted, from a wall clock that moved. A root user can edit the
 * count; a count that does not match the one recorded with the state only continues the wait from boot, so the edit cannot
 * shorten it.
 */
private fun bootCountOf(context: Context): Int? = try {
    Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT)
} catch (e: Settings.SettingNotFoundException) {
    null
} catch (e: SecurityException) {
    null
} catch (e: IllegalArgumentException) {
    null
}

/**
 * Deletes a vault: its Keystore keys first (through [deleteKeys]), then every file under its root and its photos folder, each overwritten
 * and synced before it is deleted. Without the keys the wrapped vault key and every wallet key are unrecoverable even if some file survives.
 * The files go even when [deleteKeys] throws, so a key that cannot be deleted never leaves the vault on disk.
 *
 * The erase starts by writing [VaultLayout.wipeMarker], which hides the vault (see [VaultLayout.exists]). The marker goes only once no file
 * is left, so an erase that stops half way, by a file that cannot be deleted or by a process that dies, is finished by
 * [Vault.finishPendingWipe] at the next gate. A marker that cannot be written, by a full disk or a folder that is not writable, does not
 * stop the erase: the keys and every file still go, as far as they can, so the vault is never kept. [Vault.finishPendingWipe] cannot finish
 * such an erase, since nothing records it. A file left behind is already overwritten, so it no longer verifies and the next unlock attempt
 * erases it.
 *
 * @throws VaultException if the marker cannot be written, if some file could not be removed, or if [deleteKeys] threw. An [Error] that
 * an overwrite throws is rethrown as it is, once every file was tried and deleted; the marker then stays, so the next gate finishes the erase.
 */
fun wipeVault(layout: VaultLayout, deleteKeys: () -> Unit) {
    // Every run of photo copies still queued stops at its next task, which ends it and zeroes its keys.
    photoCopyGeneration.incrementAndGet()
    val markerFailure = try {
        markWipe(layout)
        null
    } catch (e: VaultException) {
        e
    }
    val keyFailure = try {
        deleteKeys()
        null
    } catch (e: Exception) {
        // Any failure, not only a Keystore one, still lets the files go.
        e as? VaultException ?: VaultException("The vault keys could not be deleted.", e)
    }
    // The promotion marker and the key file go next, before the wait below and the other files. Without the marker no unlock runs a
    // promotion over what is left, and without the key file nothing opens, so its absence records the erase as the marker does (see
    // [Vault.eraseLocked]). The folder is synced so the delete outlives a power cut; one that cannot be synced does not stop the erase.
    // A shred that throws stops no other file: what it threw is rethrown once the erase has run.
    val shredFailure = runCatching {
        listOf(layout.promotionMarker, layout.vaultKey).forEachThenRethrow { shredFile(it, ::shredOverwrite) }
    }.exceptionOrNull()
    try {
        syncDirectory(layout.root)
    } catch (e: IOException) {
        // Best effort, as in [markWipe].
    }
    // A copy that is already past that check cannot be stopped, so the erase waits for it: it could otherwise write a twin between the
    // overwrite of the photos folder and its deletion, and that file would be deleted without being overwritten. The keys are already gone,
    // so a long video seal delays only the files, and a sealer that fails to drain never keeps the vault.
    try {
        PhotoStore.whileNoSaveRuns {}
    } catch (e: Exception) {
        if (e is InterruptedException) Thread.currentThread().interrupt()
    }
    // Each file is overwritten before it is deleted, so no record, key file, pool slot or photo survives in the storage.
    // A pass over the records folder (see [VaultRecordNames.rewriteAll]) must not put a record back, so the files go under its lock.
    val overwriteFailure = runCatching {
        VaultRecordNames.underFolderLock { listOf(layout.root, layout.photos).forEachThenRethrow(::overwriteFiles) }
    }.exceptionOrNull()
    val rootGone = VaultRecordNames.underFolderLock {
        // A root that exists but cannot be listed still holds files that could not be deleted, so it does not count as empty.
        val rootFiles = layout.root.listFiles()
        if (rootFiles == null) {
            !layout.root.exists()
        } else {
            rootFiles.filter { it != layout.wipeMarker }.map { it.deleteRecursively() }.all { it }
        }
    }
    val photosGone = layout.photos.deleteRecursively()
    // A plain video that an interrupted recording left in the cache goes with the vault.
    val recordingGone = layout.shredRecording()
    val failure = listOfNotNull(shredFailure, overwriteFailure).reduceOrNull { first, later -> first.apply { if (later !== first) addSuppressed(later) } }
    // A shred that threw keeps the marker: the erase did not end, so the next gate runs it again and its caller's erase after it (#2956).
    val filesGone = rootGone && photosGone && recordingGone && failure == null && (layout.wipeMarker.delete() || !layout.wipeMarker.exists())
    if (filesGone) {
        // No file is left, so the count this process holds goes too. Until here it stays: an erase that stopped keeps the count that called for it.
        FailureStore.forget(layout.root)
        layout.root.delete()
    }
    failure?.let { throw it }
    if (!filesGone) throw VaultException("Some vault files could not be deleted.", keyFailure ?: markerFailure)
    // Nothing is left that the keys protect. A key that could not be deleted is inert, and the next create replaces it.
    if (keyFailure != null) throw keyFailure
}

/** Writes the erase marker before anything is deleted. The caller erases without it when it cannot be written. */
private fun markWipe(layout: VaultLayout) {
    try {
        layout.root.mkdirs()
        writeAtomically(layout.wipeMarker, ByteArray(0))
    } catch (e: IOException) {
        throw VaultException("The erase marker could not be written.", e)
    }
    // The rename should reach the disk before the first key goes, or a power cut could leave the files without their keys and without the
    // marker. A folder that cannot be synced does not stop the erase: the marker is written, and the journal commits it within seconds.
    try {
        syncDirectory(layout.root)
    } catch (e: IOException) {
        // Best effort, see above.
    }
}

/** Overwrites every file under [dir] in place. A file that cannot be overwritten is still deleted by the caller. */
private fun overwriteFiles(dir: File) {
    dir.walkTopDown().filter { it.isFile }.toList().forEachThenRethrow { overwriteBestEffort(it, ::shredOverwrite) }
}

/** Test hook: replaces the overwrite of the files that the erase and the photo and pool shreds of this file overwrite, so a test can make it fail. */
@Volatile
internal var shredOverwriteForTesting: ((File) -> Unit)? = null

private fun shredOverwrite(file: File) {
    val hook = shredOverwriteForTesting
    if (hook != null) hook(file) else overwriteInPlace(file)
}

/**
 * Makes the photo folder of [side], the dropped Decoy Vault's, hold a file for each photo of the other side's folder, and nothing else, so a
 * Duress Password that is set or removed changes nothing that a listing of the two folders shows. The cover saves each photo twice under
 * one name. The key file becomes [keyFile] with its tag under [keys] (see [PhotoKeyFile]): the public half of the new decoy's photo key, or
 * a placeholder when no decoy remains. It is written first, inside the sealer, so a photo saved after it is sealed to the new key and one
 * saved before it is in the listing.
 *
 * With [realPhotoKey], the private half of the other side's photo key, each file of [side] is replaced by a copy of the photo sealed to
 * [keyFile], so the decoy opens the photos taken before it existed. Name, size and modification time stay as the cover leaves them, and
 * the file is replaced by a rename, so a kill leaves the old file or the new one. A photo that cannot be sealed again, and every photo
 * when there is no [realPhotoKey] or [keyFile] could not be written, is overwritten in place with random bytes of its size, which reads
 * as a twin sealed to an unknown key. A file with no photo of the same name beside it is shredded, and a photo with no twin gets one.
 * A key file that cannot be written keeps its old bytes, which reveal nothing without the decoy's password.
 *
 * Only the key file, the shredding and the listing are done when this returns. The copies are made after it, as one task on the sealer for
 * each photo, and a task queues the next when it ends (see [runPhotoCopies]). So a Duress Password is set in about the time of its key
 * derivation however many photos and videos there are, and the cover's saves, the gallery's deletes and the camera's start run between
 * the tasks, not after all of them. Until the last task ends the decoy cannot open the photos whose copy is not made yet, and they are in
 * the folder with the size and name of a twin. A kill empties the queue, so the caller marks the copies as pending in the real vault
 * before this is called and clears the mark in [onEnd] (see [resumePhotoCopies]).
 *
 * This function takes [realPhotoKey] over and zeroes it when the run ends. [onEnd] is called once, on the sealer, when the run ends, with
 * true when every copy was made and false when a later call of this function took over, or when this one failed.
 */
private fun dropSidePhotos(
    layout: VaultLayout,
    side: Int,
    keys: KeystoreBackend,
    keyFile: ByteArray = placeholderPhotoKey(),
    realPhotoKey: ByteArray? = null,
    onEnd: (completed: Boolean) -> Unit = {},
) {
    var started = false
    // The generation is taken when the start is queued, not when it runs, so a wipe that comes between stops this run's copies too.
    val generation = photoCopyGeneration.incrementAndGet()
    try {
        PhotoStore.whileNoSaveRuns {
            started = true
            startPhotoCopies(layout, side, keys, keyFile, realPhotoKey, generation, onEnd)
        }
    } catch (e: Throwable) {
        // A task that the sealer refused never ran, so nothing else zeroes the keys. Once it has run, [startPhotoCopies] has done it.
        if (!started) {
            realPhotoKey?.fill(0)
            onEnd(false)
        }
        throw e
    }
}

/** Test hook: called with each copy of a key that a run of photo copies takes over and must zero, so a test can see that it is zeroed. */
@Volatile
internal var keyCopyForTesting: ((ByteArray) -> Unit)? = null

private fun ByteArray.tracked(): ByteArray = also { keyCopyForTesting?.invoke(it) }

/**
 * The first half of [dropSidePhotos]. It runs on the sealer and queues the copies. See there for the arguments. [generation] was taken
 * when the start was queued, so a run that an earlier call queued, or a wipe, stops that run at its next task.
 */
internal fun startPhotoCopies(
    layout: VaultLayout,
    side: Int,
    keys: KeystoreBackend,
    keyFile: ByteArray,
    realPhotoKey: ByteArray?,
    generation: Long,
    onEnd: (Boolean) -> Unit,
) {
    val folder = layout.photoDir(side)
    val source = layout.photoDir(1 - side)
    // A stray whose shred throws stops neither the other strays nor the copies: what it threw is rethrown once the run is queued.
    var strayFailure: Throwable? = null
    try {
        var keyWritten = false
        try {
            PhotoKeyFile.write(layout, side, keyFile, keys)
            keyWritten = true
        } catch (e: IOException) {
            // The next unlock of the decoy would replace it anyway; the drop itself must not fail half way.
        } catch (e: VaultException) {
            // Same as above: the Keystore could not tag the key file.
        }
        val photos = source.listFiles().orEmpty().filter { it.isFile }
        val names = photos.map { it.name }.toSet()
        val (kept, strays) = folder.listFiles().orEmpty().partition { it.name in names }
        strayFailure = runCatching { strays.forEachThenRethrow(::shredPhotoFile) }.exceptionOrNull()
        val keptNames = kept.map { it.name }.toSet()
        // The cover clears the modification time of every photo it saves, so a file written here gets the same time.
        fun resealed(photo: File) =
            keyWritten && realPhotoKey != null && resealTwin(photo, realPhotoKey, keyFile, File(folder, photo.name))
        val copies = photos.map { photo ->
            val copy = if (photo.name in keptNames) {
                {
                    if (!resealed(photo)) File(folder, photo.name).let {
                        overwriteBestEffort(it)
                        it.setLastModified(0L)
                    }
                }
            } else {
                { if (!resealed(photo)) writeRandomTwin(photo, File(folder, photo.name)) }
            }
            photo to copy
        }
        runPhotoCopies(generation, copies) { completed ->
            try {
                onEnd(completed)
            } finally {
                realPhotoKey?.fill(0)
            }
        }
    } catch (e: Throwable) {
        realPhotoKey?.fill(0)
        onEnd(false)
        throw e
    }
    strayFailure?.let { throw it }
}

/** Counts the runs of photo copies that have not ended, so a caller can wait for them (see [Vault.awaitPhotoCopies]). */
private val photoCopiesRunning = AtomicInteger()

/** Which run of copies is the latest. A run stops when this is no longer its own number. */
private val photoCopyGeneration = AtomicLong()

/**
 * Makes the [copies] one task at a time: each task, when it ends, queues the next at the back of the sealer's queue, so whatever was
 * queued meanwhile runs before it. A photo that was deleted since the listing has no twin to make: the gallery's delete shredded both
 * files, so its task is skipped. A task that fails leaves its twin with its old bytes, which no key opens, and must not end the sealer's thread.
 * [end] is called after the last task, or at the first task of a run that a later one replaced, with whether this run was the latest.
 */
private fun runPhotoCopies(generation: Long, copies: List<Pair<File, () -> Unit>>, end: (Boolean) -> Unit) {
    photoCopiesRunning.incrementAndGet()
    fun queue(index: Int) {
        try {
            PhotoStore.sealer.execute {
                var queuedNext = false
                try {
                    if (photoCopiesKilledForTesting) return@execute
                    val latest = photoCopyGeneration.get() == generation
                    if (latest && index < copies.size) {
                        val (photo, copy) = copies[index]
                        try {
                            resealHookForTesting?.invoke(photo)
                            if (photo.exists()) copy()
                        } catch (e: Exception) {
                            // See above.
                        } catch (e: Throwable) {
                            // An Error ends the run, and its keys are zeroed first.
                            try {
                                end(false)
                            } catch (x: Throwable) {
                                e.addSuppressed(x)
                            }
                            throw e
                        }
                        queue(index + 1)
                        queuedNext = true
                    } else {
                        end(latest)
                    }
                } finally {
                    if (!queuedNext) photoCopiesRunning.decrementAndGet()
                }
            }
        } catch (e: RejectedExecutionException) {
            // The task never runs, so the run ends here with its keys zeroed, and nobody waits for it.
            try {
                end(false)
            } finally {
                photoCopiesRunning.decrementAndGet()
            }
        }
    }
    queue(0)
}

/** Test hook: when true, the copies stop where they are and nothing is cleared, as if the process died. */
@Volatile
internal var photoCopiesKilledForTesting = false

/**
 * Seals the photo [source], opened with [realPhotoKey], to [publicKey] as a temp file beside [target], clears its modification time and
 * renames it to [target]. A file that cannot be opened or written leaves [target] as it was. Returns whether
 * [target] was replaced.
 */
private fun resealTwin(source: File, realPhotoKey: ByteArray, publicKey: ByteArray, target: File): Boolean {
    var temp: File? = null
    return try {
        MediaEnvelope.SealedReader.open(source, realPhotoKey).use { reader ->
            val file = File.createTempFile("${target.name}.", ".tmp", target.parentFile).also { temp = it }
            copyTempHookForTesting?.invoke(file)
            FileOutputStream(file).use { out ->
                MediaEnvelope.seal(publicKey, reader.asInputStream(), out)
                out.fd.sync()
            }
            file.setLastModified(0L)
            commitTemp(file, target)
            true
        }
    } catch (e: IOException) {
        false
    } catch (e: GeneralSecurityException) {
        false
    } finally {
        // Nothing is left after the rename; a copy that threw anything else must not leave its temp file, which shows a Duress Password.
        if (!tempLeftByKillForTesting) temp?.delete()
        target.parentFile?.setLastModified(0L)
    }
}

/** The plain bytes of the sealed file, read a chunk at a time, so a video is not held whole in memory. */
private fun MediaEnvelope.SealedReader.asInputStream(): InputStream = object : InputStream() {
    private var position = 0L

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val n = readAt(position, buffer, offset, length)
        if (n > 0) position += n
        return n
    }
}

/** Test hook: called with the temp file of a copy, right after it is created and before it is written. */
@Volatile
internal var copyTempHookForTesting: ((File) -> Unit)? = null

/** Test hook: called on the sealer with the photo of each copy that [dropSidePhotos] makes, before the copy is. */
@Volatile
internal var resealHookForTesting: ((File) -> Unit)? = null

/**
 * Writes as many random bytes as the photo [source] has to a temp file beside [target], clears its modification time and renames it to
 * [target], so a kill leaves no half-written twin. A twin that cannot be written is left for the next change of
 * the Duress Password.
 */
private fun writeRandomTwin(source: File, target: File) {
    var temp: File? = null
    try {
        temp = File.createTempFile("${target.name}.", ".tmp", target.parentFile)
        copyTempHookForTesting?.invoke(temp)
        RandomAccessFile(temp, "rw").use { it.setLength(source.length()) }
        overwriteInPlace(temp)
        temp.setLastModified(0L)
        commitTemp(temp, target)
    } catch (e: IOException) {
        // The twin is left as it was.
    } finally {
        if (!tempLeftByKillForTesting) temp?.delete()
        target.parentFile?.setLastModified(0L)
    }
}

/**
 * Test hook: when true, a copy that ends early does not delete its temp file, as if the process died there. A real kill runs no cleanup, so the
 * temp file stays until [repairPhotoFolders] shreds it at the next unlock (docs/auditing-airvault.md, 7.5); root temps go the same way ([sweepRootTempsLocked]).
 */
@Volatile
internal var tempLeftByKillForTesting = false

/**
 * Shreds the temp files that a kill left in the two photo folders, and every photo file that has no file of the same name in the other
 * folder: the cover saves each photo twice and the gallery deletes both, so a file alone is what a kill between the two steps left, and
 * it must not show that a Duress Password was set or keep a deleted photo readable. Runs on the sealer, so no save is half way.
 */
internal fun repairPhotoFolders(layout: VaultLayout) {
    val folders = (0..1).map { layout.photoDir(it).listFiles().orEmpty().filter { file -> file.isFile } }
    try {
        // The temps of the photo key files and of the pending key (`0.bin.<random>.tmp`, `1.bin.<random>.tmp`, `pending.bin.<random>.tmp`) sit beside the two
        // folders (#4306). Listed and shredded while no atomic write is half way; a failure here still lets the folders be repaired.
        val keyNames = (0..1).map { layout.photoKeyFile(it).name } + layout.pendingKeyFile.name
        try {
            whileNoAtomicWrite {
                layout.photos.listFiles().orEmpty()
                    .filter { it.isFile && it.name.endsWith(".tmp") && keyNames.any { n -> it.name.startsWith("$n.") } }
                    .forEachThenRethrow(::shredPhotoFile)
            }
        } finally {
            folders.withIndex().forEachThenRethrow { (side, files) ->
                val others = folders[1 - side].map { it.name }.toSet()
                files.filter { it.name.endsWith(".tmp") || it.name !in others }.forEachThenRethrow(::shredPhotoFile)
            }
        }
    } finally {
        // A kill between a write and the clearing of its folder's time leaves that time, so it is cleared here too.
        (0..1).forEach { layout.photoDir(it).setLastModified(0L) }
    }
}

/**
 * Shreds the files of the other side's photo folder that the folder of [side] holds no file of the same name for. The cover saves every
 * photo twice under one name, so a vault that never had a Duress Password holds a twin of each of its photos. After a promotion the old
 * vault's folder is the twin folder, and a file there without a twin was deleted from the promoted vault's gallery, which a never-promoted
 * vault does not show. The rest stay: no key opens them. The listing runs on the thread that seals the cover's photos (see
 * [PhotoStore.whileNoSaveRuns]), so a photo saved meanwhile keeps its twin and a file half written is not listed. The shredding runs after it.
 */
internal inline fun shredTwinlessPhotos(layout: VaultLayout, side: Int, shred: (File) -> Unit = ::shredPhotoFile) {
    val twinless = PhotoStore.whileNoSaveRuns {
        val kept = layout.photoDir(side).list().orEmpty().toSet()
        layout.photoDir(1 - side).listFiles().orEmpty().filter { it.name !in kept }
    }
    // Outside the sealer: a new photo has a new name, so none of these files gains a twin, and the vault's lock is not held while a video seals.
    twinless.forEachUnlessEnded(::endsCleanup, shred)
}

/** Overwrites [file], or every file under it, then deletes it. The delete runs even when the overwrite throws, which is rethrown after it. */
internal fun shredPhotoFile(file: File, overwrite: (File) -> Unit = ::overwriteFiles) {
    try {
        overwrite(file)
    } finally {
        file.deleteRecursively()
        file.parentFile?.setLastModified(0L)
    }
}
