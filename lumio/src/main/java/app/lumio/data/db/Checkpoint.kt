package app.lumio.data.db

import kotlinx.coroutines.delay

/** The checkpoint that empties the log: the log's pages go into the database file, and the log is truncated. */
internal const val CHECKPOINT_SQL = "PRAGMA wal_checkpoint(TRUNCATE)"

private const val CHECKPOINT_TRIES = 3
private const val CHECKPOINT_RETRY_MS = 50L

/**
 * Runs [checkpoint], which returns the busy column of [CHECKPOINT_SQL]: non-zero when a reader kept the log from being truncated. It runs again, up to
 * [CHECKPOINT_TRIES] times in all, after a short wait for the reader to finish. A deleted row's bytes stay in the log until this runs, so a delete that
 * removes a row runs it after the delete.
 */
internal suspend fun truncateLog(checkpoint: suspend () -> Int) {
    repeat(CHECKPOINT_TRIES) { attempt ->
        if (checkpoint() == 0) return
        if (attempt < CHECKPOINT_TRIES - 1) delay(CHECKPOINT_RETRY_MS)
    }
}
