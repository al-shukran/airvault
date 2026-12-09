package app.lensly.core.vault

import java.io.File
import java.nio.ByteBuffer
import javax.crypto.SecretKey

/**
 * The failure-state writer of Lumio 1.1.0, so tests can build the version 7 records that release left on the phones it updates (#2229).
 * [encode] and its constants are copied from tag lumio-v1.1.0 (commit 512552b00af4), shared/src/main/java/app/lensly/core/vault/FailureStore.kt.
 */
object Lumio110FailureState {
    private val MAGIC = "LNFS".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 7
    private const val NO_CAP_ON_DISK = 0L
    private const val NO_BOOT_COUNT = -1
    private const val NO_CREATED_ON_DISK = -1L
    private const val FALSE_ON_DISK: Byte = 0
    private const val TRUE_ON_DISK: Byte = 1
    private const val DIGEST_BYTES = 32

    /**
     * magic (4), version (1), seq (8), failures (4), wall (8), elapsed (8), cap (8), boot count (4), time served (8), erase count (4),
     * creation reading (8), creation boot count (4), full-cap flag (1), succeeded flag (1), key file digest (32, zeros for none).
     */
    const val PAYLOAD_SIZE = 4 + 1 + 8 + 4 + 8 + 8 + 8 + 4 + 8 + 4 + 8 + 4 + 1 + 1 + DIGEST_BYTES

    /** The record Lumio 1.1.0 wrote for [state], MACed with [key]. It has no reboot flag. */
    fun encode(state: FailureState, key: SecretKey): ByteArray {
        val payload = ByteBuffer.allocate(PAYLOAD_SIZE)
            .put(MAGIC)
            .put(VERSION)
            .putLong(state.seq)
            .putInt(state.failures)
            .putLong(state.lastFailureWallMs)
            .putLong(state.lastFailureElapsedMs)
            .putLong(state.capMs ?: NO_CAP_ON_DISK)
            .putInt(state.bootCount ?: NO_BOOT_COUNT)
            .putLong(state.elapsedAtSave)
            .putInt(state.wipeAfter)
            .putLong(state.createdElapsedMs ?: NO_CREATED_ON_DISK)
            .putInt(state.createdBootCount ?: NO_BOOT_COUNT)
            .put(if (state.fullCapWait) TRUE_ON_DISK else FALSE_ON_DISK)
            .put(if (state.succeededSinceFailure) TRUE_ON_DISK else FALSE_ON_DISK)
            .put(if (state.keyFileDigest.isEmpty()) ByteArray(DIGEST_BYTES) else state.keyFileDigest.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
            .array()
        return payload + macOf(key, payload)
    }

    /**
     * Rewrites the failure state in [dir] as Lumio 1.1.0 wrote it: both copies become the version 7 record of the stored state, under the
     * key of its sequence number, as an update from that release finds them. What this process wrote there is forgotten, as after the
     * update's restart. Returns the state that was rewritten.
     */
    fun rewrite(dir: File, keys: VaultKeys, clock: Clock): FailureState {
        val state = FailureStore(dir, keys).load(clock)
        val bytes = encode(state, checkNotNull(keys.failureMacKey(state.seq)))
        File(dir, FailureStore.PRIMARY_FILE_NAME).writeBytes(bytes)
        File(dir, FailureStore.BACKUP_FILE_NAME).writeBytes(bytes)
        FailureStore.forget(dir)
        return state
    }
}
