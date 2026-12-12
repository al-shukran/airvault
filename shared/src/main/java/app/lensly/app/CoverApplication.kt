package app.lensly.app

import android.app.Application
import android.content.Context
import android.util.Log
import app.lensly.core.vault.BackupExclusion
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The application object of a cover app, Lensly or Lumio. It owns the holders that the shared cover uses. The entry gesture is kept
 * outside the vault, because the camera reads it before the vault is unlocked. The vault's own holder is in [VaultApplication], in :vault.
 */
interface CoverApplication {
    val entryGestureHolder: EntryGestureHolder
}

/** The app-wide [EntryGestureHolder]. */
fun Context.entryGestureHolder(): EntryGestureHolder = (applicationContext as CoverApplication).entryGestureHolder

/**
 * Backup Exclusion, in debug and release alike: a build that allows backup logs a fixed line, so no secret can reach the log. The vault
 * itself refuses to create a vault in such a build, see Vault.refusal.
 */
fun Application.logBackupExclusion() {
    if (BackupExclusion.allowsBackup(applicationInfo.flags)) Log.e(BackupExclusion.LOG_TAG, BackupExclusion.refusal(BackupExclusion.LOG_TAG))
}

/** Runs [shred] on [dispatcher], and returns at once. A failed shred, an Error too, never crashes the app. */
fun shredRecordingInBackground(
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    shred: () -> Unit,
): Job = CoroutineScope(SupervisorJob() + dispatcher).launch {
    try {
        shred()
    } catch (e: Throwable) {
        // The shred is best effort, and the next start tries again.
    }
}
