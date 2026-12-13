package app.lumio.data.sched

import app.lensly.core.vault.VaultSessionClosed
import app.lumio.data.BTC
import app.lumio.data.Clock
import app.lumio.data.ETH
import app.lumio.data.FakeProvider
import app.lumio.data.config.Limits
import app.lumio.data.config.ProviderConfig
import app.lumio.data.provider.Broadcast
import app.lumio.data.provider.Http
import app.lumio.data.provider.NativeBalance
import app.lumio.data.provider.Ops
import app.lumio.data.provider.Provider
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.TipHeight
import app.lumio.data.provider.Trait
import app.lumio.evm.EvmOwnPending
import app.lumio.send.outcomeUnknown
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException // CI_ALLOW_NETWORK_REFERENCE: exception type only, used as a fixture; no network access
import java.net.SocketException // CI_ALLOW_NETWORK_REFERENCE: exception type only, used as a fixture; no network access
import java.net.SocketTimeoutException // CI_ALLOW_NETWORK_REFERENCE: exception type only, used as a fixture; no network access
import java.net.UnknownHostException // CI_ALLOW_NETWORK_REFERENCE: exception type only, used as a fixture; no network access
import javax.net.ssl.SSLHandshakeException
import kotlin.random.Random
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scheduler's admission, priority, failure and circuit rules, run in virtual time. */
class SchedulerTest {

    /**
     * The wake timers run in the test scope, not in backgroundScope: advanceUntilIdle() drives only foreground work, so a timer in
     * backgroundScope would never fire inside a test that advances time that way.
     */
    private fun TestScope.scheduler(vararg providers: Provider, configs: Map<String, ProviderConfig> = emptyMap()): Scheduler =
        Scheduler(
            providers = providers.toList(),
            configs = { configs },
            http = Http(OkHttpClient()),
            clock = Clock { testScheduler.currentTime },
            random = Random(7),
            scope = this,
        )

    private fun TestScope.provider(
        id: String,
        limits: Limits = FAST,
        latencyMs: Long = 0L,
        traits: Set<Trait> = setOf(Trait.KEYLESS),
    ): FakeProvider = FakeProvider(id, traits = traits, limits = limits, latencyMs = latencyMs, now = { testScheduler.currentTime })

    /** The error that [block] throws, or null when it returns. */
    private suspend fun failureOf(block: suspend () -> Any?): Throwable? =
        try {
            block()
            null
        } catch (e: Throwable) {
            e
        }

    @Test
    fun aTokenBucketSpacesCallsAtItsRate() = runTest {
        val a = provider("a", limits = Limits(rps = 10.0, burst = 1, maxConcurrent = 10))
        val s = scheduler(a)

        repeat(3) { launch { s.run(TipHeight(ETH)) } }
        advanceUntilIdle()

        assertEquals(listOf(0L, 100L, 200L), a.callTimes)
    }

    @Test
    fun aFullBucketLetsABurstThrough() = runTest {
        val a = provider("a", limits = Limits(rps = 1.0, burst = 3, maxConcurrent = 10))
        val s = scheduler(a)

        repeat(4) { launch { s.run(TipHeight(ETH)) } }
        advanceUntilIdle()

        assertEquals(listOf(0L, 0L, 0L, 1_000L), a.callTimes)
    }

    @Test
    fun theConcurrencyCapLimitsCallsInFlight() = runTest {
        val a = provider("a", limits = Limits(rps = 1_000.0, burst = 1_000, maxConcurrent = 2), latencyMs = 100L)
        val s = scheduler(a)

        repeat(5) { launch { s.run(TipHeight(ETH)) } }
        advanceUntilIdle()

        assertEquals(2, a.maxInFlight)
        assertEquals(listOf(0L, 0L, 100L, 100L, 200L), a.callTimes)
    }

    @Test
    fun theMostUrgentWaitingCallRunsFirst() = runTest {
        val a = provider("a", limits = Limits(rps = 1_000.0, burst = 1_000, maxConcurrent = 1), latencyMs = 100L)
        val s = scheduler(a)
        val finished = ArrayList<String>()

        launch {
            s.run(TipHeight(ETH), Priority.BACKGROUND)
            finished.add("background-1")
        }
        launch {
            s.run(TipHeight(ETH), Priority.BACKGROUND)
            finished.add("background-2")
        }
        launch {
            s.run(TipHeight(ETH), Priority.VISIBLE)
            finished.add("visible")
        }
        launch {
            s.run(TipHeight(ETH), Priority.FOREGROUND)
            finished.add("foreground")
        }
        advanceUntilIdle()

        assertEquals(listOf("background-1", "foreground", "visible", "background-2"), finished)
    }

    @Test
    fun aCancelledWaitingCallLeavesNoSlotBehind() = runTest {
        val a = provider("a", limits = Limits(rps = 1_000.0, burst = 1_000, maxConcurrent = 1), latencyMs = 100L)
        val s = scheduler(a)

        launch { s.run(TipHeight(ETH)) }
        val waiting = launch { s.run(TipHeight(ETH)) }
        advanceTimeBy(10)
        waiting.cancelAndJoin()
        advanceUntilIdle()

        assertEquals(100L, s.run(TipHeight(ETH)))
        assertEquals(2, a.calls)
    }

    /** A broadcast that finds its only provider cooling is refused before any request, so its outcome is not unknown. */
    @Test
    fun aBroadcastRefusedForCoolingNeverLeftAndItsOutcomeIsKnown() = runTest {
        val a = provider("a").apply { outcomes.add(ProviderError.RateLimited(retryAfterMs = 60_000)) }
        val s = scheduler(a)

        val first = runCatching { s.run(Broadcast(ETH, byteArrayOf(1))) }.exceptionOrNull()
        assertEquals(1, a.calls)
        assertTrue(first is ProviderError.Transient && first.neverSent)
        assertFalse(outcomeUnknown(first!!))

        val second = runCatching { s.run(Broadcast(ETH, byteArrayOf(1))) }.exceptionOrNull()
        assertEquals(1, a.calls)
        assertFalse(outcomeUnknown(second!!))
    }

    @Test
    fun aRateLimitedProviderIsLeftAtOnceAndCooledForRetryAfter() = runTest {
        val a = provider("a").apply { outcomes.add(ProviderError.RateLimited(retryAfterMs = 5_000)) }
        val b = provider("b")
        val s = scheduler(a, b, configs = PREFER_A)

        s.run(TipHeight(ETH))
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(1, a.calls)
        assertEquals(1, b.calls)

        s.run(TipHeight(ETH))
        assertEquals(1, a.calls)
        assertEquals(2, b.calls)

        advanceTimeBy(4_999)
        s.run(TipHeight(ETH))
        assertEquals(1, a.calls)

        advanceTimeBy(1)
        s.run(TipHeight(ETH))
        assertEquals(2, a.calls)
    }

    @Test
    fun aBackgroundCallWaitsForTheEarliestCooldownWhenEveryProviderIsCooled() = runTest {
        val a = provider("a").apply { outcomes.add(ProviderError.RateLimited(retryAfterMs = 5_000)) }
        val b = provider("b").apply { outcomes.add(ProviderError.RateLimited(retryAfterMs = 10_000)) }
        val s = scheduler(a, b, configs = PREFER_A)

        assertEquals(100L, s.run(TipHeight(ETH), Priority.BACKGROUND))

        assertEquals(5_000L, testScheduler.currentTime)
        assertEquals(2, a.calls)
        assertEquals(1, b.calls)
    }

    /**
     * #3811: the vault locks while a call waits for a cooldown, and the wake timer then reads the closed session. The failure must not leave the
     * timer's scope, and the call must end rather than wait for a grant that never comes. A scheduler built after the next unlock starts with no
     * waiters or cooldowns.
     */
    @Test
    fun aLockDuringACooldownWaitEndsTheCallAndRaisesNoFailure() = runTest {
        val a = provider("a").apply { outcomes.add(ProviderError.RateLimited(retryAfterMs = 60_000)) }
        var locked = false
        val raised = ArrayList<Throwable>()
        val timers = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, e -> raised.add(e) })
        val s = Scheduler(
            providers = listOf(a),
            configs = { if (locked) throw VaultSessionClosed() else emptyMap() },
            http = Http(OkHttpClient()),
            clock = Clock { testScheduler.currentTime },
            random = Random(7),
            scope = timers,
        )

        val call = async { failureOf { s.run(TipHeight(ETH), Priority.BACKGROUND) } }
        advanceTimeBy(1_000)
        assertFalse("The call waits for the cooldown.", call.isCompleted)

        locked = true
        advanceUntilIdle()

        assertTrue("The wake timer raises no failure: $raised", raised.isEmpty())
        assertTrue("The waiting call ends, it does not hang.", call.isCompleted)
        assertTrue("The waiting call is refused as a send that never left.", call.await() is ProviderError.Transient)

        locked = false
        val fresh = Scheduler(
            providers = listOf(provider("b")),
            configs = { emptyMap() },
            http = Http(OkHttpClient()),
            clock = Clock { testScheduler.currentTime },
            random = Random(7),
            scope = this,
        )
        assertEquals(100L, fresh.run(TipHeight(ETH)))
    }

    /**
     * A scheduler whose configs throw [VaultSessionClosed] once [locked] returns true. Its wake timers run on a scope that records in [raised] each
     * failure that escapes it.
     */
    private fun TestScope.lockableScheduler(raised: MutableList<Throwable>, locked: () -> Boolean, vararg providers: Provider): Scheduler {
        val timers = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, e -> raised.add(e) })
        return Scheduler(
            providers = providers.toList(),
            configs = { if (locked()) throw VaultSessionClosed() else emptyMap() },
            http = Http(OkHttpClient()),
            clock = Clock { testScheduler.currentTime },
            random = Random(7),
            scope = timers,
        )
    }

    /**
     * #3815: a call that finishes after the vault locks settles its slot through the same pump as every other call. The pump reads the closed
     * session while another call waits, and the finishing call keeps its own answer.
     */
    @Test
    fun aCallThatFinishesAfterTheLockReturnsItsAnswer() = runTest {
        val a = provider("a", limits = Limits(rps = 1_000.0, burst = 1_000, maxConcurrent = 1), latencyMs = 100L)
        var locked = false
        val raised = ArrayList<Throwable>()
        val s = lockableScheduler(raised, { locked }, a)

        val finishing = async { s.run(TipHeight(ETH)) }
        advanceTimeBy(10)
        async { failureOf { s.run(TipHeight(ETH)) } }
        advanceTimeBy(10)
        locked = true
        advanceUntilIdle()

        assertTrue("No failure escapes the scheduler: $raised", raised.isEmpty())
        assertEquals(100L, finishing.await())
    }

    /**
     * #3815: a call that waits for the slot of a call that finishes after the lock is refused as a send that never left. It does not wait for a
     * grant that never comes.
     */
    @Test
    fun aCallQueuedWhenTheVaultLocksIsRefusedAsNotSent() = runTest {
        val a = provider("a", limits = Limits(rps = 1_000.0, burst = 1_000, maxConcurrent = 1), latencyMs = 100L)
        var locked = false
        val raised = ArrayList<Throwable>()
        val s = lockableScheduler(raised, { locked }, a)

        val finishing = async { s.run(TipHeight(ETH)) }
        advanceTimeBy(10)
        val queued = async { failureOf { s.run(TipHeight(ETH)) } }
        advanceTimeBy(10)
        locked = true
        advanceUntilIdle()

        assertTrue("The queued call ends.", queued.isCompleted)
        val refusal = queued.await()
        assertTrue("The queued call is refused as a send that never left: $refusal", refusal is ProviderError.Transient && refusal.neverSent)
        assertEquals(100L, finishing.await())
        assertTrue("No failure escapes the scheduler: $raised", raised.isEmpty())
    }

    /**
     * #3815: a call cancelled while it waits after the lock ends as cancelled, and the call queued behind it is refused as a send that never left.
     */
    @Test
    fun aCallCancelledAfterTheLockEndsAndTheCallBehindItIsRefused() = runTest {
        val a = provider("a", limits = Limits(rps = 1_000.0, burst = 1_000, maxConcurrent = 1), latencyMs = 100L)
        var locked = false
        val raised = ArrayList<Throwable>()
        val s = lockableScheduler(raised, { locked }, a)

        val finishing = async { s.run(TipHeight(ETH)) }
        advanceTimeBy(10)
        val cancelled = launch { s.run(TipHeight(ETH)) }
        val behind = async { failureOf { s.run(TipHeight(ETH)) } }
        advanceTimeBy(10)
        locked = true
        cancelled.cancelAndJoin()
        advanceUntilIdle()

        assertTrue("No failure escapes the scheduler: $raised", raised.isEmpty())
        assertTrue("The call behind the cancelled one ends.", behind.isCompleted)
        val refusal = behind.await()
        assertTrue("The call behind it is refused as a send that never left: $refusal", refusal is ProviderError.Transient && refusal.neverSent)
        assertEquals(100L, finishing.await())
    }

    /**
     * #3815: a call that fails transiently after the vault locks ends with its own failure. Its retry is refused, and the closed session is not raised.
     */
    @Test
    fun aTransientFailureAfterTheLockEndsTheCallWithoutVaultSessionClosed() = runTest {
        val a = provider("a", latencyMs = 100L).apply { outcomes.add(ProviderError.Transient()) }
        var locked = false
        val raised = ArrayList<Throwable>()
        val s = lockableScheduler(raised, { locked }, a)

        val call = async { failureOf { s.run(TipHeight(ETH)) } }
        advanceTimeBy(50)
        locked = true
        advanceUntilIdle()

        assertTrue("No failure escapes the scheduler: $raised", raised.isEmpty())
        val failure = call.await()
        assertTrue("The call ends as a transient failure: $failure", failure is ProviderError.Transient)
    }

    @Test
    fun aTransientFailureMovesTheCallToTheNextCandidate() = runTest {
        val a = provider("a").apply { outcomes.add(ProviderError.Transient()) }
        val b = provider("b")
        val s = scheduler(a, b, configs = PREFER_A)

        assertEquals(100L, s.run(TipHeight(ETH)))

        assertEquals(1, a.calls)
        assertEquals(1, b.calls)
    }

    @Test
    fun aCallMakesAtMostThreeAttemptsAfterTransientFailures() = runTest {
        val a = provider("a").apply { repeat(3) { outcomes.add(ProviderError.Transient()) } }
        val s = scheduler(a)

        assertTrue(failureOf { s.run(TipHeight(ETH)) } is ProviderError.Transient)
        assertEquals(3, a.calls)
    }

    @Test
    fun theThreeAttemptsSpreadAcrossCandidates() = runTest {
        val a = provider("a").apply { repeat(5) { outcomes.add(ProviderError.Transient()) } }
        val b = provider("b").apply { repeat(5) { outcomes.add(ProviderError.Transient()) } }
        val s = scheduler(a, b, configs = PREFER_A)

        assertTrue(failureOf { s.run(TipHeight(ETH)) } is ProviderError.Transient)
        assertEquals(3, a.calls + b.calls)
    }

    @Test
    fun aBroadcastIsNotSentAgainAfterATransientFailure() = runTest {
        val a = provider("a").apply { outcomes.add(ProviderError.Transient()) }
        val b = provider("b")
        val s = scheduler(a, b, configs = PREFER_A)

        assertTrue(failureOf { s.run(Broadcast(ETH, byteArrayOf(1))) } is ProviderError.Transient)

        assertEquals(1, a.calls)
        assertEquals(0, b.calls)
    }

    @Test
    fun aBroadcastThatTimesOutIsNotSentAgain() = runTest {
        val a = provider("a", latencyMs = Priority.FOREGROUND.deadlineMs + 1)
        val b = provider("b")
        val s = scheduler(a, b, configs = PREFER_A)

        assertTrue(failureOf { s.run(Broadcast(ETH, byteArrayOf(1)), Priority.FOREGROUND) } is ProviderError.Transient)

        assertEquals(1, a.calls)
        assertEquals(0, b.calls)
    }

    /**
     * #3379 (Send Again): [Scheduler.runOnEach] sends a broadcast to every enabled provider that serves it, once each, and keeps each one's outcome: a
     * provider that times out is not asked again and does not stop the others, and a provider that does not serve broadcasts is not asked.
     */
    @Test
    fun runOnEachAsksEveryProviderOnceAndKeepsEachOutcome() = runTest {
        val a = provider("a").apply { outcomes.add(ProviderError.Transient(SocketTimeoutException("read timed out"))) }
        val b = provider("b")
        val c = FakeProvider("c", ops = setOf(Ops.BTC_TIP_HEIGHT))
        val each = scheduler(a, b, c, configs = PREFER_A).runOnEach(Broadcast(ETH, byteArrayOf(1)), Priority.FOREGROUND)

        assertEquals(listOf(1, 1, 0), listOf(a.calls, b.calls, c.calls))
        assertEquals(2, each.size)
        assertTrue(each.single { it.isFailure }.exceptionOrNull() is ProviderError.Transient)
        assertEquals("0xtx", each.single { it.isSuccess }.getOrNull())
    }

    /**
     * #3379 review: Send Again asks only the providers the router offers. A broadcast goes to the MEV-protected providers alone while one is enabled, a
     * FALLBACK_ONLY provider is asked only when no other can serve, and an enabled owner's server is the only provider asked.
     */
    @Test
    fun runOnEachAsksOnlyTheProvidersTheRouterOffers() = runTest {
        val shielded = provider("shielded", traits = setOf(Trait.KEYLESS, Trait.MEV_PROTECTED))
        val open = provider("open")
        val fallback = provider("fallback", traits = setOf(Trait.KEYLESS, Trait.FALLBACK_ONLY))
        val s = scheduler(shielded, open, fallback)

        s.runOnEach(Broadcast(ETH, byteArrayOf(1)), Priority.FOREGROUND)
        assertEquals(listOf(1, 0, 0), listOf(shielded.calls, open.calls, fallback.calls))
        s.runOnEach(NativeBalance(ETH, "0x0"), Priority.FOREGROUND)
        assertEquals(listOf(2, 1, 0), listOf(shielded.calls, open.calls, fallback.calls))

        val own = provider("own", traits = setOf(Trait.OWN_SERVER))
        val public = provider("public")
        scheduler(own, public).runOnEach(NativeBalance(ETH, "0x0"), Priority.FOREGROUND)
        assertEquals(listOf(1, 0), listOf(own.calls, public.calls))
    }

    /** #3379 review: each call of a fan-out stays on its own provider. A protected provider that cools down never hands the broadcast to a public one. */
    @Test
    fun runOnEachKeepsEachCallOnItsProvider() = runTest {
        val first = provider("first", traits = setOf(Trait.KEYLESS, Trait.MEV_PROTECTED)).apply { outcomes.add(ProviderError.RateLimited(retryAfterMs = 60_000)) }
        val second = provider("second", traits = setOf(Trait.KEYLESS, Trait.MEV_PROTECTED))
        val open = provider("open")

        scheduler(first, second, open).runOnEach(Broadcast(ETH, byteArrayOf(1)), Priority.FOREGROUND)

        assertEquals(listOf(1, 1, 0), listOf(first.calls, second.calls, open.calls))
    }

    /**
     * #3409 review: a broadcast cancelled while it waits for a provider never left, so [EvmOwnPending.recordingBroadcast] stores nothing; one cancelled
     * after a provider was asked may have left, and is stored.
     */
    @Test
    fun aBroadcastCancelledBeforeAnyProviderIsAskedIsNotRecorded() = runTest {
        val a = provider("a", limits = Limits(rps = 1_000.0, burst = 1_000, maxConcurrent = 1), latencyMs = 10_000L)
        val s = scheduler(a)
        var recorded = 0
        fun TestScope.recordedBroadcast() = launch {
            EvmOwnPending.recordingBroadcast(record = { recorded++ }) { s.run(Broadcast(ETH, byteArrayOf(1)), Priority.FOREGROUND) }
        }

        val busy = launch { s.run(TipHeight(ETH), Priority.FOREGROUND) }
        advanceTimeBy(1_000)
        val waiting = recordedBroadcast()
        advanceTimeBy(1_000)
        waiting.cancelAndJoin()
        assertEquals(1, a.calls)
        assertEquals(0, recorded)

        busy.join()
        val sending = recordedBroadcast()
        advanceTimeBy(1_000)
        sending.cancelAndJoin()
        assertEquals(2, a.calls)
        assertEquals(1, recorded)
    }

    /** Sends a broadcast whose first provider fails with [cause], and says whether the second provider was asked. */
    private suspend fun TestScope.failsOver(cause: IOException): Boolean {
        val a = provider("a").apply { outcomes.add(ProviderError.Transient(cause)) }
        val b = provider("b")
        failureOf { scheduler(a, b, configs = PREFER_A).run(Broadcast(ETH, byteArrayOf(1))) }
        assertEquals(1, a.calls)
        return b.calls == 1
    }

    @Test
    fun aBroadcastThatNeverLeftMovesToTheNextCandidate() = runTest {
        assertTrue(failsOver(UnknownHostException("rpc.example")))
        assertTrue(failsOver(ConnectException("Connection refused")))
        assertTrue(failsOver(SSLHandshakeException("Handshake failed")))
    }

    @Test
    fun aBroadcastThatMayHaveLeftIsNotSentAgain() = runTest {
        assertFalse(failsOver(SocketTimeoutException("timeout")))
        assertFalse(failsOver(SocketException("Connection reset")))
        assertFalse(failsOver(IOException("unexpected end of stream")))
    }

    @Test
    fun aBroadcastWhoseRefusedConnectionHidesAnEarlierDroppedOneIsNotSentAgain() = runTest {
        assertFalse(failsOver(ConnectException("Failed to connect").apply { addSuppressed(IOException("unexpected end of stream")) }))
        assertTrue(failsOver(ConnectException("Failed to connect").apply { addSuppressed(ConnectException("Connection refused")) }))
    }

    @Test
    fun aBroadcastWhoseSuccessAnswerCannotBeReadIsNotSentAgain() = runTest {
        val a = provider("a").apply { outcomes.add(ProviderError.Unreadable("The endpoint sent no result.")) }
        val b = provider("b")
        val s = scheduler(a, b, configs = PREFER_A)

        assertTrue(failureOf { s.run(Broadcast(ETH, byteArrayOf(1))) } is ProviderError.Unreadable)

        assertEquals(1, a.calls)
        assertEquals(0, b.calls)
    }

    @Test
    fun aReadWhoseAnswerCannotBeReadMovesToTheNextCandidate() = runTest {
        val a = provider("a").apply { outcomes.add(ProviderError.Unreadable("The endpoint sent no result.")) }
        val b = provider("b")
        val s = scheduler(a, b, configs = PREFER_A)

        assertEquals(100L, s.run(TipHeight(ETH)))

        assertEquals(1, b.calls)
    }

    @Test
    fun aBroadcastThatAProviderRefusesMovesToTheNextCandidate() = runTest {
        val a = provider("a").apply { outcomes.add(ProviderError.Fatal("The key was rejected.")) }
        val b = provider("b")
        val s = scheduler(a, b, configs = PREFER_A)

        assertEquals("0xtx", s.run(Broadcast(ETH, byteArrayOf(1))))

        assertEquals(1, a.calls)
        assertEquals(1, b.calls)
    }

    @Test
    fun aBroadcastThatAProviderRateLimitsMovesToTheNextCandidate() = runTest {
        val a = provider("a").apply { outcomes.add(ProviderError.RateLimited(retryAfterMs = 5_000)) }
        val b = provider("b")
        val s = scheduler(a, b, configs = PREFER_A)

        assertEquals("0xtx", s.run(Broadcast(ETH, byteArrayOf(1))))

        assertEquals(1, a.calls)
        assertEquals(1, b.calls)
    }

    @Test
    fun aTimedOutProviderIsPassedOverAtOnceAndForThirtySeconds() = runTest {
        val a = provider("a").apply { outcomes.add(ProviderError.Transient(InterruptedIOException("The call timed out."))) }
        val b = provider("b")
        val s = scheduler(a, b, configs = PREFER_A)

        assertEquals(100L, s.run(TipHeight(ETH)))
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(1, a.calls)
        assertEquals(1, b.calls)

        repeat(10) { s.run(TipHeight(ETH)) }
        advanceTimeBy(29_999)
        s.run(TipHeight(ETH))
        assertEquals(1, a.calls)
        assertEquals(12, b.calls)

        advanceTimeBy(1)
        s.run(TipHeight(ETH))
        assertEquals(2, a.calls)
        s.run(TipHeight(ETH))
        assertEquals(3, a.calls)
        assertEquals(12, b.calls)
    }

    @Test
    fun aProviderThatTimesOutAgainIsPassedOverForTwiceAsLong() = runTest {
        val a = provider("a").apply { repeat(2) { outcomes.add(ProviderError.Transient()) } }
        val b = provider("b")
        val s = scheduler(a, b, configs = PREFER_A)

        s.run(TipHeight(ETH))
        advanceTimeBy(30_000)
        s.run(TipHeight(ETH))
        assertEquals(2, a.calls)

        advanceTimeBy(59_999)
        s.run(TipHeight(ETH))
        assertEquals(2, a.calls)

        advanceTimeBy(1)
        s.run(TipHeight(ETH))
        assertEquals(3, a.calls)
    }

    @Test
    fun aRateLimitWithoutRetryAfterCoolsForThirtySecondsThenSixty() = runTest {
        val a = provider("a").apply { repeat(2) { outcomes.add(ProviderError.RateLimited()) } }
        val b = provider("b")
        val s = scheduler(a, b, configs = PREFER_A)

        s.run(TipHeight(ETH))
        advanceTimeBy(29_999)
        s.run(TipHeight(ETH))
        assertEquals(1, a.calls)

        advanceTimeBy(1)
        s.run(TipHeight(ETH))
        assertEquals(2, a.calls)

        advanceTimeBy(59_999)
        s.run(TipHeight(ETH))
        assertEquals(2, a.calls)

        advanceTimeBy(1)
        s.run(TipHeight(ETH))
        assertEquals(3, a.calls)
    }

    @Test
    fun fiveFailuresInARowOpenTheCircuitOfASoleProvider() = runTest {
        val a = provider("a").apply { repeat(5) { outcomes.add(ProviderError.Transient()) } }
        val s = scheduler(a)

        assertTrue(failureOf { s.run(TipHeight(ETH)) } is ProviderError.Transient)
        assertEquals(3, a.calls)
        // The fifth failure, in this call, opens the circuit. The call's last attempt then waits out the 60 s, and its probe succeeds.
        assertEquals(100L, s.run(TipHeight(ETH), Priority.BACKGROUND))
        assertEquals(6, a.calls)
        assertTrue(testScheduler.currentTime >= 60_000L)
    }

    @Test
    fun aSoleProviderIsProbedAfterItsCircuitOpensAndRecoversOnSuccess() = runTest {
        val a = provider("a").apply { repeat(5) { outcomes.add(ProviderError.Transient()) } }
        val s = scheduler(a)
        failureOf { s.run(TipHeight(ETH)) }

        // The fifth failure, in this call, opens the circuit. The call's last attempt then waits out the 60 s, and its probe succeeds.
        assertEquals(100L, s.run(TipHeight(ETH), Priority.BACKGROUND))
        assertEquals(6, a.calls)
        assertEquals(100L, s.run(TipHeight(ETH)))
        assertEquals(7, a.calls)
        assertEquals(0L, s.statusOf("a")?.circuitOpenMs)
    }

    @Test
    fun aProviderThatDoesNotServeTheNetworkOrTheOperationIsNeverSent() = runTest {
        val a = FakeProvider("a", networks = setOf(ETH), ops = setOf(Ops.BTC_TIP_HEIGHT))
        val s = scheduler(a)

        assertTrue(failureOf { s.run(TipHeight(BTC)) } is ProviderError.Unsupported)
        assertTrue(failureOf { s.run(NativeBalance(ETH, "0x0")) } is ProviderError.Unsupported)
        assertEquals(0, a.calls)
    }

    @Test
    fun aKeyRequiredProviderIsSkippedUntilItHasAKey() = runTest {
        val a = FakeProvider("a", traits = setOf(Trait.KEY_REQUIRED))

        assertTrue(failureOf { scheduler(a).run(TipHeight(ETH)) } is ProviderError.Unsupported)
        assertEquals(0, a.calls)

        val keyed = scheduler(a, configs = mapOf("a" to ProviderConfig(apiKey = "fake-key")))
        assertEquals(100L, keyed.run(TipHeight(ETH)))
        assertEquals(1, a.calls)
    }

    @Test
    fun aCallGivesUpAfterThreeRateLimitedAttempts() = runTest {
        // Every answer is a 429, so each attempt waits out its 1 s cooldown. A call that is refused three times gives up.
        val a = provider("a").apply { repeat(5) { outcomes.add(ProviderError.RateLimited(retryAfterMs = 1_000)) } }
        val s = scheduler(a)

        assertTrue(failureOf { s.run(TipHeight(ETH)) } is ProviderError.RateLimited)
        assertEquals(3, a.calls)
    }

    @Test
    fun aCallOnScreenFailsAtOnceWhenEveryProviderIsCoolingForLongerThanFiveSeconds() = runTest {
        for (priority in listOf(Priority.FOREGROUND, Priority.VISIBLE)) {
            val a = provider("a").apply { outcomes.add(ProviderError.RateLimited(retryAfterMs = 60_000)) }
            val b = provider("b").apply { outcomes.add(ProviderError.RateLimited(retryAfterMs = 60_000)) }
            val s = scheduler(a, b, configs = PREFER_A)

            assertTrue(failureOf { s.run(TipHeight(ETH), priority) } is ProviderError.Transient)
            assertEquals(0L, testScheduler.currentTime)
            assertEquals(1, a.calls)
            assertEquals(1, b.calls)
        }
    }

    @Test
    fun aCallOnScreenWaitsOutACooldownOfFiveSecondsOrLess() = runTest {
        val a = provider("a").apply { outcomes.add(ProviderError.RateLimited(retryAfterMs = 5_000)) }
        val b = provider("b").apply { outcomes.add(ProviderError.RateLimited(retryAfterMs = 5_000)) }
        val s = scheduler(a, b, configs = PREFER_A)

        assertEquals(100L, s.run(TipHeight(ETH), Priority.FOREGROUND))
        assertEquals(5_000L, testScheduler.currentTime)
    }

    @Test
    fun aCallOnScreenFailsAtOnceWhenTheOnlyProviderHasAnOpenCircuit() = runTest {
        val a = provider("a").apply { repeat(5) { outcomes.add(ProviderError.Transient()) } }
        val s = scheduler(a)
        failureOf { s.run(TipHeight(ETH), Priority.FOREGROUND) }

        // The fifth failure, in this call, opens the circuit for 60 s. The call's next attempt is refused rather than waiting that out.
        assertTrue(failureOf { s.run(TipHeight(ETH), Priority.FOREGROUND) } is ProviderError.Transient)
        assertEquals(5, a.calls)
    }

    private companion object {
        val FAST = Limits(rps = 1_000.0, burst = 1_000, maxConcurrent = 100)

        /** Provider "a" is tried before "b". */
        val PREFER_A = mapOf("a" to ProviderConfig(priority = 0), "b" to ProviderConfig(priority = 1))
    }
}
