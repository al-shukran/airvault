package app.lensly.core.vault

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.ceil

/**
 * Chooses Argon2id parameters so that one derivation takes about [TARGET_MS] on this device.
 *
 * Memory starts at [DEFAULT_MEMORY_KIB] (64 MiB). If one iteration already takes more than
 * [FIRST_PASS_LIMIT_MS], memory steps down to [REDUCED_MEMORY_KIB] (32 MiB). Iterations then grow
 * until a derivation takes at least [TARGET_MS], and never exceed [MAX_ITERATIONS].
 *
 * [measureMs] runs one derivation with the given parameters and returns its duration in milliseconds.
 */
object KdfCalibration {
    const val TARGET_MS = 900L
    const val FIRST_PASS_LIMIT_MS = 1_500L
    const val MAX_ITERATIONS = 10
    const val DEFAULT_MEMORY_KIB = 64 * 1024
    const val REDUCED_MEMORY_KIB = 32 * 1024

    /** Small warm-up run so that the first real measurement does not include class loading and JIT. */
    private const val WARM_UP_MEMORY_KIB = 8 * 1024

    fun calibrate(measureMs: (KdfParams) -> Long): KdfParams {
        measureMs(KdfParams(WARM_UP_MEMORY_KIB, 1))

        var memory = DEFAULT_MEMORY_KIB
        var ms = measureMs(KdfParams(memory, 1))
        if (ms > FIRST_PASS_LIMIT_MS) {
            memory = REDUCED_MEMORY_KIB
            ms = measureMs(KdfParams(memory, 1))
        }

        var iterations = 1
        if (ms < TARGET_MS) {
            // Time grows roughly linearly with iterations. Jump close to the target, then confirm and keep stepping.
            iterations = ceil(TARGET_MS.toDouble() / ms.coerceAtLeast(1L)).toInt().coerceIn(2, MAX_ITERATIONS)
            ms = measureMs(KdfParams(memory, iterations))
            while (ms < TARGET_MS && iterations < MAX_ITERATIONS) {
                iterations++
                ms = measureMs(KdfParams(memory, iterations))
            }
        }
        return KdfParams(memoryKiB = memory, iterations = iterations)
    }

    private const val MIN_MEMORY_KIB = 8 * 1024
    private const val MAX_MEMORY_KIB = 256 * 1024
    private const val MAX_RECORD_ITERATIONS = 64
    private val RECORD_MAGIC = "LNSK".toByteArray(Charsets.US_ASCII)
    private const val RECORD_VERSION: Byte = 1
    private const val RECORD_BYTES = 4 + 1 + 4 + 4 + 4

    /**
     * Reads the device's saved Argon2id parameters from [file], or null when it is missing, unreadable, or not a valid record. It holds
     * no vault data and is stored outside the vault folder, so a gallery try before setup or a new vault can use it.
     */
    fun readRecord(file: File): KdfParams? = try {
        if (!file.isFile) {
            null
        } else {
            val bytes = file.readBytes()
            if (bytes.size != RECORD_BYTES) {
                null
            } else {
                val buffer = ByteBuffer.wrap(bytes)
                val magic = ByteArray(RECORD_MAGIC.size).also { buffer.get(it) }
                if (!magic.contentEquals(RECORD_MAGIC) || buffer.get() != RECORD_VERSION) {
                    null
                } else {
                    val memory = buffer.getInt()
                    val iterations = buffer.getInt()
                    val parallelism = buffer.getInt()
                    if (memory in MIN_MEMORY_KIB..MAX_MEMORY_KIB && iterations in 1..MAX_RECORD_ITERATIONS && parallelism == 1) {
                        KdfParams(memoryKiB = memory, iterations = iterations, parallelism = parallelism)
                    } else {
                        null
                    }
                }
            }
        }
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        null
    }

    /** Saves [params] for later processes beside the vault. A failure leaves no usable record, and the caller keeps its cached parameters. */
    fun writeRecord(file: File, params: KdfParams) {
        if (params.memoryKiB !in MIN_MEMORY_KIB..MAX_MEMORY_KIB || params.iterations !in 1..MAX_RECORD_ITERATIONS || params.parallelism != 1) return
        val bytes = ByteBuffer.allocate(RECORD_BYTES)
            .put(RECORD_MAGIC)
            .put(RECORD_VERSION)
            .putInt(params.memoryKiB)
            .putInt(params.iterations)
            .putInt(params.parallelism)
            .array()
        try {
            file.parentFile?.mkdirs()
            writeAtomically(file, bytes)
            file.parentFile?.let { syncDirectory(it) }
        } catch (e: IOException) {
            // The next calibration tries again; this process uses the parameters it already has.
        } catch (e: SecurityException) {
            // Same as above.
        }
    }
}
