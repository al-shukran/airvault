package app.lumio.data.sched

import app.lensly.core.vault.VaultSessionClosed
import app.lumio.data.Clock
import app.lumio.data.cache.Cache
import app.lumio.data.cache.CachePolicy
import app.lumio.data.cache.CacheUse
import app.lumio.data.cache.MAX_VALUE_BYTES
import app.lumio.data.config.ProviderConfig
import app.lumio.data.net.NetworkId
import app.lumio.data.provider.Broadcast
import app.lumio.data.provider.Http
import app.lumio.data.provider.NotSent
import app.lumio.data.provider.OpKey
import app.lumio.data.provider.Provider
import app.lumio.data.provider.ProviderError
import app.lumio.data.provider.Request
import app.lumio.data.route.ProviderState
import app.lumio.data.route.Router
import app.lumio.data.route.isEligible
import app.lumio.data.route.offeredOf
import java.io.IOException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable

/**
 * Whether a [Broadcast] run in a context that holds this element may have reached a provider (#3409): the scheduler sets [queued] when it takes the
 * broadcast and [asked] right before it hands the bytes to a provider. A broadcast the scheduler took and never handed to a provider did not leave.
 */
class BroadcastDeparture : AbstractCoroutineContextElement(Key) {
    @Volatile
    internal var queued = false

    @Volatile
    internal var asked = false

    /** False only when the scheduler took the broadcast and gave it to no provider. */
    val mayHaveLeft: Boolean get() = !queued || asked

    companion object Key : CoroutineContext.Key<BroadcastDeparture>
}

/**
 * How urgent a provider call is. When a slot frees, the most urgent waiting call takes it. [deadlineMs] is how long one request of this priority may
 * take once it is sent, before it fails as [ProviderError.Transient]. Time spent queued behind rate limits does not count. A call on screen gives up
 * sooner than a background scan.
 */
@Serializable
enum class Priority(internal val rank: Int, val deadlineMs: Long) {
    FOREGROUND(0, 30_000L),
    VISIBLE(1, 30_000L),
    BACKGROUND(2, 120_000L),
}

/**
 * The one scheduler for provider calls. [run] checks the cache, routes the request, and admits it through the provider's token bucket and
 * concurrency cap. Failures are handled as follows:
 * - [ProviderError.RateLimited] cools the provider, for its Retry-After or else an exponential backoff from 30 s (cap 5 min). The call moves to the
 *   next candidate at once. When every candidate is cooling, the call waits for the earliest cooldown. A call on screen that would wait longer than
 *   [FAIL_FAST_WAIT_MS] fails at once as [ProviderError.Transient] instead.
 * - [ProviderError.Transient], and an [IOException] such as a timeout, passes the provider over: the other candidates go first, for an exponential
 *   penalty from 30 s (cap 5 min) that counts the transient failures in a row. The call moves to the next candidate at once, or after a jittered
 *   backoff when no other provider is left for it. A call makes at most three attempts that fail, rate-limited or transient.
 * - A [Broadcast] is never sent again after a transient failure or a timeout, or after a success answer that cannot be read ([ProviderError.Unreadable]):
 *   the provider may have accepted it, and a second send would be refused as already known. It fails with that error. A broadcast that never left
 *   ([ProviderError.Transient.neverSent]), and a rate-limited or refused broadcast, still move to the next candidate.
 * - Five transient failures in a row open the provider's circuit for 60 s. Then one probe call goes out. A successful probe closes the circuit,
 *   and a failed one opens it again.
 * - [ProviderError.Unsupported] and [ProviderError.Fatal] skip the provider for that call only. [ProviderError.NotFound] is an answer.
 *
 * Each request has a deadline set by its [Priority]. The clock starts when the request is sent, so time queued behind rate limits does not count.
 * A request that runs past its deadline fails as [ProviderError.Transient]. A provider that sends more than one HTTP request in a call pays for each
 * request after the first from the same token bucket (see [Http.charge]), so its requests stay within the rate.
 *
 * Time comes from [clock] and jitter from [random], so tests run in virtual time. [scope] runs the timers that wake waiting calls. [cache] is read
 * for the open vault, and it is null while the vault is locked, when only uncached calls can run.
 */
class Scheduler(
    providers: List<Provider>,
    private val configs: () -> Map<String, ProviderConfig>,
    private val http: Http,
    private val clock: Clock,
    private val random: Random,
    private val scope: CoroutineScope,
    private val cache: () -> Cache? = { null },
) {
    private val all: List<Provider> = providers.toList()
    private val router = Router(all)
    private val mutex = Mutex()
    private val lanes = HashMap<Pair<String, String?>, Lane>()
    private val health = HashMap<String, Health>()
    private val waiters = ArrayList<Waiter>()
    private var nextSeq = 0L
    private var wakeGen = 0L

    private val state = object : ProviderState {
        override fun available(providerId: String, nowMs: Long): Boolean = health[providerId]?.available(nowMs) ?: true

        override fun score(providerId: String, nowMs: Long): Double = health[providerId]?.score(nowMs) ?: 0.0

        override fun penalized(providerId: String, nowMs: Long): Boolean = health[providerId]?.penalized(nowMs) ?: false
    }

    init {
        require(all.map { it.id }.toSet().size == all.size) { "Provider ids must be unique." }
    }

    /**
     * What this scheduler knows about [providerId] now, or null when it does not hold that provider. The lock keeps the read from racing the calls,
     * so the settings screen may call it from any coroutine.
     */
    suspend fun statusOf(providerId: String): ProviderHealth? {
        if (all.none { it.id == providerId }) return null
        return mutex.withLock {
            val now = clock.nowMs()
            health[providerId]?.snapshot(now) ?: ProviderHealth(score = null, coolingMs = 0L, circuitOpenMs = 0L)
        }
    }

    /** Whether an enabled provider can serve [req] by its settings and traits, whatever its health is now. A switched-off source serves nothing. */
    fun serves(req: Request<*>): Boolean {
        val current = configs()
        return all.any { isEligible(it, req.net, req.op, current) }
    }

    /**
     * Serves [req] at [priority]. With [cacheUse] and an open cache, a stored value is returned without a call, and a value that a provider returns
     * is stored when [CacheUse.keep] accepts it. Without a cache the request is simply sent.
     *
     * @throws ProviderError.Unsupported when no enabled provider can serve the request. Otherwise it throws the error of the last candidate, and
     * [ProviderError.Transient] when a request passes its deadline.
     */
    suspend fun <T> run(req: Request<T>, priority: Priority = Priority.VISIBLE, cacheUse: CacheUse<T>? = null): T {
        val store = if (cacheUse == null) null else cache()
        if (cacheUse != null && store != null && cacheUse.policy !is CachePolicy.LastKnown) {
            store.get(cacheUse.policy, cacheUse.key)?.let { entry ->
                // A stored value that does not decode is a miss: the call is made again and the value replaced.
                runCatching { cacheUse.codec.decode(entry.value) }.onSuccess { return it }
            }
        }
        val value = call(req, priority)
        if (cacheUse != null && store != null && cacheUse.keep(value)) {
            // A value too large for the cache is answered but not kept, so the next call reads it again.
            val encoded = cacheUse.codec.encode(value)
            if (encoded.size <= MAX_VALUE_BYTES) store.put(cacheUse.policy, cacheUse.key, encoded)
        }
        return value
    }

    /**
     * Serves [req] at [priority] on each enabled provider that can serve it by its settings and traits and that the router's rules offer ([offeredOf]:
     * an owner's server alone, MEV-protected providers alone for an EVM broadcast, FALLBACK_ONLY ones only when no other can serve), one call per
     * provider, all at once, and returns each one's outcome: its answer, or the [ProviderError] it ended with. A call to one provider fails over to no
     * other, and fails as [run] fails (a [Broadcast] is never sent twice to one provider). Empty when no enabled provider can serve the request.
     */
    suspend fun <T> runOnEach(req: Request<T>, priority: Priority = Priority.VISIBLE): List<Result<T>> {
        val current = configs()
        val each = offeredOf(all.filter { isEligible(it, req.net, req.op, current) }, req.net, req.op).map { it.id }
        val ids = all.mapTo(HashSet()) { it.id }
        return coroutineScope {
            each.map { id ->
                async {
                    try {
                        Result.success(call(req, priority, excludedFirst = ids - id))
                    } catch (e: ProviderError) {
                        Result.failure(e)
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun <T> call(req: Request<T>, priority: Priority, excludedFirst: Set<String> = emptySet()): T {
        val departure = if (req is Broadcast) currentCoroutineContext()[BroadcastDeparture] else null
        departure?.queued = true
        val tried = HashSet<String>()
        val excluded = HashSet(excludedFirst)
        var failedAttempts = 0
        var lastError: ProviderError? = null
        while (true) {
            val grant = acquire(req, priority, excluded, tried, lastError)
            departure?.asked = true
            val started = clock.nowMs()
            val result = try {
                val value = withTimeout(priority.deadlineMs) {
                    grant.provider.execute(req, grant.cfg, Http(clientFor(req)) { takeExtraToken(grant.lane) })
                }
                Result.success(value)
            } catch (e: ProviderError) {
                Result.failure(e)
            } catch (e: TimeoutCancellationException) {
                Result.failure(ProviderError.Transient(e))
            } catch (e: IOException) {
                Result.failure(ProviderError.Transient(e))
            } catch (e: Throwable) {
                settle(grant, Outcome.Abandoned)
                throw e
            }
            val elapsed = clock.nowMs() - started
            if (result.isSuccess) {
                settle(grant, Outcome.Served(elapsed))
                return result.getOrThrow()
            }
            val failure = result.exceptionOrNull() as ProviderError
            if (failure is ProviderError.NotFound) {
                settle(grant, Outcome.Served(elapsed))
                throw failure
            }
            settle(grant, Outcome.Failed(failure))
            lastError = failure
            // A broadcast that ends unanswered may have been accepted, and a second send of it would come back "already known". The owner sees the failure.
            if (req is Broadcast && (failure is ProviderError.Unreadable || failure is ProviderError.Transient && !failure.neverSent)) throw failure
            // A rate-limited attempt waits for a cooldown, and that wait is not timed, so every failed attempt counts toward MAX_ATTEMPTS.
            if (failure is ProviderError.RateLimited || failure is ProviderError.Transient) {
                failedAttempts++
                if (failedAttempts >= MAX_ATTEMPTS) throw failure
            }
            when (failure) {
                is ProviderError.RateLimited -> Unit
                is ProviderError.Transient -> {
                    tried.add(grant.provider.id)
                    // A failover to a provider this call has not tried goes at once. Only a retry with no such provider backs off first.
                    if (!untriedLeft(req, tried, excluded)) delay(jitterMs(backoffMs(BASE_MS, failedAttempts)))
                }
                is ProviderError.Unsupported, is ProviderError.Fatal -> excluded.add(grant.provider.id)
                is ProviderError.NotFound -> throw failure
            }
        }
    }

    /**
     * The client of one call. A [Broadcast] does not retry on a connection failure: OkHttp would send the same POST again on a fresh connection,
     * and the scheduler could not tell. It shares the pool of [http], so only the retry differs.
     */
    private fun clientFor(req: Request<*>) = if (req is Broadcast) http.client.newBuilder().retryOnConnectionFailure(false).build() else http.client

    /**
     * True when a provider that this call has not tried can serve it now. Router is not asked, since its rotation would move on. A locked vault
     * reads no configs, so the retry goes at once and [pumpLocked] refuses it.
     */
    private suspend fun untriedLeft(req: Request<*>, tried: Set<String>, excluded: Set<String>): Boolean = mutex.withLock {
        val now = clock.nowMs()
        val current = try {
            configs()
        } catch (e: VaultSessionClosed) {
            return@withLock true
        }
        all.any { p ->
            p.id !in tried && p.id !in excluded && isEligible(p, req.net, req.op, current) && state.available(p.id, now)
        }
    }

    /** Waits until a provider can take the call. Throws the last error, or [ProviderError.Unsupported], when none can serve it. */
    private suspend fun acquire(
        req: Request<*>,
        priority: Priority,
        excluded: Set<String>,
        tried: Set<String>,
        lastError: ProviderError?,
    ): Grant {
        val waiter = mutex.withLock {
            Waiter(priority, nextSeq++, req.net, req.op, excluded.toSet(), tried.toSet()).also {
                waiters.add(it)
                scheduleWakeLocked(pumpLocked(clock.nowMs()))
            }
        }
        val grant = try {
            waiter.wake.await()
        } catch (e: CancellationException) {
            withContext(NonCancellable) { abandon(waiter) }
            throw e
        }
        return grant ?: throw (waiter.refusal ?: lastError ?: ProviderError.Unsupported())
    }

    /** Takes back a call that was cancelled while it waited. A slot it was already given is handed on. */
    private suspend fun abandon(waiter: Waiter) {
        mutex.withLock {
            val now = clock.nowMs()
            if (waiters.remove(waiter)) {
                scheduleWakeLocked(pumpLocked(now))
            } else {
                waiter.granted?.let { settleLocked(it, Outcome.Abandoned, now) }
            }
        }
    }

    /** Gives the call's slot back and records how the call went. */
    private suspend fun settle(grant: Grant, outcome: Outcome) {
        withContext(NonCancellable) {
            mutex.withLock { settleLocked(grant, outcome, clock.nowMs()) }
        }
    }

    private fun settleLocked(grant: Grant, outcome: Outcome, now: Long) {
        grant.lane.inFlight--
        val h = health.getOrPut(grant.provider.id) { Health() }
        if (grant.probe) h.probeInFlight = false
        when (outcome) {
            is Outcome.Served -> {
                h.recordServed(outcome.latencyMs)
                h.failures = 0
                h.penaltyStreak = 0
                h.rateLimitStreak = 0
                h.circuit = Circuit.CLOSED
            }
            is Outcome.Failed -> onFailureLocked(h, outcome.error, now)
            Outcome.Abandoned -> Unit
        }
        scheduleWakeLocked(pumpLocked(now))
    }

    private fun onFailureLocked(h: Health, error: ProviderError, now: Long) {
        when (error) {
            is ProviderError.RateLimited -> {
                h.recordRateLimit(now)
                val wait = error.retryAfterMs ?: nextRateLimitWaitLocked(h)
                h.cooldownUntil = now + maxOf(1L, wait)
            }
            is ProviderError.Transient -> {
                h.recordError()
                h.failures++
                h.penaltyStreak++
                h.penaltyUntil = now + backoffMs(COOLDOWN_BASE_MS, h.penaltyStreak)
                if (h.circuit == Circuit.HALF_OPEN || h.failures >= FAILURE_THRESHOLD) trip(h, now)
            }
            is ProviderError.Fatal -> h.recordError()
            is ProviderError.Unsupported, is ProviderError.NotFound -> Unit
        }
    }

    private fun nextRateLimitWaitLocked(h: Health): Long {
        h.rateLimitStreak++
        return backoffMs(COOLDOWN_BASE_MS, h.rateLimitStreak)
    }

    private fun trip(h: Health, now: Long) {
        h.circuit = Circuit.OPEN
        h.openUntil = now + OPEN_MS
        h.failures = 0
    }

    /**
     * Gives every waiting call what it can take, most urgent first, and returns the next time a wait could end, or null when only a release
     * can help. A call that no provider can ever serve is completed with null.
     *
     * The vault can lock while calls wait: their configs then throw [VaultSessionClosed]. Every caller goes through here (a call that settles, starts
     * or is cancelled, and the wake timer), so the closed session is handled here once. Each waiting call is refused as a send that never left, so it
     * ends instead of waiting for a grant that will not come, and null is returned, so no timer is set. Left unhandled, the failure would escape a
     * wake timer to its scope's handler, or reach the caller of the call that settles.
     */
    private fun pumpLocked(now: Long): Long? =
        try {
            grantWaitersLocked(now)
        } catch (e: VaultSessionClosed) {
            for (w in waiters) {
                w.refusal = ProviderError.Transient(NotSent("The vault locked while the call waited."))
                w.wake.complete(null)
            }
            waiters.clear()
            null
        }

    private fun grantWaitersLocked(now: Long): Long? {
        var wakeAt: Long? = null
        for (w in waiters.sortedWith(compareBy<Waiter>({ it.priority.rank }, { it.seq }))) {
            when (val attempt = tryGrantLocked(w.net, w.op, w.excluded, w.tried, w.priority, now)) {
                is Attempt.Granted -> {
                    waiters.remove(w)
                    w.granted = attempt.grant
                    w.wake.complete(attempt.grant)
                }
                Attempt.Unserved -> {
                    waiters.remove(w)
                    w.wake.complete(null)
                }
                Attempt.Cooling -> {
                    waiters.remove(w)
                    w.refusal = ProviderError.Transient(NotSent("Every provider is cooling."))
                    w.wake.complete(null)
                }
                is Attempt.Waiting -> {
                    val at = attempt.wakeAt
                    if (at != null) wakeAt = wakeAt?.let { minOf(it, at) } ?: at
                }
            }
        }
        return wakeAt
    }

    private fun tryGrantLocked(net: NetworkId, op: OpKey, excluded: Set<String>, tried: Set<String>, priority: Priority, now: Long): Attempt {
        val current = configs()
        val candidates = router.route(net, op, current, state, now, tried, excluded)
        if (candidates.isEmpty()) {
            if (all.none { it.id !in excluded && isEligible(it, net, op, current) }) return Attempt.Unserved
            val recovery = recoveryLocked(net, op, current, excluded, now)
            // A provider whose probe is in flight may serve the call soon, so the call waits rather than fail.
            val probing = all.any { it.id !in excluded && isEligible(it, net, op, current) && health[it.id]?.probeInFlight == true }
            if (priority != Priority.BACKGROUND && !probing && recovery != null && recovery - now > FAIL_FAST_WAIT_MS) return Attempt.Cooling
            return Attempt.Waiting(recovery)
        }
        var wakeAt: Long? = null
        for (p in candidates) {
            val cfg = current[p.id] ?: ProviderConfig()
            val limits = cfg.limits ?: p.defaultLimits(cfg)
            val lane = lanes.getOrPut(p.id to cfg.apiKey) { Lane(limits, now) }
            lane.configure(limits, now)
            if (lane.inFlight >= limits.maxConcurrent) continue
            val wait = lane.msUntilToken(now)
            if (wait > 0) {
                val at = now + wait
                wakeAt = wakeAt?.let { minOf(it, at) } ?: at
                continue
            }
            lane.takeToken(now)
            lane.inFlight++
            val h = health.getOrPut(p.id) { Health() }
            if (h.circuit == Circuit.OPEN && now >= h.openUntil) h.circuit = Circuit.HALF_OPEN
            val probe = h.circuit == Circuit.HALF_OPEN
            if (probe) h.probeInFlight = true
            return Attempt.Granted(Grant(p, cfg, lane, probe))
        }
        return Attempt.Waiting(wakeAt)
    }

    /** The earliest time a cooling or open provider that could serve the request becomes available again, or null when none will by itself. */
    private fun recoveryLocked(net: NetworkId, op: OpKey, current: Map<String, ProviderConfig>, excluded: Set<String>, now: Long): Long? {
        var earliest: Long? = null
        for (p in all) {
            if (p.id in excluded || !isEligible(p, net, op, current)) continue
            val h = health[p.id] ?: continue
            val times = listOf(h.cooldownUntil, if (h.circuit == Circuit.OPEN) h.openUntil else 0L)
            for (t in times) {
                if (t > now) earliest = earliest?.let { minOf(it, t) } ?: t
            }
        }
        return earliest
    }

    /** Arranges for [pumpLocked] to run at [wakeAt]. A timer that has been superseded does nothing when it fires. */
    private fun scheduleWakeLocked(wakeAt: Long?) {
        val generation = ++wakeGen
        if (wakeAt == null) return
        scope.launch {
            delay((wakeAt - clock.nowMs()).coerceAtLeast(1L))
            mutex.withLock {
                if (generation == wakeGen) scheduleWakeLocked(pumpLocked(clock.nowMs()))
            }
        }
    }

    private suspend fun jitterMs(ceiling: Long): Long = mutex.withLock { random.nextLong(ceiling + 1) }

    /**
     * Takes one token from [lane] for a request beyond the first of a call, and waits until one is free. The call keeps its slot while it waits, and
     * its deadline covers the wait.
     */
    private suspend fun takeExtraToken(lane: Lane) {
        while (true) {
            val waitMs = mutex.withLock {
                val now = clock.nowMs()
                val wait = lane.msUntilToken(now)
                if (wait == 0L) lane.takeToken(now)
                wait
            }
            if (waitMs == 0L) return
            delay(waitMs)
        }
    }

    /** The wait after [n] failures in a row, counted from 1: [base] doubled each time, up to the cap. */
    private fun backoffMs(base: Long, n: Int): Long = minOf(CAP_MS, base shl (n - 1).coerceIn(0, MAX_DOUBLINGS))

    private class Grant(val provider: Provider, val cfg: ProviderConfig, val lane: Lane, val probe: Boolean)

    private class Waiter(
        val priority: Priority,
        val seq: Long,
        val net: NetworkId,
        val op: OpKey,
        val excluded: Set<String>,
        val tried: Set<String>,
    ) {
        /** Completed with the grant, or with null when no provider can serve the call. */
        val wake = CompletableDeferred<Grant?>()

        /** The slot given to this call, kept so a call cancelled after the grant can hand it back. */
        var granted: Grant? = null

        /** Set when the call is refused without a grant, because every provider that could serve it is cooling for longer than [FAIL_FAST_WAIT_MS]. */
        var refusal: ProviderError? = null
    }

    private sealed interface Attempt {
        class Granted(val grant: Grant) : Attempt

        /** Nothing can be granted now. [wakeAt] is when a wait could end, or null when only a release can help. */
        class Waiting(val wakeAt: Long?) : Attempt

        /** Every provider that could serve an on-screen call is cooling for longer than [FAIL_FAST_WAIT_MS], so the call is refused. */
        data object Cooling : Attempt

        data object Unserved : Attempt
    }

    private sealed interface Outcome {
        class Served(val latencyMs: Long) : Outcome

        class Failed(val error: ProviderError) : Outcome

        data object Abandoned : Outcome
    }

    private companion object {
        /** The jitter base for a retry on the same provider, when no other provider is left to try. */
        const val BASE_MS = 1_000L

        /** The first wait after a rate limit with no Retry-After, and the first penalty after a transient failure. It doubles from there. */
        const val COOLDOWN_BASE_MS = 30_000L
        const val CAP_MS = 300_000L
        const val MAX_DOUBLINGS = 20
        const val MAX_ATTEMPTS = 3
        const val FAILURE_THRESHOLD = 5
        const val OPEN_MS = 60_000L

        /** The longest a FOREGROUND or VISIBLE call waits for cooling providers. A longer wait fails the call at once as a transient failure. */
        const val FAIL_FAST_WAIT_MS = 5_000L
    }
}
