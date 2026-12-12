package app.lumio.data.scan

import androidx.sqlite.db.SimpleSQLiteQuery
import app.lensly.core.vault.Aead
import app.lumio.data.SessionKey
import app.lumio.data.db.CHECKPOINT_SQL
import app.lumio.data.db.ScanJobDao
import app.lumio.data.db.ScanJobRow
import app.lumio.data.db.truncateLog
import app.lumio.data.net.NetworkId
import app.lumio.data.sched.Priority
import java.security.GeneralSecurityException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** One account to scan: the account [accountRef] of wallet [walletId] on [net], run at [priority]. */
@Serializable
data class ScanJob(val walletId: String, val net: NetworkId, val accountRef: String, val priority: Priority)

/** A queued job and the id the queue gave it. */
data class QueuedJob(val id: Long, val job: ScanJob)

/**
 * What a running job reports. [Progress] comes first, then [Finished] or [Failed]. Subscribe to [ScanQueue.events] to follow it. [Finished] and [Failed]
 * carry the [NetworkId] the job scans, so a screen can tell the result of one network from the network it shows.
 */
sealed interface ScanEvent {
    val jobId: Long

    /** [checked] addresses of the account have been asked for so far. */
    data class Progress(override val jobId: Long, val checked: Int) : ScanEvent

    /** The account's scan has finished, and its result is stored. The job has left the queue. */
    data class Finished(override val jobId: Long, val net: NetworkId, val accountKey: String) : ScanEvent

    /** The scan failed with [message]. The job stays queued, and the next pass runs it again. */
    data class Failed(override val jobId: Long, val net: NetworkId, val accountKey: String, val message: String) : ScanEvent
}

/** The rows of the open vault's scan queue: the table, and the key that seals each job. The vault zeroes [key] when it locks. */
class ScanRows(val dao: ScanJobDao, key: ByteArray) {
    val key = SessionKey(key)
}

/**
 * The persistent queue of scan jobs, one job per account. Each job is sealed under the vault's key before it is stored, so the database never holds
 * a wallet id or an account in the clear. The queue is application-scoped: [rows] returns the rows of the open vault, and null while the vault is
 * locked. Then the queue reads and writes nothing. [events] is the stream the screens follow.
 */
class ScanQueue(private val rows: () -> ScanRows?) {
    private val channel = MutableSharedFlow<ScanEvent>(extraBufferCapacity = EVENT_BUFFER)

    val events: SharedFlow<ScanEvent> = channel.asSharedFlow()

    /** Queues [job] and returns its id. @throws IllegalStateException while the vault is locked. */
    suspend fun enqueue(job: ScanJob): Long {
        val open = checkNotNull(rows()) { "The vault is locked." }
        return open.dao.insert(ScanJobRow(payload = seal(open, job)))
    }

    /** The queued jobs, most urgent first, then in the order they were queued. A row that the key does not open is left out. */
    suspend fun pending(): List<QueuedJob> {
        val open = rows() ?: return emptyList()
        return open.dao.all()
            .mapNotNull { row -> unseal(open, row)?.let { QueuedJob(row.id, it) } }
            .sortedWith(compareBy<QueuedJob>({ it.job.priority.rank }, { it.id }))
    }

    /** Moves job [id] to [priority]. Does nothing when no such job is queued. */
    suspend fun setPriority(id: Long, priority: Priority) {
        val open = rows() ?: return
        val row = open.dao.get(id) ?: return
        val job = unseal(open, row) ?: return
        open.dao.updatePayload(id, seal(open, job.copy(priority = priority)))
    }

    /**
     * Removes job [id] once it has finished, and returns whether it did. A job that the open vault's key does not open is not removed: it belongs to
     * another session, and this one must not delete it.
     */
    suspend fun complete(id: Long): Boolean {
        val open = rows() ?: return false
        if (!open.opens(id)) return false
        if (open.dao.delete(id) > 0) open.checkpointLog()
        return true
    }

    /** True when job [id] is queued and the open vault's key opens it. A job of another session, or one that has gone, is not. */
    suspend fun holds(id: Long): Boolean = rows()?.opens(id) == true

    /** Deletes the rows that the key does not open, as an older key left them. Run once when the vault opens. */
    suspend fun purgeUnreadable() {
        val open = rows() ?: return
        var removed = 0
        for (row in open.dao.all()) {
            if (unseal(open, row) == null) removed += open.dao.delete(row.id)
        }
        if (removed > 0) open.checkpointLog()
    }

    /** Sends [event] to the subscribers of [events]. */
    internal suspend fun publish(event: ScanEvent) {
        channel.emit(event)
    }

    private suspend fun ScanRows.checkpointLog() = truncateLog { dao.truncateLog(SimpleSQLiteQuery(CHECKPOINT_SQL)) }

    private suspend fun ScanRows.opens(id: Long): Boolean = dao.get(id)?.let { unseal(this, it) } != null

    private fun seal(open: ScanRows, job: ScanJob): ByteArray =
        json.encodeToString(ScanJob.serializer(), job).encodeToByteArray().let { plain -> open.key.use { Aead.seal(it, AAD, plain) } }

    private fun unseal(open: ScanRows, row: ScanJobRow): ScanJob? =
        try {
            json.decodeFromString(ScanJob.serializer(), open.key.use { Aead.open(it, AAD, row.payload) }.decodeToString())
        } catch (e: GeneralSecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: SerializationException) {
            null
        }

    private companion object {
        val AAD = "lumio-scan-job-v1".toByteArray(Charsets.UTF_8)
        val json = Json
        const val EVENT_BUFFER = 64
    }
}
