package app.lensly.core.vault

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.Test

/** The used-nonce registry refuses repeats, stays bounded and serializes concurrent claims. */
class UsedNoncesTest {
    private val key = ByteArray(32) { 0x51 }

    private fun keyOf(value: Int): ByteArray = ByteArray(32) { (value + it).toByte() }

    private fun nonce(value: Int): ByteArray = byteArrayOf(
        value.toByte(),
        (value ushr 8).toByte(),
        (value ushr 16).toByte(),
        (value ushr 24).toByte(),
        9, 8, 7, 6, 5, 4, 3, 2,
    )

    @Test
    fun evictsTheOldestNonceOfAKeyAtTheBound() {
        val registry = NonceRegistry(UsedNonces.MAX_KEYS, UsedNonces.MAX_NONCES_PER_KEY)
        for (value in 0 until UsedNonces.MAX_NONCES_PER_KEY) registry.claim(key, nonce(value))
        assertEquals(UsedNonces.MAX_NONCES_PER_KEY, registry.nonceCount(key))

        // This claim evicts nonce 0; claiming 0 then succeeds and evicts nonce 1.
        registry.claim(key, nonce(UsedNonces.MAX_NONCES_PER_KEY))
        assertEquals(UsedNonces.MAX_NONCES_PER_KEY, registry.nonceCount(key))
        registry.claim(key, nonce(0))
        assertEquals(UsedNonces.MAX_NONCES_PER_KEY, registry.nonceCount(key))

        assertFailsWith<NonceReuseException> { registry.claim(key, nonce(UsedNonces.MAX_NONCES_PER_KEY)) }
        assertFailsWith<NonceReuseException> { registry.claim(key, nonce(2)) }
    }

    @Test
    fun evictsTheLeastRecentlyUsedKeyAtTheBound() {
        val registry = NonceRegistry(UsedNonces.MAX_KEYS, UsedNonces.MAX_NONCES_PER_KEY)
        for (value in 0 until UsedNonces.MAX_KEYS) registry.claim(keyOf(value), nonce(value))
        assertEquals(UsedNonces.MAX_KEYS, registry.keyCount())
        // Touch key 0 so key 1 becomes the least recently used key.
        registry.claim(keyOf(0), nonce(1000))

        val extra = keyOf(UsedNonces.MAX_KEYS)
        registry.claim(extra, nonce(99))
        assertEquals(UsedNonces.MAX_KEYS, registry.keyCount())

        assertFailsWith<NonceReuseException> { registry.claim(keyOf(0), nonce(1000)) }
        // Key 1 was evicted, so the same nonce under it is accepted and evicts the new least recently used key.
        registry.claim(keyOf(1), nonce(1))
        assertEquals(UsedNonces.MAX_KEYS, registry.keyCount())
        assertFailsWith<NonceReuseException> { registry.claim(extra, nonce(99)) }
    }

    @Test
    fun concurrentClaimsUnderOneKeyAreSerialized() {
        val registry = NonceRegistry(UsedNonces.MAX_KEYS, UsedNonces.MAX_NONCES_PER_KEY)
        val threads = 8
        val perThread = 200
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val failures = AtomicInteger()
        val pool = Executors.newFixedThreadPool(threads)
        try {
            repeat(threads) { thread ->
                pool.submit {
                    try {
                        start.await()
                        for (index in 0 until perThread) registry.claim(key, nonce(thread * perThread + index))
                    } catch (e: Throwable) {
                        failures.incrementAndGet()
                    } finally {
                        done.countDown()
                    }
                }
            }
            start.countDown()
            assertTrue(done.await(10, TimeUnit.SECONDS), "all threads finished")
            assertEquals(0, failures.get())
            assertEquals(threads * perThread, registry.nonceCount(key))
            for (value in 0 until threads * perThread) {
                assertFailsWith<NonceReuseException> { registry.claim(key, nonce(value)) }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun concurrentClaimsOfOneNonceLetExactlyOneThrough() {
        val registry = NonceRegistry(UsedNonces.MAX_KEYS, UsedNonces.MAX_NONCES_PER_KEY)
        val threads = 16
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val accepted = AtomicInteger()
        val refused = AtomicInteger()
        val pool = Executors.newFixedThreadPool(threads)
        try {
            repeat(threads) {
                pool.submit {
                    try {
                        start.await()
                        registry.claim(key, nonce(7))
                        accepted.incrementAndGet()
                    } catch (e: NonceReuseException) {
                        refused.incrementAndGet()
                    } finally {
                        done.countDown()
                    }
                }
            }
            start.countDown()
            assertTrue(done.await(10, TimeUnit.SECONDS), "all threads finished")
            assertEquals(1, accepted.get())
            assertEquals(threads - 1, refused.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun worstCaseRetainedSizeStaysWithinTheBound() {
        val registry = NonceRegistry(UsedNonces.MAX_KEYS, UsedNonces.MAX_NONCES_PER_KEY)
        for (keyIndex in 0 until UsedNonces.MAX_KEYS) {
            val current = keyOf(keyIndex)
            for (value in 0 until UsedNonces.MAX_NONCES_PER_KEY) registry.claim(current, nonce(value))
        }
        assertEquals(UsedNonces.MAX_KEYS, registry.keyCount())
        assertEquals(UsedNonces.MAX_NONCES_PER_KEY, registry.nonceCount(keyOf(UsedNonces.MAX_KEYS - 1)))
        val bytes = registry.retainedBytes()
        assertTrue(bytes <= 20L * 1024 * 1024, "worst-case retained bytes $bytes")
    }
}
