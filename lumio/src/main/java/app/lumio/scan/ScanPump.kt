package app.lumio.scan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Decodes the scanned texts of one route on a single background thread, so a frame never blocks the main thread (issue #3727).
 * Each step goes back to the main thread in the order its text arrived. A step is dropped when its scan is no longer current
 * by the time it arrives, and after the route leaves ([close]), so a frame queued for an old scan never changes the new one.
 */
class ScanPump internal constructor(private val main: Executor) {
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()

    /** Read and written on the main thread only. */
    private var closed = false

    /**
     * Queues [text] for [decode] on the background thread, and hands the step to [deliver] on the main thread, unless the route
     * has left or [isCurrent] is false by then. Call it on the main thread.
     */
    fun <S> submit(text: String, isCurrent: () -> Boolean, decode: (String) -> S, deliver: (S) -> Unit) {
        if (closed) return
        worker.execute {
            val step = decode(text)
            main.execute { if (!closed && isCurrent()) deliver(step) }
        }
    }

    /** Stops the background thread and drops what is still queued. Call it on the main thread when the route leaves. */
    fun close() {
        closed = true
        worker.shutdownNow()
    }
}

/** The pump of a route. It is closed when the route leaves composition. */
@Composable
fun rememberScanPump(): ScanPump {
    val main = ContextCompat.getMainExecutor(LocalContext.current)
    val pump = remember { ScanPump(main) }
    DisposableEffect(pump) { onDispose { pump.close() } }
    return pump
}
