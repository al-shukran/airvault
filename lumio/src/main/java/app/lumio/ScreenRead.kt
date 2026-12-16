package app.lumio

import app.lensly.core.vault.VaultSessionClosed
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Runs a screen's read on [context]. The app can lock while the read is in flight, since a lock does not wait for it, and the read then fails with
 * [VaultSessionClosed]. That ends the read quietly, as a cancellation: the cover is up, and the next session reads again. Null when the vault locked.
 */
internal suspend fun <T> screenRead(context: CoroutineContext = Dispatchers.IO, read: suspend () -> T): T? =
    try {
        withContext(context) { read() }
    } catch (locked: VaultSessionClosed) {
        null
    }
