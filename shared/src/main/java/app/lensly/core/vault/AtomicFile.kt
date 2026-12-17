package app.lensly.core.vault

import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * Writes [bytes] to a synced temp file beside [target] and returns it. The name is unique, so a stale or planted
 * `<name>.tmp` is neither written nor renamed over [target]. A failed write deletes the temp file.
 * Nothing at [target] changes until [commitTemp] runs.
 * Used by :vault.
 */
fun writeTemp(target: File, bytes: ByteArray): File {
    val temp = File.createTempFile("${target.name}.", ".tmp", target.parentFile)
    try {
        FileOutputStream(temp).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
    } catch (e: Throwable) {
        temp.delete()
        throw e
    }
    return temp
}

/**
 * Atomically renames [temp] over [target], so a reader sees either the old file or the new one. A failed rename
 * deletes [temp].
 * Used by :vault.
 */
fun commitTemp(temp: File, target: File) {
    try {
        Files.move(
            temp.toPath(),
            target.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    } catch (e: Throwable) {
        temp.delete()
        throw e
    }
}

private val ATOMIC_WRITE_LOCK = Any()

/**
 * Runs [block] while no [writeAtomically] is half way in this process. The sweeps of temp files that a kill left take it around each listing and
 * shred, so a session's live write never loses its temp (#4304, #4305). It is the innermost lock: nothing else is taken inside it.
 */
fun <T> whileNoAtomicWrite(block: () -> T): T = synchronized(ATOMIC_WRITE_LOCK) { block() }

/** [writeTemp] followed by [commitTemp], with no sweep of temp files running between them. Used by :vault. */
fun writeAtomically(target: File, bytes: ByteArray) {
    whileNoAtomicWrite { commitTemp(writeTemp(target, bytes), target) }
}

/**
 * Replaces [target] with [bytes] as [writeAtomically] does, and overwrites the old file in place (best effort, see [overwriteBestEffort])
 * after the new bytes are synced and before the rename, so the old bytes do not stay in freed storage (#3669). For a file whose old bytes
 * still open under a key that stays, such as a sealed Vault Key. A stop between the overwrite and the rename leaves [target] as random
 * bytes, so only a file that may be lost that way uses it. Used by :vault.
 */
fun replaceOverwritingOld(target: File, bytes: ByteArray) {
    val temp = writeTemp(target, bytes)
    overwriteBestEffort(target)
    commitTemp(temp, target)
}

/** Syncs [dir] itself, so a file created or renamed in it is still there after a power cut. Used by :vault. */
fun syncDirectory(dir: File) {
    FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
}
