package app.lumio.scan

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import org.junit.Test

class ScanPumpTest {
    /** The test's main thread: a delivery is queued here, and runs when the test takes it. */
    private val mainQueue = LinkedBlockingQueue<Runnable>()
    private val main = Executor { mainQueue.add(it) }

    /** Takes the next step posted to the main thread, and returns it without running it. */
    private fun nextPosted(): Runnable = mainQueue.poll(5, TimeUnit.SECONDS) ?: error("no step was posted to the main thread")

    @Test
    fun decodesOffTheMainThreadAndDeliversInArrivalOrder() {
        val pump = ScanPump(main)
        val decodedOn = ConcurrentLinkedQueue<Thread>()
        val delivered = mutableListOf<String>()
        for (text in listOf("a", "b", "c")) {
            pump.submit(text, isCurrent = { true }, decode = { decodedOn += Thread.currentThread(); it.uppercase() }) { delivered += it }
        }
        repeat(3) { nextPosted().run() }
        assertEquals(listOf("A", "B", "C"), delivered)
        assertEquals(3, decodedOn.size)
        assertEquals(1, decodedOn.toSet().size, "the decodes ran on more than one thread")
        assertFalse(decodedOn.any { it === Thread.currentThread() }, "a text was decoded on the main thread")
        pump.close()
    }

    @Test
    fun aStepWhoseScanIsNoLongerCurrentIsDropped() {
        val pump = ScanPump(main)
        var current = true
        val delivered = mutableListOf<String>()
        pump.submit("old", isCurrent = { current }, decode = { it }) { delivered += it }
        val old = nextPosted()
        // The route starts a new scan before the old scan's step reaches the main thread.
        current = false
        old.run()
        assertEquals(emptyList(), delivered)
        pump.close()
    }

    @Test
    fun aStepThatArrivesAfterTheRouteLeftIsDropped() {
        val pump = ScanPump(main)
        val delivered = mutableListOf<String>()
        pump.submit("queued", isCurrent = { true }, decode = { it }) { delivered += it }
        val posted = nextPosted()
        // The route leaves before the main thread takes the step.
        pump.close()
        posted.run()
        assertEquals(emptyList(), delivered)
        // A text sent after the route left is neither decoded nor posted.
        pump.submit("after", isCurrent = { true }, decode = { it }) { delivered += it }
        assertNull(mainQueue.poll(200, TimeUnit.MILLISECONDS))
        assertEquals(emptyList(), delivered)
    }
}
